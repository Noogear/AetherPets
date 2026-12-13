package com.aether.pets.runtime;

import com.aether.database.DatabaseConfig;
import com.aether.loop.BackgroundIoExecutor;
import com.aether.loop.ShardedEventLoopGroup;

import com.aether.config.core.AetherDataLayout;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.ReloadResult;
import com.aether.config.paper.PaperDiagnostics;
import com.aether.dialog.DialogPresenter;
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
import com.aether.text.placeholder.registry.CachePolicy;
import com.aether.text.placeholder.registry.CompiledExpansion;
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
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Unified dependency container, async engine coordinator, and {@link AetherPetsAPI.Provider}
 * consolidating plugin initialization, shared IO, and the dedicated pet simulation EventLoop.
 */
public final class AetherPetsRuntime implements AetherPetsAPI.Provider {

    public static final PacketItemFactory ITEM_FACTORY = new PacketItemFactory();
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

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
    private SkinService skinService;
    private PermissionService permissionService;
    private @Nullable com.aether.hook.permission.UnifiedPermissionService unifiedPermissions;
    private DeclarativeMenuHost menuHost;
    private CompiledExpansion placeholders;
    private final ConcurrentHashMap<String, String> plainDisplayNameCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> plainStatusLabelCache = new ConcurrentHashMap<>();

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
        this.permissionService = new PermissionService(() -> pluginConfig.permissions());
        this.placeholders = registerPlaceholders();
        if (Bukkit.getServer() != null) {
            this.unifiedPermissions = new com.aether.hook.permission.UnifiedPermissionService(plugin);
            this.unifiedPermissions.onPermissionRecalculate(pid -> {
                permissionService.invalidate(pid);
                PetMenuGui.markViewerDirty(pid);
                invalidatePlayerPlaceholders(pid);
            });
        }
        this.interactionRouter.setOwnerPulseSink(
            (ownerUuid, bit) -> petManager.emitOwnerPulse(ownerUuid, OwnerStateChannel.PULSE_SWING)
        );
        refreshOptionalHooks();

