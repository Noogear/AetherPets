package com.aether.pets.navigation;

import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.navigation.FormationOffset;
import com.aether.pets.api.navigation.PetNavigator;
import com.aether.pets.api.navigation.TargetPoint;
import com.aether.pets.api.navigation.TargetProvider;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.config.MainConfig;
import com.aether.pets.runtime.OwnerStateBuffer;
import com.aether.common.math.FastTrig;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;

/**
 * Zero-GC per-pet floating navigation runtime supporting comfort-radius hover and yaw-locked shoulder
 * follow formations, eye-height vertical alignment, critically damped spring physics,
 * 27-bit voxel avoidance, and bounded 3D A* fallback.
 */
public final class FloatingNavigatorImpl implements PetNavigator {

    private static final double OWNER_MOVE_YAW_THRESHOLD_SQ = 0.06 * 0.06;

    private final OwnerTargetProvider defaultProvider;
    private final FormationOffset formation;
    private final SpringLocomotion locomotion;
    private final MainConfig.FollowMode followMode;
    private final double comfortRadiusSq;
    private final double stopRadius;
    private final double personalRadiusSq;
    private final double teleportDistanceSq;
    private final double avoidanceStrength;

    private final Queue<Vec3> waypoints = new ArrayDeque<>();
    private final double[] avoidanceScratch = new double[3];
    private final double[] offsetScratch = new double[3];

    private TargetProvider activeProvider;
    private double previousDistSq = Double.MAX_VALUE;
    private int stuckTicks;
    private int astarCooldown;

    private boolean hasComfortAnchor;
    private double comfortAnchorX;
    private double comfortAnchorZ;
    private boolean inComfortIdle;

