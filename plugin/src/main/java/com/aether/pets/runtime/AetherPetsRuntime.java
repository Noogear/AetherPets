package com.aether.pets.runtime;

import com.aether.database.DatabaseConfig;
import com.aether.loop.BackgroundIoExecutor;
import com.aether.loop.ShardedEventLoopGroup;

import com.aether.config.core.AetherDataLayout;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.ReloadResult;
import com.aether.config.paper.PaperDiagnostics;
import com.aether.gui.dialog.ChatPromptManager;
import com.aether.gui.dialog.DialogAdapter;
import com.aether.gui.menu.DeclarativeMenuHost;
import com.aether.gui.menu.MenuRegistry;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.api.AetherPetsAPI;
import com.aether.pets.api.action.ActionRegistry;
import com.aether.pets.api.appearance.AppearanceRegistry;
import com.aether.pets.api.interaction.InteractionRegistry;
import com.aether.pets.api.pet.PetManager;
import com.aether.pets.appearance.AppearanceRegistryImpl;
import com.aether.pets.appearance.EyeHeightRegistry;
import com.aether.packet.PacketItemFactory;
import com.aether.pets.config.MainConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.pets.config.PluginConfig;
import com.aether.pets.gui.PetMenuGui;
import com.aether.pets.interaction.DefaultInteractionHandlers;
import com.aether.pets.interaction.InteractionRegistryImpl;
import com.aether.packet.PacketInteractionRouter;
import com.aether.pets.api.event.PetInteractEvent;
import com.aether.pets.api.interaction.InteractionContext;
import com.aether.pets.api.interaction.InteractionType;
import com.aether.pets.api.pet.ActivePet;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketDispatcher;
import com.aether.hook.DeferredPluginHook;
import com.aether.hook.permission.LuckPermsBridge;
import com.aether.pets.hook.PermissionService;
import com.aether.pets.pet.PetManagerImpl;
import com.aether.pets.runtime.OwnerStateBuffer;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.hook.skin.SkinService;
import com.aether.hook.skin.SkinsRestorerBridge;
import com.aether.pets.storage.SqlUserStorage;
import com.aether.pets.storage.UserStorage;
import com.aether.pets.storage.YamlUserStorage;
import com.aether.packet.PacketItemFactory;
import com.aether.packet.SpatialViewerTracker;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/**
 * Unified dependency container, async engine coordinator, and {@link AetherPetsAPI.Provider}
 * consolidating plugin initialization, shared IO, and the dedicated pet simulation EventLoop.
 */
public final class AetherPetsRuntime implements AetherPetsAPI.Provider {

    public static final PacketItemFactory ITEM_FACTORY = new PacketItemFactory();

    private final JavaPlugin plugin;
    private final ComponentLogger logger;

    private AetherScheduler scheduler;
    private BackgroundIoExecutor ioExecutor;
    private ShardedEventLoopGroup eventLoops;
    private MessageBundle messageService;
    private PluginConfig pluginConfig;
    private EyeHeightRegistry eyeHeightRegistry;
    private AppearanceRegistryImpl appearanceRegistry;
    private ActionRegistryImpl actionRegistry;
    private InteractionRegistryImpl interactionRegistry;
    private SpatialViewerTracker viewerTracker;
    private PacketInteractionRouter<ActivePet> interactionRouter;
    private EntityIdAllocator idAllocator;
    private MetadataSchemaRegistry schemaRegistry;
    private PacketDispatcher packetDispatcher;
    private UserStorage userStorage;
    private PetManagerImpl petManager;
    private SkinsRestorerBridge skinsRestorerBridge;
    private SkinService skinService;
    private LuckPermsBridge luckPermsBridge;
    private PermissionService permissionService;
    private DeclarativeMenuHost menuHost;
    private volatile @Nullable Runnable papiUnregister;
    private volatile boolean skinsRestorerHooked;

    public AetherPetsRuntime(JavaPlugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getComponentLogger();
    }

