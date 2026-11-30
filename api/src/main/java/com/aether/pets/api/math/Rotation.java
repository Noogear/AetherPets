package com.aether.pets.api.math;

/**
 * Lightweight yaw/pitch rotation pair in degrees.
 */
public record Rotation(float yaw, float pitch) {

    public static final Rotation ZERO = new Rotation(0.0f, 0.0f);

    public static float normalizeAngle(float angle) {
        float wrapped = angle % 360.0f;
        if (wrapped >= 180.0f) {
            wrapped -= 360.0f;
        }
        if (wrapped < -180.0f) {
            wrapped += 360.0f;
        }
        return wrapped;
    }

    public static float angleDifference(float from, float to) {
        return normalizeAngle(to - from);
    }
}
