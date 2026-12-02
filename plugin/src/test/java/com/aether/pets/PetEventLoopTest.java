package com.aether.pets;

import com.aether.pets.api.math.Vec3;
import com.aether.pets.navigation.RaycastObstacleAvoidance;
import com.aether.packet.PacketDispatcher;
import com.aether.pets.runtime.OwnerStateBuffer;
import com.aether.runtime.loop.ShardedEventLoop;
import com.aether.runtime.loop.ShardedEventLoopGroup;
import com.aether.runtime.loop.TickWheel;
import com.aether.pets.runtime.VoxelPassabilityMask;
import com.github.retrooper.packetevents.netty.buffer.ByteBufHelper;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBundle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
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

            loop.registerTickable(faultyId, () -> {
                throw new IllegalStateException("Simulated fault");
            });
            loop.registerTickable(healthyId, healthyTicks::countDown);

            assertTrue(healthyTicks.await(2, TimeUnit.SECONDS));
            assertTrue(errors.get() >= 1);

            CountDownLatch delayedLatch = new CountDownLatch(1);
            loop.scheduleDelayedMillis(delayedLatch::countDown, 30L);
            assertTrue(delayedLatch.await(2, TimeUnit.SECONDS));

            CountDownLatch cleanupLatch = new CountDownLatch(1);
            loop.unregisterTickable(healthyId, cleanupLatch::countDown);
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
    void ownerStateTripleBufferExchangesLatestStateWithoutTearing() {
        OwnerStateBuffer buffer = new OwnerStateBuffer();
        assertNull(buffer.acquireLatest());

        OwnerStateBuffer.OwnerState w1 = buffer.beginWrite();
        w1.eyeX = 1.0;
        w1.alive = true;
        w1.maskBaseX = 1;
        w1.maskBaseY = 64;
        w1.maskBaseZ = 1;
        w1.mask27 = VoxelPassabilityMask.ALL_PASSABLE_MASK & ~(1 << 22);
        buffer.commitWrite();

        OwnerStateBuffer.OwnerState r1 = buffer.acquireLatest();
        assertNotNull(r1);
        assertEquals(1.0, r1.eyeX);
        assertFalse(r1.isPassable(2, 64, 1));

        // Two rapid writes while reader keeps holding r1 must preserve r1 intact until next acquire
        OwnerStateBuffer.OwnerState w2 = buffer.beginWrite();
        w2.eyeX = 2.0;
        buffer.commitWrite();

        OwnerStateBuffer.OwnerState w3 = buffer.beginWrite();
        w3.eyeX = 3.0;
        buffer.commitWrite();

        assertEquals(1.0, r1.eyeX);
        OwnerStateBuffer.OwnerState r2 = buffer.acquireLatest();
        assertNotNull(r2);
        assertEquals(3.0, r2.eyeX);
    }

    @Test
    void atomicBundleAndVersionBucketedFlushCoalesceCorrectly() {
        List<PacketWrapper<?>> writtenPackets = new ArrayList<>();
        AtomicInteger flushCount = new AtomicInteger();

        User v1214UserA = recordingUser(ClientVersion.V_1_21_4, writtenPackets, flushCount);
        User v1214UserB = recordingUser(ClientVersion.V_1_21_4, new ArrayList<>(), new AtomicInteger());
        User v1219UserC = recordingUser(ClientVersion.V_1_21_9, new ArrayList<>(), new AtomicInteger());

        PacketDispatcher dispatcher = new PacketDispatcher();
        PacketDispatcher.FrameBuffer frameBuffer = new PacketDispatcher.FrameBuffer();

        WrapperPlayServerPlayerInfoUpdate info = new WrapperPlayServerPlayerInfoUpdate(
            EnumSet.of(WrapperPlayServerPlayerInfoUpdate.Action.ADD_PLAYER),
            List.of()
        );
        WrapperPlayServerSpawnEntity spawn = new WrapperPlayServerSpawnEntity(
            77, java.util.Optional.of(UUID.randomUUID()), com.github.retrooper.packetevents.protocol.entity.type.EntityTypes.ALLAY,
            new com.github.retrooper.packetevents.util.Vector3d(0, 64, 0), 0f, 0f, 0f, 0, java.util.Optional.empty()
        );
        WrapperPlayServerEntityHeadLook headLook = new WrapperPlayServerEntityHeadLook(77, 45f);

        dispatcher.beginFrame(frameBuffer);
        // PlayerInfoUpdate must precede BUNDLE_DELIMITER, followed by atomic Spawn + HeadLook + BUNDLE_DELIMITER
        dispatcher.writeAtomicBundle(v1214UserA, List.of(info, spawn, headLook));
        assertEquals(5, writtenPackets.size());
        assertInstanceOf(WrapperPlayServerPlayerInfoUpdate.class, writtenPackets.get(0));
        assertInstanceOf(WrapperPlayServerBundle.class, writtenPackets.get(1));
        assertInstanceOf(WrapperPlayServerSpawnEntity.class, writtenPackets.get(2));
        assertInstanceOf(WrapperPlayServerEntityHeadLook.class, writtenPackets.get(3));
        assertInstanceOf(WrapperPlayServerBundle.class, writtenPackets.get(4));

        // Broadcasting across 3 users spanning 2 ClientVersions coalesces into 1 flush per user
        dispatcher.broadcastSharedPacket(List.of(v1214UserA, v1214UserB, v1219UserC), headLook);
        int flushed = dispatcher.endFrame();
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
