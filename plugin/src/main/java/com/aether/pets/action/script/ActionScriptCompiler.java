package com.aether.pets.action.script;

import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.diagnostic.DiagnosticCategory;
import com.aether.config.node.ConfigNode;
import com.aether.config.node.ConfigNodeMerger;
import com.aether.config.paper.MessageBundle;
import com.aether.config.view.ConfigSection;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.pets.api.action.ActionCategory;
import com.aether.pets.api.action.PetAction;
import com.aether.pets.appearance.AppearanceRegistryImpl;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Supplier;

/**
 * Load-time AOT compiler translating declarative YAML action definitions, inheritance chains
 * ({@code extends}), DSL op lines, and motion tracks into immutable {@link CompiledActionBlueprint}s
 * via {@link ActionDslParser}, {@link MotionSegmentCompiler}, and {@link NativeActionCompiler}.
 */
public final class ActionScriptCompiler {

    private static final Set<String> CORE_ACTION_KEYS = Set.of(
        "enabled", "category", "description", "priority", "duration",
        "blocking-movement", "suppress-bobbing", "stop-when", "entities",
        "timeline", "repeat", "motion", "native"
    );

    private static Set<String> validActionKeys() {
        Set<String> all = new LinkedHashSet<>(CORE_ACTION_KEYS);
        all.addAll(NativeActionCompiler.registeredParamKeys());
        return all;
    }

    private ActionScriptCompiler() {
    }

    public static Map<String, CompiledActionBlueprint> compileAll(
        Map<String, ConfigSection> rawSections,
        ActionTriggerConfig.GlobalSettings global,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics
    ) {
        return compileAll(rawSections, global, schema, diagnostics, null);
    }

    public static Map<String, CompiledActionBlueprint> compileAll(
        Map<String, ConfigSection> rawSections,
        ActionTriggerConfig.GlobalSettings global,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if (rawSections.isEmpty()) {
            return Map.of();
        }
        Map<String, ConfigNode.MapNode> raw = new LinkedHashMap<>(rawSections.size());
        rawSections.forEach((id, section) -> raw.put(id, section.node()));
        Map<String, ConfigNode.MapNode> resolvedMaps =
            ConfigNodeMerger.resolveInheritance(raw, "extends", "abstract", diagnostics);

        Map<String, CompiledActionBlueprint> result = new LinkedHashMap<>(resolvedMaps.size());
        for (Map.Entry<String, ConfigNode.MapNode> entry : resolvedMaps.entrySet()) {
            String id = entry.getKey();
            ConfigSection origin = rawSections.get(id);
            ConfigSection mergedSec = ConfigSection.ofNode(
                origin.source(),
                origin.basePath(),
                entry.getValue(),
                diagnostics,
                origin.codecs()
            );
            compileSingle(id, mergedSec, global, schema, diagnostics, messages).ifPresent(bp -> result.put(id, bp));
        }
        return Collections.unmodifiableMap(result);
    }

    private static Optional<CompiledActionBlueprint> compileSingle(
        String id,
        ConfigSection sec,
        ActionTriggerConfig.GlobalSettings global,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if (!sec.getBoolean("enabled", true)) {
            return Optional.empty();
        }
        sec.warnUnknownKeys(validActionKeys());

        ActionCategory category = sec.getEnum("category", ActionCategory.class, ActionCategory.EMOTE);
        String description = sec.getString("description", "");
        int priority = sec.has("priority") ? sec.getInt("priority", category.defaultPriority()) : category.defaultPriority();
        int duration = sec.getInt("duration", 40, 0, 12000);
        boolean blockingMovement = sec.getBoolean("blocking-movement", false);
        boolean suppressBobbing = sec.getBoolean("suppress-bobbing", false);

        boolean stopOnOwnerMove = false;
        for (String cond : sec.getStringList("stop-when")) {
            if ("OWNER_MOVED".equalsIgnoreCase(cond.trim())) {
                stopOnOwnerMove = true;
            }
        }

        Set<EntityType> dedicated = new LinkedHashSet<>();
        for (String entName : sec.getStringList("entities")) {
            AppearanceRegistryImpl.resolveEntityTypeOptional(entName).ifPresentOrElse(
                dedicated::add,
                () -> diagnostics.warn(
                    DiagnosticCategory.SCHEMA,
                    sec.span(),
                    sec.fullPath("entities"),
                    diag(messages, "diagnostics.action-unknown-entity", "Action '{id}' references unknown entity '{entity}', skipped.")
                        .replace("{id}", id)
                        .replace("{entity}", entName)
                )
            );
        }

        String nativeKind = sec.getString("native", null);
        if (nativeKind != null && !nativeKind.isBlank()) {
            NativeActionCompiler.CompiledNative compiled = NativeActionCompiler.compile(
                id, nativeKind.trim(), sec, duration, global, schema, diagnostics, messages
            );
            if (compiled == null) {
                return Optional.empty();
            }
            return Optional.of(new CompiledActionBlueprint(
                id,
                category,
                description,
                priority,
                duration,
                compiled.blockingMovement() || blockingMovement,
                suppressBobbing,
                stopOnOwnerMove,
                dedicated,
                List.of(),
                List.of(),
                List.of(),
                compiled.factory()
            ));
        }

        List<ActionOp.KeyframeOp> keyframes = compileTimeline(id, sec, global, schema, diagnostics, messages);
        List<ActionOp.PeriodicOp> periodics = compileRepeats(id, sec, duration, global, schema, diagnostics, messages);
        List<MotionSegment> segments = compileMotionTracks(id, sec, duration, diagnostics, messages);

        return Optional.of(new CompiledActionBlueprint(
            id,
            category,
            description,
            priority,
            duration,
            blockingMovement,
            suppressBobbing,
            stopOnOwnerMove,
            dedicated,
            keyframes,
            periodics,
            segments,
            null
        ));
    }

