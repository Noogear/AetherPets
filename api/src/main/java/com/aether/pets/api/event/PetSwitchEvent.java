package com.aether.pets.api.event;

import com.aether.pets.api.pet.PetDefinition;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class PetSwitchEvent extends Event implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();

    private final Player owner;
    private final @Nullable PetDefinition previous;
    private final PetDefinition next;
    private boolean cancelled;

    public PetSwitchEvent(Player owner, @Nullable PetDefinition previous, PetDefinition next) {
        this.owner = owner;
        this.previous = previous;
        this.next = next;
    }

    public Player getOwner() {
        return owner;
    }

    public @Nullable PetDefinition getPrevious() {
        return previous;
    }

    public PetDefinition getNext() {
        return next;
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