    public boolean enable() {
        ConfigManager configManager = PluginConfig.createConfigManager();
        this.messageService = MessageBundle.loadDefault(
            configManager,
            plugin.getDataFolder().toPath(),
            PaperDiagnostics.resourceProvider(plugin),
            "zh_CN",
            "lang/zh_CN.yml",
            "lang/en_US.yml"
        );
        PaperDiagnostics.flush(messageService.diagnostics(), logger);

        this.schemaRegistry = new MetadataSchemaRegistry();
        this.pluginConfig = new PluginConfig(configManager, plugin, schemaRegistry, messageService);
        this.messageService.setDefaultLocale(java.util.Locale.forLanguageTag(
            AetherDataLayout.normalizeLocale(pluginConfig.main().locale()).replace('_', '-')
        ));
        this.menuHost = DeclarativeMenuHost.builder(plugin)
            .enableDialogPrompts()
            .enableChatPrompts()
            .messages(this.messageService)
            .menusDirectory(
                AetherDataLayout.of(plugin.getDataFolder().toPath()).menusDir(),
                configManager,
                java.util.List.of("menus/pets.yml")
            )
            .install(PetMenuGui.menuModule(this))
            .buildAndLoad();
        this.scheduler = new AetherScheduler(plugin);
        this.ioExecutor = new BackgroundIoExecutor("AetherPets-IO");
        this.idAllocator = new EntityIdAllocator();
        this.packetDispatcher = new PacketDispatcher();
        this.eventLoops = new ShardedEventLoopGroup(
            "AetherPets",
            pluginConfig.performance().workerThreads(),
            packetDispatcher,
            throwable -> plugin.getSLF4JLogger().warn("Exception in AetherPets async EventLoop", throwable)
        );

        this.eyeHeightRegistry = new EyeHeightRegistry();
        this.eyeHeightRegistry.loadDefaults(plugin);

        this.appearanceRegistry = new AppearanceRegistryImpl(eyeHeightRegistry);
        this.appearanceRegistry.setClientVersion(schemaRegistry.serverVersion().toClientVersion());
        this.appearanceRegistry.setVisualSettingsSupplier(() -> pluginConfig.visual());
        this.actionRegistry = new ActionRegistryImpl();
        this.actionRegistry.applyCompiledCatalog(
            pluginConfig.actionCatalog().blueprints(),
            pluginConfig.triggers()
        );

        this.interactionRegistry = new InteractionRegistryImpl();
        this.viewerTracker = new SpatialViewerTracker();
        this.interactionRouter = new PacketInteractionRouter<>(
            plugin,
            pluginConfig.interaction().debounceMs(),
            (actor, pet, sneaking, action) -> {
                if (!pet.isSpawned()) return;
                InteractionType type = action == WrapperPlayClientInteractEntity.InteractAction.ATTACK
                    ? (sneaking ? InteractionType.SHIFT_LEFT_CLICK : InteractionType.LEFT_CLICK)
                    : (sneaking ? InteractionType.SHIFT_RIGHT_CLICK : InteractionType.RIGHT_CLICK);
                InteractionContext ctx = new InteractionContext(actor, pet, type, InteractionHand.MAIN_HAND, null);
                PetInteractEvent evt = new PetInteractEvent(ctx);
                org.bukkit.Bukkit.getPluginManager().callEvent(evt);
                if (!evt.isCancelled()) {
                    interactionRegistry.dispatch(ctx);
                }
            }
        );
        this.skinsRestorerBridge = new SkinsRestorerBridge();
        this.skinService = new SkinService(skinsRestorerBridge, ioExecutor);
        AetherPetsRuntime.ITEM_FACTORY.bindSkinService(skinService);

        this.userStorage = createStorage(pluginConfig.database());
        try {
            this.userStorage.init().join();
        } catch (Exception ex) {
            plugin.getSLF4JLogger().error("初始化玩家宠物存储失败，正在禁用 AetherPets: " + ex.getMessage());
            shutdownExecutors();
            return false;
        }

        this.petManager = new PetManagerImpl(this);
        this.luckPermsBridge = new LuckPermsBridge(
            plugin,
            plugin.getSLF4JLogger(),
            uuid -> {
                if (permissionService != null) {
                    permissionService.invalidate(uuid);
                }
            }
        );
        this.permissionService = new PermissionService(luckPermsBridge, () -> pluginConfig.permissions());
        this.interactionRouter.setOwnerPulseSink(
            (ownerUuid, bit) -> petManager.emitOwnerPulse(ownerUuid, OwnerStateBuffer.PULSE_SWING)
        );
        refreshOptionalHooks();

        registerDefaultInteractionHandlers();
        this.eventLoops.startAll();
        this.petManager.startAutoSaveLoop();
        return true;
    }

