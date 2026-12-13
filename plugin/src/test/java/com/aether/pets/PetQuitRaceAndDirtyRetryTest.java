package com.aether.pets;

import com.aether.kernel.ReloadCoordinator;
import com.aether.kernel.ReloadPrepared;
import com.aether.kernel.ReloadReport;
import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.pet.PetManagerImpl;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.pets.storage.UserStorage;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * P0-20 regression tests covering quit-before-load session invalidation, reconnect session
 * superseding, shutdown cancellation, single-player quit isolation, dirty-write retry on storage
 * failure, and {@link ReloadCoordinator} re-entrancy/atomic rollback invariants.
 */
class PetQuitRaceAndDirtyRetryTest {

    @Test
    void quitBeforeAsyncLoadCompletesCancelsLoadAndLeavesCacheEmpty() {
        var runtime = mock(AetherPetsRuntime.class, RETURNS_DEEP_STUBS);
        var player = mockPlayer(UUID.randomUUID(), "QuickQuit", true);
        var pending = new CompletableFuture<UserPetData>();
        when(runtime.userStorage().load(eq(player.getUniqueId()), any(), anyBoolean(), anyBoolean()))
            .thenReturn(pending);

        var manager = new PetManagerImpl(runtime);
        var loadFuture = manager.loadUser(player);

        // Player disconnects before storage IO finishes
        manager.unloadUser(player.getUniqueId());
        pending.complete(userData(player.getUniqueId(), "QuickQuit", "fox"));

        assertCancelled(loadFuture);
        assertTrue(manager.getUserData(player.getUniqueId()).isEmpty());
    }

    @Test
    void quitAfterLoadBeforeEntityTickDoesNotLeakOfflineDataIntoCache() {
        var runtime = mock(AetherPetsRuntime.class, RETURNS_DEEP_STUBS);
        var player = mockPlayer(UUID.randomUUID(), "MidTickQuit", true);
        var pending = new CompletableFuture<UserPetData>();
        when(runtime.userStorage().load(eq(player.getUniqueId()), any(), anyBoolean(), anyBoolean()))
            .thenReturn(pending);

        AtomicReference<Runnable> scheduledCallback = new AtomicReference<>();
        when(runtime.scheduler().runForEntityLater(eq(player), any(), any(), anyLong())).thenAnswer(inv -> {
            scheduledCallback.set(inv.getArgument(1));
            return mock(ScheduledTask.class);
        });

        var manager = new PetManagerImpl(runtime);
        var loadFuture = manager.loadUser(player);

        // Async load finishes and schedules entity-thread insertion
        pending.complete(userData(player.getUniqueId(), "MidTickQuit", "cat"));
        assertNotNull(scheduledCallback.get(), "Entity callback should have been scheduled");

        // Player quits BEFORE the scheduled entity tick fires
        manager.unloadUser(player.getUniqueId());
        scheduledCallback.get().run();

        assertCancelled(loadFuture);
        assertTrue(manager.getUserData(player.getUniqueId()).isEmpty());
    }

    @Test
    void rapidReconnectSupersedesStaleSessionToken() {
        var runtime = mock(AetherPetsRuntime.class, RETURNS_DEEP_STUBS);
        UUID uuid = UUID.randomUUID();
        var player = mockPlayer(uuid, "ReconnectPlayer", true);
        var firstLoad = new CompletableFuture<UserPetData>();
        var secondLoad = new CompletableFuture<UserPetData>();
        when(runtime.userStorage().load(eq(uuid), any(), anyBoolean(), anyBoolean()))
            .thenReturn(firstLoad)
            .thenReturn(secondLoad);

        when(runtime.scheduler().runForEntityLater(eq(player), any(), any(), anyLong())).thenAnswer(inv -> {
            Runnable task = inv.getArgument(1);
            task.run();
            return mock(ScheduledTask.class);
        });

        var manager = new PetManagerImpl(runtime);
        var firstFuture = manager.loadUser(player);
        manager.unloadUser(uuid);
        var secondFuture = manager.loadUser(player);

        // Stale session 1 finishes late -> must NOT populate cache
        UserPetData staleData = userData(uuid, "ReconnectPlayer", "stale_pet");
        firstLoad.complete(staleData);
        assertCancelled(firstFuture);
        assertTrue(manager.getUserData(uuid).isEmpty());

        // Active session 2 finishes -> must populate cache
        UserPetData freshData = userData(uuid, "ReconnectPlayer", "fresh_pet");
        secondLoad.complete(freshData);
        assertSame(freshData, secondFuture.join());
        assertEquals("fresh_pet", manager.getUserData(uuid).orElseThrow().selectedPetId());
    }

    @Test
    void shutdownInvalidatesInFlightLoad() {
        var runtime = mock(AetherPetsRuntime.class, RETURNS_DEEP_STUBS);
        var player = mockPlayer(UUID.randomUUID(), "ShutdownPlayer", true);
        var pending = new CompletableFuture<UserPetData>();
        when(runtime.userStorage().load(eq(player.getUniqueId()), any(), anyBoolean(), anyBoolean()))
            .thenReturn(pending);
        when(runtime.userStorage().saveBatch(any())).thenReturn(CompletableFuture.completedFuture(null));

        var manager = new PetManagerImpl(runtime);
        var loadFuture = manager.loadUser(player);

        manager.shutdown();
        pending.complete(userData(player.getUniqueId(), "ShutdownPlayer", "wolf"));

        assertCancelled(loadFuture);
        assertTrue(manager.getUserData(player.getUniqueId()).isEmpty());
    }