    private static List<ActionOp.KeyframeOp> compileTimeline(
        String id,
        ConfigSection sec,
        ActionTriggerConfig.GlobalSettings global,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        List<ActionOp.KeyframeOp> keyframes = new ArrayList<>();
        if (!sec.isSection("timeline")) {
            return keyframes;
        }
        ConfigSection tlSec = sec.section("timeline");
        for (String tickKey : tlSec.keys()) {
            int tick;
            try {
                tick = Math.max(0, Integer.parseInt(tickKey.trim()));
            } catch (NumberFormatException ex) {
                diagnostics.error(
                    DiagnosticCategory.TYPE,
                    tlSec.span(),
                    tlSec.fullPath(tickKey),
                    diag(messages, "diagnostics.action-invalid-tick", "Timeline key '{tick}' must be a non-negative integer tick.")
                        .replace("{tick}", tickKey)
                );
                continue;
            }
            for (String line : readStringOrList(tlSec, tickKey)) {
                ActionOp op = ActionDslParser.compileLine(id, line, tlSec.fullPath(tickKey), tlSec.span(), global, schema, diagnostics, messages);
                if (op != null) {
                    keyframes.add(new ActionOp.KeyframeOp(tick, op));
                }
            }
        }
        return keyframes;
    }

    private static List<ActionOp.PeriodicOp> compileRepeats(
        String id,
        ConfigSection sec,
        int duration,
        ActionTriggerConfig.GlobalSettings global,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        List<ActionOp.PeriodicOp> periodics = new ArrayList<>();
        if (!sec.isList("repeat")) {
            return periodics;
        }
        for (ConfigSection repSec : sec.getSectionList("repeat")) {
            int every = repSec.getInt("every", 4, 1, 1200);
            int from = repSec.getInt("from", 0, 0, 12000);
            int to = repSec.has("to") ? repSec.getInt("to", duration, 0, 12000) : duration;
            int phase = repSec.getInt("phase", 0, 0, 12000);
            double orbitRadius = repSec.getDouble("orbit-radius", 0.0, 0.0, 8.0);
            double orbitSpeed = repSec.getDouble("orbit-speed", 0.25, -10.0, 10.0);
            for (String line : readStringOrList(repSec, "do")) {
                ActionOp op = ActionDslParser.compileLine(id, line, repSec.fullPath("do"), repSec.span(), global, schema, diagnostics, messages);
                if (op != null) {
                    periodics.add(new ActionOp.PeriodicOp(every, from, to, phase, orbitRadius, orbitSpeed, op));
                }
            }
        }
        return periodics;
    }

    private static List<MotionSegment> compileMotionTracks(
        String id,
        ConfigSection sec,
        int duration,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        List<MotionSegment> segments = new ArrayList<>();
        if (!sec.isList("motion")) {
            return segments;
        }
        int defaultEnd = duration > 0 ? duration : Integer.MAX_VALUE;
        for (ConfigSection mSec : sec.getSectionList("motion")) {
            MotionSegment seg = MotionSegmentCompiler.compile(id, mSec, defaultEnd, diagnostics, messages);
            if (seg != null) {
                segments.add(seg);
            }
        }
        return segments;
    }

    static String diag(@Nullable MessageBundle messages, String key, String fallback) {
        if (messages != null && messages.hasKey(null, key)) {
            String raw = messages.raw(key);
            if (!raw.isEmpty()) {
                return raw;
            }
        }
        return fallback;
    }

    public static List<String> readStringOrList(ConfigSection sec, String key) {
        if (!sec.has(key)) {
            return List.of();
        }
        if (sec.isList(key)) {
            return sec.getStringList(key);
        }
        String single = sec.getString(key, null);
        return (single == null || single.isBlank()) ? List.of() : List.of(single);
    }
}
