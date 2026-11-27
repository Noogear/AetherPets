package com.aetherpets.runtime;

import com.aetherpets.packet.PacketDispatcher;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Sharded pool of {@link PetEventLoop} workers using least-loaded sticky owner affinity
 * and staggered tick phasing to flatten CPU and Netty egress spikes across cores.
 */
public final class PetEventLoopGroup {

    private final PetEventLoop[] workers;
    private final ConcurrentHashMap<UUID, PetEventLoop> shardBindings = new ConcurrentHashMap<>();

    public PetEventLoopGroup(
        int configuredWorkers,
        @Nullable PacketDispatcher packetDispatcher,
        @Nullable Consumer<Throwable> errorHandler
    ) {
        int count = resolveWorkerCount(configuredWorkers);
        this.workers = new PetEventLoop[count];
        for (int i = 0; i < count; i++) {
            this.workers[i] = new PetEventLoop(
                i,
                count,
                "AetherPets-Loop-" + i,
                packetDispatcher,
                errorHandler
            );
        }
    }

    public static int resolveWorkerCount(int configured) {
        if (configured > 0) {
            return Math.max(1, Math.min(8, configured));
        }
        return Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
    }

    public void start() {
        for (PetEventLoop worker : workers) {
            worker.start();
        }
    }

    public void shutdown(long timeoutMillis) {
        shardBindings.clear();
        for (PetEventLoop worker : workers) {
            worker.shutdown(timeoutMillis);
        }
    }

    public PetEventLoop assignShard(UUID ownerUuid) {
        PetEventLoop existing = shardBindings.get(ownerUuid);
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            PetEventLoop rechecked = shardBindings.get(ownerUuid);
            if (rechecked != null) {
                return rechecked;
            }
            PetEventLoop chosen = selectLeastLoaded(ownerUuid);
            chosen.incrementAssignedLoad();
            shardBindings.put(ownerUuid, chosen);
            return chosen;
        }
    }

    public void releaseShard(UUID ownerUuid) {
        PetEventLoop removed = shardBindings.remove(ownerUuid);
        if (removed != null) {
            removed.decrementAssignedLoad();
        }
    }

    public PetEventLoop shardFor(UUID ownerUuid) {
        PetEventLoop bound = shardBindings.get(ownerUuid);
        if (bound != null) {
            return bound;
        }
        if (workers.length == 1) {
            return workers[0];
        }
        return workers[Math.floorMod(ownerUuid.hashCode(), workers.length)];
    }

    public PetEventLoop shardAt(int index) {
        return workers[index];
    }

    public PetEventLoop primaryLoop() {
        return workers[0];
    }

    public int workerCount() {
        return workers.length;
    }

    public int totalPendingCommands() {
        int total = 0;
        for (PetEventLoop worker : workers) {
            total += worker.pendingCommands();
        }
        return total;
    }

    public long maxLastTickDurationNanos() {
        long max = 0L;
        for (PetEventLoop worker : workers) {
            max = Math.max(max, worker.lastTickDurationNanos());
        }
        return max;
    }

    public int totalLastFlushedUsers() {
        int total = 0;
        for (PetEventLoop worker : workers) {
            total += worker.lastFlushedUsers();
        }
        return total;
    }

    public List<ShardStats> shardStats() {
        List<ShardStats> stats = new ArrayList<>(workers.length);
        for (PetEventLoop worker : workers) {
            stats.add(new ShardStats(
                worker.shardIndex(),
                worker.name(),
                worker.activeCount(),
                worker.pendingCommands(),
                worker.lastTickDurationNanos() / 1_000L,
                worker.lastFlushedUsers()
            ));
        }
        return List.copyOf(stats);
    }

    private PetEventLoop selectLeastLoaded(UUID ownerUuid) {
        if (workers.length == 1) {
            return workers[0];
        }
        int startIndex = Math.floorMod(ownerUuid.hashCode(), workers.length);
        PetEventLoop best = workers[startIndex];
        int bestLoad = best.assignedLoad();
        for (int offset = 1; offset < workers.length; offset++) {
            PetEventLoop candidate = workers[(startIndex + offset) % workers.length];
            int load = candidate.assignedLoad();
            if (load < bestLoad) {
                best = candidate;
                bestLoad = load;
            }
        }
        return best;
    }

    public record ShardStats(
        int index,
        String name,
        int activePets,
        int pendingCommands,
        long lastTickMicros,
        int lastFlushedUsers
    ) {
    }
}