    @Test
    void quitFlushesOnlyQuittingPlayerAndRetriesDirtyWriteAfterStorageFailure() {
        var runtime = mock(AetherPetsRuntime.class, RETURNS_DEEP_STUBS);
        var storage = mock(UserStorage.class);
        when(runtime.userStorage()).thenReturn(storage);

        Player playerA = mockPlayer(UUID.randomUUID(), "Alice", true);
        Player playerB = mockPlayer(UUID.randomUUID(), "Bob", true);

        List<List<UUID>> savedBatches = new ArrayList<>();
        AtomicInteger callCount = new AtomicInteger();
        when(storage.saveBatch(any())).thenAnswer(inv -> {
            Collection<UserPetData> batch = inv.getArgument(0);
            savedBatches.add(batch.stream().map(UserPetData::uuid).toList());
            if (callCount.getAndIncrement() == 0) {
                return CompletableFuture.failedFuture(new IllegalStateException("transient IO error"));
            }
            return CompletableFuture.completedFuture(null);
        });

        var manager = new PetManagerImpl(runtime);
        manager.setRandomOnRespawn(playerA, true);
        manager.setRandomOnRespawn(playerB, true);

        // Alice quits -> only Alice is flushed, and storage fails transiently
        manager.unloadUser(playerA.getUniqueId());
        assertEquals(1, savedBatches.size());
        assertEquals(List.of(playerA.getUniqueId()), savedBatches.getFirst());

        // Subsequent flushDirtyAsync retries Alice (re-queued on failure) AND saves Bob
        int persistedCount = manager.flushDirtyAsync().join();
        assertEquals(2, persistedCount);
        assertEquals(2, savedBatches.size());
        assertTrue(savedBatches.get(1).containsAll(List.of(playerA.getUniqueId(), playerB.getUniqueId())));

        // Nothing remains dirty after successful retry
        assertEquals(0, manager.flushDirtyAsync().join());
    }

    @Test
    void flushDirtyFailureRetainsDirtySetUntilSubsequentFlushSucceeds() {
        var runtime = mock(AetherPetsRuntime.class, RETURNS_DEEP_STUBS);
        var storage = mock(UserStorage.class);
        when(runtime.userStorage()).thenReturn(storage);

        Player player = mockPlayer(UUID.randomUUID(), "Charlie", true);
        AtomicInteger attempts = new AtomicInteger();
        when(storage.saveBatch(any())).thenAnswer(inv -> {
            if (attempts.getAndIncrement() == 0) {
                return CompletableFuture.failedFuture(new IllegalStateException("disk full"));
            }
            return CompletableFuture.completedFuture(null);
        });

        var manager = new PetManagerImpl(runtime);
        manager.setRandomOnRespawn(player, true);

        var firstFlush = manager.flushDirtyAsync();
        assertTrue(firstFlush.isCompletedExceptionally());

        // Retry succeeds and persists the previously failed dirty entry
        assertEquals(1, manager.flushDirtyAsync().join());
        assertEquals(0, manager.flushDirtyAsync().join());
    }

    @Test
    void reloadCoordinatorGuardsReentrancyAndPreservesStateOnFailure() throws Exception {
        AtomicReference<String> liveState = new AtomicReference<>("v1");

        ReloadCoordinator concurrent = new ReloadCoordinator();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        concurrent.register("runtime", () -> {
            entered.countDown();
            assertTrue(proceed.await(5, TimeUnit.SECONDS));
            return ReloadPrepared.of(() -> liveState.set("v2"), () -> {});
        });

        var first = concurrent.reloadAsync(r -> Thread.ofVirtual().start(r));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        assertInstanceOf(ReloadReport.AlreadyRunning.class, concurrent.reloadSync());
        proceed.countDown();
        assertTrue(first.join().isSuccess());
        assertEquals("v2", liveState.get());
        assertEquals(1L, concurrent.reloadCount());

        // Failure in Stage 1 must not mutate liveState
        ReloadCoordinator failing = new ReloadCoordinator();
        failing.register("runtime", () -> {
            throw new IllegalStateException("broken yaml");
        });
        ReloadReport failReport = failing.reloadSync();
        assertInstanceOf(ReloadReport.Failure.class, failReport);
        assertEquals("v2", liveState.get());
    }

    private static void assertCancelled(CompletableFuture<?> future) {
        assertTrue(future.isCompletedExceptionally(), "Expected cancelled/failed future");
        Throwable thrown = assertThrows(RuntimeException.class, future::join);
        Throwable root = thrown.getCause() != null ? thrown.getCause() : thrown;
        assertInstanceOf(java.util.concurrent.CancellationException.class, root);
    }

    private static Player mockPlayer(UUID uuid, String name, boolean online) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getName()).thenReturn(name);
        when(player.isOnline()).thenReturn(online);
        return player;
    }

    private static UserPetData userData(UUID uuid, String name, String petId) {
        return new UserPetData(uuid, name, petId, true, null, true, false);
    }
}
