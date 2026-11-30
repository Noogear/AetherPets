package com.aether.pets.runtime;

import com.aether.runtime.executor.BackgroundIoExecutor;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ReloadResult;
import com.aether.config.paper.PaperDiagnostics;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.api.AetherPetsAPI;
import com.aether.pets.api.action.ActionRegistry;
import com.aether.pets.api.appearance.AppearanceRegistry;
import com.aether.pets.api.interaction.InteractionRegistry;
import com.aether.pets.api.pet.PetManager;
import com.aether.pets.appearance.AppearanceRegistryImpl;
import com.aether.pets.appearance.EyeHeightRegistry;
import com.aether.pets.appearance.ItemSpecConverter;
import com.aether.pets.config.MainConfig;
import com.aether.pets.config.MessageService;
import com.aether.pets.config.MessagesConfig;
import com.aether.pets.config.PluginConfig;
import com.aether.pets.gui.PetMenuGui;
import com.aether.pets.interaction.DefaultInteractionHandlers;
import com.aether.pets.interaction.InteractionRegistryImpl;
import com.aether.pets.interaction.PacketInteractionRouter;
import com.aether.packet.EntityIdAllocator;
import com.aether.pets.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketDispatcher;
import com.aether.hook.permission.LuckPermsBridge;
import com.aether.pets.hook.PermissionService;
import com.aether.pets.pet.PetManagerImpl;
import com.aether.pets.runtime.OwnerStateBuffer;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.pets.hook.SkinService;
import com.aether.hook.skin.SkinsRestorerBridge;
import com.aether.pets.storage.SqlUserStorage;
import com.aether.pets.storage.UserStorage;
import com.aether.pets.storage.YamlUserStorage;
import com.aether.pets.tracker.SpatialViewerTracker;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/**
 * Unified dependency container, async engine coordinator, and {@link AetherPetsAPI.Provider}
 * consolidating plugin initialization, shared IO, and the dedicated pet simulation EventLoop.
 */
public final class AetherPetsRuntime implements AetherPetsAPI.Provider {

    private final JavaPlugin plugin;
    private final ComponentLogger logger;

    private AetherScheduler scheduler;
    private BackgroundIoExecutor ioExecutor;
    private PetEventLoopGroup eventLoops;
    private MessageService messageService;
    private PluginConfig pluginConfig;
    private EyeHeightRegistry eyeHeightRegistry;
    private AppearanceRegistryImpl appearanceRegistry;
    private ActionRegistryImpl actionRegistry;
    private InteractionRegistryImpl interactionRegistry;
    private SpatialViewerTracker viewerTracker;
    private PacketInteractionRouter interactionRouter;
    private EntityIdAllocator idAllocator;
    private MetadataSchemaRegistry schemaRegistry;
    private PacketDispatcher packetDispatcher;
    private UserStorage userStorage;
    private PetManagerImpl petManager;
    private SkinsRestorerBridge skinsRestorerBridge;
    private SkinService skinService;
    private LuckPermsBridge luckPermsBridge;
    private PermissionService permissionService;

    public AetherPetsRuntime(JavaPlugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getComponentLogger();
    }

