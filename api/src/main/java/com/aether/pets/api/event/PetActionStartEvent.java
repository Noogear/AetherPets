package com.aether.pets.api.event;

import com.aether.pets.api.action.PetAction;
import com.aether.pets.api.pet.ActivePet;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

public class PetActionStartEvent extends Event implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();

    private final ActivePet pet;
    private final PetAction action;
    private boolean cancelled;

    public PetActionStartEvent(ActivePet pet, PetAction action) {
        this.pet = pet;
        this.action = action;
    }

    public ActivePet getPet() {
        return pet;
    }

    public PetAction getAction() {
        return action;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
