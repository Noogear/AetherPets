package com.aether.pets.action.script;

import com.aether.runtime.PaperMaterials;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.diagnostic.DiagnosticCategory;
import com.aether.config.node.SourceSpan;
import com.aether.config.paper.MessageBundle;
import com.aether.config.view.ConfigSection;
import com.aether.pets.appearance.AppearanceRegistryImpl;
import com.aether.packet.MetadataSchemaRegistry;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import org.bukkit.Material;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

/**
 * Loads, seeds, and AOT-compiles {@code actions/triggers.yml} and all action script YAML files
 * under {@code actions/} via {@code aether-config}.
 */
public final class ActionCatalogLoader {

    public static final String TRIGGERS_RESOURCE = "actions/triggers.yml";
    public static final String[] ACTION_SCRIPT_RESOURCES = {
        "actions/general.yml",
        "actions/species.yml",
        "actions/reactions.yml",
        "actions/custom.yml"
    };

    private static final AtomicLong TRIGGER_REV = new AtomicLong(1L);

    public record LoadedCatalog(
        ActionTriggerConfig triggers,
        Map<String, CompiledActionBlueprint> blueprints,
        ConfigDiagnostics diagnostics
    ) {
    }

    private ActionCatalogLoader() {
    }

    public static LoadedCatalog loadFromDirectory(
        ConfigManager configManager,
        Path dataDirectory,
        ResourceProvider resources,
        MetadataSchemaRegistry schema
    ) {
        return loadFromDirectory(configManager, dataDirectory, resources, schema, null);
    }

    public static LoadedCatalog loadFromDirectory(
        ConfigManager configManager,
        Path dataDirectory,
        ResourceProvider resources,
        MetadataSchemaRegistry schema,
        @Nullable MessageBundle messages
    ) {
        ConfigDiagnostics diagnostics = new ConfigDiagnostics();
        Path actionsDir = dataDirectory.resolve("actions");
        seedDefaults(actionsDir, resources, diagnostics, messages);

        ActionTriggerConfig triggers = parseTriggers(
            configManager.loadSection(actionsDir.resolve("triggers.yml"), resources, TRIGGERS_RESOURCE, diagnostics),
            diagnostics,
            messages
        );

        Map<String, ConfigSection> rawActions = new LinkedHashMap<>();
        List<Path> scriptFiles = collectScriptFiles(actionsDir, diagnostics, messages);
        for (Path file : scriptFiles) {
            String relName = actionsDir.relativize(file).toString().replace('\\', '/');
            ConfigSection rootSec = configManager.loadSection(file, resources, "actions/" + relName, diagnostics);
            collectActionEntries(rootSec, rawActions, diagnostics, messages);
        }

        Map<String, CompiledActionBlueprint> blueprints = ActionScriptCompiler.compileAll(
            rawActions,
            triggers.global(),
            schema,
            diagnostics,
            messages
        );
        return new LoadedCatalog(triggers, blueprints, diagnostics);
    }

    public static LoadedCatalog loadClasspathOnly(
        ConfigManager configManager,
        ResourceProvider resources,
        MetadataSchemaRegistry schema
    ) {
        return loadClasspathOnly(configManager, resources, schema, null);
    }

    public static LoadedCatalog loadClasspathOnly(
        ConfigManager configManager,
        ResourceProvider resources,
        MetadataSchemaRegistry schema,
        @Nullable MessageBundle messages
    ) {
        ConfigDiagnostics diagnostics = new ConfigDiagnostics();
        ConfigSection triggersSec = parseResourceSection(configManager, resources, TRIGGERS_RESOURCE, diagnostics, messages);
        ActionTriggerConfig triggers = parseTriggers(triggersSec, diagnostics, messages);

        Map<String, ConfigSection> rawActions = new LinkedHashMap<>();
        for (String res : ACTION_SCRIPT_RESOURCES) {
            ConfigSection rootSec = parseResourceSection(configManager, resources, res, diagnostics, messages);
            collectActionEntries(rootSec, rawActions, diagnostics, messages);
        }

        Map<String, CompiledActionBlueprint> blueprints = ActionScriptCompiler.compileAll(
            rawActions,
            triggers.global(),
            schema,
            diagnostics,
            messages
        );
        return new LoadedCatalog(triggers, blueprints, diagnostics);
    }

