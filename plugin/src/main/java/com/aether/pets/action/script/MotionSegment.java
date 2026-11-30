package com.aether.pets.action.script;

import com.aether.pets.action.ActionContextImpl;
import com.aether.pets.action.KeyframeTrack;
import com.aether.pets.api.action.ActionContext;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.common.math.FastTrig;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import org.jetbrains.annotations.Nullable;

/**
 * Immutable load-time compiled motion track segment supporting 17 high-distinction geometric/kinematic
 * primitives, ArmorStand limb tracks, Display gyro transforms, and RPN math expressions.
 */
public final class MotionSegment {

    public static final byte KIND_OFFSET = 1;
    public static final byte KIND_HOP = 2;
    public static final byte KIND_LUNGE = 3;
    public static final byte KIND_ORBIT = 4;
    public static final byte KIND_FIGURE_EIGHT = 5;
    public static final byte KIND_SPIN = 6;
    public static final byte KIND_SWAY = 7;
    public static final byte KIND_SHIVER = 8;
    public static final byte KIND_NOD_SHAKE = 9;
    public static final byte KIND_HELIX_ASCENT = 10;
    public static final byte KIND_SWOOP_DIVE = 11;
    public static final byte KIND_BACKFLIP_ARC = 12;
    public static final byte KIND_ZIGZAG_DART = 13;
    public static final byte KIND_SPRING_BOUNCE = 14;
    public static final byte KIND_KEYFRAMES = 15;
    public static final byte KIND_LIMB_KEYFRAMES = 16;
    public static final byte KIND_DISPLAY_GYRO = 17;
    public static final byte KIND_EXPR = 18;

    private final byte kind;
    private final int fromTick;
    private final int toTick;
    private final double invSpan;
    private final int fadeIn;
    private final int fadeOut;
    private final double invFadeIn;
    private final double invFadeOut;

    // Pre-scaled kinematic parameters; meaning depends on kind
    private final double a;
    private final double b;
    private final double c;
    private final double d;
    private final double e;
    private final double f;

    private final @Nullable ActionContext.Limb limb;
    private final KeyframeTrack.Frame3f @Nullable [] frames;
    private final @Nullable RpnExpression exprRight;
    private final @Nullable RpnExpression exprUp;
    private final @Nullable RpnExpression exprForward;
    private final @Nullable RpnExpression exprYaw;
    private final @Nullable RpnExpression exprPitch;

    public MotionSegment(
        byte kind,
        int fromTick,
        int toTick,
        int fadeIn,
        int fadeOut,
        double a,
        double b,
        double c,
        double d,
        double e,
        double f,
        @Nullable ActionContext.Limb limb,
        KeyframeTrack.Frame3f @Nullable [] frames,
        @Nullable RpnExpression exprRight,
        @Nullable RpnExpression exprUp,
        @Nullable RpnExpression exprForward,
        @Nullable RpnExpression exprYaw,
        @Nullable RpnExpression exprPitch
    ) {
        this.kind = kind;
        this.fromTick = Math.max(0, fromTick);
        this.toTick = Math.max(this.fromTick + 1, toTick);
        this.invSpan = 1.0 / (this.toTick - this.fromTick);
        this.fadeIn = Math.max(0, fadeIn);
        this.fadeOut = Math.max(0, fadeOut);
        this.invFadeIn = this.fadeIn > 0 ? 1.0 / this.fadeIn : 1.0;
        this.invFadeOut = this.fadeOut > 0 ? 1.0 / this.fadeOut : 1.0;
        this.a = a;
        this.b = b;
        this.c = c;
        this.d = d;
        this.e = e;
        this.f = f;
        this.limb = limb;
        this.frames = frames;
        this.exprRight = exprRight;
        this.exprUp = exprUp;
        this.exprForward = exprForward;
        this.exprYaw = exprYaw;
        this.exprPitch = exprPitch;
    }

    public byte kind() {
        return kind;
    }

    public boolean appliesTo(@Nullable EntityType type) {
        if (type == null) {
            return true;
        }
        return switch (kind) {
            case KIND_LIMB_KEYFRAMES -> type.equals(EntityTypes.ARMOR_STAND);
            default -> true;
        };
    }

