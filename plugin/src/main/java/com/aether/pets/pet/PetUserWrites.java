package com.aether.pets.pet;

import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.storage.UserStorage;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Keep the latest unsaved session available during a quick reconnect. */
final class PetUserWrites {
    private final Map<UUID, UserPetData> dirty = new HashMap<>();
    private final Map<UUID, Map<UUID, UserPetData>> pending = new HashMap<>();
    private CompletableFuture<Void> tail = CompletableFuture.completedFuture(null);

    synchronized boolean isDirty() { return !dirty.isEmpty(); }

    synchronized void mark(UserPetData data) {
        dirty.put(data.uuid(), data);
    }

    synchronized UserPetData latest(UUID id) {
        var batch = pending.get(id);
        return dirty.getOrDefault(id, batch == null ? null : batch.get(id));
    }

    synchronized CompletableFuture<Integer> saveOne(UserStorage storage, UserPetData data) {
        dirty.remove(data.uuid());
        return enqueue(storage, Map.of(data.uuid(), data));
    }

    synchronized CompletableFuture<Integer> flush(UserStorage storage) {
        if (dirty.isEmpty()) return tail.thenApply(_ -> 0);
        var batch = Map.copyOf(dirty);
        dirty.clear();
        return enqueue(storage, batch);
    }

    synchronized CompletableFuture<Integer> finish(UserStorage storage) {
        return tail.handle((_, _) -> null).thenCompose(_ -> flush(storage));
    }

    private CompletableFuture<Integer> enqueue(UserStorage storage, Map<UUID, UserPetData> batch) {
        batch.keySet().forEach(id -> pending.put(id, batch));
        tail = tail.handle((_, _) -> null)
                .thenCompose(_ -> storage.saveBatch(batch.values()))
                .whenComplete((_, failure) -> {
                    synchronized (this) {
                        batch.forEach((id, data) -> {
                            if (pending.get(id) == batch) {
                                pending.remove(id);
                                if (failure != null) dirty.putIfAbsent(id, data);
                            }
                        });
                    }
                });
        return tail.thenApply(_ -> batch.size());
    }
}
