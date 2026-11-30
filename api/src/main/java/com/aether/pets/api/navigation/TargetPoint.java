package com.aether.pets.api.navigation;

import com.aether.pets.api.math.Vec3;
import org.bukkit.World;

/**
 * Desired anchor target point in world space.
 */
public record TargetPoint(
    World world,
    Vec3 position,
    float yaw,
    float pitch,
    boolean stationary
) {
}