        registerDefaultInteractionHandlers();
        this.petManager.startAutoSaveLoop();
        return true;
    }

    private void refreshOptionalHooks() {
        var hooksCfg = pluginConfig.hooks();
        if (placeholders != null) placeholders.setExportToPapi(hooksCfg.placeholderApiEnabled());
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

    public CompletableFuture<CombinedReloadResult> reloadAllAsync() {
        return ioExecutor.supplyAsync(() -> {
            var msgRes = messageService.reload();
            PaperDiagnostics.flush(msgRes.diagnostics(), logger);

            skinService.clearCache();
            CustomItemRegistry.invalidateCache();
            AetherPetsRuntime.ITEM_FACTORY.clearCache();
            eyeHeightRegistry.loadDefaults(plugin);
            PluginConfig.ReloadReport cfgReport = pluginConfig.reload();
            messageService.setDefaultLocale(java.util.Locale.forLanguageTag(
                AetherDataLayout.normalizeLocale(pluginConfig.main().locale()).replace('_', '-')
            ));
            if (menuHost != null) {
                menuHost.reload();
                for (String w : menuHost.registry().validateMenus()) {
                    logger.warn("[MenuLint] {}", w);
                }
            }
            PetMenuGui.invalidateCache();
            actionRegistry.applyCompiledCatalog(
                pluginConfig.actionCatalog().blueprints(),
                pluginConfig.triggers()
            );
            if (permissionService != null) {
                permissionService.invalidateAll();
            }
            plainDisplayNameCache.clear();
            plainStatusLabelCache.clear();
            if (placeholders != null) {
                placeholders.invalidateTag(null);
            }
            return new CombinedReloadResult(msgRes, cfgReport);
        }).thenApply(result -> {
            scheduler.runGlobal(() -> {
                refreshOptionalHooks();
                petManager.applyPostReloadUpdates();
            });
            return result;
        });
    }

    public void refreshCustomContent() {
        ITEM_FACTORY.clearCache();
        PetMenuGui.invalidateCache();
        petManager.applyPostReloadUpdates();
    }

    public void invalidatePlayerPlaceholders(@Nullable UUID playerId) {
        if (placeholders != null && playerId != null) {
            placeholders.invalidatePlayer(playerId, null);
        }
    }

    public void disable() {
        try {
            stopServices();
        } finally {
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
        PetMenuGui.invalidateCache();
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

    private CompiledExpansion registerPlaceholders() {
        var expansion = AetherPlaceholders.register(plugin, "aetherpets", pluginConfig.hooks().placeholderApiEnabled());
        var cached = CachePolicy.player(3_000);
        expansion.module("", "core")
                .global("total_count", CachePolicy.none(), c -> String.valueOf(petManager.getDefinitionCount()))
                .global("active_count", CachePolicy.none(), c -> String.valueOf(petManager.getActivePetCount()))
                .player("pet", CachePolicy.none(), c -> selectedId(c.player()))
                .player("pet_id", CachePolicy.none(), c -> selectedId(c.player()))
                .player("selected_pet", CachePolicy.none(), c -> selectedId(c.player()))
                .player("pet_name", cached, c -> {
                    if (c.player() == null) return "";
                    UUID ownerId = c.player().getUniqueId();
                    String petId = resolveSelectedPetId(ownerId);
                    PetDefinition def = petId != null ? petManager.getDefinition(petId).orElse(null) : null;
                    return def != null ? plainDisplayName(def.displayName()) : (petId != null ? petId : "");
                })
                .player("pet_display", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    UUID ownerId = c.player().getUniqueId();
                    String petId = resolveSelectedPetId(ownerId);
                    PetDefinition def = petId != null ? petManager.getDefinition(petId).orElse(null) : null;
                    return def != null ? def.displayName() : (petId != null ? petId : "");
                })
                .player("nickname", cached, c -> {
                    if (c.player() == null) return "";
                    UUID ownerId = c.player().getUniqueId();
                    UserPetData data = petManager.getUserData(ownerId).orElse(null);
                    if (data != null && data.nickname() != null && !data.nickname().isBlank()) {
                        return data.nickname();
                    }
                    String petId = resolveSelectedPetId(ownerId, data);
                    PetDefinition def = petId != null ? petManager.getDefinition(petId).orElse(null) : null;
                    return def != null ? plainDisplayName(def.displayName()) : "";
                })
                .player("enabled", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    UUID ownerId = c.player().getUniqueId();
                    UserPetData data = petManager.getUserData(ownerId).orElse(null);
                    boolean enabled = data != null ? data.enabled() : pluginConfig.settings().defaultEnabled();
                    return String.valueOf(enabled);
                })
                .player("enabled_status", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    UUID ownerId = c.player().getUniqueId();
                    UserPetData data = petManager.getUserData(ownerId).orElse(null);
                    boolean enabled = data != null ? data.enabled() : pluginConfig.settings().defaultEnabled();
                    Player online = c.onlinePlayer();
                    Locale locale = online != null ? online.locale() : null;
                    return plainStatusLabel(locale, enabled);
                })
                .player("active", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    UUID ownerId = c.player().getUniqueId();
                    ActivePet activePet = petManager.getActivePet(ownerId).orElse(null);
                    return String.valueOf(activePet != null && activePet.isSpawned());
                })
                .player("nametag_visible", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    UUID ownerId = c.player().getUniqueId();
                    UserPetData data = petManager.getUserData(ownerId).orElse(null);
                    boolean vis = data != null ? data.nicknameVisible() : pluginConfig.settings().defaultNicknameVisible();
                    return String.valueOf(vis);
                })
                .player("random", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    UUID ownerId = c.player().getUniqueId();
                    UserPetData data = petManager.getUserData(ownerId).orElse(null);
                    return String.valueOf(data != null && data.randomOnRespawn());
                })
                .player("unlocked_count", cached, c -> {
                    if (c.player() == null) return "";
                    Player online = c.onlinePlayer();
                    return online != null ? String.valueOf(petManager.getUnlockedDefinitions(online).size()) : "0";
                })
                .player("current_action", CachePolicy.none(), c -> {
                    if (c.player() == null) return "";
                    UUID ownerId = c.player().getUniqueId();
                    ActivePet activePet = petManager.getActivePet(ownerId).orElse(null);
                    return activePet == null
                        ? ""
                        : activePet.actionMachine().getCurrentAction().map(PetAction::id).orElse("");
                })
                .pattern("has_pet_{id}", CachePolicy.none(), (c, args) -> {
                    Player online = c.onlinePlayer();
                    PetDefinition target = petManager.getDefinition(args.stringAt(0)).orElse(null);
                    return String.valueOf(online != null && target != null
                            && permissionService.hasPermission(online, target.permission()));
                })
                .register();
        return expansion;
    }

    private String selectedId(@Nullable OfflinePlayer player) {
        return player == null ? "" : java.util.Objects.toString(resolveSelectedPetId(player.getUniqueId()), "");
    }

    private @Nullable String resolveSelectedPetId(UUID ownerId) {
        ActivePet activePet = petManager.getActivePet(ownerId).orElse(null);
        if (activePet != null) {
            return activePet.definition().id();
        }
        UserPetData data = petManager.getUserData(ownerId).orElse(null);
        return data != null ? data.selectedPetId() : pluginConfig.settings().defaultPet();
    }

    private @Nullable String resolveSelectedPetId(UUID ownerId, @Nullable UserPetData data) {
        ActivePet activePet = petManager.getActivePet(ownerId).orElse(null);
        if (activePet != null) {
            return activePet.definition().id();
        }
        return data != null ? data.selectedPetId() : pluginConfig.settings().defaultPet();
    }

    private String plainDisplayName(@Nullable String rawDisplayName) {
        if (rawDisplayName == null || rawDisplayName.isEmpty()) {
            return "";
        }
        return plainDisplayNameCache.computeIfAbsent(
            rawDisplayName,
            raw -> PLAIN.serialize(messageService.deserialize(raw))
        );
    }

    private String plainStatusLabel(@Nullable Locale locale, boolean enabled) {
        String langKey = (locale != null ? locale.toLanguageTag() : "_") + (enabled ? "|1" : "|0");
        return plainStatusLabelCache.computeIfAbsent(
            langKey,
            k -> PLAIN.serialize(messageService.deserialize(
                messageService.raw(locale, enabled ? "status.enabled" : "status.disabled")
            ))
        );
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
        PluginConfig.ReloadReport configReport
    ) {
    }
}
