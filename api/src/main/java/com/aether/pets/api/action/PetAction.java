package com.aether.pets.api.action;

/**
 * Modular pet behavior / animation unit supporting idle, appearance, emote, and combat tracks.
 */
public interface PetAction {

    String id();

    ActionCategory category();

    default int priority() {
        return category().defaultPriority();
    }

    default boolean isBlockingMovement() {
        return false;
    }

    default boolean suppressesBobbing() {
        return false;
    }

    default void onStart(ActionContext ctx) {
    }

    ActionResult tick(ActionContext ctx, int elapsedTicks);

    default void onStop(ActionContext ctx, StopReason reason) {
    }
}
