package com.aether.pets.api.math;

/**
 * Per-tick render transform accumulator used by actions without mutating physics state.
 */
public record Transform(
    Vec3 offset,
    float yawOffset,
    float pitchOffset,
    float scaleMultiplier
) {
    public static final Transform IDENTITY = new Transform(Vec3.ZERO, 0.0f, 0.0f, 1.0f);
}