    private void refreshOptionalHooks() {
        var hooksCfg = pluginConfig.hooks();
        if (hooksCfg.skinsRestorerEnabled() && !skinsRestorerHooked) {
            this.skinsRestorerHooked = true;
            this.skinsRestorerBridge.init(
                plugin,
                plugin.getSLF4JLogger(),
                ownerUuid -> {
                    skinService.invalidatePlayer(ownerUuid);
                    petManager.refreshLiveSkin(ownerUuid);
                }
            );
        }
        if (hooksCfg.placeholderApiEnabled()) {
            if (papiUnregister == null) {
                DeferredPluginHook.whenEnabled(plugin, "PlaceholderAPI", () -> {
                    if (plugin.isEnabled() && pluginConfig.hooks().placeholderApiEnabled() && papiUnregister == null) {
                        this.papiUnregister = PapiBootstrap.register(this);
                    }
                });
            }
        } else {
            unregisterPlaceholderHook();
        }
    }

    private void unregisterPlaceholderHook() {
        Runnable unreg = this.papiUnregister;
        if (unreg != null) {
            this.papiUnregister = null;
            try {
                unreg.run();
            } catch (Throwable ignored) {
            }
        }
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
            var msgRes = messageService.reload();
            PaperDiagnostics.flush(msgRes.diagnostics(), logger);

            skinService.clearCache();
            AetherPetsRuntime.ITEM_FACTORY.clearCache();
            eyeHeightRegistry.loadDefaults(plugin);
            PluginConfig.ReloadReport cfgReport = pluginConfig.reload();
            messageService.setDefaultLocale(java.util.Locale.forLanguageTag(
                AetherDataLayout.normalizeLocale(pluginConfig.main().locale()).replace('_', '-')
            ));
            if (menuHost != null) {
                menuHost.reload();
            }
            PetMenuGui.invalidateCache();
            actionRegistry.applyCompiledCatalog(
                pluginConfig.actionCatalog().blueprints(),
                pluginConfig.triggers()
            );
            if (permissionService != null) {
                permissionService.invalidateAll();
            }
            return new CombinedReloadResult(msgRes, cfgReport);
        }).thenApply(result -> {
            scheduler.runGlobal(this::refreshOptionalHooks);
            petManager.applyPostReloadUpdates();
            return result;
        });
    }

    public void disable() {
        DeferredPluginHook.detachAll(plugin);
        unregisterPlaceholderHook();
        PetMenuGui.invalidateCache();
        if (permissionService != null) {
            permissionService.close();
        }
        if (petManager != null) {
            petManager.shutdown();
        }
        if (eventLoops != null) {
            eventLoops.shutdownAll(2000L);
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
            eventLoops.shutdownAll(1000L);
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
        interactionRegistry.register(DefaultInteractionHandlers.ownerLeftClickHandler(
            () -> pluginConfig.triggers(),
            actionRegistry
        ));
    }

    /** Isolates optional PlaceholderAPI bytecode references from core runtime startup. */
    private static final class PapiBootstrap {
        static Runnable register(AetherPetsRuntime runtime) {
            var hook = new com.aether.pets.hook.AetherPetsPlaceholderExpansion(runtime);
            hook.register();
            return hook::unregister;
        }
    }

    private UserStorage createStorage(DatabaseConfig settings) {
        return switch (settings.normalizedType()) {
            case "SQLITE", "MYSQL", "MARIADB", "POSTGRESQL" ->
                new SqlUserStorage(plugin.getDataFolder(), settings, ioExecutor);
            default ->
                new YamlUserStorage(plugin.getDataFolder(), ioExecutor);
        };
    }

    public JavaPlugin plugin() {
        return plugin;
    }

    public ComponentLogger logger() {
        return logger;
    }

    public DeclarativeMenuHost menuHost() {
        return menuHost;
    }

    public MenuRegistry menuRegistry() {
        return menuHost.registry();
    }

    public @Nullable DialogAdapter dialogAdapter() {
        return menuHost.dialogAdapter();
    }

    public ChatPromptManager chatPrompts() {
        return menuHost.chatPrompts();
    }

    public AetherScheduler scheduler() {
        return scheduler;
    }

    public BackgroundIoExecutor ioExecutor() {
        return ioExecutor;
    }

    public ShardedEventLoopGroup eventLoops() {
        return eventLoops;
    }

    public MessageBundle messageService() {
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

    public PacketInteractionRouter<ActivePet> interactionRouter() {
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
        ReloadResult<?> messagesResult,
        PluginConfig.ReloadReport configReport
    ) {
    }
}
