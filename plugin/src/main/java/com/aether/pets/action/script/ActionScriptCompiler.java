package com.aether.pets.action.script;

import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.diagnostic.DiagnosticCategory;
import com.aether.config.node.ConfigNode;
import com.aether.config.view.ConfigSection;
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
        if (rawSections.isEmpty()) {
            return Map.of();
        }
        Map<String, ConfigNode.MapNode> resolvedMaps = new LinkedHashMap<>(rawSections.size());
        Set<String> visiting = new HashSet<>();
        for (String id : rawSections.keySet()) {
            resolveInheritance(id, rawSections, resolvedMaps, visiting, diagnostics);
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
            compileSingle(id, mergedSec, global, schema, diagnostics).ifPresent(bp -> result.put(id, bp));
        }
        return Collections.unmodifiableMap(result);
    }

    private static @Nullable ConfigNode.MapNode resolveInheritance(
        String id,
        Map<String, ConfigSection> rawSections,
        Map<String, ConfigNode.MapNode> resolved,
        Set<String> visiting,
        ConfigDiagnostics diagnostics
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
                "动作 '" + id + "' 存在循环继承（extends）。"
            );
            return sec.node();
        }

        ConfigNode.MapNode node = sec.node();
        String parentId = sec.getString("extends", null);
        if (parentId != null && !parentId.isBlank()) {
            String normalizedParent = parentId.trim().toLowerCase(Locale.ROOT);
            ConfigNode.MapNode parentNode = resolveInheritance(normalizedParent, rawSections, resolved, visiting, diagnostics);
            if (parentNode == null) {
                diagnostics.warn(
                    DiagnosticCategory.SCHEMA,
                    sec.span(),
                    sec.fullPath("extends"),
                    "动作 '" + id + "' 继承的父动作 '" + parentId + "' 不存在，已忽略 extends。"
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
        ConfigDiagnostics diagnostics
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
                    "动作 '" + id + "' 指定了未知实体类型 '" + entName + "'，已跳过。"
                )
            );
        }

        String nativeKind = sec.getString("native", null);
        if (nativeKind != null && !nativeKind.isBlank()) {
            Supplier<PetAction> nativeFactory = compileNativeFactory(id, nativeKind.trim(), sec, duration, global, schema, diagnostics);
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
                        "时间轴键 '" + tickKey + "' 必须是非负整数 tick。"
                    );
                    continue;
                }
                List<String> lines = readStringOrList(tlSec, tickKey);
                for (String line : lines) {
                    ActionOp op = compileDslLine(id, line, tlSec.fullPath(tickKey), tlSec.span(), global, schema, diagnostics);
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
                    ActionOp op = compileDslLine(id, line, repSec.fullPath("do"), repSec.span(), global, schema, diagnostics);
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
                MotionSegment seg = compileMotionSegment(id, mSec, defaultEnd, diagnostics);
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
        ConfigDiagnostics diagnostics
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
            if (global.soundEnabled()) {
                String soundName = sec.getString("sound", "entity.player.attack.sweep");
                sound = resolveSound(soundName, actionId, sec.fullPath("sound"), sec.span(), schema, diagnostics);
            }
            Particle<?> particle = null;
            if (global.particleEnabled()) {
                String partName = sec.getString("particle", "sweep_attack");
                ParticleType<?> pt = resolveParticleType(partName, actionId, sec.fullPath("particle"), sec.span(), diagnostics);
                if (pt != null) {
                    particle = new Particle<>(pt);
                }
            }
            return NativeActions.dashStrikeFactory(windup, strike, recover, lunge, ahead, sound, particle);
        }
        diagnostics.error(
            DiagnosticCategory.SCHEMA,
            sec.span(),
            sec.fullPath("native"),
            "动作 '" + actionId + "' 使用了未知原生类型 '" + nativeKind + "'。"
        );
        return null;
    }

    private static @Nullable MotionSegment compileMotionSegment(
        String actionId,
        ConfigSection mSec,
        int defaultEnd,
        ConfigDiagnostics diagnostics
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
                actionId, mSec, "limb_keyframes".equals(rawType), from, to, fadeIn, fadeOut, diagnostics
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
            case "expr" -> compileExprMotion(actionId, mSec, from, to, fadeIn, fadeOut, diagnostics);
            default -> {
                diagnostics.error(
                    DiagnosticCategory.SCHEMA,
                    mSec.span(),
                    mSec.fullPath("type"),
                    "动作 '" + actionId + "' 中未知的运动轨道类型 '" + rawType + "'。"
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
        ConfigDiagnostics diagnostics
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
                    "动作 '" + actionId + "' 中的盔甲架骨骼 '" + rawLimb + "' 无效。"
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
                    "动作 '" + actionId + "' 关键帧 '" + line + "' 期望格式为 'tick x y z'。"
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
                    "动作 '" + actionId + "' 关键帧数字解析失败: " + line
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
        ConfigDiagnostics diagnostics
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
                "动作 '" + actionId + "' 数学表达式编译失败: " + ex.getMessage()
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
        ConfigDiagnostics diagnostics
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
                    diagnostics.warn(DiagnosticCategory.SCHEMA, span, path, "sound 指令缺少音效名: " + rawLine);
                    return null;
                }
                Sound sound = resolveSound(tokens[1], actionId, path, span, schema, diagnostics);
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
                    diagnostics.warn(DiagnosticCategory.SCHEMA, span, path, "particle 指令缺少粒子名: " + rawLine);
                    return null;
                }
                ParticleType<?> pt = resolveParticleType(tokens[1], actionId, path, span, diagnostics);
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
                    diagnostics.warn(DiagnosticCategory.TYPE, span, path, "动作 '" + actionId + "' 未知姿态: " + tokens[1]);
                    return null;
                }
            }
            case "trait" -> {
                if (tokens.length < 2) {
                    return null;
                }
                NamedTraitRegistry.TraitBinding binding = NamedTraitRegistry.findTrait(tokens[1]);
                if (binding == null) {
                    diagnostics.warn(DiagnosticCategory.SCHEMA, span, path, "动作 '" + actionId + "' 未知语义 Trait: " + tokens[1]);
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
                    diagnostics.warn(DiagnosticCategory.SCHEMA, span, path, "动作 '" + actionId + "' 未知实体状态: " + tokens[1]);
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
                    diagnostics.warn(DiagnosticCategory.TYPE, span, path, "动作 '" + actionId + "' 未知实体动画: " + tokens[1]);
                    return null;
                }
            }
            case "equip" -> {
                if (tokens.length < 3) {
                    return null;
                }
                EquipmentSlot slot = AppearanceRegistryImpl.parseSlot(tokens[1]);
                Material mat = Material.matchMaterial(tokens[2].toUpperCase(Locale.ROOT));
                if (slot == null || mat == null) {
                    diagnostics.warn(DiagnosticCategory.TYPE, span, path, "动作 '" + actionId + "' equip 槽位或物品无效: " + rawLine);
                    return null;
                }
                return ActionOp.equipment(slot, GuiItemSpec.simple(mat.name()));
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
                    diagnostics.warn(DiagnosticCategory.TYPE, span, path, "动作 '" + actionId + "' 盔甲架骨骼指令无效: " + rawLine);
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
                diagnostics.warn(DiagnosticCategory.SCHEMA, span, path, "动作 '" + actionId + "' 未知脚本指令 '" + verb + "'");
                return null;
            }
        }
    }

    private static @Nullable Sound resolveSound(
        String rawName,
        String actionId,
        String path,
        com.aether.config.node.SourceSpan span,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics
    ) {
        String normalized = rawName.trim().toLowerCase(Locale.ROOT);
        if (!normalized.contains(":")) {
            normalized = "minecraft:" + normalized;
        }
        Sound sound = Sounds.getByName(normalized);
        if (sound == null) {
            diagnostics.warn(DiagnosticCategory.SCHEMA, span, path, "动作 '" + actionId + "' 未知音效 '" + rawName + "'。");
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
        ConfigDiagnostics diagnostics
    ) {
        String normalized = rawName.trim().toLowerCase(Locale.ROOT);
        if (!normalized.contains(":")) {
            normalized = "minecraft:" + normalized;
        }
        ParticleType<?> pt = ParticleTypes.getByName(normalized);
        if (pt == null) {
            diagnostics.warn(DiagnosticCategory.SCHEMA, span, path, "动作 '" + actionId + "' 未知粒子类型 '" + rawName + "'。");
        }
        return pt;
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
