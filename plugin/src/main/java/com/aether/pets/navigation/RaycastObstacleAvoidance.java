package com.aether.pets.navigation;

import com.aether.pets.api.math.Vec3;

/**
 * Zero-allocation local 3D steering probes that repel floating pets away from walls, floors, and ceilings.
 */
public final class RaycastObstacleAvoidance {

    private static final double[][] HORIZONTAL_PROBES = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1},
        {0.7071, 0.7071}, {0.7071, -0.7071}, {-0.7071, 0.7071}, {-0.7071, -0.7071}
    };

    private RaycastObstacleAvoidance() {
    }

    public static void computeAvoidanceForce(
        PassabilityGrid grid,
        double x,
        double y,
        double z,
        double probeRadius,
        double strength,
        double[] outForce
    ) {
        double fx = 0.0;
        double fy = 0.0;
        double fz = 0.0;

        int cy = (int) Math.floor(y);
        for (double[] dir : HORIZONTAL_PROBES) {
            double px = x + dir[0] * probeRadius;
            double pz = z + dir[1] * probeRadius;
            if (!grid.isPassable((int) Math.floor(px), cy, (int) Math.floor(pz))) {
                fx -= dir[0] * strength;
                fz -= dir[1] * strength;
            }
        }

        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        // Floor clearance & ceiling avoidance with corridor oscillation damping
        boolean floorBlocked = !grid.isPassable(bx, (int) Math.floor(y - 0.45), bz);
        boolean ceilBlocked = !grid.isPassable(bx, (int) Math.floor(y + 0.75), bz);
        if (floorBlocked && !ceilBlocked) {
            fy += strength * 0.9;
        } else if (ceilBlocked && !floorBlocked) {
            fy -= strength * 0.75;
        }

        outForce[0] = fx;
        outForce[1] = fy;
        outForce[2] = fz;
    }

    public static Vec3 computeAvoidanceForce(PassabilityGrid grid, Vec3 pos, double probeRadius, double strength) {
        double[] scratch = new double[3];
        computeAvoidanceForce(grid, pos.x(), pos.y(), pos.z(), probeRadius, strength, scratch);
        return new Vec3(scratch[0], scratch[1], scratch[2]);
    }

    public static boolean hasLineOfSight(PassabilityGrid grid, Vec3 from, Vec3 to) {
        Vec3 diff = to.subtract(from);
        double len = diff.length();
        if (len < 0.5) {
            return true;
        }
        int steps = Math.min(32, (int) Math.ceil(len * 2.0));
        Vec3 step = diff.multiply(1.0 / steps);
        Vec3 cur = from;
        for (int i = 1; i < steps; i++) {
            cur = cur.add(step);
            if (!grid.isPointPassable(cur)) {
                return false;
            }
        }
        return true;
    }
}
