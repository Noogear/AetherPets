package com.aether.pets.action.script;

import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.diagnostic.DiagnosticCategory;
import com.aether.config.node.ConfigNode;
import com.aether.config.paper.MessageBundle;
import com.aether.config.view.ConfigSection;
import com.aether.item.CustomItemRegistry;
import com.aether.math.MathEngine;
import com.aether.pets.action.KeyframeTrack;
import com.aether.pets.action.NativeActions;
import com.aether.pets.api.action.ActionCategory;
import com.aether.pets.api.action.ActionContext;
import com.aether.pets.api.action.PetAction;
import com.aether.item.GuiItemSpec;
import com.aether.pets.appearance.AppearanceRegistryImpl;
import com.aether.packet.MetadataSchemaRegistry;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleType;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.sound.Sound;
import com.github.retrooper.packetevents.protocol.sound.Sounds;
import org.bukkit.Material;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Supplier;

/**
 * Load-time AOT compiler translating declarative YAML action definitions, DSL op lines,
 * inheritance chains ({@code extends}), and RPN formulas into immutable {@link CompiledActionBlueprint}s.
 */
public final class ActionScriptCompiler {

    private static final Set<String> ACTION_KEYS = Set.of(
        "extends", "enabled", "category", "description", "priority", "duration",
        "blocking-movement", "suppress-bobbing", "stop-when", "entities",
        "timeline", "repeat", "motion", "native",
        // Native parameterization keys
        "radius", "windup", "strike", "recover", "lunge", "lunge-ahead", "sound", "particle"
    );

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
        Map<String, ConfigNode.MapNode> resolvedMaps = new LinkedHashMap<>(rawSections.size());
        Set<String> visiting = new HashSet<>();
        for (String id : rawSections.keySet()) {
            resolveInheritance(id, rawSections, resolvedMaps, visiting, diagnostics, messages);
        }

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

    private static @Nullable ConfigNode.MapNode resolveInheritance(
        String id,
        Map<String, ConfigSection> rawSections,
        Map<String, ConfigNode.MapNode> resolved,
        Set<String> visiting,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        ConfigNode.MapNode cached = resolved.get(id);
        if (cached != null) {
            return cached;
        }
        ConfigSection sec = rawSections.get(id);
        if (sec == null) {
            return null;
        }
        if (!visiting.add(id)) {
            diagnostics.error(
                DiagnosticCategory.SCHEMA,
                sec.span(),
                sec.fullPath("extends"),
                diag(messages, "diagnostics.action-circular-extends", "Action '{id}' has circular extends inheritance.")
                    .replace("{id}", id)
            );
            return sec.node();
        }

        ConfigNode.MapNode node = sec.node();
        String parentId = sec.getString("extends", null);
        if (parentId != null && !parentId.isBlank()) {
            String normalizedParent = parentId.trim().toLowerCase(Locale.ROOT);
            ConfigNode.MapNode parentNode = resolveInheritance(normalizedParent, rawSections, resolved, visiting, diagnostics, messages);
            if (parentNode == null) {
                diagnostics.warn(
                    DiagnosticCategory.SCHEMA,
                    sec.span(),
                    sec.fullPath("extends"),
                    diag(messages, "diagnostics.action-missing-parent", "Action '{id}' extends missing parent '{parent}'; extends ignored.")
                        .replace("{id}", id)
                        .replace("{parent}", parentId)
                );
            } else {
                node = mergeMapNodes(parentNode, node);
            }
        }
        visiting.remove(id);
        resolved.put(id, node);
        return node;
    }

