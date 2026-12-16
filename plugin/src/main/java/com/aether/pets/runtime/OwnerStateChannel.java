package com.aether.pets.runtime;

import com.aether.math.spatial.Vec3;
import com.aether.pets.navigation.PassabilityGrid;
import com.aether.runtime.spatial.HighFreqPoseChannel;
import com.aether.runtime.spatial.PlayerPose;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

public final class OwnerStateChannel {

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

    public record VoxelSnapshot(UUID worldId, int x, int y, int z, int mask) {
        public boolean matches(UUID world, int x, int y, int z) {
            return worldId.equals(world) && this.x == x && this.y == y && this.z == z;
        }
    }

    private final AtomicInteger stateFlags = new AtomicInteger();
    private final AtomicInteger pendingPulses = new AtomicInteger();
    private final HighFreqPoseChannel.PoseOut packet = new HighFreqPoseChannel.PoseOut();
    private final OwnerState state = new OwnerState();
    private volatile HighFreqPoseChannel pose;
    private record WorldRef(World world, UUID id) {}
    private volatile WorldRef world;
    private volatile boolean alive;
    private volatile boolean hidden;
    private volatile double scale = 1;
    private volatile VoxelSnapshot voxel;

    public void bind(HighFreqPoseChannel pose) { this.pose = pose; }

    public void setWorld(World world) {
        WorldRef current = this.world;
        if (current != null && current.world() == world) {
            return;
        }
        this.world = new WorldRef(world, world.getUID());
    }

    public void setAlive(boolean value) { alive = value; }
    public void setHidden(boolean value) { hidden = value; }
    public void setScale(double value) { scale = value; }
    public void setVoxel(VoxelSnapshot value) { voxel = value; }
    public VoxelSnapshot voxel() { return voxel; }

    public void setFlag(int mask, boolean active) {
        stateFlags.getAndUpdate(value -> active ? value | mask : value & ~mask);
    }

    public void emitPulse(int pulseBit) {
        pendingPulses.getAndAccumulate(pulseBit, (cur, bit) -> cur | bit);
    }

    public int drainPulses() {
        int pulses = pendingPulses.getAndSet(0);
        var channel = pose;
        if (channel != null && (channel.drainPulses() & HighFreqPoseChannel.JUMP) != 0) pulses |= PULSE_JUMP;
        return pulses;
    }

    public @Nullable OwnerState acquireLatest() {
        var channel = pose;
        WorldRef activeWorld = world;
        if (channel == null || activeWorld == null || !channel.readLatest(packet)
                || !packet.worldId.equals(activeWorld.id())) return null;
        int flags = channel.mergeClientState(stateFlags.get());
        if ((packet.flags & PlayerPose.FLAG_ON_GROUND) == 0) flags |= FLAG_AIRBORNE;
        double eyeHeight = (flags & FLAG_SLEEPING) != 0 ? 0.2
                : (flags & (FLAG_GLIDING | FLAG_SWIMMING)) != 0 ? 0.4
                : (flags & FLAG_SNEAKING) != 0 ? 1.27 : 1.62;
        state.world = activeWorld.world();
        state.worldId = activeWorld.id();
        state.eyeX = packet.x;
        state.eyeY = packet.y + eyeHeight * scale;
        state.eyeZ = packet.z;
        state.yaw = packet.yaw;
        state.pitch = packet.pitch;
        state.hidden = hidden;
        state.alive = alive;
        state.stateFlags = flags;
        var snapshot = voxel;
        state.mask27 = VoxelPassabilityMask.ALL_PASSABLE_MASK;
        if (snapshot != null && snapshot.worldId().equals(activeWorld.id())) {
            state.maskBaseX = snapshot.x();
            state.maskBaseY = snapshot.y();
            state.maskBaseZ = snapshot.z();
            state.mask27 = snapshot.mask();
        }
        return state;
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
