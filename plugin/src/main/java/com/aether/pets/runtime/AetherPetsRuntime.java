package com.aether.pets.runtime;

import com.aether.database.DatabaseConfig;
import com.aether.loop.BackgroundIoExecutor;
import com.aether.loop.ShardedEventLoopGroup;

import com.aether.config.core.AetherDataLayout;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.ReloadResult;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.paper.PaperDiagnostics;
import com.aether.dialog.DialogPresenter;
import com.aether.gui.menu.DeclarativeMenuHost;
import com.aether.gui.menu.MenuRegistry;
import com.aether.gui.menu.SparrowItems;
import com.aether.kernel.ReloadCoordinator;
import com.aether.kernel.ReloadPrepared;
import com.aether.kernel.ReloadReport;
import com.aether.kernel.Reloadable;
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
import com.aether.pets.api.action.PetAction;
import com.aether.pets.api.event.PetInteractEvent;
import com.aether.pets.api.interaction.InteractionContext;
import com.aether.pets.api.interaction.InteractionType;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.api.pet.UserPetData;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketDispatcher;
import com.aether.hook.DeferredPluginHook;
import com.aether.hook.placeholder.AetherPlaceholders;
import com.aether.text.placeholder.registry.PlaceholderPolicy;
import com.aether.item.CustomItemRegistry;
import com.aether.pets.hook.PermissionService;
import com.aether.pets.pet.PetManagerImpl;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.hook.skin.SkinService;
import com.aether.pets.storage.SqlUserStorage;
import com.aether.pets.storage.UserStorage;
import com.aether.pets.storage.YamlUserStorage;
import com.aether.packet.SpatialViewerTracker;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Unified dependency container, async engine coordinator, and {@link AetherPetsAPI.Provider}
 * consolidating plugin initialization, shared IO, kernel reload coordination, and the dedicated
 * pet simulation EventLoop.
 */
public final class AetherPetsRuntime implements AetherPetsAPI.Provider {

    private final JavaPlugin plugin;
    private final ComponentLogger logger;
    private final ReloadCoordinator reloadCoordinator;
    private final boolean ownsReloadCoordinator;
    private final PacketItemFactory itemFactory = new PacketItemFactory();
    private final SparrowItems.ViewerRevisionTracker menuViewerTracker = new SparrowItems.ViewerRevisionTracker();
    private final PetPlaceholderRegistrar placeholderRegistrar;
    private final AtomicReference<@Nullable CombinedReloadResult> lastReloadResult = new AtomicReference<>();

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
    private SkinService skinService;
    private PermissionService permissionService;
    private @Nullable com.aether.hook.permission.UnifiedPermissionService unifiedPermissions;
    private DeclarativeMenuHost menuHost;

    public AetherPetsRuntime(JavaPlugin plugin) {
        this(plugin, null);
    }

