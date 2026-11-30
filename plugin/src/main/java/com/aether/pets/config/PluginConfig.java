package com.aether.pets.config;

import com.aether.config.common.DatabaseConfigSection;

import com.aether.config.bind.SyncMode;
import com.aether.config.bind.UnknownKeyPolicy;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.DirectoryConfig;
import com.aether.config.core.ReloadResult;
import com.aether.config.core.ResourceProvider;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.diagnostic.DiagnosticCategory;
import com.aether.config.interpolate.InterpolationMode;
import com.aether.config.node.SourceSpan;
import com.aether.config.paper.PaperDiagnostics;
import com.aether.config.yaml.YamlFormat;
import com.aether.pets.action.script.ActionCatalogLoader;
import com.aether.pets.action.script.ActionTriggerConfig;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.packet.MetadataSchemaRegistry;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Coordinates AetherPets configuration lifecycle ({@code config.yml}, {@code pets/*.yml},
 * and {@code actions/*.yml}) via {@code aether-config}'s {@link ConfigManager}.
 */
public final class PluginConfig {

    private static final String[] DEFAULT_PET_RESOURCES = {
        "pets/mobs.yml",
        "pets/cosmetics.yml"
    };

    public record ReloadReport(
        boolean success,
        boolean changed,
        ConfigDiagnostics diagnostics,
        int petCount
    ) {
    }

    private final ConfigManager configManager;
    private final Path dataDirectory;
    private final ResourceProvider resourceProvider;
    private final MetadataSchemaRegistry schemaRegistry;
    private final ConfigHandle<MainConfig> mainHandle;
    private final DirectoryConfig<PetDefinition> petsDirectory;
    private final Consumer<ConfigDiagnostics> diagnosticConsumer;
    private final Consumer<String> infoSink;
    private final AtomicLong catalogRevision = new AtomicLong(1L);

    private volatile ConfigDiagnostics lastDiagnostics;
    private volatile Map<String, PetDefinition> definitionsById = Map.of();
    private volatile ActionCatalogLoader.LoadedCatalog actionCatalog;

    public PluginConfig(ConfigManager configManager, Plugin plugin) {
        this(configManager, plugin, new MetadataSchemaRegistry(ServerVersion.V_1_21_4));
    }

    public PluginConfig(ConfigManager configManager, Plugin plugin, MetadataSchemaRegistry schemaRegistry) {
        this(
            configManager,
            plugin.getDataFolder().toPath(),
            PaperDiagnostics.resourceProvider(plugin),
            schemaRegistry,
            diag -> PaperDiagnostics.flush(diag, plugin.getComponentLogger()),
            plugin.getComponentLogger()::info
        );
    }

    public PluginConfig(
        ConfigManager configManager,
        Path dataDirectory,
        ResourceProvider resourceProvider,
        Consumer<ConfigDiagnostics> diagnosticConsumer,
        Consumer<String> infoSink
    ) {
        this(
            configManager,
            dataDirectory,
            resourceProvider,
            new MetadataSchemaRegistry(ServerVersion.V_1_21_4),
            diagnosticConsumer,
            infoSink
        );
    }

    public PluginConfig(
        ConfigManager configManager,
        Path dataDirectory,
        ResourceProvider resourceProvider,
        MetadataSchemaRegistry schemaRegistry,
        Consumer<ConfigDiagnostics> diagnosticConsumer,
        Consumer<String> infoSink
    ) {
        this.configManager = Objects.requireNonNull(configManager, "configManager");
        this.dataDirectory = Objects.requireNonNull(dataDirectory, "dataDirectory");
        this.resourceProvider = Objects.requireNonNull(resourceProvider, "resourceProvider");
        this.schemaRegistry = Objects.requireNonNull(schemaRegistry, "schemaRegistry");
        this.diagnosticConsumer = Objects.requireNonNull(diagnosticConsumer, "diagnosticConsumer");
        this.infoSink = Objects.requireNonNull(infoSink, "infoSink");

        this.mainHandle = configManager.load(
            MainConfig.class,
            dataDirectory.resolve("config.yml"),
            resourceProvider,
            "config.yml"
        );

        this.petsDirectory = configManager.directory(dataDirectory.resolve("pets"))
            .<PetDefinition>factory((id, section) -> PetProfileParser.parse(id, section, mainHandle.get()).orElse(null))
            .rootKey("pets")
            .recursive()
            .duplicatePolicy(DirectoryConfig.DuplicateKeyPolicy.ERROR_AND_SKIP)
            .defaults(resourceProvider, DirectoryConfig.DefaultSeedPolicy.ONLY_WHEN_EMPTY, DEFAULT_PET_RESOURCES)
            .load();

        ActionCatalogLoader.LoadedCatalog loadedActions = ActionCatalogLoader.loadFromDirectory(
            configManager,
            dataDirectory,
            resourceProvider,
            schemaRegistry
        );
        this.actionCatalog = loadedActions;

        ConfigDiagnostics startup = new ConfigDiagnostics();
        startup.addAll(mainHandle.lastDiagnostics());
        startup.addAll(petsDirectory.diagnostics());
        startup.addAll(loadedActions.diagnostics());

        this.definitionsById = buildPetIndex(petsDirectory.all(), startup);
        this.lastDiagnostics = startup;
        diagnosticConsumer.accept(startup);
        infoSink.accept("通过 aether-config 成功加载了 " + definitionsById.size() + " 个宠物模板，以及 " + loadedActions.blueprints().size() + " 个动作脚本。");
    }

    public static ConfigManager createConfigManager() {
        return ConfigManager.builder()
            .format(YamlFormat.create())
            .codecs(AetherPetsCodecs::registerDefaults)
            .syncMode(SyncMode.PATCH_MISSING)
            .unknownKeys(UnknownKeyPolicy.WARN)
            .interpolation(InterpolationMode.ENV_AND_SYS)
            .build();
    }

    public ReloadReport reload() {
        ReloadResult<MainConfig> mainRes = mainHandle.reload();
        ReloadResult<Map<String, PetDefinition>> petsRes = petsDirectory.reload();
        ActionCatalogLoader.LoadedCatalog nextCatalog = ActionCatalogLoader.loadFromDirectory(
            configManager,
            dataDirectory,
            resourceProvider,
            schemaRegistry
        );
        this.actionCatalog = nextCatalog;

        ConfigDiagnostics combined = new ConfigDiagnostics();
        combined.addAll(mainRes.diagnostics());
        combined.addAll(petsRes.diagnostics());
        combined.addAll(nextCatalog.diagnostics());

        if (petsRes.changed() || mainRes.changed()) {
            this.definitionsById = buildPetIndex(petsRes.value(), combined);
        }
        catalogRevision.incrementAndGet();

        this.lastDiagnostics = combined;
        diagnosticConsumer.accept(combined);

        int count = definitionsById.size();
        if (petsRes.changed()) {
            infoSink.accept("通过 aether-config 重新加载了 " + count + " 个宠物模板。");
        }
        infoSink.accept("通过 aether-config 重新编译了 " + nextCatalog.blueprints().size() + " 个动作脚本。");
        return new ReloadReport(
            mainRes.success() && petsRes.success() && !nextCatalog.diagnostics().hasErrors(),
            true,
            combined,
            count
        );
    }

    private static Map<String, PetDefinition> buildPetIndex(
        Map<String, PetDefinition> rawEntries,
        ConfigDiagnostics diagnostics
    ) {
        if (rawEntries.isEmpty()) {
            return Map.of();
        }
        Map<String, PetDefinition> index = new LinkedHashMap<>(rawEntries.size());
        for (PetDefinition def : rawEntries.values()) {
            if (def == null) {
                continue;
            }
            String key = def.id().toLowerCase(Locale.ROOT);
            if (index.containsKey(key)) {
                diagnostics.error(
                    DiagnosticCategory.SCHEMA,
                    SourceSpan.ofSource("pets"),
                    "pets." + def.id(),
                    "宠物模板 ID '" + def.id() + "' 存在重复冲突（忽略大小写），已跳过。"
                );
                continue;
            }
            index.put(key, def);
        }
        return Collections.unmodifiableMap(index);
    }

    public ConfigManager configManager() {
        return configManager;
    }

    public MainConfig main() {
        return mainHandle.get();
    }

    public DatabaseConfigSection database() {
        return mainHandle.get().database();
    }

    public MainConfig.GeneralSettings settings() {
        return mainHandle.get().settings();
    }

    public MainConfig.MovementSettings movement() {
        return mainHandle.get().movement();
    }

    public MainConfig.PerformanceSettings performance() {
        return mainHandle.get().performance();
    }

    public MainConfig.InteractionSettings interaction() {
        return mainHandle.get().interaction();
    }

    public ActionCatalogLoader.LoadedCatalog actionCatalog() {
        return actionCatalog;
    }

    public ActionTriggerConfig triggers() {
        ActionCatalogLoader.LoadedCatalog catalog = actionCatalog;
        return catalog != null ? catalog.triggers() : ActionTriggerConfig.DEFAULT;
    }

    public MainConfig.PermissionSettings permissions() {
        return mainHandle.get().permissions();
    }

    public long catalogRevision() {
        return catalogRevision.get();
    }

    public MainConfig.NametagSettings nametag() {
        return mainHandle.get().nametag();
    }

    public MainConfig.GuiSettings gui() {
        return mainHandle.get().gui();
    }

    public @Nullable PetDefinition pet(@Nullable String id) {
        return id == null ? null : definitionsById.get(id.toLowerCase(Locale.ROOT));
    }

    public Map<String, PetDefinition> definitionsMap() {
        return definitionsById;
    }

    public Collection<PetDefinition> allPets() {
        return definitionsById.values();
    }

    public ConfigDiagnostics lastDiagnostics() {
        return lastDiagnostics;
    }
}
