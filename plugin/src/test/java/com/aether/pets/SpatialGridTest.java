package com.aether.pets;

import com.aether.pets.tracker.WorldSpatialGrid;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SpatialGridTest {

    @Test
    void queriesNearbyPlayersAndTracksTopologyVersion() {
        WorldSpatialGrid grid = new WorldSpatialGrid();
        UUID worldA = UUID.randomUUID();
        UUID worldB = UUID.randomUUID();

        UUID nearPlayer = UUID.randomUUID();
        UUID farPlayer = UUID.randomUUID();
        UUID otherWorldPlayer = UUID.randomUUID();

        long v0 = grid.topologyVersion();
        grid.updatePlayer(nearPlayer, worldA, 15.0, 64.0, 15.0);
        long v1 = grid.topologyVersion();
        assertTrue(v1 > v0);

        // Moving inside the same chunk must NOT bump topologyVersion
        grid.updatePlayer(nearPlayer, worldA, 12.5, 65.0, 12.5);
        assertEquals(v1, grid.topologyVersion());

        grid.updatePlayer(farPlayer, worldA, 120.0, 64.0, 120.0);
        grid.updatePlayer(otherWorldPlayer, worldB, 10.0, 64.0, 10.0);

        List<UUID> found = grid.queryNearby(worldA, 18.0, 64.0, 18.0, 32.0);
        assertEquals(List.of(nearPlayer), found);

        // Crossing chunk boundary bumps topologyVersion
        long beforeCross = grid.topologyVersion();
        grid.updatePlayer(farPlayer, worldA, 25.0, 64.0, 20.0);
        assertTrue(grid.topologyVersion() > beforeCross);

        List<UUID> updated = grid.queryNearby(worldA, 18.0, 64.0, 18.0, 32.0);
        assertEquals(2, updated.size());
        assertTrue(updated.contains(nearPlayer));
        assertTrue(updated.contains(farPlayer));

        grid.removePlayer(nearPlayer);
        assertEquals(List.of(farPlayer), grid.queryNearby(worldA, 18.0, 64.0, 18.0, 32.0));
    }
}
