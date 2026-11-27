package com.aetherpets.navigation;

import com.aetherpets.api.math.Vec3;
import com.aetherpets.api.navigation.FormationOffset;
import com.aetherpets.api.navigation.PetNavigator;
import com.aetherpets.api.navigation.TargetPoint;
import com.aetherpets.api.navigation.TargetProvider;
import com.aetherpets.api.pet.ActivePet;
import com.aetherpets.runtime.OwnerStateBuffer;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;

/**
 * Zero-GC per-pet floating navigation runtime combining shoulder formations, primitive
 * critically damped spring physics, 27-bit voxel avoidance, and bounded 3D A* fallback.
 */
public final class FloatingNavigatorImpl implements PetNavigator {

    private final OwnerTargetProvider defaultProvider = new OwnerTargetProvider();
    private final FormationOffset formation;
    private final SpringLocomotion locomotion;
    private final double teleportDistanceSq;
    private final double avoidanceStrength;

    private final Queue<Vec3> waypoints = new ArrayDeque<>();
    private final double[] avoidanceScratch = new double[3];
    private final double[] offsetScratch = new double[3];

    private TargetProvider activeProvider;
    private double previousDistSq = Double.MAX_VALUE;
    private int stuckTicks;
    private int astarCooldown;

    private @Nullable World lastWorld;
    private boolean lastTeleported;

    public FloatingNavigatorImpl(
        Vec3 initialPos,
        FormationOffset formation,
        double stiffness,
        double damping,
        double maxSpeed,
        double bobbingAmplitude,
        double bobbingFrequency,
        double teleportDistance,
        double avoidanceStrength
    ) {
        this.formation = formation;
        this.locomotion = new SpringLocomotion(
            initialPos, stiffness, damping, maxSpeed, bobbingAmplitude, bobbingFrequency
        );
        this.teleportDistanceSq = teleportDistance * teleportDistance;
        this.avoidanceStrength = avoidanceStrength;
        this.activeProvider = defaultProvider;
    }

    public SpringLocomotion locomotion() {
        return locomotion;
    }

    @Override
    public TargetProvider getTargetProvider() {
        return activeProvider;
    }

    @Override
    public void setTargetProvider(TargetProvider provider) {
        this.activeProvider = provider == null ? defaultProvider : provider;
        waypoints.clear();
    }

    @Override
    public void resetToDefaultTarget() {
        this.activeProvider = defaultProvider;
        waypoints.clear();
    }

    @Override
    public Vec3 getCurrentVelocity() {
        return locomotion.velocity();
    }

    @Override
    public boolean isStuck() {
        return stuckTicks >= 10;
    }

    @Override
    public boolean isOwnerStationary() {
        return defaultProvider.isStationary();
    }

    @Override
    public int getOwnerStationaryTicks() {
        return defaultProvider.stationaryTicks();
    }

    public @Nullable World lastWorld() {
        return lastWorld;
    }

    public boolean lastTeleported() {
        return lastTeleported;
    }

