package com.aetherpets.reaction;

import com.aetherpets.api.math.Rotation;

/**
 * Zero-allocation head-gesture recognizer running on {@code PetEventLoop} that detects rapid
 * owner head nodding (pitch oscillation) and head shaking (yaw oscillation) without extra events.
 */
public final class OwnerGestureDetector {

    public enum Gesture {
        NONE,
        NOD,
        SHAKE
    }

    private static final float PITCH_THRESHOLD = 10.0f;
    private static final float YAW_THRESHOLD = 18.0f;
    private static final int WINDOW_TICKS = 18;
    private static final int COOLDOWN_TICKS = 50;

    private boolean initialized;
    private float anchorPitch;
    private float anchorYaw;
    private int pitchDir;
    private int yawDir;
    private int pitchReversals;
    private int yawReversals;
    private int pitchWindowAge;
    private int yawWindowAge;
    private int cooldownRemaining;

    public Gesture sample(float yaw, float pitch) {
        if (!initialized) {
            initialized = true;
            anchorYaw = yaw;
            anchorPitch = pitch;
            return Gesture.NONE;
        }

        if (cooldownRemaining > 0) {
            cooldownRemaining--;
            anchorYaw = yaw;
            anchorPitch = pitch;
            return Gesture.NONE;
        }

        pitchWindowAge++;
        if (pitchWindowAge > WINDOW_TICKS) {
            pitchReversals = 0;
            pitchDir = 0;
            anchorPitch = pitch;
            pitchWindowAge = 0;
        }

        yawWindowAge++;
        if (yawWindowAge > WINDOW_TICKS) {
            yawReversals = 0;
            yawDir = 0;
            anchorYaw = yaw;
            yawWindowAge = 0;
        }

        float pitchDelta = pitch - anchorPitch;
        if (Math.abs(pitchDelta) >= PITCH_THRESHOLD) {
            int newDir = pitchDelta > 0.0f ? 1 : -1;
            if (pitchDir != 0 && newDir != pitchDir) {
                pitchReversals++;
                if (pitchReversals >= 2) {
                    resetAfterTrigger(yaw, pitch);
                    return Gesture.NOD;
                }
            }
            pitchDir = newDir;
            anchorPitch = pitch;
            pitchWindowAge = 0;
        }

        float yawDelta = Rotation.angleDifference(anchorYaw, yaw);
        if (Math.abs(yawDelta) >= YAW_THRESHOLD) {
            int newDir = yawDelta > 0.0f ? 1 : -1;
            if (yawDir != 0 && newDir != yawDir) {
                yawReversals++;
                if (yawReversals >= 2) {
                    resetAfterTrigger(yaw, pitch);
                    return Gesture.SHAKE;
                }
            }
            yawDir = newDir;
            anchorYaw = yaw;
            yawWindowAge = 0;
        }

        return Gesture.NONE;
    }

    private void resetAfterTrigger(float yaw, float pitch) {
        pitchReversals = 0;
        yawReversals = 0;
        pitchDir = 0;
        yawDir = 0;
        pitchWindowAge = 0;
        yawWindowAge = 0;
        anchorYaw = yaw;
        anchorPitch = pitch;
        cooldownRemaining = COOLDOWN_TICKS;
    }
}