    private static ConfigNode.MapNode mergeMapNodes(ConfigNode.MapNode parent, ConfigNode.MapNode child) {
        Map<String, ConfigNode.MapEntry> merged = new LinkedHashMap<>(parent.entries());
        merged.remove("extends");
        for (Map.Entry<String, ConfigNode.MapEntry> e : child.entries().entrySet()) {
            String key = e.getKey();
            if ("extends".equalsIgnoreCase(key)) {
                continue;
            }
            ConfigNode.MapEntry parentEntry = merged.get(key);
            if (parentEntry != null
                && parentEntry.value() instanceof ConfigNode.MapNode pMap
                && e.getValue().value() instanceof ConfigNode.MapNode cMap
                && "timeline".equalsIgnoreCase(key)) {
                // Timeline keyframes merge by tick so children can tweak single keyframes
                Map<String, ConfigNode.MapEntry> kfMerged = new LinkedHashMap<>(pMap.entries());
                kfMerged.putAll(cMap.entries());
                ConfigNode.MapNode mergedKf = new ConfigNode.MapNode(kfMerged, cMap.span(), cMap.comments());
                merged.put(key, e.getValue().withValue(mergedKf));
            } else {
                merged.put(key, e.getValue());
            }
        }
        return new ConfigNode.MapNode(merged, child.span(), child.comments());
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
        sec.warnUnknownKeys(ACTION_KEYS);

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
            Supplier<PetAction> nativeFactory = compileNativeFactory(id, nativeKind.trim(), sec, duration, global, schema, diagnostics, messages);
            if (nativeFactory == null) {
                return Optional.empty();
            }
            return Optional.of(new CompiledActionBlueprint(
                id,
                category,
                description,
                priority,
                duration,
                "dash_strike".equalsIgnoreCase(nativeKind.trim()) || blockingMovement,
                suppressBobbing,
                stopOnOwnerMove,
                dedicated,
                List.of(),
                List.of(),
                List.of(),
                nativeFactory
            ));
        }