    /**
     * Lock-free asynchronous navigation step driven by {@link com.aetherpets.runtime.PetEventLoop}
     * using pre-sampled triple-buffered {@link OwnerStateBuffer.OwnerState}.
     */
    public boolean tickAsync(
        ActivePet pet,
        OwnerStateBuffer.OwnerState state,
        boolean movementBlockedByAction
    ) {
        if (state == null || !state.alive || state.world == null) {
            return false;
        }

        World targetWorld;
        double targetX;
        double targetY;
        double targetZ;
        float targetYaw;
        double desiredX;
        double desiredY;
        double desiredZ;

        if (activeProvider == defaultProvider && formation instanceof ShoulderOffsetFormation shoulder) {
            defaultProvider.updateStationary(state.eyeX, state.eyeY, state.eyeZ);
            targetWorld = state.world;
            targetX = state.eyeX;
            targetY = state.eyeY;
            targetZ = state.eyeZ;
            targetYaw = state.yaw;
            var def = pet.definition();
            shoulder.computeOffsetInto(
                targetYaw,
                def != null ? def.heightOffset() : 0.0,
                def != null ? def.shoulderOffset() : null,
                offsetScratch
            );
            desiredX = targetX + offsetScratch[0];
            desiredY = targetY + offsetScratch[1];
            desiredZ = targetZ + offsetScratch[2];
        } else {
            TargetPoint targetPoint = activeProvider == defaultProvider
                ? defaultProvider.resolveFromState(state)
                : activeProvider.resolveTarget(pet).orElseGet(() -> defaultProvider.resolveFromState(state));

            targetWorld = targetPoint.world();
            if (targetWorld == null) {
                return false;
            }
            targetX = targetPoint.position().x();
            targetY = targetPoint.position().y();
            targetZ = targetPoint.position().z();
            targetYaw = targetPoint.yaw();
            Vec3 offset = formation.computeOffset(targetPoint, pet);
            desiredX = targetX + offset.x();
            desiredY = targetY + offset.y();
            desiredZ = targetZ + offset.z();
        }

        this.lastWorld = targetWorld;
        double curX = locomotion.physicsX();
        double curY = locomotion.physicsY();
        double curZ = locomotion.physicsZ();
        double dtx = curX - desiredX;
        double dty = curY - desiredY;
        double dtz = curZ - desiredZ;
        double distToDesiredSq = dtx * dtx + dty * dty + dtz * dtz;

        if (!targetWorld.equals(pet.world()) || distToDesiredSq > teleportDistanceSq) {
            Vec3 desiredVec = new Vec3(desiredX, desiredY, desiredZ);
            Vec3 safePos = findSafeSpiralPoint(state, desiredVec, state.eyePosition());
            locomotion.snapTo(safePos.x(), safePos.y(), safePos.z(), targetYaw, 0.0f);
            waypoints.clear();
            stuckTicks = 0;
            this.lastTeleported = true;
            return true;
        }

        this.lastTeleported = false;
        if (movementBlockedByAction) {
            return true;
        }

        if (astarCooldown > 0) {
            astarCooldown--;
        }

        if (distToDesiredSq > 4.0 && distToDesiredSq >= previousDistSq - 0.01) {
            stuckTicks++;
        } else {
            stuckTicks = 0;
        }
        previousDistSq = distToDesiredSq;

        if (stuckTicks >= 10
            && astarCooldown == 0) {
            Vec3 curVec = new Vec3(curX, curY, curZ);
            Vec3 desiredVec = new Vec3(desiredX, desiredY, desiredZ);
            if (!RaycastObstacleAvoidance.hasLineOfSight(state, curVec, desiredVec)) {
                List<Vec3> path = BoundedAStar3D.findPath(
                    state,
                    curVec,
                    desiredVec,
                    BoundedAStar3D.DEFAULT_MAX_NODES
                );
                waypoints.clear();
                waypoints.addAll(path);
                astarCooldown = 15;
            }
        }

        double steerX = desiredX;
        double steerY = desiredY;
        double steerZ = desiredZ;
        if (!waypoints.isEmpty()) {
            Vec3 wp = waypoints.peek();
            double wx = curX - wp.x();
            double wy = curY - wp.y();
            double wz = curZ - wp.z();
            if (wx * wx + wy * wy + wz * wz < 0.8) {
                waypoints.poll();
            }
            if (!waypoints.isEmpty()) {
                Vec3 nextWp = waypoints.peek();
                steerX = nextWp.x();
                steerY = nextWp.y();
                steerZ = nextWp.z();
            }
        }

        boolean skipProbing = distToDesiredSq < 0.25 && locomotion.velocityLengthSquared() < 1.0e-4;
        if (skipProbing) {
            avoidanceScratch[0] = 0.0;
            avoidanceScratch[1] = 0.0;
            avoidanceScratch[2] = 0.0;
        } else {
            RaycastObstacleAvoidance.computeAvoidanceForce(
                state, curX, curY, curZ, 0.55, avoidanceStrength, avoidanceScratch
            );
        }

        float lookYaw = distToDesiredSq > 1.5
            ? SpringLocomotion.computeYawTo(curX, curZ, targetX, targetZ)
            : targetYaw;
        float lookPitch = distToDesiredSq > 1.5
            ? SpringLocomotion.computePitchTo(curX, curY, curZ, targetX, targetY, targetZ)
            : 0.0f;

        locomotion.step(
            steerX, steerY, steerZ,
            avoidanceScratch[0], avoidanceScratch[1], avoidanceScratch[2],
            lookYaw, lookPitch
        );
        return true;
    }

    private Vec3 findSafeSpiralPoint(PassabilityGrid grid, Vec3 anchor, @Nullable Vec3 fallback) {
        if (grid.isPointPassable(anchor)) {
            return anchor;
        }
        for (int dy = 0; dy <= 2; dy++) {
            for (int r = 1; r <= 3; r++) {
                for (int dx = -r; dx <= r; dx++) {
                    for (int dz = -r; dz <= r; dz++) {
                        Vec3 candidate = anchor.add(dx, dy, dz);
                        if (grid.isPointPassable(candidate)) {
                            return candidate;
                        }
                    }
                }
            }
        }
        return fallback != null ? fallback : anchor;
    }
}