    private static void seedDefaults(
        Path actionsDir,
        ResourceProvider resources,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        try {
            Files.createDirectories(actionsDir);
            boolean noScripts = true;
            try (Stream<Path> walk = Files.walk(actionsDir)) {
                noScripts = walk.filter(Files::isRegularFile)
                    .noneMatch(p -> {
                        String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
                        return (name.endsWith(".yml") || name.endsWith(".yaml")) && !name.equals("triggers.yml");
                    });
            }
            if (noScripts) {
                for (String res : ACTION_SCRIPT_RESOURCES) {
                    String fileName = res.substring("actions/".length());
                    copyResourceIfMissing(resources, res, actionsDir.resolve(fileName));
                }
            }
            copyResourceIfMissing(resources, TRIGGERS_RESOURCE, actionsDir.resolve("triggers.yml"));
        } catch (IOException ex) {
            diagnostics.error(
                DiagnosticCategory.IO,
                SourceSpan.ofSource("actions"),
                "actions",
                diag(messages, "diagnostics.actions-init-failed", "Failed to initialize default actions directory: {error}")
                    .replace("{error}", String.valueOf(ex.getMessage()))
            );
        }
    }

    private static void copyResourceIfMissing(ResourceProvider resources, String resourcePath, Path target) throws IOException {
        if (Files.exists(target)) {
            return;
        }
        try (InputStream in = resources.open(resourcePath)) {
            if (in != null) {
                Files.createDirectories(target.getParent());
                Files.copy(in, target);
            }
        }
    }