        List<ActionOp.KeyframeOp> keyframes = new ArrayList<>();
        if (sec.isSection("timeline")) {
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
                List<String> lines = readStringOrList(tlSec, tickKey);
                for (String line : lines) {
                    ActionOp op = compileDslLine(id, line, tlSec.fullPath(tickKey), tlSec.span(), global, schema, diagnostics, messages);
                    if (op != null) {
                        keyframes.add(new ActionOp.KeyframeOp(tick, op));
                    }
                }
            }
        }

        List<ActionOp.PeriodicOp> periodics = new ArrayList<>();
        if (sec.isList("repeat")) {
            for (ConfigSection repSec : sec.getSectionList("repeat")) {
                int every = repSec.getInt("every", 4, 1, 1200);
                int from = repSec.getInt("from", 0, 0, 12000);
                int to = repSec.has("to") ? repSec.getInt("to", duration, 0, 12000) : duration;
                int phase = repSec.getInt("phase", 0, 0, 12000);
                double orbitRadius = repSec.getDouble("orbit-radius", 0.0, 0.0, 8.0);
                double orbitSpeed = repSec.getDouble("orbit-speed", 0.25, -10.0, 10.0);
                for (String line : readStringOrList(repSec, "do")) {
                    ActionOp op = compileDslLine(id, line, repSec.fullPath("do"), repSec.span(), global, schema, diagnostics, messages);
                    if (op != null) {
                        periodics.add(new ActionOp.PeriodicOp(every, from, to, phase, orbitRadius, orbitSpeed, op));
                    }
                }
            }
        }

        List<MotionSegment> segments = new ArrayList<>();
        if (sec.isList("motion")) {
            int defaultEnd = duration > 0 ? duration : Integer.MAX_VALUE;
            for (ConfigSection mSec : sec.getSectionList("motion")) {
                MotionSegment seg = compileMotionSegment(id, mSec, defaultEnd, diagnostics, messages);
                if (seg != null) {
                    segments.add(seg);
                }
            }
        }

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

    private static @Nullable Supplier<PetAction> compileNativeFactory(
        String actionId,
        String nativeKind,
        ConfigSection sec,
        int duration,
        ActionTriggerConfig.GlobalSettings global,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if ("curious_look".equalsIgnoreCase(nativeKind)) {
            int dur = duration > 0 ? duration : 60;
            double radius = sec.getDouble("radius", 6.0, 1.5, 24.0);
            return NativeActions.curiousLookFactory(dur, radius);
        }
        if ("dash_strike".equalsIgnoreCase(nativeKind)) {
            int windup = sec.getInt("windup", 6, 1, 60);
            int strike = sec.getInt("strike", 10, 2, 100);
            int recover = sec.getInt("recover", 10, 1, 60);
            double lunge = sec.getDouble("lunge", 0.85, 0.2, 4.0);
            double ahead = sec.getDouble("lunge-ahead", 3.0, 1.0, 8.0);
            Sound sound = null;
            float soundVol = 0.0f;
            if (global.soundEnabled() && global.soundVolumeScale() > 0.0) {
                String soundName = sec.getString("sound", "entity.player.attack.sweep");
                sound = resolveSound(soundName, actionId, sec.fullPath("sound"), sec.span(), schema, diagnostics, messages);
                soundVol = (float) (0.8 * global.soundVolumeScale());
            }
            Particle<?> particle = null;
            int particleCount = 0;
            if (global.particleEnabled() && global.particleCountScale() > 0.0) {
                String partName = sec.getString("particle", "sweep_attack");
                ParticleType<?> pt = resolveParticleType(partName, actionId, sec.fullPath("particle"), sec.span(), diagnostics, messages);
                if (pt != null) {
                    particle = new Particle<>(pt);
                    particleCount = Math.max(1, (int) Math.round(1.0 * global.particleCountScale()));
                }
            }
            return NativeActions.dashStrikeFactory(windup, strike, recover, lunge, ahead, sound, soundVol, particle, particleCount);
        }
        diagnostics.error(
            DiagnosticCategory.SCHEMA,
            sec.span(),
            sec.fullPath("native"),
            diag(messages, "diagnostics.action-unknown-native", "Action '{id}' uses unknown native kind '{native}'.")
                .replace("{id}", actionId)
                .replace("{native}", nativeKind)
        );
        return null;
    }

    private static @Nullable MotionSegment compileMotionSegment(
        String actionId,
        ConfigSection mSec,
        int defaultEnd,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        String rawType = mSec.getString("type", "").trim().toLowerCase(Locale.ROOT);
        int from = mSec.getInt("from", 0, 0, 12000);
        int to = mSec.has("to") ? mSec.getInt("to", defaultEnd, 1, Integer.MAX_VALUE) : defaultEnd;
        int fadeIn = mSec.getInt("fade-in", 0, 0, 200);
        int fadeOut = mSec.getInt("fade-out", 0, 0, 200);

        return switch (rawType) {
            case "offset" -> new MotionSegment(
                MotionSegment.KIND_OFFSET, from, to, fadeIn, fadeOut,
                mSec.getDouble("right", 0.0),
                mSec.getDouble("up", 0.0),
                mSec.getDouble("forward", 0.0),
                mSec.getDouble("yaw", 0.0),
                mSec.getDouble("pitch", 0.0),
                0.0, null, null, null, null, null, null, null
            );
            case "hop" -> {
                double bounces = mSec.getDouble("bounces", 1.0, 0.25, 20.0);
                yield new MotionSegment(
                    MotionSegment.KIND_HOP, from, to, fadeIn, fadeOut,
                    mSec.getDouble("height", 0.35),
                    Math.PI * bounces,
                    mSec.getDouble("forward", 0.0),
                    mSec.getDouble("spin", 0.0),
                    0.0, 0.0, null, null, null, null, null, null, null
                );
            }
            case "lunge" -> new MotionSegment(
                MotionSegment.KIND_LUNGE, from, to, fadeIn, fadeOut,
                mSec.getDouble("right", 0.0),
                mSec.getDouble("height", 0.15),
                mSec.getDouble("forward", 0.5),
                mSec.getDouble("pitch", 0.0),
                0.0, 0.0, null, null, null, null, null, null, null
            );
            case "orbit" -> {
                double turns = mSec.getDouble("turns", 1.0, -20.0, 20.0);
                double faceFactor = mSec.getBoolean("face-direction", true) ? turns : 0.0;
                yield new MotionSegment(
                    MotionSegment.KIND_ORBIT, from, to, fadeIn, fadeOut,
                    mSec.getDouble("radius", 0.65),
                    mSec.getDouble("bob", 0.12),
                    (Math.PI * 2.0) * turns,
                    faceFactor,
                    mSec.getDouble("lift", 0.0),
                    0.0, null, null, null, null, null, null, null
                );
            }
            case "figure_eight" -> new MotionSegment(
                MotionSegment.KIND_FIGURE_EIGHT, from, to, fadeIn, fadeOut,
                mSec.getDouble("width", 0.75),
                mSec.getDouble("bob", 0.14),
                mSec.getDouble("depth", 0.38),
                mSec.getBoolean("face-direction", true) ? 1.0 : 0.0,
                0.0, 0.0, null, null, null, null, null, null, null
            );
            case "spin" -> {
                double turns = mSec.getDouble("turns", 1.0, -20.0, 20.0);
                yield new MotionSegment(
                    MotionSegment.KIND_SPIN, from, to, fadeIn, fadeOut,
                    360.0 * turns,
                    mSec.getDouble("pitch", 0.0),
                    mSec.getDouble("lift", 0.0),
                    0.0, 0.0, 0.0, null, null, null, null, null, null, null
                );
            }
            case "sway" -> new MotionSegment(
                MotionSegment.KIND_SWAY, from, to, fadeIn, fadeOut,
                mSec.getDouble("right", 0.16),
                mSec.getDouble("up", 0.0),
                mSec.getDouble("forward", 0.0),
                mSec.getDouble("freq", 0.35),
                mSec.getDouble("yaw", 0.0),
                mSec.getDouble("pitch", 0.0),
                null, null, null, null, null, null, null
            );
            case "shiver" -> new MotionSegment(
                MotionSegment.KIND_SHIVER, from, to, fadeIn, fadeOut,
                mSec.getDouble("right", 0.05),
                mSec.getDouble("up", 0.0),
                mSec.getDouble("forward", 0.0),
                mSec.getDouble("yaw", 0.0),
                mSec.getDouble("pitch", 0.0),
                mSec.getInt("interval", 1, 1, 20),
                null, null, null, null, null, null, null
            );
            case "nod_shake", "nod", "shake" -> {
                double defaultYaw = "shake".equals(rawType) ? mSec.getDouble("angle", 32.0) : 0.0;
                double defaultPitch = "nod".equals(rawType) ? mSec.getDouble("angle", 26.0) : 0.0;
                double cycles = mSec.getDouble("cycles", 2.0, 0.5, 20.0);
                yield new MotionSegment(
                    MotionSegment.KIND_NOD_SHAKE, from, to, fadeIn, fadeOut,
                    mSec.has("yaw") ? mSec.getDouble("yaw", defaultYaw) : defaultYaw,
                    mSec.has("pitch") ? mSec.getDouble("pitch", defaultPitch) : defaultPitch,
                    (Math.PI * 2.0) * cycles,
                    mSec.getDouble("bob", 0.0),
                    0.0, 0.0, null, null, null, null, null, null, null
                );
            }
            case "helix_ascent" -> {
                double turns = mSec.getDouble("turns", 2.0, -20.0, 20.0);
                yield new MotionSegment(
                    MotionSegment.KIND_HELIX_ASCENT, from, to, fadeIn, fadeOut,
                    mSec.getDouble("radius", 0.38),
                    mSec.getDouble("height", 0.72),
                    (Math.PI * 2.0) * turns,
                    360.0 * turns,
                    mSec.getDouble("pitch", -18.0),
                    0.0, null, null, null, null, null, null, null
                );
            }
            case "swoop_dive" -> new MotionSegment(
                MotionSegment.KIND_SWOOP_DIVE, from, to, fadeIn, fadeOut,
                mSec.getDouble("depth", 0.42),
                mSec.getDouble("forward", 0.65),
                mSec.getDouble("right", 0.14),
                mSec.getDouble("pitch", 32.0),
                0.0, 0.0, null, null, null, null, null, null, null
            );
            case "backflip_arc" -> new MotionSegment(
                MotionSegment.KIND_BACKFLIP_ARC, from, to, fadeIn, fadeOut,
                mSec.getDouble("height", 0.65),
                mSec.getDouble("back-kick", 0.18),
                360.0 * mSec.getDouble("turns", 1.0),
                mSec.getDouble("pitch", 48.0),
                0.0, 0.0, null, null, null, null, null, null, null
            );
            case "zigzag_dart" -> new MotionSegment(
                MotionSegment.KIND_ZIGZAG_DART, from, to, fadeIn, fadeOut,
                mSec.getDouble("right", 0.55),
                mSec.getDouble("height", 0.28),
                mSec.getDouble("back", -0.24),
                Math.PI * mSec.getDouble("zigs", 3.0),
                mSec.getDouble("yaw", 35.0),
                mSec.getDouble("pitch", -10.0),
                null, null, null, null, null, null, null
            );
            case "spring_bounce" -> new MotionSegment(
                MotionSegment.KIND_SPRING_BOUNCE, from, to, fadeIn, fadeOut,
                mSec.getDouble("height", 0.52),
                Math.PI * mSec.getDouble("bounces", 3.0),
                mSec.getDouble("decay", 1.6),
                mSec.getDouble("pitch", 14.0),
                0.0, 0.0, null, null, null, null, null, null, null
            );
            case "keyframes", "limb_keyframes" -> compileKeyframeMotion(
                actionId, mSec, "limb_keyframes".equals(rawType), from, to, fadeIn, fadeOut, diagnostics, messages
            );
            case "display_gyro" -> {
                double turns = mSec.getDouble("turns", 1.0, -20.0, 20.0);
                yield new MotionSegment(
                    MotionSegment.KIND_DISPLAY_GYRO, from, to, fadeIn, fadeOut,
                    mSec.getDouble("pulse-amp", 0.18),
                    (Math.PI * 2.0) * turns,
                    mSec.getDouble("pulse-cycles", 2.0),
                    0.0, 0.0, 0.0, null, null, null, null, null, null, null
                );
            }
            case "expr" -> compileExprMotion(actionId, mSec, from, to, fadeIn, fadeOut, diagnostics, messages);
            default -> {
                diagnostics.error(
                    DiagnosticCategory.SCHEMA,
                    mSec.span(),
                    mSec.fullPath("type"),
                    diag(messages, "diagnostics.action-unknown-motion", "Unknown motion track type '{type}' in action '{id}'.")
                        .replace("{id}", actionId)
                        .replace("{type}", rawType)
                );
                yield null;
            }
        };
    }

    private static @Nullable MotionSegment compileKeyframeMotion(
        String actionId,
        ConfigSection mSec,
        boolean limbTrack,
        int from,
        int to,
        int fadeIn,
        int fadeOut,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        ActionContext.Limb limb = null;
        if (limbTrack) {
            String rawLimb = mSec.getString("limb", "");
            try {
                limb = ActionContext.Limb.valueOf(rawLimb.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                diagnostics.error(
                    DiagnosticCategory.SCHEMA,
                    mSec.span(),
                    mSec.fullPath("limb"),
                    diag(messages, "diagnostics.action-invalid-limb", "Invalid armor stand limb '{limb}' in action '{id}'.")
                        .replace("{id}", actionId)
                        .replace("{limb}", rawLimb)
                );
                return null;
            }
        }
        List<String> rawFrames = mSec.getStringList("frames");
        List<KeyframeTrack.Frame3f> frames = new ArrayList<>(rawFrames.size());
        for (String line : rawFrames) {
            String[] parts = line.split("[,\\s]+");
            if (parts.length < 4) {
                diagnostics.warn(
                    DiagnosticCategory.TYPE,
                    mSec.span(),
                    mSec.fullPath("frames"),
                    diag(messages, "diagnostics.action-keyframe-format", "Action '{id}' keyframe '{line}' expected format 'tick x y z'.")
                        .replace("{id}", actionId)
                        .replace("{line}", line)
                );
                continue;
            }
            try {
                int tick = Integer.parseInt(parts[0]);
                float x = Float.parseFloat(parts[1]);
                float y = Float.parseFloat(parts[2]);
                float z = Float.parseFloat(parts[3]);
                frames.add(new KeyframeTrack.Frame3f(tick, x, y, z));
            } catch (NumberFormatException ex) {
                diagnostics.warn(
                    DiagnosticCategory.TYPE,
                    mSec.span(),
                    mSec.fullPath("frames"),
                    diag(messages, "diagnostics.action-keyframe-number", "Action '{id}' keyframe number parse failed: {line}")
                        .replace("{id}", actionId)
                        .replace("{line}", line)
                );
            }
        }
        if (frames.isEmpty()) {
            return null;
        }
        frames.sort(Comparator.comparingInt(KeyframeTrack.Frame3f::tick));
        return new MotionSegment(
            limbTrack ? MotionSegment.KIND_LIMB_KEYFRAMES : MotionSegment.KIND_KEYFRAMES,
            from, to, fadeIn, fadeOut,
            0, 0, 0, 0, 0, 0,
            limb,
            frames.toArray(KeyframeTrack.Frame3f[]::new),
            null, null, null, null, null
        );
    }

    private static @Nullable MotionSegment compileExprMotion(
        String actionId,
        ConfigSection mSec,
        int from,
        int to,
        int fadeIn,
        int fadeOut,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        try {
            MathEngine.Expr3 right = compileSafeExpr(mSec, "right");
            MathEngine.Expr3 up = compileSafeExpr(mSec, "up");
            MathEngine.Expr3 fwd = compileSafeExpr(mSec, "forward");
            MathEngine.Expr3 yaw = compileSafeExpr(mSec, "yaw");
            MathEngine.Expr3 pitch = compileSafeExpr(mSec, "pitch");
            return new MotionSegment(
                MotionSegment.KIND_EXPR, from, to, fadeIn, fadeOut,
                0, 0, 0, 0, 0, 0,
                null, null, right, up, fwd, yaw, pitch
            );
        } catch (IllegalArgumentException ex) {
            diagnostics.error(
                DiagnosticCategory.SCHEMA,
                mSec.span(),
                mSec.fullPath("type"),
                diag(messages, "diagnostics.action-math-expr", "Action '{id}' math expression compilation failed: {error}")
                    .replace("{id}", actionId)
                    .replace("{error}", String.valueOf(ex.getMessage()))
            );
            return null;
        }
    }

    private static @Nullable MathEngine.Expr3 compileSafeExpr(ConfigSection mSec, String key) {
        if (!mSec.has(key)) {
            return null;
        }
        String raw = mSec.getString(key, "0");
        if (raw == null || raw.isBlank()) {
            return (t, p, env) -> 0.0;
        }
        return (MathEngine.Expr3) MathEngine.compileSafe(raw, "t", "p", "env");
    }

    private static @Nullable ActionOp compileDslLine(
        String actionId,
        String rawLine,
        String path,
        com.aether.config.node.SourceSpan span,
        ActionTriggerConfig.GlobalSettings global,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if (rawLine == null || rawLine.isBlank()) {
            return null;
        }
        String[] tokens = rawLine.trim().split("\\s+");
        String verb = tokens[0].toLowerCase(Locale.ROOT);
        switch (verb) {
            case "sound" -> {
                if (!global.soundEnabled() || global.soundVolumeScale() <= 0.0f) {
                    return null;
                }
                if (tokens.length < 2) {
                    diagnostics.warn(
                        DiagnosticCategory.SCHEMA, span, path,
                        diag(messages, "diagnostics.action-sound-missing-name", "sound directive missing sound name: {line}")
                            .replace("{line}", rawLine)
                    );
                    return null;
                }
                Sound sound = resolveSound(tokens[1], actionId, path, span, schema, diagnostics, messages);
                if (sound == null) {
                    return null;
                }
                float vol = tokens.length >= 3 ? parseFloatSafe(tokens[2], 0.7f) : 0.7f;
                float pitch = tokens.length >= 4 ? parseFloatSafe(tokens[3], 1.0f) : 1.0f;
                return ActionOp.sound(sound, vol * global.soundVolumeScale(), pitch);
            }
            case "particle" -> {
                if (!global.particleEnabled() || global.particleCountScale() <= 0.0f) {
                    return null;
                }
                if (tokens.length < 2) {
                    diagnostics.warn(
                        DiagnosticCategory.SCHEMA, span, path,
                        diag(messages, "diagnostics.action-particle-missing-name", "particle directive missing particle name: {line}")
                            .replace("{line}", rawLine)
                    );
                    return null;
                }
                ParticleType<?> pt = resolveParticleType(tokens[1], actionId, path, span, diagnostics, messages);
                if (pt == null) {
                    return null;
                }
                double ox = 0.0, oy = 0.25, oz = 0.0;
                int count = 1;
                float spread = 0.1f;
                for (int i = 2; i < tokens.length; i++) {
                    String arg = tokens[i];
                    if (arg.startsWith("count=")) {
                        count = Math.max(1, parseIntSafe(arg.substring(6), 1));
                    } else if (arg.startsWith("spread=")) {
                        spread = Math.max(0.0f, parseFloatSafe(arg.substring(7), 0.1f));
                    } else if (arg.contains(",")) {
                        String[] xyz = arg.split(",");
                        if (xyz.length >= 3) {
                            ox = parseDoubleSafe(xyz[0], 0.0);
                            oy = parseDoubleSafe(xyz[1], 0.25);
                            oz = parseDoubleSafe(xyz[2], 0.0);
                        }
                    }
                }
                int scaledCount = Math.max(1, Math.round(count * global.particleCountScale()));
                return ActionOp.particle(new Particle<>(pt), ox, oy, oz, scaledCount, spread);
            }
            case "pose" -> {
                if (tokens.length < 2) {
                    return null;
                }
                try {
                    EntityPose pose = EntityPose.valueOf(tokens[1].toUpperCase(Locale.ROOT));
                    return ActionOp.pose(pose);
                } catch (IllegalArgumentException ex) {
                    diagnostics.warn(
                        DiagnosticCategory.TYPE, span, path,
                        diag(messages, "diagnostics.action-unknown-pose", "Action '{id}' unknown pose: {value}")
                            .replace("{id}", actionId)
                            .replace("{value}", tokens[1])
                    );
                    return null;
                }
            }
            case "trait" -> {
                if (tokens.length < 2) {
                    return null;
                }
                NamedTraitRegistry.TraitBinding binding = NamedTraitRegistry.findTrait(tokens[1]);
                if (binding == null) {
                    diagnostics.warn(
                        DiagnosticCategory.SCHEMA, span, path,
                        diag(messages, "diagnostics.action-unknown-trait", "Action '{id}' unknown semantic trait: {value}")
                            .replace("{id}", actionId)
                            .replace("{value}", tokens[1])
                    );
                    return null;
                }
                return ActionOp.trait(binding.trait(), binding.allowedEntities());
            }
            case "status" -> {
                if (tokens.length < 2) {
                    return null;
                }
                NamedTraitRegistry.StatusBinding binding = NamedTraitRegistry.findStatus(tokens[1]);
                if (binding == null) {
                    diagnostics.warn(
                        DiagnosticCategory.SCHEMA, span, path,
                        diag(messages, "diagnostics.action-unknown-status", "Action '{id}' unknown entity status: {value}")
                            .replace("{id}", actionId)
                            .replace("{value}", tokens[1])
                    );
                    return null;
                }
                return ActionOp.status(binding.statusId(), binding.allowedEntities());
            }
            case "anim" -> {
                if (tokens.length < 2) {
                    return null;
                }
                try {
                    ActionContext.EntityAnimation anim = ActionContext.EntityAnimation.valueOf(tokens[1].toUpperCase(Locale.ROOT));
                    return ActionOp.animation(anim);
                } catch (IllegalArgumentException ex) {
                    diagnostics.warn(
                        DiagnosticCategory.TYPE, span, path,
                        diag(messages, "diagnostics.action-unknown-anim", "Action '{id}' unknown entity animation: {value}")
                            .replace("{id}", actionId)
                            .replace("{value}", tokens[1])
                    );
                    return null;
                }
            }
            case "equip" -> {
                if (tokens.length < 3) {
                    return null;
                }
                EquipmentSlot slot = AppearanceRegistryImpl.parseSlot(tokens[1]);
                GuiItemSpec itemSpec = parseEquipItemSpec(tokens[2]);
                if (slot == null || itemSpec == null) {
                    diagnostics.warn(
                        DiagnosticCategory.TYPE, span, path,
                        diag(messages, "diagnostics.action-equip-invalid", "Action '{id}' invalid equip slot or item: {line}")
                            .replace("{id}", actionId)
                            .replace("{line}", rawLine)
                    );
                    return null;
                }
                return ActionOp.equipment(slot, itemSpec);
            }
            case "limb" -> {
                if (tokens.length < 3) {
                    return null;
                }
                try {
                    ActionContext.Limb limb = ActionContext.Limb.valueOf(tokens[1].toUpperCase(Locale.ROOT));
                    String[] xyz = tokens[2].split(",");
                    if (xyz.length < 3) {
                        return null;
                    }
                    return ActionOp.limb(
                        limb,
                        parseFloatSafe(xyz[0], 0f),
                        parseFloatSafe(xyz[1], 0f),
                        parseFloatSafe(xyz[2], 0f)
                    );
                } catch (IllegalArgumentException ex) {
                    diagnostics.warn(
                        DiagnosticCategory.TYPE, span, path,
                        diag(messages, "diagnostics.action-limb-invalid", "Action '{id}' invalid armor stand limb directive: {line}")
                            .replace("{id}", actionId)
                            .replace("{line}", rawLine)
                    );
                    return null;
                }
            }
            case "display" -> {
                float sx = 1f, sy = 1f, sz = 1f;
                float rx = 0f, ry = 0f, rz = 0f, rw = 1f;
                int interp = 4;
                for (int i = 1; i < tokens.length; i++) {
                    String arg = tokens[i];
                    if (arg.startsWith("scale=")) {
                        String[] s = arg.substring(6).split(",");
                        if (s.length == 1) {
                            sx = sy = sz = parseFloatSafe(s[0], 1f);
                        } else if (s.length >= 3) {
                            sx = parseFloatSafe(s[0], 1f);
                            sy = parseFloatSafe(s[1], 1f);
                            sz = parseFloatSafe(s[2], 1f);
                        }
                    } else if (arg.startsWith("rot=")) {
                        String[] r = arg.substring(4).split(",");
                        if (r.length >= 4) {
                            rx = parseFloatSafe(r[0], 0f);
                            ry = parseFloatSafe(r[1], 0f);
                            rz = parseFloatSafe(r[2], 0f);
                            rw = parseFloatSafe(r[3], 1f);
                        }
                    } else if (arg.startsWith("interp=")) {
                        interp = parseIntSafe(arg.substring(7), 4);
                    }
                }
                return ActionOp.displayTransform(sx, sy, sz, rx, ry, rz, rw, interp);
            }
            default -> {
                diagnostics.warn(
                    DiagnosticCategory.SCHEMA, span, path,
                    diag(messages, "diagnostics.action-unknown-op", "Action '{id}' unknown script verb '{verb}'")
                        .replace("{id}", actionId)
                        .replace("{verb}", verb)
                );
                return null;
            }
        }
    }

    private static @Nullable GuiItemSpec parseEquipItemSpec(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return null;
        }
        String trimmed = rawToken.trim();
        if (CustomItemRegistry.hasPrefix(trimmed)) {
            return new GuiItemSpec(
                trimmed, 1, null, List.of(), false, false,
                null, null, null, null, List.of(), null,
                Map.of(), null, null, null, null, null, false, null, null, null,
                List.of(), List.of(), List.of(), List.of(), List.of()
            );
        }
        String matPart = trimmed;
        Integer cmd = null;
        int at = trimmed.indexOf('@');
        if (at > 0 && at < trimmed.length() - 1) {
            matPart = trimmed.substring(0, at);
            try {
                cmd = Integer.parseInt(trimmed.substring(at + 1).trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        Material mat = Material.matchMaterial(matPart.toUpperCase(Locale.ROOT));
        if (mat == null) {
            return null;
        }
        if (cmd == null) {
            return GuiItemSpec.simple(mat.name());
        }
        return new GuiItemSpec(
            mat.name(), 1, null, List.of(), false, false,
            null, cmd, null, null, List.of(), null,
            Map.of(), null, null, null, null, null, false, null, null, null,
            List.of(), List.of(), List.of(), List.of(), List.of()
        );
    }

    private static @Nullable Sound resolveSound(
        String rawName,
        String actionId,
        String path,
        com.aether.config.node.SourceSpan span,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        String normalized = rawName.trim().toLowerCase(Locale.ROOT);
        if (!normalized.contains(":")) {
            normalized = "minecraft:" + normalized;
        }
        Sound sound = Sounds.getByName(normalized);
        if (sound == null) {
            diagnostics.warn(
                DiagnosticCategory.SCHEMA, span, path,
                diag(messages, "diagnostics.action-unknown-sound", "Action '{id}' unknown sound '{sound}'.")
                    .replace("{id}", actionId)
                    .replace("{sound}", rawName)
            );
            return null;
        }
        if (schema != null && !schema.isSoundSupported(sound)) {
            return null;
        }
        return sound;
    }

    private static @Nullable ParticleType<?> resolveParticleType(
        String rawName,
        String actionId,
        String path,
        com.aether.config.node.SourceSpan span,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        String normalized = rawName.trim().toLowerCase(Locale.ROOT);
        if (!normalized.contains(":")) {
            normalized = "minecraft:" + normalized;
        }
        ParticleType<?> pt = ParticleTypes.getByName(normalized);
        if (pt == null) {
            diagnostics.warn(
                DiagnosticCategory.SCHEMA, span, path,
                diag(messages, "diagnostics.action-unknown-particle", "Action '{id}' unknown particle type '{particle}'.")
                    .replace("{id}", actionId)
                    .replace("{particle}", rawName)
            );
        }
        return pt;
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

    private static int parseIntSafe(String raw, int def) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return def;
        }
    }

    private static float parseFloatSafe(String raw, float def) {
        try {
            return Float.parseFloat(raw.trim());
        } catch (NumberFormatException ex) {
            return def;
        }
    }

    private static double parseDoubleSafe(String raw, double def) {
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException ex) {
            return def;
        }
    }
}
