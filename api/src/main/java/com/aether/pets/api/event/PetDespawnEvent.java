package com.aether.pets.api.event;

import com.aether.pets.api.pet.ActivePet;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

public class PetDespawnEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();

    private final ActivePet pet;

    public PetDespawnEvent(ActivePet pet) {
        this.pet = pet;
    }

    public ActivePet getPet() {
        return pet;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