    public AetherPetsRuntime(JavaPlugin plugin, @Nullable ReloadCoordinator reloadCoordinator) {
        this.plugin = plugin;
        this.logger = plugin.getComponentLogger();
        this.ownsReloadCoordinator = reloadCoordinator == null;
        this.reloadCoordinator = reloadCoordinator != null ? reloadCoordinator : new ReloadCoordinator();
        this.placeholderRegistrar = new PetPlaceholderRegistrar(this);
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
            .messages(this.messageService)
            .menusDirectory(
                AetherDataLayout.of(plugin.getDataFolder().toPath()).menusDir(),
                configManager,
                java.util.List.of("menus/pets.yml")
            )
            .promptsFile(
                AetherDataLayout.of(plugin.getDataFolder().toPath()).settingFile("prompts"),
                configManager,
                null
            )
            .install(PetMenuGui.menuModule(this))
            .buildAndLoad();
        for (String w : this.menuHost.registry().validateMenus()) {
            logger.warn("[MenuLint] {}", w);
        }
        this.scheduler = new AetherScheduler(plugin);
        this.ioExecutor = new BackgroundIoExecutor("AetherPets-IO");
        this.idAllocator = new EntityIdAllocator();
        this.packetDispatcher = PacketDispatcher.sharedOrLocal(plugin);
        this.eventLoops = PacketDispatcher.eventLoops(plugin, pluginConfig.performance().workerThreads());

        this.eyeHeightRegistry = new EyeHeightRegistry();
        this.eyeHeightRegistry.loadDefaults(plugin);

        this.appearanceRegistry = new AppearanceRegistryImpl(eyeHeightRegistry, itemFactory);
        this.appearanceRegistry.setClientVersion(schemaRegistry.serverVersion().toClientVersion());
        this.appearanceRegistry.setVisualSettingsSupplier(() -> pluginConfig.visual());
        this.actionRegistry = new ActionRegistryImpl();
        this.actionRegistry.applyCompiledCatalog(
            pluginConfig.actionCatalog().blueprints(),
            pluginConfig.triggers()
        );

        this.interactionRegistry = new InteractionRegistryImpl();
        this.viewerTracker = new SpatialViewerTracker();
        this.interactionRouter = PacketInteractionRouter.sharedOrLocal(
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
        this.skinService = SkinService.sharedOrLocal(plugin);
        this.itemFactory.bindSkinService(skinService);

        this.userStorage = createStorage(pluginConfig.database());
        try {
            this.userStorage.init().join();
        } catch (Exception ex) {
            plugin.getSLF4JLogger().error("初始化玩家宠物存储失败，正在禁用 AetherPets: " + ex.getMessage());
            shutdownExecutors();
            return false;
        }

        this.petManager = new PetManagerImpl(this);
        this.permissionService = new PermissionService(() -> pluginConfig.permissions());
        this.placeholderRegistrar.register();
        if (Bukkit.getServer() != null) {
            this.unifiedPermissions = new com.aether.hook.permission.UnifiedPermissionService(plugin);
            this.unifiedPermissions.onPermissionRecalculate(pid -> {
                permissionService.invalidate(pid);
                markMenuViewerDirty(pid);
                invalidatePlayerPlaceholders(pid);
            });
        }
        this.interactionRouter.setOwnerPulseSink(
            (ownerUuid, bit) -> petManager.emitOwnerPulse(ownerUuid, OwnerStateChannel.PULSE_SWING)
        );
        refreshOptionalHooks();

        registerDefaultInteractionHandlers();
        if (ownsReloadCoordinator) {
            reloadCoordinator.register("runtime", asReloadable());
        }
        this.petManager.startAutoSaveLoop();
        return true;
    }

    private void refreshOptionalHooks() {
        var hooksCfg = pluginConfig.hooks();
        placeholderRegistrar.setExportToPapi(hooksCfg.placeholderApiEnabled());
        var policy = hooksCfg.parseExternalPlaceholders() ? PlaceholderPolicy.ALL : PlaceholderPolicy.LOCAL_ONLY;
        AetherPlaceholders.setPolicy(plugin, policy);
        if (messageService != null) messageService.setPlaceholderPolicy(policy);
    }

    public void restoreOnlinePlayers() {
        for (Player online : Bukkit.getOnlinePlayers()) {
            petManager.loadUser(online).thenAccept(data -> {
                if (data.enabled()) {
                    petManager.spawnPet(online, data.selectedPetId());
                }
            });
        }
    }

    /**
     * Exposes this runtime's two-phase atomic reload participant for kernel {@link ReloadCoordinator}.
     */
    public Reloadable asReloadable() {
        return () -> {
            var msgRes = messageService.reload();
            PaperDiagnostics.flush(msgRes.diagnostics(), logger);

            eyeHeightRegistry.loadDefaults(plugin);
            PluginConfig.PreparedReload preparedCfg = pluginConfig.prepareReload();
            if (menuHost != null) {
                menuHost.reload();
                for (String w : menuHost.registry().validateMenus()) {
                    logger.warn("[MenuLint] {}", w);
                }
            }

            return ReloadPrepared.of(
                () -> {
                    skinService.clearCache();
                    CustomItemRegistry.invalidateCache();
                    itemFactory.clearCache();
                    PluginConfig.ReloadReport cfgReport = pluginConfig.commitReload(preparedCfg);
                    messageService.setDefaultLocale(java.util.Locale.forLanguageTag(
                        AetherDataLayout.normalizeLocale(pluginConfig.main().locale()).replace('_', '-')
                    ));
                    invalidateMenuCache();
                    actionRegistry.applyCompiledCatalog(
                        pluginConfig.actionCatalog().blueprints(),
                        pluginConfig.triggers()
                    );
                    if (permissionService != null) {
                        permissionService.invalidateAll();
                    }
                    placeholderRegistrar.invalidateAll();
                    lastReloadResult.set(new CombinedReloadResult(msgRes, cfgReport, null));
                },
                () -> {
                    Runnable postUpdate = () -> {
                        refreshOptionalHooks();
                        petManager.applyPostReloadUpdates();
                    };
                    if (scheduler != null) {
                        scheduler.runGlobal(postUpdate);
                    } else {
                        postUpdate.run();
                    }
                }
            );
        };
    }

    public CompletableFuture<CombinedReloadResult> reloadAllAsync() {
        return reloadCoordinator.reloadAsync(ioExecutor).thenApply(report -> {
            if (report instanceof ReloadReport.AlreadyRunning) {
                return CombinedReloadResult.alreadyRunning(report);
            }
            if (report instanceof ReloadReport.Failure failure) {
                return CombinedReloadResult.failed(failure);
            }
            CombinedReloadResult captured = lastReloadResult.get();
            if (captured != null) {
                return new CombinedReloadResult(captured.messagesResult(), captured.configReport(), report);
            }
            return new CombinedReloadResult(
                new ReloadResult<>(true, false, Map.of(), new ConfigDiagnostics()),
                new PluginConfig.ReloadReport(true, false, new ConfigDiagnostics(), petManager.getDefinitionCount()),
                report
            );
        });
    }

    public Map<String, Object> diagnosticsSnapshot() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("definitions", petManager != null ? petManager.getDefinitionCount() : 0);
        out.put("activePets", petManager != null ? petManager.getActivePetCount() : 0);
        out.put("actions", actionRegistry != null ? actionRegistry.getIds().size() : 0);
        out.put("shards", eventLoops != null ? eventLoops.shardCount() : 0);
        out.put("reloads", reloadCoordinator.reloadCount());
        return out;
    }

