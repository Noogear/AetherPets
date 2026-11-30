package com.aether.pets;

import com.aether.pets.api.math.Vec3;
import com.aether.pets.navigation.BoundedAStar3D;
import com.aether.pets.navigation.PassabilityGrid;
import com.aether.pets.navigation.SpringLocomotion;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NavigationEngineTest {

    @Test
    void springLocomotionConvergesWithoutBobbingDrift() {
        SpringLocomotion locomotion = new SpringLocomotion(
            new Vec3(0.0, 64.0, 0.0),
            26.0,
            10.2,
            12.0,
            0.15,
            0.12
        );

        Vec3 target = new Vec3(5.0, 66.0, -3.0);
        for (int tick = 0; tick < 120; tick++) {
            locomotion.step(target, Vec3.ZERO, 90.0f, 0.0f);
            // Render bobbing must never mutate physicsPosition
            Vec3 render = locomotion.renderPosition(tick, 0, Vec3.ZERO);
            assertNotNull(render);
        }

        assertTrue(locomotion.physicsPosition().distance(target) < 0.05);
        assertEquals(66.0, locomotion.physicsPosition().y(), 0.05);
    }

    @Test
    void boundedAStarRoutesAroundWallWithinBudget() {
        // Solid wall at x = 2, y in [0..3], z in [-2..2] with doorway at z = 3
        PassabilityGrid grid = (x, y, z) -> !(x == 2 && z >= -2 && z <= 2 && y >= 0 && y <= 3);

        Vec3 start = new Vec3(0.5, 1.5, 0.5);
        Vec3 goal = new Vec3(4.5, 1.5, 0.5);

        List<Vec3> path = BoundedAStar3D.findPath(grid, start, goal, 64);
        assertFalse(path.isEmpty());
        for (Vec3 node : path) {
            assertTrue(grid.isPointPassable(node), "Path node collided with wall: " + node);
        }
    }
}
