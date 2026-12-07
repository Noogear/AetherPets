package com.aether.pets.runtime;

import com.aether.pets.navigation.PassabilityGrid;
import org.bukkit.World;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

/**
 * Compact 3x3x3 voxel passability encoder packing solid/passable state into the lower 27 bits of an {@code int}.
 * Used both as zero-allocation primitive helpers for {@link OwnerStateChannel.OwnerState} and as a lightweight
 * immutable {@link PassabilityGrid} value object.
 */
public final class VoxelPassabilityMask implements PassabilityGrid {

    public static final int ALL_PASSABLE_MASK = 0x07FFFFFF;

    private final int baseX;
    private final int baseY;
    private final int baseZ;
    private final int mask27;

    private VoxelPassabilityMask(int baseX, int baseY, int baseZ, int mask27) {
        this.baseX = baseX;
        this.baseY = baseY;
        this.baseZ = baseZ;
        this.mask27 = mask27 & ALL_PASSABLE_MASK;
    }

    public static VoxelPassabilityMask fromMask(int centerX, int centerY, int centerZ, int mask27) {
        return new VoxelPassabilityMask(centerX, centerY, centerZ, mask27);
    }

    public static int sampleMask27(World world, int centerX, int centerY, int centerZ) {
        if (world == null) {
            return ALL_PASSABLE_MASK;
        }
        int mask = 0;
        for (int dx = -1; dx <= 1; dx++) {
            int bx = centerX + dx;
            int chunkX = bx >> 4;
            int xShift = (dx + 1) * 9;
            for (int dy = -1; dy <= 1; dy++) {
                int by = centerY + dy;
                int yShift = (dy + 1) * 3;
                for (int dz = -1; dz <= 1; dz++) {
                    int bz = centerZ + dz;
                    boolean passable = world.isChunkLoaded(chunkX, bz >> 4)
                        && !world.getType(bx, by, bz).isSolid();
                    if (passable) {
                        mask |= (1 << (xShift + yShift + (dz + 1)));
                    }
                }
            }
        }
        return mask;
    }

    public static void sampleAsync(Plugin plugin, World world, int x, int y, int z, IntConsumer result) {
        int minX = (x - 1) >> 4, maxX = (x + 1) >> 4;
        int minZ = (z - 1) >> 4, maxZ = (z + 1) >> 4;
        if (minX == maxX && minZ == maxZ) {
            Bukkit.getRegionScheduler().execute(plugin, world, minX, minZ,
                    () -> result.accept(sampleMask27(world, x, y, z)));
            return;
        }
        var pending = new AtomicInteger((maxX - minX + 1) * (maxZ - minZ + 1));
        var mask = new AtomicInteger();
        for (int cx = minX; cx <= maxX; cx++) {
            for (int cz = minZ; cz <= maxZ; cz++) {
                int chunkX = cx, chunkZ = cz;
                Bukkit.getRegionScheduler().execute(plugin, world, cx, cz, () -> {
                    try {
                        int part = sampleChunk(world, x, y, z, chunkX, chunkZ);
                        mask.getAndAccumulate(part, (a, b) -> a | b);
                    } finally {
                        if (pending.decrementAndGet() == 0) result.accept(mask.get());
                    }
                });
            }
        }
    }

    private static int sampleChunk(World world, int x, int y, int z, int cx, int cz) {
        if (!world.isChunkLoaded(cx, cz)) return 0;
        int mask = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (((x + dx) >> 4) != cx || ((z + dz) >> 4) != cz) continue;
                for (int dy = -1; dy <= 1; dy++) {
                    if (!world.getType(x + dx, y + dy, z + dz).isSolid()) {
                        mask |= 1 << ((dx + 1) * 9 + (dy + 1) * 3 + dz + 1);
                    }
                }
            }
        }
        return mask;
    }

    public static boolean testBit(int baseX, int baseY, int baseZ, int mask27, int x, int y, int z) {
        int dx = x - baseX;
        int dy = y - baseY;
        int dz = z - baseZ;
        if (dx < -1 || dx > 1 || dy < -1 || dy > 1 || dz < -1 || dz > 1) {
            return true;
        }
        int bitIndex = ((dx + 1) * 9) + ((dy + 1) * 3) + (dz + 1);
        return ((mask27 >>> bitIndex) & 1) != 0;
    }

    @Override
    public boolean isPassable(int x, int y, int z) {
        return testBit(baseX, baseY, baseZ, mask27, x, y, z);
    }

    public int baseX() {
        return baseX;
    }

    public int baseY() {
        return baseY;
    }

    public int baseZ() {
        return baseZ;
    }

    public int mask27() {
        return mask27;
    }
}
