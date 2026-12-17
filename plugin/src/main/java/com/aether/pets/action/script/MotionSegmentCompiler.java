package com.aether.pets.action.script;

import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.diagnostic.DiagnosticCategory;
import com.aether.config.paper.MessageBundle;
import com.aether.config.view.ConfigSection;
import com.aether.math.MathEngine;
import com.aether.pets.action.KeyframeTrack;
import com.aether.pets.api.action.ActionContext;
import com.aether.registry.SchemaDescriptor;
import com.aether.registry.SchemaDescriptor.FieldDescriptor;
import com.aether.registry.SchemaDescriptor.ParamKind;
import com.aether.registry.TypeBuilder;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * {@link TypeBuilder}-driven compiler translating declarative {@code motion:} tracks (parametric trajectories,
 * keyframe tracks, armor-stand limb tracks, and compiled math expressions) into immutable {@link MotionSegment}s.
 */
final class MotionSegmentCompiler {

    record MotionInput(
        String actionId,
        String rawType,
        ConfigSection section,
        int from,
        int to,
        int fadeIn,
        int fadeOut,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {}

    private static final TypeBuilder<MotionInput, @Nullable MotionSegment> BUILDER = createDefaultBuilder();

    private MotionSegmentCompiler() {
    }

    static TypeBuilder<MotionInput, @Nullable MotionSegment> typeBuilder() {
        return BUILDER;
    }

    static List<SchemaDescriptor> schemas() {
        return BUILDER.schemas();
    }

    private static TypeBuilder<MotionInput, @Nullable MotionSegment> createDefaultBuilder() {
        var b = new TypeBuilder<MotionInput, @Nullable MotionSegment>();

        b.register(in -> {
            ConfigSection s = in.section();
            return new MotionSegment(MotionSegment.KIND_OFFSET, in.from(), in.to(), in.fadeIn(), in.fadeOut(),
                s.getDouble("right", 0.0), s.getDouble("up", 0.0), s.getDouble("forward", 0.0),
                s.getDouble("yaw", 0.0), s.getDouble("pitch", 0.0),
                0.0, null, null, null, null, null, null, null);
        }, motionSchema("offset", List.of(), List.of(
            FieldDescriptor.number("right", false, 0.0, null, null),
            FieldDescriptor.number("up", false, 0.0, null, null),
            FieldDescriptor.number("forward", false, 0.0, null, null),
            FieldDescriptor.number("yaw", false, 0.0, null, null),
            FieldDescriptor.number("pitch", false, 0.0, null, null)
        )), "offset");

        b.register(in -> {
            ConfigSection s = in.section();
            double bounces = s.getDouble("bounces", 1.0, 0.25, 20.0);
            return new MotionSegment(MotionSegment.KIND_HOP, in.from(), in.to(), in.fadeIn(), in.fadeOut(),
                s.getDouble("height", 0.35), Math.PI * bounces, s.getDouble("forward", 0.0),
                s.getDouble("spin", 0.0), 0.0, 0.0, null, null, null, null, null, null, null);
        }, motionSchema("hop", List.of(), List.of(
            FieldDescriptor.number("height", false, 0.35, null, null),
            FieldDescriptor.number("bounces", false, 1.0, 0.25, 20.0),
            FieldDescriptor.number("forward", false, 0.0, null, null),
            FieldDescriptor.number("spin", false, 0.0, null, null)
        )), "hop");

        b.register(in -> {
            ConfigSection s = in.section();
            return new MotionSegment(MotionSegment.KIND_LUNGE, in.from(), in.to(), in.fadeIn(), in.fadeOut(),
                s.getDouble("right", 0.0), s.getDouble("height", 0.15), s.getDouble("forward", 0.5),
                s.getDouble("pitch", 0.0), 0.0, 0.0, null, null, null, null, null, null, null);
        }, motionSchema("lunge", List.of(), List.of(
            FieldDescriptor.number("right", false, 0.0, null, null),
            FieldDescriptor.number("height", false, 0.15, null, null),
            FieldDescriptor.number("forward", false, 0.5, null, null),
            FieldDescriptor.number("pitch", false, 0.0, null, null)
        )), "lunge");

        b.register(in -> {
            ConfigSection s = in.section();
            double turns = s.getDouble("turns", 1.0, -20.0, 20.0);
            double faceFactor = s.getBoolean("face-direction", true) ? turns : 0.0;
            return new MotionSegment(MotionSegment.KIND_ORBIT, in.from(), in.to(), in.fadeIn(), in.fadeOut(),
                s.getDouble("radius", 0.65), s.getDouble("bob", 0.12), (Math.PI * 2.0) * turns,
                faceFactor, s.getDouble("lift", 0.0), 0.0, null, null, null, null, null, null, null);
        }, motionSchema("orbit", List.of(), List.of(
            FieldDescriptor.number("radius", false, 0.65, null, null),
            FieldDescriptor.number("bob", false, 0.12, null, null),
            FieldDescriptor.number("turns", false, 1.0, -20.0, 20.0),
            FieldDescriptor.bool("face-direction", false, true),
            FieldDescriptor.number("lift", false, 0.0, null, null)
        )), "orbit");

        b.register(in -> {
            ConfigSection s = in.section();
            return new MotionSegment(MotionSegment.KIND_FIGURE_EIGHT, in.from(), in.to(), in.fadeIn(), in.fadeOut(),
                s.getDouble("width", 0.75), s.getDouble("bob", 0.14), s.getDouble("depth", 0.38),
                s.getBoolean("face-direction", true) ? 1.0 : 0.0, 0.0, 0.0, null, null, null, null, null, null, null);
        }, motionSchema("figure_eight", List.of(), List.of(
            FieldDescriptor.number("width", false, 0.75, null, null),
            FieldDescriptor.number("bob", false, 0.14, null, null),
            FieldDescriptor.number("depth", false, 0.38, null, null),
            FieldDescriptor.bool("face-direction", false, true)
        )), "figure_eight");

        b.register(in -> {
            ConfigSection s = in.section();
            double turns = s.getDouble("turns", 1.0, -20.0, 20.0);
            return new MotionSegment(MotionSegment.KIND_SPIN, in.from(), in.to(), in.fadeIn(), in.fadeOut(),
                360.0 * turns, s.getDouble("pitch", 0.0), s.getDouble("lift", 0.0),
                0.0, 0.0, 0.0, null, null, null, null, null, null, null);
        }, motionSchema("spin", List.of(), List.of(
            FieldDescriptor.number("turns", false, 1.0, -20.0, 20.0),
            FieldDescriptor.number("pitch", false, 0.0, null, null),
            FieldDescriptor.number("lift", false, 0.0, null, null)
        )), "spin");

        b.register(in -> {
            ConfigSection s = in.section();
            return new MotionSegment(MotionSegment.KIND_SWAY, in.from(), in.to(), in.fadeIn(), in.fadeOut(),
                s.getDouble("right", 0.16), s.getDouble("up", 0.0), s.getDouble("forward", 0.0),
                s.getDouble("freq", 0.35), s.getDouble("yaw", 0.0), s.getDouble("pitch", 0.0),
                null, null, null, null, null, null, null);
        }, motionSchema("sway", List.of(), List.of(
            FieldDescriptor.number("right", false, 0.16, null, null),
            FieldDescriptor.number("up", false, 0.0, null, null),
            FieldDescriptor.number("forward", false, 0.0, null, null),
            FieldDescriptor.number("freq", false, 0.35, null, null),
            FieldDescriptor.number("yaw", false, 0.0, null, null),
            FieldDescriptor.number("pitch", false, 0.0, null, null)
        )), "sway");

        b.register(in -> {
            ConfigSection s = in.section();
            return new MotionSegment(MotionSegment.KIND_SHIVER, in.from(), in.to(), in.fadeIn(), in.fadeOut(),
                s.getDouble("right", 0.05), s.getDouble("up", 0.0), s.getDouble("forward", 0.0),
                s.getDouble("yaw", 0.0), s.getDouble("pitch", 0.0), s.getInt("interval", 1, 1, 20),
                null, null, null, null, null, null, null);
        }, motionSchema("shiver", List.of(), List.of(
            FieldDescriptor.number("right", false, 0.05, null, null),
            FieldDescriptor.number("up", false, 0.0, null, null),
            FieldDescriptor.number("forward", false, 0.0, null, null),
            FieldDescriptor.number("yaw", false, 0.0, null, null),
            FieldDescriptor.number("pitch", false, 0.0, null, null),
            FieldDescriptor.integer("interval", false, 1, 1.0, 20.0)
        )), "shiver");

        b.register(in -> {
            ConfigSection s = in.section();
            double defaultYaw = "shake".equals(in.rawType()) ? s.getDouble("angle", 32.0) : 0.0;
            double defaultPitch = "nod".equals(in.rawType()) ? s.getDouble("angle", 26.0) : 0.0;
            double cycles = s.getDouble("cycles", 2.0, 0.5, 20.0);
            return new MotionSegment(MotionSegment.KIND_NOD_SHAKE, in.from(), in.to(), in.fadeIn(), in.fadeOut(),
                s.has("yaw") ? s.getDouble("yaw", defaultYaw) : defaultYaw,
                s.has("pitch") ? s.getDouble("pitch", defaultPitch) : defaultPitch,
                (Math.PI * 2.0) * cycles, s.getDouble("bob", 0.0),
                0.0, 0.0, null, null, null, null, null, null, null);
        }, motionSchema("nod_shake", List.of("nod", "shake"), List.of(
            FieldDescriptor.number("angle", false, 26.0, null, null),
            FieldDescriptor.number("yaw", false, 0.0, null, null),
            FieldDescriptor.number("pitch", false, 0.0, null, null),
            FieldDescriptor.number("cycles", false, 2.0, 0.5, 20.0),
            FieldDescriptor.number("bob", false, 0.0, null, null)
        )), "nod_shake", "nod", "shake");

        b.register(in -> {
            ConfigSection s = in.section();
            double turns = s.getDouble("turns", 2.0, -20.0, 20.0);
            return new MotionSegment(MotionSegment.KIND_HELIX_ASCENT, in.from(), in.to(), in.fadeIn(), in.fadeOut(),
                s.getDouble("radius", 0.38), s.getDouble("height", 0.72), (Math.PI * 2.0) * turns,
                360.0 * turns, s.getDouble("pitch", -18.0), 0.0, null, null, null, null, null, null, null);
        }, motionSchema("helix_ascent", List.of(), List.of(
            FieldDescriptor.number("radius", false, 0.38, null, null),
            FieldDescriptor.number("height", false, 0.72, null, null),
            FieldDescriptor.number("turns", false, 2.0, -20.0, 20.0),
            FieldDescriptor.number("pitch", false, -18.0, null, null)
        )), "helix_ascent");

        b.register(in -> {
            ConfigSection s = in.section();
            return new MotionSegment(MotionSegment.KIND_SWOOP_DIVE, in.from(), in.to(), in.fadeIn(), in.fadeOut(),
                s.getDouble("depth", 0.42), s.getDouble("forward", 0.65), s.getDouble("right", 0.14),
                s.getDouble("pitch", 32.0), 0.0, 0.0, null, null, null, null, null, null, null);
        }, motionSchema("swoop_dive", List.of(), List.of(
            FieldDescriptor.number("depth", false, 0.42, null, null),
            FieldDescriptor.number("forward", false, 0.65, null, null),
            FieldDescriptor.number("right", false, 0.14, null, null),
            FieldDescriptor.number("pitch", false, 32.0, null, null)
        )), "swoop_dive");

        b.register(in -> {
            ConfigSection s = in.section();
            return new MotionSegment(MotionSegment.KIND_BACKFLIP_ARC, in.from(), in.to(), in.fadeIn(), in.fadeOut(),
                s.getDouble("height", 0.65), s.getDouble("back-kick", 0.18), 360.0 * s.getDouble("turns", 1.0),
                s.getDouble("pitch", 48.0), 0.0, 0.0, null, null, null, null, null, null, null);
        }, motionSchema("backflip_arc", List.of(), List.of(
            FieldDescriptor.number("height", false, 0.65, null, null),
            FieldDescriptor.number("back-kick", false, 0.18, null, null),
            FieldDescriptor.number("turns", false, 1.0, null, null),
            FieldDescriptor.number("pitch", false, 48.0, null, null)
        )), "backflip_arc");

        b.register(in -> {
            ConfigSection s = in.section();
            return new MotionSegment(MotionSegment.KIND_ZIGZAG_DART, in.from(), in.to(), in.fadeIn(), in.fadeOut(),
                s.getDouble("right", 0.55), s.getDouble("height", 0.28), s.getDouble("back", -0.24),
                Math.PI * s.getDouble("zigs", 3.0), s.getDouble("yaw", 35.0), s.getDouble("pitch", -10.0),
                null, null, null, null, null, null, null);
        }, motionSchema("zigzag_dart", List.of(), List.of(
            FieldDescriptor.number("right", false, 0.55, null, null),
            FieldDescriptor.number("height", false, 0.28, null, null),
            FieldDescriptor.number("back", false, -0.24, null, null),
            FieldDescriptor.number("zigs", false, 3.0, null, null),
            FieldDescriptor.number("yaw", false, 35.0, null, null),
            FieldDescriptor.number("pitch", false, -10.0, null, null)
        )), "zigzag_dart");

        b.register(in -> {
            ConfigSection s = in.section();
            return new MotionSegment(MotionSegment.KIND_SPRING_BOUNCE, in.from(), in.to(), in.fadeIn(), in.fadeOut(),
                s.getDouble("height", 0.52), Math.PI * s.getDouble("bounces", 3.0), s.getDouble("decay", 1.6),
                s.getDouble("pitch", 14.0), 0.0, 0.0, null, null, null, null, null, null, null);
        }, motionSchema("spring_bounce", List.of(), List.of(
            FieldDescriptor.number("height", false, 0.52, null, null),
            FieldDescriptor.number("bounces", false, 3.0, null, null),
            FieldDescriptor.number("decay", false, 1.6, null, null),
            FieldDescriptor.number("pitch", false, 14.0, null, null)
        )), "spring_bounce");

        b.register(in -> compileKeyframeMotion(
            in.actionId(), in.section(), false, in.from(), in.to(), in.fadeIn(), in.fadeOut(), in.diagnostics(), in.messages()
        ), motionSchema("keyframes", List.of(), List.of(
            FieldDescriptor.list("frames", true, ParamKind.STRING)
        )), "keyframes");

        b.register(in -> compileKeyframeMotion(
            in.actionId(), in.section(), true, in.from(), in.to(), in.fadeIn(), in.fadeOut(), in.diagnostics(), in.messages()
        ), motionSchema("limb_keyframes", List.of(), List.of(
            FieldDescriptor.choice("limb", true, List.of("HEAD", "BODY", "LEFT_ARM", "RIGHT_ARM", "LEFT_LEG", "RIGHT_LEG"), null),
            FieldDescriptor.list("frames", true, ParamKind.STRING)
        )), "limb_keyframes");

        b.register(in -> {
            ConfigSection s = in.section();
            double turns = s.getDouble("turns", 1.0, -20.0, 20.0);
            return new MotionSegment(MotionSegment.KIND_DISPLAY_GYRO, in.from(), in.to(), in.fadeIn(), in.fadeOut(),
                s.getDouble("pulse-amp", 0.18), (Math.PI * 2.0) * turns, s.getDouble("pulse-cycles", 2.0),
                0.0, 0.0, 0.0, null, null, null, null, null, null, null);
        }, motionSchema("display_gyro", List.of(), List.of(
            FieldDescriptor.number("pulse-amp", false, 0.18, null, null),
            FieldDescriptor.number("turns", false, 1.0, -20.0, 20.0),
            FieldDescriptor.number("pulse-cycles", false, 2.0, null, null)
        )), "display_gyro");

        b.register(in -> compileExprMotion(
            in.actionId(), in.section(), in.from(), in.to(), in.fadeIn(), in.fadeOut(), in.diagnostics(), in.messages()
        ), motionSchema("expr", List.of(), List.of(
            FieldDescriptor.formula("right", false, "0"),
            FieldDescriptor.formula("up", false, "0"),
            FieldDescriptor.formula("forward", false, "0"),
            FieldDescriptor.formula("yaw", false, "0"),
            FieldDescriptor.formula("pitch", false, "0")
        )), "expr");

        return b;
    }

    private static SchemaDescriptor motionSchema(String id, List<String> aliases, List<FieldDescriptor> extraFields) {
        return SchemaDescriptor.builder(id)
                .aliases(aliases)
                .category("pet_motion")
                .owner("aetherpets")
                .field(FieldDescriptor.integer("from", false, 0, 0.0, 12000.0))
                .field(FieldDescriptor.integer("to", false, null, 1.0, null))
                .field(FieldDescriptor.integer("fade-in", false, 0, 0.0, 200.0))
                .field(FieldDescriptor.integer("fade-out", false, 0, 0.0, 200.0))
                .fields(extraFields)
                .build();
    }

    static @Nullable MotionSegment compile(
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
        var entry = BUILDER.findEntry(rawType).orElse(null);
        if (entry == null) {
            diagnostics.error(
                DiagnosticCategory.SCHEMA,
                mSec.span(),
                mSec.fullPath("type"),
                ActionScriptCompiler.diag(messages, "diagnostics.action-unknown-motion", "Unknown motion track type '{type}' in action '{id}'.")
                    .replace("{id}", actionId)
                    .replace("{type}", rawType)
            );
            return null;
        }
        return entry.factory().apply(new MotionInput(actionId, rawType, mSec, from, to, fadeIn, fadeOut, diagnostics, messages));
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
                    ActionScriptCompiler.diag(messages, "diagnostics.action-invalid-limb", "Invalid armor stand limb '{limb}' in action '{id}'.")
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
                    ActionScriptCompiler.diag(messages, "diagnostics.action-keyframe-format", "Action '{id}' keyframe '{line}' expected format 'tick x y z'.")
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
                    ActionScriptCompiler.diag(messages, "diagnostics.action-keyframe-number", "Action '{id}' keyframe number parse failed: {line}")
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
                ActionScriptCompiler.diag(messages, "diagnostics.action-math-expr", "Action '{id}' math expression compilation failed: {error}")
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
}
