package com.aether.pets.api.event;

import com.aether.pets.api.action.PetAction;
import com.aether.pets.api.action.StopReason;
import com.aether.pets.api.pet.ActivePet;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

public class PetActionEndEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();

    private final ActivePet pet;
    private final PetAction action;
    private final StopReason reason;

    public PetActionEndEvent(ActivePet pet, PetAction action, StopReason reason) {
        this.pet = pet;
        this.action = action;
        this.reason = reason;
    }

    public ActivePet getPet() {
        return pet;
    }

    public PetAction getAction() {
        return action;
    }

    public StopReason getReason() {
        return reason;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
