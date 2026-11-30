package com.aether.pets.api.action;

/**
 * High-level semantic categories for pet actions. Higher-priority categories may preempt lower ones.
 */
public enum ActionCategory {
    IDLE(10),
    REACTION(15),
    APPEARANCE(20),
    EMOTE(30),
    COMBAT(40);

    private final int defaultPriority;

    ActionCategory(int defaultPriority) {
        this.defaultPriority = defaultPriority;
    }

    public int defaultPriority() {
        return defaultPriority;
    }
}