    public void evaluate(ActionContext ctx, int elapsedTick, double[] rpnStack, float[] limbScratch) {
        if (elapsedTick < fromTick || elapsedTick >= toTick) {
            return;
        }
        int localTick = elapsedTick - fromTick;
        int remaining = toTick - elapsedTick;
        double env = 1.0;
        if (fadeIn > 0 && localTick < fadeIn) {
            env = localTick * invFadeIn;
        }
        if (fadeOut > 0 && remaining < fadeOut) {
            double outEnv = remaining * invFadeOut;
            if (outEnv < env) {
                env = outEnv;
            }
        }
        double p = localTick * invSpan;

        switch (kind) {
            case KIND_OFFSET -> {
                if (a != 0.0 || b != 0.0 || c != 0.0) {
                    ctx.addRenderOffset(a * env, b * env, c * env);
                }
                if (d != 0.0 || e != 0.0) {
                    ctx.addRotationOffset((float) (d * env), (float) (e * env));
                }
            }
            case KIND_HOP -> {
                // a=height, b=PI*bounces, c=forward, d=yawSpinDeg
                double arc = Math.abs(FastTrig.sin(p * b));
                ctx.addRenderOffset(0.0, a * arc, c * arc);
                if (d != 0.0) {
                    ctx.addRotationOffset((float) (p * d), 0.0f);
                }
            }
            case KIND_LUNGE -> {
                // a=right, b=height, c=forward, d=pitchPeak
                double arc = FastTrig.sin(p * Math.PI);
                ctx.addRenderOffset(a * arc, b * arc, c * arc);
                if (d != 0.0) {
                    ctx.addRotationOffset(0.0f, (float) (d * arc));
                }
            }
            case KIND_ORBIT -> {
                // a=radius, b=bobAmp, c=TAU*turns, d=faceTangentYawFactor (1=face dir, 0=none), e=verticalLift
                double theta = p * c;
                double r = a * env;
                ctx.addRenderOffset(FastTrig.cos(theta) * r, (e + b * FastTrig.sin(theta * 2.0)) * env, FastTrig.sin(theta) * r);
                if (d != 0.0) {
                    ctx.addRotationOffset((float) (p * 360.0 * d), 0.0f);
                }
            }
            case KIND_FIGURE_EIGHT -> {
                // a=width, b=bobAmp, c=depth, d=useTangentYaw (1 or 0)
                double theta = p * (Math.PI * 2.0);
                double x = FastTrig.sin(theta) * a * env;
                double y = FastTrig.sin(theta * 2.0) * b * env;
                double z = FastTrig.sin(theta * 2.0) * c * env;
                ctx.addRenderOffset(x, y, z);
                if (d != 0.0) {
                    double vx = FastTrig.cos(theta) * a;
                    double vz = FastTrig.cos(theta * 2.0) * c * 2.0;
                    ctx.addRotationOffset((float) (-Math.toDegrees(Math.atan2(vx, vz)) * env), 0.0f);
                }
            }
            case KIND_SPIN -> {
                // a=totalYawDeg, b=pitchPeakDeg, c=verticalLift
                double envRot = (fadeIn > 0 || fadeOut > 0) ? env : 1.0;
                ctx.addRotationOffset((float) (p * a), (float) (b * FastTrig.sin(p * Math.PI)));
                if (c != 0.0) {
                    ctx.addRenderOffset(0.0, c * envRot * FastTrig.sin(p * Math.PI), 0.0);
                }
            }
            case KIND_SWAY -> {
                // a=rightAmp, b=upAmp, c=forwardAmp, d=freqRadPerTick, e=yawAmp, f=pitchAmp
                double s = FastTrig.sin(localTick * d) * env;
                ctx.addRenderOffset(a * s, Math.abs(s) * b, c * s);
                if (e != 0.0 || f != 0.0) {
                    ctx.addRotationOffset((float) (e * s), (float) (f * FastTrig.cos(localTick * d) * env));
                }
            }
            case KIND_SHIVER -> {
                // a=ampX, b=ampY, c=ampZ, d=yawJitterDeg, e=pitchJitterDeg, f=divisor (ticks per alternation)
                int step = f > 1.0 ? (localTick / (int) f) : localTick;
                double sign = (step & 1) == 0 ? env : -env;
                if (a != 0.0 || b != 0.0 || c != 0.0) {
                    ctx.addRenderOffset(a * sign, Math.abs(b) * FastTrig.sin(p * Math.PI), c * sign);
                }
                if (d != 0.0 || e != 0.0) {
                    ctx.addRotationOffset((float) (d * sign), (float) (e * sign));
                }
            }
            case KIND_NOD_SHAKE -> {
                // a=yawAmp, b=pitchAmp, c=TAU*cycles, d=verticalBobAmp
                double wave = FastTrig.sin(p * c) * env;
                if (d != 0.0) {
                    ctx.addRenderOffset(0.0, Math.abs(wave) * d, 0.0);
                }
                ctx.addRotationOffset((float) (a * wave), (float) (b * wave));
            }
            case KIND_HELIX_ASCENT -> {
                // Expanding climbing corkscrew: a=maxRadius, b=peakHeight, c=TAU*turns, d=totalYawDeg, e=pitchPeakDeg
                double bell = FastTrig.sin(p * Math.PI);
                double theta = p * c;
                double r = a * bell * env;
                ctx.addRenderOffset(FastTrig.cos(theta) * r, b * bell, FastTrig.sin(theta) * r);
                ctx.addRotationOffset((float) (p * d), (float) (e * bell));
            }
            case KIND_SWOOP_DIVE -> {
                // Aerial U-dive: dips below hover plane while surging forward: a=dropDepth, b=forwardSurge, c=lateralSway, d=pitchAmp
                double theta = p * (Math.PI * 2.0);
                double dip = -a * (1.0 - FastTrig.cos(theta)) * 0.5 * env;
                double fwd = FastTrig.sin(theta) * b * env;
                double lat = FastTrig.sin(theta * 0.5) * c * env;
                ctx.addRenderOffset(lat, dip, fwd);
                ctx.addRotationOffset(0.0f, (float) (FastTrig.sin(theta) * d * env));
            }
            case KIND_BACKFLIP_ARC -> {
                // Parabolic jump with agile aerial twist + dramatic nose pitch: a=height, b=backKick, c=totalYawDeg, d=pitchAmp
                double arc = FastTrig.sin(p * Math.PI);
                double doubleWave = FastTrig.sin(p * (Math.PI * 2.0));
                ctx.addRenderOffset(0.0, a * arc, -b * doubleWave * env);
                ctx.addRotationOffset((float) (p * c), (float) (-d * doubleWave));
            }
            case KIND_ZIGZAG_DART -> {
                // Snappy lateral zig-zag dodge with bank: a=rightAmp, b=upArc, c=backPull, d=zigCycles*PI, e=yawBankDeg, f=pitchDeg
                double bell = FastTrig.sin(p * Math.PI);
                double zig = FastTrig.sin(p * d) * bell;
                ctx.addRenderOffset(a * zig, b * bell, c * bell);
                ctx.addRotationOffset((float) (e * zig), (float) (f * bell));
            }
            case KIND_SPRING_BOUNCE -> {
                // Damped multi-bounce oscillation: a=initialHeight, b=PI*bounces, c=decayRate, d=squashPitch
                double envelope = Math.exp(-c * p) * Math.max(0.0, 1.0 - p);
                double bounce = Math.abs(FastTrig.sin(p * b)) * envelope;
                ctx.addRenderOffset(0.0, a * bounce, 0.0);
                if (d != 0.0) {
                    ctx.addRotationOffset(0.0f, (float) (d * FastTrig.cos(p * b) * envelope));
                }
            }
            case KIND_KEYFRAMES -> {
                if (frames != null) {
                    KeyframeTrack.sampleEuler(frames, localTick, limbScratch);
                    ctx.addRenderOffset(limbScratch[0], limbScratch[1], limbScratch[2]);
                }
            }
            case KIND_LIMB_KEYFRAMES -> {
                if (limb != null && frames != null && (localTick & 1) == 0) {
                    KeyframeTrack.sampleEuler(frames, localTick, limbScratch);
                    ctx.setArmorStandLimb(limb, limbScratch[0], limbScratch[1], limbScratch[2]);
                }
            }
            case KIND_DISPLAY_GYRO -> {
                // a=pulseAmp, b=TAU*turns, c=pulseFreqMult, i/step=4 ticks
                if ((localTick & 3) == 0) {
                    if (EntityCapabilities.supportsDisplayTransform(ctx.pet().appearance().entityType())) {
                        double angle = p * b;
                        double half = angle * 0.5;
                        float baseScale = (float) ctx.pet().appearance().scale();
                        float pulse = baseScale * (1.0f + (float) (a * FastTrig.sin(p * c * (Math.PI * 2.0))));
                        ctx.setDisplayTransform(
                            pulse, pulse, pulse,
                            0.0f, (float) FastTrig.sin(half), 0.0f, (float) FastTrig.cos(half),
                            4
                        );
                    } else {
                        ctx.addRotationOffset((float) Math.toDegrees(p * b), 0.0f);
                    }
                }
            }
            case KIND_EXPR -> {
                double rx = exprRight != null ? exprRight.eval(localTick, p, env, rpnStack) : 0.0;
                double ry = exprUp != null ? exprUp.eval(localTick, p, env, rpnStack) : 0.0;
                double rz = exprForward != null ? exprForward.eval(localTick, p, env, rpnStack) : 0.0;
                if (rx != 0.0 || ry != 0.0 || rz != 0.0) {
                    ctx.addRenderOffset(rx, ry, rz);
                }
                double ryaw = exprYaw != null ? exprYaw.eval(localTick, p, env, rpnStack) : 0.0;
                double rpitch = exprPitch != null ? exprPitch.eval(localTick, p, env, rpnStack) : 0.0;
                if (ryaw != 0.0 || rpitch != 0.0) {
                    ctx.addRotationOffset((float) ryaw, (float) rpitch);
                }
            }
            default -> {
            }
        }
    }
}