    private static List<Path> collectScriptFiles(
        Path actionsDir,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(actionsDir)) {
            walk.filter(Files::isRegularFile)
                .filter(p -> {
                    String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
                    return (name.endsWith(".yml") || name.endsWith(".yaml")) && !name.equals("triggers.yml");
                })
                .sorted()
                .forEach(files::add);
        } catch (IOException ex) {
            diagnostics.error(
                DiagnosticCategory.IO,
                SourceSpan.ofSource("actions"),
                "actions",
                diag(messages, "diagnostics.actions-scan-failed", "Failed to scan actions directory: {error}")
                    .replace("{error}", String.valueOf(ex.getMessage()))
            );
        }
        return files;
    }

    private static ConfigSection parseResourceSection(
        ConfigManager configManager,
        ResourceProvider resources,
        String resourcePath,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        try (InputStream in = resources.open(resourcePath)) {
            if (in == null) {
                return ConfigSection.empty(resourcePath, "", diagnostics, configManager.codecs());
            }
            try (InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return configManager.parseSection(resourcePath, reader, diagnostics);
            }
        } catch (IOException ex) {
            diagnostics.error(
                DiagnosticCategory.IO,
                SourceSpan.ofSource(resourcePath),
                resourcePath,
                diag(messages, "diagnostics.actions-resource-read-failed", "Failed to read bundled action resource '{resource}': {error}")
                    .replace("{resource}", resourcePath)
                    .replace("{error}", String.valueOf(ex.getMessage()))
            );
            return ConfigSection.empty(resourcePath, "", diagnostics, configManager.codecs());
        }
    }

    private static void collectActionEntries(
        ConfigSection rootSec,
        Map<String, ConfigSection> rawActions,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if (rootSec == null || rootSec.isEmpty() || !rootSec.isSection("actions")) {
            return;
        }
        ConfigSection actionsSec = rootSec.section("actions");
        for (String key : actionsSec.keys()) {
            if (!actionsSec.isSection(key)) {
                continue;
            }
            String id = key.trim().toLowerCase(Locale.ROOT);
            if (rawActions.containsKey(id)) {
                diagnostics.info(
                    DiagnosticCategory.SCHEMA,
                    actionsSec.span(),
                    actionsSec.fullPath(key),
                    diag(messages, "diagnostics.actions-override", "Action script '{id}' overridden by '{source}'.")
                        .replace("{id}", id)
                        .replace("{source}", String.valueOf(rootSec.source()))
                );
            }
            rawActions.put(id, actionsSec.section(key));
        }
    }

    private static ActionTriggerConfig parseTriggers(
        ConfigSection root,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if (root == null || root.isEmpty()) {
            return ActionTriggerConfig.DEFAULT;
        }

        // 1. Global settings
        ConfigSection globalSec = root.section("global");
        ActionTriggerConfig.GlobalSettings global = new ActionTriggerConfig.GlobalSettings(
            globalSec.getBoolean("sound-enabled", true),
            (float) globalSec.getDouble("sound-volume-scale", 1.0, 0.0, 4.0),
            globalSec.getBoolean("particle-enabled", true),
            (float) globalSec.getDouble("particle-count-scale", 1.0, 0.0, 5.0)
        );

        // 2. Idle trigger settings
        ConfigSection idleSec = root.section("idle");
        CompiledActionPool idlePool = CompiledActionPool.parse(
            ActionScriptCompiler.readStringOrList(idleSec, "default-actions")
        );
        if (idlePool.isEmpty()) {
            idlePool = ActionTriggerConfig.IdleSettings.DEFAULT.defaultPool();
        }
        ActionTriggerConfig.IdleSettings idle = new ActionTriggerConfig.IdleSettings(
            idleSec.getBoolean("enabled", true),
            idleSec.getInt("delay-ticks", 100, 0, 12000),
            idleSec.getInt("attempt-interval-ticks", 120, 5, 12000),
            idleSec.getDouble("chance", 1.0, 0.0, 1.0),
            idlePool
        );

        // 3. Interaction trigger settings
        ConfigSection interSec = root.section("interaction");
        ConfigSection petSec = interSec.section("petting");
        CompiledActionPool petPool = CompiledActionPool.parse(
            ActionScriptCompiler.readStringOrList(petSec, "actions")
        );
        if (petPool.isEmpty()) {
            petPool = CompiledActionPool.single("petted");
        }

        ConfigSection nonOwnerSec = interSec.section("non-owner");
        CompiledActionPool nonOwnerPool = CompiledActionPool.parse(
            ActionScriptCompiler.readStringOrList(nonOwnerSec, "actions")
        );
        if (nonOwnerPool.isEmpty()) {
            nonOwnerPool = CompiledActionPool.single("shy_dodge");
        }

        ConfigSection feedSec = interSec.section("feed");
        CompiledActionPool feedPool = CompiledActionPool.parse(
            ActionScriptCompiler.readStringOrList(feedSec, "actions")
        );
        if (feedPool.isEmpty()) {
            feedPool = CompiledActionPool.single("feed_happy");
        }
        EnumSet<Material> feedItems = EnumSet.noneOf(Material.class);
        for (String matName : feedSec.getStringList("items")) {
            Material mat = PaperMaterials.find(matName.trim().toUpperCase(Locale.ROOT));
            if (mat != null) {
                feedItems.add(mat);
            } else {
                diagnostics.warn(
                    DiagnosticCategory.TYPE,
                    feedSec.span(),
                    feedSec.fullPath("items"),
                    diag(messages, "diagnostics.triggers-unknown-feed-item", "Unknown feed trigger material '{material}', ignored.")
                        .replace("{material}", String.valueOf(matName))
                );
            }
        }
        if (feedItems.isEmpty()) {
            feedItems = ActionTriggerConfig.InteractionTriggerSettings.defaultFeedItems();
        }

        ConfigSection leftClickSec = interSec.section("left-click");
        CompiledActionPool leftClickPool = CompiledActionPool.parse(
            ActionScriptCompiler.readStringOrList(leftClickSec, "actions")
        );
        if (leftClickPool.isEmpty()) {
            leftClickPool = CompiledActionPool.single("wave_hello");
        }
        ConfigSection shiftLeftClickSec = interSec.section("shift-left-click");
        CompiledActionPool shiftLeftClickPool = CompiledActionPool.parse(
            ActionScriptCompiler.readStringOrList(shiftLeftClickSec, "actions")
        );
        if (shiftLeftClickPool.isEmpty()) {
            shiftLeftClickPool = CompiledActionPool.single("celebrate");
        }

        ActionTriggerConfig.InteractionTriggerSettings interaction = new ActionTriggerConfig.InteractionTriggerSettings(
            petSec.getBoolean("enabled", true),
            petSec.getLong("cooldown-ms", 1200L, 0L, 60000L),
            petPool,
            nonOwnerSec.getBoolean("enabled", true),
            nonOwnerSec.getLong("cooldown-ms", 800L, 0L, 60000L),
            nonOwnerPool,
            feedSec.getBoolean("enabled", true),
            feedSec.getLong("cooldown-ms", 1000L, 0L, 60000L),
            feedItems,
            feedPool,
            feedSec.getBoolean("consume-item", false),
            leftClickSec.getBoolean("enabled", false),
            leftClickSec.getLong("cooldown-ms", 1000L, 0L, 60000L),
            leftClickPool,
            shiftLeftClickSec.getBoolean("enabled", false),
            shiftLeftClickSec.getLong("cooldown-ms", 1000L, 0L, 60000L),
            shiftLeftClickPool
        );

        // 4. Reaction trigger settings
        ConfigSection reactRoot = root.section("reactions");
        ConfigSection sustSec = reactRoot.section("sustained");
        ConfigSection impSec = reactRoot.section("impulses");
        ConfigSection nodSec = impSec.section("gesture-nod");
        ConfigSection shakeSec = impSec.section("gesture-shake");

        int nodCooldown = nodSec.getInt("cooldown-ticks", 50, 10, 400);
        int shakeCooldown = shakeSec.getInt("cooldown-ticks", 50, 10, 400);
        ActionTriggerConfig.ReactionTriggerSettings reactions = new ActionTriggerConfig.ReactionTriggerSettings(
            reactRoot.getBoolean("enabled", true),
            parseSustained(sustSec.section("sleep"), 4, "react_sleep"),
            parseSustained(sustSec.section("glide"), 8, "react_boost"),
            parseSustained(sustSec.section("swim"), 10, "react_boost"),
            parseSustained(sustSec.section("sprint"), 14, "react_sprint"),
            parseSustained(sustSec.section("sneak"), 12, "react_rest"),
            parseSustained(sustSec.section("ride"), 12, "react_rest"),
            parseImpulse(impSec.section("hurt"), 30, "react_alarm"),
            impSec.section("hurt").getDouble("min-damage", 0.5, 0.0, 1000.0),
            parseImpulse(impSec.section("attack"), 30, "react_strike"),
            impSec.section("attack").getBoolean("include-swing", false),
            parseImpulse(impSec.section("consume"), 30, "react_beg"),
            parseImpulse(impSec.section("jump"), 30, "react_hop"),
            impSec.section("jump").getBoolean("ignore-while-sneaking", true),
            parseImpulse(nodSec, nodCooldown, "react_nod"),
            (float) nodSec.getDouble("min-delta-deg", 10.0, 3.0, 90.0),
            nodSec.getInt("window-ticks", 18, 4, 100),
            nodCooldown,
            parseImpulse(shakeSec, shakeCooldown, "react_shake"),
            (float) shakeSec.getDouble("min-delta-deg", 18.0, 5.0, 120.0),
            shakeSec.getInt("window-ticks", 18, 4, 100),
            shakeCooldown
        );

        // 5. Polymorphic species routes (each entity can route to a single action or weighted pool)
        Map<String, Map<EntityType, CompiledActionPool>> routes = new LinkedHashMap<>();
        if (root.isSection("species-routes")) {
            ConfigSection routesSec = root.section("species-routes");
            for (String semanticKey : routesSec.keys()) {
                if (!routesSec.isSection(semanticKey)) {
                    continue;
                }
                ConfigSection semSec = routesSec.section(semanticKey);
                Map<EntityType, CompiledActionPool> entityMap = new HashMap<>();
                for (String entKey : semSec.keys()) {
                    EntityType et = AppearanceRegistryImpl.resolveEntityTypeOptional(entKey).orElse(null);
                    if (et == null) {
                        diagnostics.warn(
                            DiagnosticCategory.SCHEMA,
                            semSec.span(),
                            semSec.fullPath(entKey),
                            diag(messages, "diagnostics.triggers-unknown-route-entity", "Unknown entity '{entity}' in species route '{route}', skipped.")
                                .replace("{route}", semanticKey)
                                .replace("{entity}", entKey)
                        );
                        continue;
                    }
                    CompiledActionPool pool = CompiledActionPool.parse(ActionScriptCompiler.readStringOrList(semSec, entKey));
                    if (!pool.isEmpty()) {
                        entityMap.put(et, pool);
                    }
                }
                routes.put(semanticKey.trim().toLowerCase(Locale.ROOT), Collections.unmodifiableMap(entityMap));
            }
        }

        return new ActionTriggerConfig(
            TRIGGER_REV.incrementAndGet(),
            global,
            idle,
            interaction,
            reactions,
            Collections.unmodifiableMap(routes)
        );
    }

    private static ActionTriggerConfig.SustainedRule parseSustained(
        ConfigSection sec,
        int defaultHoldTicks,
        String defaultAction
    ) {
        boolean enabled = sec.getBoolean("enabled", true);
        int holdTicks = sec.getInt("hold-ticks", defaultHoldTicks, 1, 200);
        int cooldownTicks = sec.getInt("cooldown-ticks", 0, 0, 2400);
        Integer priority = sec.has("priority") ? sec.getInt("priority", 15, 0, 1000) : null;
        CompiledActionPool pool = CompiledActionPool.parse(ActionScriptCompiler.readStringOrList(sec, "actions"));
        if (pool.isEmpty()) {
            pool = CompiledActionPool.parse(ActionScriptCompiler.readStringOrList(sec, "action"));
        }
        if (pool.isEmpty()) {
            pool = CompiledActionPool.single(defaultAction);
        }
        return new ActionTriggerConfig.SustainedRule(enabled, holdTicks, pool, cooldownTicks, priority);
    }

    private static ActionTriggerConfig.ImpulseRule parseImpulse(
        ConfigSection sec,
        int defaultCooldownTicks,
        String defaultAction
    ) {
        boolean enabled = sec.getBoolean("enabled", true);
        int cooldown = sec.getInt("cooldown-ticks", defaultCooldownTicks, 1, 400);
        Integer priority = sec.has("priority") ? sec.getInt("priority", 15, 0, 1000) : null;
        CompiledActionPool pool = CompiledActionPool.parse(ActionScriptCompiler.readStringOrList(sec, "actions"));
        if (pool.isEmpty()) {
            pool = CompiledActionPool.parse(ActionScriptCompiler.readStringOrList(sec, "action"));
        }
        if (pool.isEmpty()) {
            pool = CompiledActionPool.single(defaultAction);
        }
        return new ActionTriggerConfig.ImpulseRule(enabled, cooldown, pool, priority);
    }

    private static String diag(@Nullable MessageBundle messages, String key, String fallback) {
        if (messages != null && messages.hasKey(null, key)) {
            String raw = messages.raw(key);
            if (!raw.isEmpty()) {
                return raw;
            }
        }
        return fallback;
    }
}
