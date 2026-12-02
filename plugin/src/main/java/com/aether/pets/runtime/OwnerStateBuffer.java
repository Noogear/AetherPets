package com.aether.pets.runtime;

import com.aether.pets.api.math.Vec3;
import com.aether.pets.navigation.PassabilityGrid;
import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Wait-free triple-buffered state exchange between an owner's Folia EntityScheduler (single writer)
 * and the pet's dedicated async {@link com.aether.runtime.loop.ShardedEventLoop} (single reader), carrying position, orientation,
 * 27-bit passability mask, continuous pose bitmask, and atomic owner impulse bits.
 */
public final class OwnerStateBuffer {

    // Continuous owner state bitmask (sampled on EntityScheduler)
    public static final int FLAG_SNEAKING = 1;
    public static final int FLAG_SPRINTING = 1 << 1;
    public static final int FLAG_SWIMMING = 1 << 2;
    public static final int FLAG_GLIDING = 1 << 3;
    public static final int FLAG_SLEEPING = 1 << 4;
    public static final int FLAG_HAND_RAISED = 1 << 5;
    public static final int FLAG_RIDING = 1 << 6;
    public static final int FLAG_AIRBORNE = 1 << 7;

    // Transient impulse bits (emitted from PacketEvents Netty / Bukkit listeners)
    public static final int PULSE_SWING = 1;
    public static final int PULSE_ATTACK = 1 << 1;
    public static final int PULSE_HURT = 1 << 2;
    public static final int PULSE_CONSUME = 1 << 3;
    public static final int PULSE_JUMP = 1 << 4;

    private final OwnerState[] slots = {
        new OwnerState(),
        new OwnerState(),
        new OwnerState()
    };
    private final AtomicInteger middleSlot = new AtomicInteger(1);
    private final AtomicBoolean hasFreshData = new AtomicBoolean(false);
    private final AtomicInteger pendingPulses = new AtomicInteger(0);
    private final Location reusableLocation = new Location(null, 0.0, 0.0, 0.0);

    private int writeIndex = 0;
    private int readIndex = 2;
    private boolean readerInitialized;

    public Location reusableLocation() {
        return reusableLocation;
    }

    public void emitPulse(int pulseBit) {
        pendingPulses.getAndAccumulate(pulseBit, (cur, bit) -> cur | bit);
    }

    public int drainPulses() {
        return pendingPulses.getAndSet(0);
    }

    /**
     * Writer-thread only: returns the exclusive back slot for mutating primitives in place.
     */
    public OwnerState beginWrite() {
        return slots[writeIndex];
    }

    /**
     * Writer-thread only: atomically publishes the completed write slot as the latest front state.
     */
    public void commitWrite() {
        writeIndex = middleSlot.getAndSet(writeIndex);
        hasFreshData.set(true);
    }

    /**
     * Reader-thread only: swaps in the newest published state if available, otherwise returns the
     * last acquired slot (or {@code null} before the first write completes).
     */
    public @Nullable OwnerState acquireLatest() {
        if (hasFreshData.compareAndSet(true, false)) {
            readIndex = middleSlot.getAndSet(readIndex);
            readerInitialized = true;
        }
        return readerInitialized ? slots[readIndex] : null;
    }

    /**
     * Mutable primitive state container that implements {@link PassabilityGrid} directly on its
     * 27-bit voxel mask without allocating wrapper objects.
     */
    public static final class OwnerState implements PassabilityGrid {
        public World world;
        public UUID worldId;
        public double eyeX;
        public double eyeY;
        public double eyeZ;
        public float yaw;
        public float pitch;
        public boolean hidden;
        public boolean alive;
        public int stateFlags;
        public int maskBaseX;
        public int maskBaseY;
        public int maskBaseZ;
        public int mask27 = VoxelPassabilityMask.ALL_PASSABLE_MASK;

        @Override
        public boolean isPassable(int x, int y, int z) {
            return VoxelPassabilityMask.testBit(maskBaseX, maskBaseY, maskBaseZ, mask27, x, y, z);
        }

        public Vec3 eyePosition() {
            return new Vec3(eyeX, eyeY, eyeZ);
        }
    }
}