    private boolean hasLockedShoulderYaw;
    private float lockedShoulderYaw;
    private double lastMoveOwnerX;
    private double lastMoveOwnerZ;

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
        this(
            initialPos,
            formation,
            MainConfig.FollowMode.COMFORT_HOVER,
            2.2,
            1.5,
            stiffness,
            damping,
            maxSpeed,
            bobbingAmplitude,
            bobbingFrequency,
            teleportDistance,
            avoidanceStrength
        );
    }

    public FloatingNavigatorImpl(
        Vec3 initialPos,
        FormationOffset formation,
        MainConfig.FollowMode followMode,
        double comfortRadius,
        double stopRadius,
        double stiffness,
        double damping,
        double maxSpeed,
        double bobbingAmplitude,
        double bobbingFrequency,
        double teleportDistance,
        double avoidanceStrength
    ) {
        this(
            initialPos, formation, followMode, comfortRadius, stopRadius,
            stiffness, damping, maxSpeed, bobbingAmplitude, bobbingFrequency,
            teleportDistance, avoidanceStrength, 0.85, 20
        );
    }

    public FloatingNavigatorImpl(
        Vec3 initialPos,
        FormationOffset formation,
        MainConfig.FollowMode followMode,
        double comfortRadius,
        double stopRadius,
        double stiffness,
        double damping,
        double maxSpeed,
        double bobbingAmplitude,
        double bobbingFrequency,
        double teleportDistance,
        double avoidanceStrength,
        double personalRadius,
        int idleDelayTicks
    ) {
        this.defaultProvider = new OwnerTargetProvider(idleDelayTicks);
        this.formation = formation;
        this.followMode = followMode != null ? followMode : MainConfig.FollowMode.COMFORT_HOVER;
        double effectiveComfort = Math.max(1.0, comfortRadius);
        this.comfortRadiusSq = effectiveComfort * effectiveComfort;
        this.stopRadius = Math.max(0.8, Math.min(stopRadius, effectiveComfort));
        double effectivePersonal = Math.max(0.2, personalRadius);
        this.personalRadiusSq = effectivePersonal * effectivePersonal;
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
     * Lock-free asynchronous navigation step driven by {@link com.aether.runtime.loop.ShardedEventLoop}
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
        double desiredX;
        double desiredY;
        double desiredZ;

        double curX = locomotion.physicsX();
        double curY = locomotion.physicsY();
        double curZ = locomotion.physicsZ();
        var def = pet.definition();
        var appearance = pet.appearance();
        double petEyeHeight = appearance != null ? appearance.eyeHeight() * appearance.scale() : 0.4;
        double defHeightOffset = def != null ? def.heightOffset() : 0.0;

        boolean defaultOwnerMode = (activeProvider == defaultProvider);
        this.inComfortIdle = false;

        if (defaultOwnerMode) {
            defaultProvider.updateStationary(state.eyeX, state.eyeY, state.eyeZ);
            targetWorld = state.world;
            targetX = state.eyeX;
            targetY = state.eyeY;
            targetZ = state.eyeZ;

            double eyeAlignedY = Math.max(state.eyeY - 1.55, state.eyeY + defHeightOffset + 0.15 - petEyeHeight);

            if (followMode == MainConfig.FollowMode.COMFORT_HOVER) {
                double hx = curX - targetX;
                double hz = curZ - targetZ;
                double horizDistSq = hx * hx + hz * hz;
                if (horizDistSq > comfortRadiusSq) {
                    hasComfortAnchor = false;
                    double inv = stopRadius / Math.sqrt(horizDistSq);
                    desiredX = targetX + hx * inv;
                    desiredZ = targetZ + hz * inv;
                } else if (horizDistSq < personalRadiusSq) {
                    hasComfortAnchor = false;
                    if (horizDistSq > 1.0e-4) {
                        double inv = stopRadius / Math.sqrt(horizDistSq);
                        desiredX = targetX + hx * inv;
                        desiredZ = targetZ + hz * inv;
                    } else {
                        // Step gently to the side of current facing rather than behind owner's back
                        double yawRad = Math.toRadians(state.yaw);
                        desiredX = targetX - FastTrig.cos(yawRad) * stopRadius;
                        desiredZ = targetZ - FastTrig.sin(yawRad) * stopRadius;
                    }
                } else {
                    if (!hasComfortAnchor) {
                        comfortAnchorX = curX;
                        comfortAnchorZ = curZ;
                        hasComfortAnchor = true;
                    }
                    desiredX = comfortAnchorX;
                    desiredZ = comfortAnchorZ;
                }
                desiredY = eyeAlignedY;
                inComfortIdle = hasComfortAnchor
                    && Math.abs(curY - desiredY) < 0.2
                    && locomotion.velocityLengthSquared() < 0.01;
            } else if (formation instanceof ShoulderOffsetFormation shoulder) {
                // Only update shoulder anchor yaw when the owner physically walks so camera spins never swing the pet
                if (!hasLockedShoulderYaw) {
                    lockedShoulderYaw = state.yaw;
                    lastMoveOwnerX = targetX;
                    lastMoveOwnerZ = targetZ;
                    hasLockedShoulderYaw = true;
                } else {
                    double omx = targetX - lastMoveOwnerX;
                    double omz = targetZ - lastMoveOwnerZ;
                    if (omx * omx + omz * omz > OWNER_MOVE_YAW_THRESHOLD_SQ) {
                        lockedShoulderYaw = state.yaw;
                        lastMoveOwnerX = targetX;
                        lastMoveOwnerZ = targetZ;
                    }
                }
                shoulder.computeOffsetInto(
                    lockedShoulderYaw,
                    defHeightOffset,
                    def != null ? def.shoulderOffset() : null,
                    offsetScratch
                );
                desiredX = targetX + offsetScratch[0];
                desiredY = Math.max(state.eyeY - 1.55, eyeAlignedY + (offsetScratch[1] - defHeightOffset - 0.35));
                desiredZ = targetZ + offsetScratch[2];
            } else {
                TargetPoint targetPoint = defaultProvider.resolveFromState(state);
                Vec3 offset = formation.computeOffset(targetPoint, pet);
                desiredX = targetX + offset.x();
                desiredY = Math.max(state.eyeY - 1.55, eyeAlignedY + (offset.y() - defHeightOffset));
                desiredZ = targetZ + offset.z();
            }
        } else {
            TargetPoint targetPoint = activeProvider.resolveTarget(pet)
                .orElseGet(() -> defaultProvider.resolveFromState(state));

            targetWorld = targetPoint.world();
            if (targetWorld == null) {
                return false;
            }
            targetX = targetPoint.position().x();
            targetY = targetPoint.position().y();
            targetZ = targetPoint.position().z();
            Vec3 offset = formation.computeOffset(targetPoint, pet);
            desiredX = targetX + offset.x();
            desiredY = targetY + offset.y();
            desiredZ = targetZ + offset.z();
        }

        this.lastWorld = targetWorld;
        double dtx = curX - desiredX;
        double dty = curY - desiredY;
        double dtz = curZ - desiredZ;
        double distToDesiredSq = dtx * dtx + dty * dty + dtz * dtz;

        if (!targetWorld.equals(pet.world()) || distToDesiredSq > teleportDistanceSq) {
            hasComfortAnchor = false;
            inComfortIdle = false;
            Vec3 desiredVec = new Vec3(desiredX, desiredY, desiredZ);
            Vec3 safePos = findSafeSpiralPoint(state, desiredVec, state.eyePosition());
            float snapYaw = SpringLocomotion.computeYawTo(safePos.x(), safePos.z(), targetX, targetZ);
            locomotion.snapTo(safePos.x(), safePos.y(), safePos.z(), snapYaw, 0.0f);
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

        boolean skipProbing = inComfortIdle
            || (distToDesiredSq < 0.25 && locomotion.velocityLengthSquared() < 1.0e-4);
        if (skipProbing) {
            avoidanceScratch[0] = 0.0;
            avoidanceScratch[1] = 0.0;
            avoidanceScratch[2] = 0.0;
        } else {
            RaycastObstacleAvoidance.computeAvoidanceForce(
                state, curX, curY, curZ, 0.55, avoidanceStrength, avoidanceScratch
            );
        }

        double lookTargetX = targetX;
        double lookTargetY = targetY;
        double lookTargetZ = targetZ;
        if (!waypoints.isEmpty()) {
            Vec3 wp = waypoints.peek();
            lookTargetX = wp.x();
            lookTargetY = wp.y() + petEyeHeight;
            lookTargetZ = wp.z();
        }

        double ldx = lookTargetX - curX;
        double ldz = lookTargetZ - curZ;
        float lookYaw = (ldx * ldx + ldz * ldz) > 0.0625
            ? SpringLocomotion.computeYawTo(curX, curZ, lookTargetX, lookTargetZ)
            : locomotion.yaw();
        float lookPitch = (ldx * ldx + ldz * ldz) > 0.0625
            ? SpringLocomotion.computePitchTo(curX, curY + petEyeHeight, curZ, lookTargetX, lookTargetY, lookTargetZ)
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
