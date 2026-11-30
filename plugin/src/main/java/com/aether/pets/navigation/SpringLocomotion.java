package com.aether.pets.navigation;

import com.aether.pets.api.math.Rotation;
import com.aether.pets.api.math.Vec3;
import com.aether.common.math.FastTrig;

/**
 * Critically damped spring-damper physics solver storing primitive scalars to eliminate
 * per-tick {@link Vec3} allocations inside the hot simulation loop while keeping render-layer
 * bobbing strictly separated from {@link #physicsPosition()}.
 */
public final class SpringLocomotion {

    private static final double DT = 0.05; // 1 tick = 50ms

    private final double stiffness;
    private final double damping;
    private final double maxSpeed;
    private final double maxSpeedSq;
    private final double bobbingAmplitude;
    private final double bobbingFrequency;

    private volatile double px;
    private volatile double py;
    private volatile double pz;
    private double vx;
    private double vy;
    private double vz;
    private float yaw;
    private float pitch;
    private double bobbingFactor = 1.0;

    public SpringLocomotion(
        Vec3 initialPosition,
        double stiffness,
        double damping,
        double maxSpeed,
        double bobbingAmplitude,
        double bobbingFrequency
    ) {
        this.px = initialPosition.x();
        this.py = initialPosition.y();
        this.pz = initialPosition.z();
        this.stiffness = stiffness;
        this.damping = damping;
        this.maxSpeed = maxSpeed;
        this.maxSpeedSq = maxSpeed * maxSpeed;
        this.bobbingAmplitude = bobbingAmplitude;
        this.bobbingFrequency = bobbingFrequency;
    }

    public double physicsX() {
        return px;
    }

    public double physicsY() {
        return py;
    }

    public double physicsZ() {
        return pz;
    }

    public Vec3 physicsPosition() {
        return new Vec3(px, py, pz);
    }

    public Vec3 velocity() {
        return new Vec3(vx, vy, vz);
    }

    public double velocityLengthSquared() {
        return vx * vx + vy * vy + vz * vz;
    }

    public float yaw() {
        return yaw;
    }

    public float pitch() {
        return pitch;
    }

    public void snapTo(Vec3 pos, float yaw, float pitch) {
        snapTo(pos.x(), pos.y(), pos.z(), yaw, pitch);
    }

    public void snapTo(double x, double y, double z, float yaw, float pitch) {
        this.px = x;
        this.py = y;
        this.pz = z;
        this.vx = 0.0;
        this.vy = 0.0;
        this.vz = 0.0;
        this.yaw = yaw;
        this.pitch = clampPitch(pitch);
    }

    public void step(Vec3 desiredTarget, Vec3 steeringForce, float desiredYaw, float desiredPitch) {
        step(
            desiredTarget.x(), desiredTarget.y(), desiredTarget.z(),
            steeringForce.x(), steeringForce.y(), steeringForce.z(),
            desiredYaw, desiredPitch
        );
    }

    /**
     * Zero-allocation primitive integration advancing physics by one 50ms tick.
     */
    public void step(
        double targetX, double targetY, double targetZ,
        double steerX, double steerY, double steerZ,
        float desiredYaw, float desiredPitch
    ) {
        double dx = targetX - px;
        double dy = targetY - py;
        double dz = targetZ - pz;
        double distSq = dx * dx + dy * dy + dz * dz;
        double velSq = vx * vx + vy * vy + vz * vz;
        double steerSq = steerX * steerX + steerY * steerY + steerZ * steerZ;

        if (distSq < 1.0e-5 && velSq < 1.0e-5 && steerSq < 1.0e-5) {
            vx = 0.0;
            vy = 0.0;
            vz = 0.0;
        } else {
            double ax = dx * stiffness + steerX - vx * damping;
            double ay = dy * stiffness + steerY - vy * damping;
            double az = dz * stiffness + steerZ - vz * damping;

            double nvx = vx + ax * DT;
            double nvy = vy + ay * DT;
            double nvz = vz + az * DT;
            double newVelSq = nvx * nvx + nvy * nvy + nvz * nvz;
            if (newVelSq > maxSpeedSq && newVelSq > 1.0e-12) {
                double scale = maxSpeed / Math.sqrt(newVelSq);
                nvx *= scale;
                nvy *= scale;
                nvz *= scale;
            }
            vx = nvx;
            vy = nvy;
            vz = nvz;
            px += nvx * DT;
            py += nvy * DT;
            pz += nvz * DT;
        }

        float yawDiff = Rotation.angleDifference(this.yaw, desiredYaw);
        this.yaw = Rotation.normalizeAngle(this.yaw + yawDiff * 0.35f);

        float clampedTargetPitch = clampPitch(desiredPitch);
        float pitchDiff = clampedTargetPitch - this.pitch;
        this.pitch = clampPitch(this.pitch + pitchDiff * 0.35f);
    }

    public void computeRenderPosition(long tick, int phaseSeed, Vec3 actionRenderOffset, double[] outXyz) {
        computeRenderPosition(tick, phaseSeed, actionRenderOffset.x(), actionRenderOffset.y(), actionRenderOffset.z(), false, outXyz);
    }

    public void computeRenderPosition(long tick, int phaseSeed, double offX, double offY, double offZ, double[] outXyz) {
        computeRenderPosition(tick, phaseSeed, offX, offY, offZ, false, outXyz);
    }

    public void computeRenderPosition(
        long tick,
        int phaseSeed,
        double offX,
        double offY,
        double offZ,
        boolean suppressBobbing,
        double[] outXyz
    ) {
        if (suppressBobbing) {
            bobbingFactor = Math.max(0.0, bobbingFactor - 0.2);
        } else {
            bobbingFactor = Math.min(1.0, bobbingFactor + 0.2);
        }
        double bobbingY = bobbingAmplitude * bobbingFactor * FastTrig.sin(bobbingFrequency * (tick + phaseSeed));
        outXyz[0] = px + offX;
        outXyz[1] = py + bobbingY + offY;
        outXyz[2] = pz + offZ;
    }

    public double currentBobbingFactor() {
        return bobbingFactor;
    }

    public Vec3 renderPosition(long tick, int phaseSeed, Vec3 actionRenderOffset) {
        double bobbingY = bobbingAmplitude * FastTrig.sin(bobbingFrequency * (tick + phaseSeed));
        return new Vec3(
            px + actionRenderOffset.x(),
            py + bobbingY + actionRenderOffset.y(),
            pz + actionRenderOffset.z()
        );
    }

    public static float computeYawTo(double fromX, double fromZ, double toX, double toZ) {
        double dx = toX - fromX;
        double dz = toZ - fromZ;
        if (dx * dx + dz * dz < 1.0e-6) {
            return 0.0f;
        }
        return (float) -Math.toDegrees(Math.atan2(dx, dz));
    }

    public static float computePitchTo(
        double fromX, double fromY, double fromZ,
        double toX, double toY, double toZ
    ) {
        double dx = toX - fromX;
        double dy = toY - fromY;
        double dz = toZ - fromZ;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        if (horiz < 1.0e-6) {
            return dy >= 0 ? -60.0f : 60.0f;
        }
        return clampPitch((float) Math.toDegrees(Math.atan2(-dy, horiz)));
    }

    private static float clampPitch(float pitch) {
        return Math.max(-60.0f, Math.min(60.0f, pitch));
    }
}
