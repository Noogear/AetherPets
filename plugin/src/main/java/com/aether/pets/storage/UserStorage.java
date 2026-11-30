package com.aether.pets.storage;

import com.aether.pets.api.pet.UserPetData;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous persistence contract for per-player pet preferences.
 */
public interface UserStorage {

    CompletableFuture<Void> init();

    CompletableFuture<UserPetData> load(UUID uuid, String defaultPetId);

    CompletableFuture<Void> save(UserPetData data);

    void close();
}
