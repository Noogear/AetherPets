package com.aether.pets.api.action;

import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * Per-pet action runtime coordinating priority preemption and cleanup rollback.
 */
public interface ActionStateMachine {

    boolean play(PetAction action);

    boolean stop(String actionId);

    void stopCategory(ActionCategory category);

    void stopCurrent();

    Optional<PetAction> getCurrentAction();

    default boolean hasActiveAction(@Nullable ActionCategory category) {
        if (category == null) {
            return getCurrentAction().isPresent();
        }
        return getCurrentAction().map(a -> a.category() == category).orElse(false);
    }
}