    public void refreshCustomContent() {
        itemFactory.clearCache();
        invalidateMenuCache();
        petManager.applyPostReloadUpdates();
    }

    public void invalidatePlayerPlaceholders(@Nullable UUID playerId) {
        placeholderRegistrar.invalidatePlayer(playerId);
    }

    public void invalidateMenuCache() {
        menuViewerTracker.clearAll();
    }

    public void clearMenuViewer(UUID uuid) {
        menuViewerTracker.clear(uuid);
    }

    public void markMenuViewerDirty(UUID uuid) {
        menuViewerTracker.markDirty(uuid);
    }

    public void disable() {
        try {
            stopServices();
        } finally {
            if (ownsReloadCoordinator) {
                reloadCoordinator.clear();
            }
            if (scheduler != null) scheduler.close();
        }
    }

    private void stopServices() {
        if (unifiedPermissions != null) {
            try {
                unifiedPermissions.close();
            } catch (Exception ignored) {
            }
            unifiedPermissions = null;
        }
        DeferredPluginHook.detachAll(plugin);
        invalidateMenuCache();
        if (permissionService != null) {
            permissionService.close();
        }
        if (petManager != null) {
            petManager.shutdown();
        }
        if (userStorage != null) {
            userStorage.close();
        }
        if (ioExecutor != null) {
            ioExecutor.shutdownAndAwait(5_000L);
        }
    }

    private void shutdownExecutors() {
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

    private UserStorage createStorage(DatabaseConfig settings) {
        return switch (settings.normalizedType()) {
            case "SQLITE", "MYSQL", "MARIADB", "POSTGRESQL" ->
                new SqlUserStorage(plugin.getDataFolder(), settings, ioExecutor);
            default ->
                new YamlUserStorage(plugin.getDataFolder(), ioExecutor);
        };
    }

    public ReloadCoordinator reloadCoordinator() {
        return reloadCoordinator;
    }

    public PacketItemFactory itemFactory() {
        return itemFactory;
    }

    public SparrowItems.ViewerRevisionTracker menuViewerTracker() {
        return menuViewerTracker;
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

    public @Nullable DialogPresenter dialogAdapter() {
        return menuHost.dialogAdapter();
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
        PluginConfig.ReloadReport configReport,
        @Nullable ReloadReport kernelReport
    ) {
        public CombinedReloadResult(
            ReloadResult<?> messagesResult,
            PluginConfig.ReloadReport configReport
        ) {
            this(messagesResult, configReport, null);
        }

        public boolean alreadyRunning() {
            return kernelReport instanceof ReloadReport.AlreadyRunning;
        }

        static CombinedReloadResult alreadyRunning(ReloadReport report) {
            return new CombinedReloadResult(
                new ReloadResult<>(false, false, Map.of(), new ConfigDiagnostics()),
                new PluginConfig.ReloadReport(false, false, new ConfigDiagnostics(), 0),
                report
            );
        }

        static CombinedReloadResult failed(ReloadReport.Failure failure) {
            return new CombinedReloadResult(
                new ReloadResult<>(false, false, Map.of(), new ConfigDiagnostics()),
                new PluginConfig.ReloadReport(false, false, new ConfigDiagnostics(), 0),
                failure
            );
        }
    }
}
