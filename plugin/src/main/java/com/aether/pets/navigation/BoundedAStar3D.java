package com.aether.pets.navigation;

import com.aether.pets.api.math.Vec3;

import java.util.*;

/**
 * Strictly budgeted 3D voxel A* fallback invoked only when floating line-of-sight steering stalls.
 */
public final class BoundedAStar3D {

    public static final int DEFAULT_MAX_NODES = 32;

    private static final int[][] NEIGHBORS = {
        {1, 0, 0}, {-1, 0, 0},
        {0, 0, 1}, {0, 0, -1},
        {0, 1, 0}, {0, -1, 0},
        {1, 1, 0}, {-1, 1, 0}, {0, 1, 1}, {0, 1, -1}
    };

    private BoundedAStar3D() {
    }

    public static List<Vec3> findPath(PassabilityGrid grid, Vec3 start, Vec3 goal, int maxNodes) {
        int sx = (int) Math.floor(start.x());
        int sy = (int) Math.floor(start.y());
        int sz = (int) Math.floor(start.z());

        int gx = (int) Math.floor(goal.x());
        int gy = (int) Math.floor(goal.y());
        int gz = (int) Math.floor(goal.z());

        if (sx == gx && sy == gy && sz == gz) {
            return List.of(goal);
        }

        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(n -> n.f));
        Map<Long, Node> allNodes = new HashMap<>();
        Set<Long> closed = new HashSet<>();

        Node startNode = new Node(sx, sy, sz, 0.0, heuristic(sx, sy, sz, gx, gy, gz), null);
        long startKey = pack(sx, sy, sz);
        open.add(startNode);
        allNodes.put(startKey, startNode);

        Node bestNode = startNode;
        int expanded = 0;

        while (!open.isEmpty() && expanded < maxNodes) {
            Node current = open.poll();
            long currentKey = pack(current.x, current.y, current.z);
            if (!closed.add(currentKey)) {
                continue;
            }
            expanded++;

            if (current.h() < bestNode.h()) {
                bestNode = current;
            }

            if (current.x == gx && current.y == gy && current.z == gz) {
                return reconstruct(current);
            }

            for (int[] offset : NEIGHBORS) {
                int nx = current.x + offset[0];
                int ny = current.y + offset[1];
                int nz = current.z + offset[2];
                long neighborKey = pack(nx, ny, nz);

                if (closed.contains(neighborKey) || !grid.isPassable(nx, ny, nz)) {
                    continue;
                }

                double stepCost = (offset[0] != 0 && offset[1] != 0) || (offset[2] != 0 && offset[1] != 0)
                    ? 1.4142
                    : 1.0;
                double ng = current.g + stepCost;

                Node existing = allNodes.get(neighborKey);
                if (existing == null || ng < existing.g) {
                    double nh = heuristic(nx, ny, nz, gx, gy, gz);
                    Node next = new Node(nx, ny, nz, ng, ng + nh, current);
                    allNodes.put(neighborKey, next);
                    open.add(next);
                }
            }
        }

        return bestNode == startNode ? List.of() : reconstruct(bestNode);
    }

    private static List<Vec3> reconstruct(Node end) {
        LinkedList<Vec3> path = new LinkedList<>();
        Node cur = end;
        while (cur != null && cur.parent != null) {
            path.addFirst(new Vec3(cur.x + 0.5, cur.y + 0.5, cur.z + 0.5));
            cur = cur.parent;
        }
        return path;
    }

    private static double heuristic(int x, int y, int z, int gx, int gy, int gz) {
        double dx = gx - x;
        double dy = gy - y;
        double dz = gz - z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static long pack(int x, int y, int z) {
        return (((long) (x & 0x3FFFFF)) << 42)
            | (((long) (y & 0xFFFFF)) << 22)
            | (z & 0x3FFFFFL);
    }

    private record Node(int x, int y, int z, double g, double f, Node parent) {
        double h() {
            return f - g;
        }
    }
}
