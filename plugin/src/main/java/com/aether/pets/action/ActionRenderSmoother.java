package com.aether.pets.action;

import com.aether.pets.api.action.PetAction;
import com.aether.pets.api.math.Rotation;
import org.jetbrains.annotations.Nullable;

/**
 * Zero-GC scalar smoother eliminating abrupt render-offset and rotation snaps when actions
 * start, transition across phases, complete, or get cancelled/preempted mid-flight.
 */
public final class ActionRenderSmoother {

    private static final double RECOVER_POS_DECAY = 0.62;
    private static final float RECOVER_ROT_DECAY = 0.60f;
    private static final double BLEND_IN_ALPHA = 0.40;
    private static final float BLEND_IN_ROT_ALPHA = 0.40f;

    private static final double STEP_JUMP_THRESHOLD = 0.16;
    private static final double CHASE_POS_ALPHA = 0.48;
    private static final float YAW_JUMP_THRESHOLD = 40.0f;
    private static final float CHASE_YAW_ALPHA = 0.42f;
    private static final float PITCH_JUMP_THRESHOLD = 15.0f;
    private static final float CHASE_PITCH_ALPHA = 0.45f;

    private static final double POS_EPS = 0.002;
    private static final float ROT_EPS = 0.4f;

    private double x;
    private double y;
    private double z;
    private float yaw;
    private float pitch;

    private @Nullable PetAction lastAction;
    private int blendInTicks;

    public void update(
        @Nullable PetAction activeAction,
        double targetX,
        double targetY,
        double targetZ,
        float targetYaw,
        float targetPitch
    ) {
        if (activeAction != lastAction) {
            if (activeAction != null) {
                blendInTicks = 6;
            }
            lastAction = activeAction;
        }

        if (activeAction == null) {
            x = Math.abs(x) < POS_EPS ? 0.0 : x * RECOVER_POS_DECAY;
            y = Math.abs(y) < POS_EPS ? 0.0 : y * RECOVER_POS_DECAY;
            z = Math.abs(z) < POS_EPS ? 0.0 : z * RECOVER_POS_DECAY;

            float normYaw = Rotation.normalizeAngle(yaw);
            yaw = Math.abs(normYaw) < ROT_EPS ? 0.0f : Rotation.normalizeAngle(normYaw * RECOVER_ROT_DECAY);
            pitch = Math.abs(pitch) < ROT_EPS ? 0.0f : pitch * RECOVER_ROT_DECAY;
            return;
        }

        float normTargetYaw = Rotation.normalizeAngle(targetYaw);
        double dx = targetX - x;
        double dy = targetY - y;
        double dz = targetZ - z;
        float dyaw = Rotation.angleDifference(yaw, normTargetYaw);
        float dpitch = targetPitch - pitch;

        if (blendInTicks > 0) {
            blendInTicks--;
            x += dx * BLEND_IN_ALPHA;
            y += dy * BLEND_IN_ALPHA;
            z += dz * BLEND_IN_ALPHA;
            yaw = Rotation.normalizeAngle(yaw + dyaw * BLEND_IN_ROT_ALPHA);
            pitch += dpitch * BLEND_IN_ROT_ALPHA;
            return;
        }

        x = Math.abs(dx) > STEP_JUMP_THRESHOLD ? x + dx * CHASE_POS_ALPHA : targetX;
        y = Math.abs(dy) > STEP_JUMP_THRESHOLD ? y + dy * CHASE_POS_ALPHA : targetY;
        z = Math.abs(dz) > STEP_JUMP_THRESHOLD ? z + dz * CHASE_POS_ALPHA : targetZ;
        yaw = Math.abs(dyaw) > YAW_JUMP_THRESHOLD
            ? Rotation.normalizeAngle(yaw + dyaw * CHASE_YAW_ALPHA)
            : normTargetYaw;
        pitch = Math.abs(dpitch) > PITCH_JUMP_THRESHOLD
            ? pitch + dpitch * CHASE_PITCH_ALPHA
            : targetPitch;
    }

    public double x() {
        return x;
    }

    public double y() {
        return y;
    }

    public double z() {
        return z;
    }

    public float yaw() {
        return yaw;
    }

    public float pitch() {
        return pitch;
    }

    public boolean isRecovering() {
        return x != 0.0 || y != 0.0 || z != 0.0 || yaw != 0.0f || pitch != 0.0f;
    }

    public void reset() {
        x = 0.0;
        y = 0.0;
        z = 0.0;
        yaw = 0.0f;
        pitch = 0.0f;
        lastAction = null;
        blendInTicks = 0;
    }
}
