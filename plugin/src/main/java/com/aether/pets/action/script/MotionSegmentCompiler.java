package com.aether.pets.action.script;

import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.diagnostic.DiagnosticCategory;
import com.aether.config.paper.MessageBundle;
import com.aether.config.view.ConfigSection;
import com.aether.math.MathEngine;
import com.aether.pets.action.KeyframeTrack;
import com.aether.pets.api.action.ActionContext;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Compiles declarative {@code motion:} tracks (parametric trajectories, keyframe tracks,
 * armor-stand limb tracks, and compiled math expressions) into immutable {@link MotionSegment}s.
 */
final class MotionSegmentCompiler {

    private MotionSegmentCompiler() {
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
                    ActionScriptCompiler.diag(messages, "diagnostics.action-unknown-motion", "Unknown motion track type '{type}' in action '{id}'.")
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
