package com.aether.pets.navigation;

import com.aether.pets.api.math.Vec3;

/**
 * Abstraction for checking block passability without coupling pathfinding tests to Bukkit World.
 */
@FunctionalInterface
public interface PassabilityGrid {

    boolean isPassable(int blockX, int blockY, int blockZ);

    default boolean isPointPassable(Vec3 pos) {
        return isPassable(
            (int) Math.floor(pos.x()),
            (int) Math.floor(pos.y()),
            (int) Math.floor(pos.z())
        );
    }
}
