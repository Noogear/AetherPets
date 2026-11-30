package com.aether.pets.api.interaction;

/**
 * Chain-of-responsibility handler for packet-level pet interactions.
 * Lower numeric priority executes earlier. Returning {@code true} stops propagation.
 */
public interface PetInteractionHandler {

    default int priority() {
        return 100;
    }

    boolean handle(InteractionContext context);
}