    public boolean enable() {
        ConfigManager configManager = PluginConfig.createConfigManager();
        this.messageService = new MessageService(
            configManager,
            plugin.getDataFolder().toPath(),
            PaperDiagnostics.resourceProvider(plugin)
        );
        PaperDiagnostics.flush(messageService.lastDiagnostics(), logger);

        this.schemaRegistry = new MetadataSchemaRegistry();
        this.pluginConfig = new PluginConfig(configManager, plugin, schemaRegistry);
        this.scheduler = new AetherScheduler(plugin);
        this.ioExecutor = new BackgroundIoExecutor("AetherPets-IO");
        this.idAllocator = new EntityIdAllocator();
        this.packetDispatcher = new PacketDispatcher();
        this.eventLoops = new PetEventLoopGroup(
            pluginConfig.performance().workerThreads(),
            packetDispatcher,
            throwable -> plugin.getLogger().log(Level.WARNING, "Exception in AetherPets async EventLoop", throwable)
        );

        this.eyeHeightRegistry = new EyeHeightRegistry();
        this.eyeHeightRegistry.loadDefaults(plugin);

        this.appearanceRegistry = new AppearanceRegistryImpl(eyeHeightRegistry);
        this.actionRegistry = new ActionRegistryImpl();
        this.actionRegistry.applyCompiledCatalog(
            pluginConfig.actionCatalog().blueprints(),
            pluginConfig.triggers()
        );

        this.interactionRegistry = new InteractionRegistryImpl();
        this.viewerTracker = new SpatialViewerTracker();
        this.interactionRouter = new PacketInteractionRouter(
            interactionRegistry,
            scheduler,
            pluginConfig.interaction().debounceMs()
        );
        this.skinsRestorerBridge = new SkinsRestorerBridge();
        this.skinService = new SkinService(skinsRestorerBridge, ioExecutor);
        ItemSpecConverter.bindSkinService(skinService);

        this.userStorage = createStorage(pluginConfig.database());
        try {
            this.userStorage.init().join();
        } catch (Exception ex) {
            plugin.getLogger().severe("初始化玩家宠物存储失败，正在禁用 AetherPets: " + ex.getMessage());
            shutdownExecutors();
            return false;
        }

        this.petManager = new PetManagerImpl(this);
        this.luckPermsBridge = pluginConfig.permissions().useLuckPerms()
            ? new LuckPermsBridge(
                plugin,
                plugin.getLogger(),
                uuid -> {
                    if (permissionService != null) {
                        permissionService.invalidate(uuid);
                    }
                }
            )
            : null;
        this.permissionService = new PermissionService(luckPermsBridge, () -> pluginConfig.permissions());
        this.interactionRouter.setOwnerPulseSink(
            (ownerUuid, bit) -> petManager.emitOwnerPulse(ownerUuid, OwnerStateBuffer.PULSE_SWING)
        );
        this.skinsRestorerBridge.init(
            plugin,
            plugin.getLogger(),
            ownerUuid -> {
                skinService.invalidateMirror(ownerUuid);
                petManager.refreshLiveSkin(ownerUuid);
            }
        );

        registerDefaultInteractionHandlers();
        this.eventLoops.start();
        this.petManager.startAutoSaveLoop();
        return true;
    }

    public void restoreOnlinePlayers() {
        viewerTracker.seedOnlinePlayers();
        for (Player online : Bukkit.getOnlinePlayers()) {
            petManager.loadUser(online).thenAccept(data -> {
                if (data.enabled()) {
                    petManager.spawnPet(online, data.selectedPetId());
                }
            });
        }
    }

    public CompletableFuture<CombinedReloadResult> reloadAllAsync() {
        return ioExecutor.supplyAsync(() -> {
            ReloadResult<MessagesConfig> msgRes = messageService.reload();
            PaperDiagnostics.flush(msgRes.diagnostics(), logger);

            skinService.clearCaches();
            ItemSpecConverter.clearCache();
            PluginConfig.ReloadReport cfgReport = pluginConfig.reload();
            actionRegistry.applyCompiledCatalog(
                pluginConfig.actionCatalog().blueprints(),
                pluginConfig.triggers()
            );
            if (permissionService != null) {
                permissionService.invalidateAll();
            }
            return new CombinedReloadResult(msgRes, cfgReport);
        }).thenApply(result -> {
            petManager.applyPostReloadUpdates();
            return result;
        });
    }

    public void disable() {
        if (permissionService != null) {
            permissionService.close();
        }
        if (petManager != null) {
            petManager.shutdown();
        }
        if (eventLoops != null) {
            eventLoops.shutdown(2000L);
        }
        if (userStorage != null) {
            userStorage.close();
        }
        if (ioExecutor != null) {
            ioExecutor.shutdownAndAwait(5_000L);
        }
    }

