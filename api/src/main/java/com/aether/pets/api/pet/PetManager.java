package com.aether.pets.api.pet;

import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Central manager for pet definitions, user data, and active single-pet instances.
 */
public interface PetManager {

    Optional<PetDefinition> getDefinition(String petId);

    Collection<PetDefinition> getDefinitions();

    default int getDefinitionCount() {
        return getDefinitions().size();
    }

    List<PetDefinition> getUnlockedDefinitions(Player player);

    Optional<ActivePet> getActivePet(UUID ownerUuid);

    Collection<ActivePet> getActivePets();

    default int getActivePetCount() {
        return getActivePets().size();
    }

    Optional<UserPetData> getUserData(UUID ownerUuid);

    CompletableFuture<Void> spawnPet(Player owner, String petId);

    void despawnPet(UUID ownerUuid);

    CompletableFuture<Boolean> switchPet(Player owner, String petId);

    void setEnabled(Player owner, boolean enabled);

    void setNickname(Player owner, String nickname);

    void setNicknameVisible(Player owner, boolean visible);

    void setRandomOnRespawn(Player owner, boolean random);

    void reload();
}
