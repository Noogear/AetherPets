package com.aether.pets.storage;

import com.aether.pets.api.pet.UserPetData;

import java.util.Collection;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous persistence contract for per-player pet preferences.
 */
public interface UserStorage {

    CompletableFuture<Void> init();

    CompletableFuture<UserPetData> load(UUID uuid, String defaultPetId);

    default CompletableFuture<UserPetData> load(
        UUID uuid,
        String defaultPetId,
        boolean defaultEnabled,
        boolean defaultNicknameVisible
    ) {
        return load(uuid, defaultPetId);
    }

    CompletableFuture<Void> save(UserPetData data);

    default CompletableFuture<Void> saveBatch(Collection<UserPetData> batch) {
        if (batch == null || batch.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<?>[] futures = batch.stream()
            .map(this::save)
            .toArray(CompletableFuture[]::new);
        return CompletableFuture.allOf(futures);
    }

    void close();
}
