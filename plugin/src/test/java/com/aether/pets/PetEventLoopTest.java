package com.aether.pets;

import com.aether.pets.api.math.Vec3;
import com.aether.pets.navigation.RaycastObstacleAvoidance;
import com.aether.packet.PacketDispatcher;
import com.aether.pets.runtime.OwnerStateChannel;
import com.aether.loop.ShardedEventLoop;
import com.aether.loop.ShardedEventLoopGroup;
import com.aether.loop.TickWheel;
import com.aether.pets.runtime.VoxelPassabilityMask;
import com.github.retrooper.packetevents.netty.buffer.ByteBufHelper;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBundle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class PetEventLoopTest {

    @BeforeAll
    static void setupPacketEvents() {
        TestPacketEventsBootstrap.ensureLoaded();
    }

    @Test
    void executesCommandsInOrderIsolatesErrorsAndDrainsOnShutdown() throws Exception {
        AtomicInteger errors = new AtomicInteger();
        ShardedEventLoop loop = new ShardedEventLoop(0, 1, "AetherPets-Loop-Test", null, ignored -> errors.incrementAndGet());
        loop.start();

        try {
            List<Integer> observedOrder = Collections.synchronizedList(new ArrayList<>());
            List<String> threadNames = Collections.synchronizedList(new ArrayList<>());
            CountDownLatch commandLatch = new CountDownLatch(3);

            for (int i = 0; i < 3; i++) {
                int idx = i;
                loop.execute(() -> {
                    observedOrder.add(idx);
                    threadNames.add(Thread.currentThread().getName());
                    assertTrue(loop.inEventLoop());
                    commandLatch.countDown();
                });
            }

            assertTrue(commandLatch.await(2, TimeUnit.SECONDS));
            assertEquals(List.of(0, 1, 2), observedOrder);
            assertEquals(List.of("AetherPets-Loop-Test", "AetherPets-Loop-Test", "AetherPets-Loop-Test"), threadNames);

            UUID faultyId = UUID.randomUUID();
            UUID healthyId = UUID.randomUUID();
            CountDownLatch healthyTicks = new CountDownLatch(3);

            loop.registerTickHandle(faultyId, () -> {
                throw new IllegalStateException("Simulated fault");
            });
            ShardedEventLoop.TickHandle healthyHandle = loop.registerTickHandle(healthyId, healthyTicks::countDown);

            assertTrue(healthyTicks.await(2, TimeUnit.SECONDS));
            assertTrue(errors.get() >= 1);

            CountDownLatch delayedLatch = new CountDownLatch(1);
            loop.scheduleDelayedMillis(delayedLatch::countDown, 30L);
            assertTrue(delayedLatch.await(2, TimeUnit.SECONDS));

            CountDownLatch cleanupLatch = new CountDownLatch(1);
            healthyHandle.cancel(cleanupLatch::countDown);
            assertTrue(cleanupLatch.await(2, TimeUnit.SECONDS));

            AtomicBoolean drainedOnShutdown = new AtomicBoolean(false);
            loop.execute(() -> drainedOnShutdown.set(true));
            loop.shutdown(2000L);
            assertFalse(loop.isRunning());
            assertTrue(drainedOnShutdown.get());
        } finally {
            loop.shutdown(1000L);
        }
    }

    @Test
    void tickWheelHandlesMultiRoundLookaheadCancellationAndAdvanceBy() {
        TickWheel wheel = new TickWheel();
        assertEquals(Long.MAX_VALUE, wheel.ticksUntilNextDue());

        AtomicInteger shortHits = new AtomicInteger();
        AtomicInteger longHits = new AtomicInteger();
        AtomicInteger cancelledHits = new AtomicInteger();

        wheel.schedule(shortHits::incrementAndGet, 5L);
        wheel.schedule(longHits::incrementAndGet, 300L);
        TickWheel.TimerHandle cancelled = wheel.schedule(cancelledHits::incrementAndGet, 10L);
        cancelled.cancel();

        assertEquals(5L, wheel.ticksUntilNextDue());
        wheel.advanceBy(5L, Throwable::printStackTrace);
        assertEquals(1, shortHits.get());
        assertEquals(0, longHits.get());

        // Remaining task is 295 ticks away (multi-round > 256)
        assertEquals(295L, wheel.ticksUntilNextDue());
        wheel.advanceBy(295L, Throwable::printStackTrace);
        assertEquals(1, longHits.get());
        assertEquals(0, cancelledHits.get());
        assertTrue(wheel.isEmpty());
    }

    @Test
    void shardedEventLoopGroupAutoSizesBalancesLoadAndStaggersPhases() {
        int autoCount = ShardedEventLoopGroup.resolveWorkerCount(0);
        assertTrue(autoCount >= 1 && autoCount <= 4);
        int maxManual = Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors() - 1));
        assertEquals(maxManual, ShardedEventLoopGroup.resolveWorkerCount(16));

        int expectedWorkers = ShardedEventLoopGroup.resolveWorkerCount(4);
        ShardedEventLoopGroup group = new ShardedEventLoopGroup("AetherPets", 4, null, null);
        assertEquals(expectedWorkers, group.shardCount());

        // Verify 50ms tick phase is evenly staggered across shards
        for (int s = 0; s < expectedWorkers; s++) {
            long expectedPhase = expectedWorkers > 1 ? (50_000_000L * s) / expectedWorkers : 0L;
            assertEquals(expectedPhase, group.shardAt(s).phaseOffsetNanos());
        }

        int totalOwners = expectedWorkers * 2;
        List<UUID> owners = new ArrayList<>();
        for (int i = 0; i < totalOwners; i++) {
            UUID id = UUID.randomUUID();
            owners.add(id);
            ShardedEventLoop assigned = group.assignShard(id);
            assertSame(assigned, group.shardFor(id));
            assertSame(assigned, group.assignShard(id));
        }

        for (int s = 0; s < expectedWorkers; s++) {
            assertEquals(2, group.shardAt(s).assignedLoad());
        }

        for (UUID id : owners) {
            group.releaseShard(id);
        }
        for (int s = 0; s < expectedWorkers; s++) {
            assertEquals(0, group.shardAt(s).assignedLoad());
        }
    }

    @Test
    void ownerStateExchangesIndependentVoxelAndPulseUpdates() {
        var channel = new OwnerStateChannel();
        var world = UUID.randomUUID();
        assertNull(channel.acquireLatest());
        channel.setVoxel(new OwnerStateChannel.VoxelSnapshot(world, 1, 64, 1, 0));
        channel.emitPulse(OwnerStateChannel.PULSE_HURT);
        channel.emitPulse(OwnerStateChannel.PULSE_SWING);
        assertTrue(channel.voxel().matches(world, 1, 64, 1));
        assertFalse(channel.voxel().matches(world, 2, 64, 1));
        assertEquals(OwnerStateChannel.PULSE_HURT | OwnerStateChannel.PULSE_SWING, channel.drainPulses());
        assertEquals(0, channel.drainPulses());
    }

    @Test
    void atomicBundleAndScopedFlushCoalesceCorrectly() {
        List<PacketWrapper<?>> writtenPackets = new ArrayList<>();
        AtomicInteger flushCount = new AtomicInteger();
        User first = recordingUser(ClientVersion.V_26_3, writtenPackets, flushCount);
        User second = recordingUser(ClientVersion.V_26_3, new ArrayList<>(), new AtomicInteger());
        User third = recordingUser(ClientVersion.V_26_3, new ArrayList<>(), new AtomicInteger());

        PacketDispatcher dispatcher = new PacketDispatcher();
        var spawn = new WrapperPlayServerSpawnEntity(
            77, java.util.Optional.of(UUID.randomUUID()), com.github.retrooper.packetevents.protocol.entity.type.EntityTypes.ALLAY,
            new com.github.retrooper.packetevents.util.Vector3d(0, 64, 0), 0f, 0f, 0f, 0, java.util.Optional.empty());
        var headLook = new WrapperPlayServerEntityHeadLook(77, 45f);

        int flushed = dispatcher.runInFrame(dispatcher.createFrameBuffer(), () -> {
            dispatcher.writeAtomicBundle(first, List.of(spawn, headLook));
            assertEquals(4, writtenPackets.size());
            assertInstanceOf(WrapperPlayServerBundle.class, writtenPackets.get(0));
            assertSame(spawn, writtenPackets.get(1));
            assertSame(headLook, writtenPackets.get(2));
            assertInstanceOf(WrapperPlayServerBundle.class, writtenPackets.get(3));
            dispatcher.broadcastSharedPacket(List.of(first, second, third), headLook);
            assertEquals(0, flushCount.get());
        });
        assertEquals(3, flushed);
        assertEquals(1, flushCount.get());

        // Verify ByteBufHelper retainedDuplicate zero-copy ref-counting semantics
        ByteBuf buf = Unpooled.buffer(16);
        buf.writeInt(42);
        Object dup = ByteBufHelper.retainedDuplicate(buf);
        assertEquals(2, buf.refCnt());
        // First release decrements refCnt 2 -> 1 (buffer still alive, so Netty returns false)
        assertFalse(ByteBufHelper.release(dup));
        assertEquals(1, buf.refCnt());
        assertTrue(buf.release());
    }

    @Test
    void voxelPassabilityMaskEncodes27BitsAndFeedsAvoidance() {
        int mask = VoxelPassabilityMask.ALL_PASSABLE_MASK & ~(1 << 22);
        VoxelPassabilityMask grid = VoxelPassabilityMask.fromMask(10, 64, -5, mask);

        assertTrue(grid.isPassable(10, 64, -5));
        assertFalse(grid.isPassable(11, 64, -5));
        assertTrue(grid.isPassable(12, 64, -5));

        Vec3 avoidance = RaycastObstacleAvoidance.computeAvoidanceForce(
            grid,
            new Vec3(10.8, 64.5, -4.5),
            0.55,
            16.0
        );
        assertTrue(avoidance.x() < -10.0, "Expected negative X repulsion from solid +X wall, got " + avoidance);
    }

    @Test
    void viewerShardFlushKeepsAReusedActorPacketBatch() throws InterruptedException {
        var owner = org.mockito.Mockito.mock(org.bukkit.plugin.Plugin.class);
        org.mockito.Mockito.when(owner.getName()).thenReturn("AetherPets");
        var dispatcher = PacketDispatcher.sharedOrLocal(owner);
        var loops = PacketDispatcher.eventLoops(owner, 1);
        var writes = new ArrayList<PacketWrapper<?>>();
        var user = recordingUser(ClientVersion.V_26_3, writes, new AtomicInteger());
        var shard = loops.spatialShard(user.getUUID());
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var delivered = new CountDownLatch(1);
        try {
            shard.execute(() -> {
                entered.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            var packet = new WrapperPlayServerEntityHeadLook(42, 90);
            var scratch = new ArrayList<PacketWrapper<?>>(List.of(packet));
            dispatcher.broadcastSharedBatch(List.of(user), scratch);
            scratch.clear();
            shard.execute(delivered::countDown);
            release.countDown();
            assertTrue(delivered.await(5, TimeUnit.SECONDS));
            assertEquals(List.of(packet), writes);
        } finally {
            release.countDown();
            com.aether.runtime.hub.AetherServiceHub.closePluginScope(owner);
        }
    }

    private static User recordingUser(ClientVersion version, List<PacketWrapper<?>> sink, AtomicInteger flushes) {
        return new User(null, null, null, new UserProfile(UUID.randomUUID(), "Tester")) {
            @Override
            public void writePacket(PacketWrapper<?> wrapper) {
                sink.add(wrapper);
            }

            @Override
            public void flushPackets() {
                flushes.incrementAndGet();
            }

            @Override
            public ClientVersion getPacketVersion() {
                return version;
            }

            @Override
            public ClientVersion getClientVersion() {
                return version;
            }
        };
    }
}