    private void shutdownExecutors() {
        if (eventLoops != null) {
            eventLoops.shutdown(1000L);
        }
        if (ioExecutor != null) {
            ioExecutor.shutdownAndAwait(2_000L);
        }
    }

    private void registerDefaultInteractionHandlers() {
        interactionRegistry.register(DefaultInteractionHandlers.ownerSneakMenuHandler(
            () -> pluginConfig.interaction(),
            player -> new PetMenuGui(this, player, 0).open()
        ));
        interactionRegistry.register(DefaultInteractionHandlers.ownerEquipHandler(this));
        interactionRegistry.register(DefaultInteractionHandlers.ownerFeedHandler(
            () -> pluginConfig.triggers(),
            actionRegistry
        ));
        interactionRegistry.register(DefaultInteractionHandlers.ownerPettingHandler(
            () -> pluginConfig.triggers(),
            actionRegistry
        ));
        interactionRegistry.register(DefaultInteractionHandlers.nonOwnerShyHandler(
            () -> pluginConfig.triggers(),
            actionRegistry
        ));
    }

    private UserStorage createStorage(MainConfig.DatabaseSettings settings) {
        return switch (settings.type()) {
            case SQLITE, MYSQL, MARIADB ->
                new SqlUserStorage(plugin.getDataFolder(), settings, ioExecutor);
            case YAML ->
                new YamlUserStorage(plugin.getDataFolder(), ioExecutor);
        };
    }

    public JavaPlugin plugin() {
        return plugin;
    }

    public ComponentLogger logger() {
        return logger;
    }

    private final java.util.Set<java.util.UUID> pendingRename = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public void beginRename(org.bukkit.entity.Player player) {
        pendingRename.add(player.getUniqueId());
    }

    public boolean consumeRename(java.util.UUID uuid) {
        return pendingRename.remove(uuid);
    }

    public void clearRename(java.util.UUID uuid) {
        pendingRename.remove(uuid);
    }

    public AetherScheduler scheduler() {
        return scheduler;
    }

    public BackgroundIoExecutor ioExecutor() {
        return ioExecutor;
    }

    public PetEventLoopGroup eventLoops() {
        return eventLoops;
    }

    public MessageService messageService() {
        return messageService;
    }

    public PluginConfig pluginConfig() {
        return pluginConfig;
    }

    public EyeHeightRegistry eyeHeightRegistry() {
        return eyeHeightRegistry;
    }

    public EntityIdAllocator idAllocator() {
        return idAllocator;
    }

    public MetadataSchemaRegistry schemaRegistry() {
        return schemaRegistry;
    }

    public PacketDispatcher packetDispatcher() {
        return packetDispatcher;
    }

    public SpatialViewerTracker viewerTracker() {
        return viewerTracker;
    }

    public PacketInteractionRouter interactionRouter() {
        return interactionRouter;
    }

    public UserStorage userStorage() {
        return userStorage;
    }

    public PetManagerImpl petManagerImpl() {
        return petManager;
    }

    public SkinService skinService() {
        return skinService;
    }

    public PermissionService permissionService() {
        return permissionService;
    }

    public AppearanceRegistryImpl appearanceRegistryImpl() {
        return appearanceRegistry;
    }

    public ActionRegistryImpl actionRegistryImpl() {
        return actionRegistry;
    }

    @Override
    public PetManager petManager() {
        return petManager;
    }

    @Override
    public AppearanceRegistry appearanceRegistry() {
        return appearanceRegistry;
    }

    @Override
    public ActionRegistry actionRegistry() {
        return actionRegistry;
    }

    @Override
    public InteractionRegistry interactionRegistry() {
        return interactionRegistry;
    }

    public record CombinedReloadResult(
        ReloadResult<MessagesConfig> messagesResult,
        PluginConfig.ReloadReport configReport
    ) {
    }
}
