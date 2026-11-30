package com.aether.pets.api.action;

import com.github.retrooper.packetevents.protocol.entity.type.EntityType;

import java.util.Collection;
import java.util.Optional;
import java.util.function.Supplier;

public interface ActionRegistry {

    void register(String id, ActionCategory category, Supplier<PetAction> factory);

    default void registerSpeciesAction(String semanticId, EntityType entityType, Supplier<PetAction> factory) {
    }

    Optional<PetAction> create(String id);

    default Optional<PetAction> createForEntity(String id, EntityType entityType) {
        return create(id);
    }

    Collection<String> getIds();

    Collection<String> getIdsByCategory(ActionCategory category);
}
