package com.aether.pets.api.event;

import com.aether.pets.api.pet.PetDefinition;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

public class PetSpawnEvent extends Event implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();

    private final Player owner;
    private final PetDefinition definition;
    private boolean cancelled;

    public PetSpawnEvent(Player owner, PetDefinition definition) {
        this.owner = owner;
        this.definition = definition;
    }

    public Player getOwner() {
        return owner;
    }

    public PetDefinition getDefinition() {
        return definition;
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
