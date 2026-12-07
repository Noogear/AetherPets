package com.aether.pets.navigation;

import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.navigation.TargetPoint;
import com.aether.pets.api.navigation.TargetProvider;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.runtime.OwnerStateChannel;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.Optional;

/**
 * Default {@link TargetProvider} tracking the pet owner's eye location and stationary duration.
 */
public final class OwnerTargetProvider implements TargetProvider {

    private static final double STATIONARY_EPSILON_SQ = 0.0004;

    private double lastOwnerX;
    private double lastOwnerY;
    private double lastOwnerZ;
    private boolean hasLastPos;
    private int stationaryTicks;
    private volatile int idleDelayTicks;

    public OwnerTargetProvider() {
        this(20);
    }

    public OwnerTargetProvider(int idleDelayTicks) {
        this.idleDelayTicks = Math.max(1, idleDelayTicks);
    }

    public int idleDelayTicks() {
        return idleDelayTicks;
    }

    public void setIdleDelayTicks(int idleDelayTicks) {
        this.idleDelayTicks = Math.max(1, idleDelayTicks);
    }

    @Override
    public Optional<TargetPoint> resolveTarget(ActivePet pet) {
        Player owner = pet.owner();
        if (owner == null || !owner.isOnline() || owner.isDead()) {
            return Optional.empty();
        }

        Location eye = owner.getEyeLocation();
        return Optional.of(updateStationaryAndBuild(
            eye.getWorld(), eye.getX(), eye.getY(), eye.getZ(), eye.getYaw(), eye.getPitch()
        ));
    }

    public TargetPoint resolveFromState(OwnerStateChannel.OwnerState state) {
        return updateStationaryAndBuild(
            state.world, state.eyeX, state.eyeY, state.eyeZ, state.yaw, state.pitch
        );
    }

    /**
     * Zero-allocation stationary tracker update directly from primitive coordinates.
     */
    public void updateStationary(double x, double y, double z) {
        if (hasLastPos) {
            double dx = x - lastOwnerX;
            double dy = y - lastOwnerY;
            double dz = z - lastOwnerZ;
            if (dx * dx + dy * dy + dz * dz <= STATIONARY_EPSILON_SQ) {
                stationaryTicks++;
            } else {
                stationaryTicks = 0;
            }
        } else {
            hasLastPos = true;
            stationaryTicks = 0;
        }
        lastOwnerX = x;
        lastOwnerY = y;
        lastOwnerZ = z;
    }

    private TargetPoint updateStationaryAndBuild(
        World world,
        double x,
        double y,
        double z,
        float yaw,
        float pitch
    ) {
        updateStationary(x, y, z);
        return new TargetPoint(world, new Vec3(x, y, z), yaw, pitch, stationaryTicks >= idleDelayTicks);
    }

    public int stationaryTicks() {
        return stationaryTicks;
    }

    public boolean isStationary() {
        return stationaryTicks >= idleDelayTicks;
    }
}
