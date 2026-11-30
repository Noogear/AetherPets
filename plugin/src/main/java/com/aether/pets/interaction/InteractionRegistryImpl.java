package com.aether.pets.interaction;

import com.aether.pets.api.interaction.InteractionContext;
import com.aether.pets.api.interaction.InteractionRegistry;
import com.aether.pets.api.interaction.PetInteractionHandler;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class InteractionRegistryImpl implements InteractionRegistry {

    private final CopyOnWriteArrayList<PetInteractionHandler> handlers = new CopyOnWriteArrayList<>();

    @Override
    public void register(PetInteractionHandler handler) {
        handlers.add(handler);
        handlers.sort(Comparator.comparingInt(PetInteractionHandler::priority));
    }

    @Override
    public void unregister(PetInteractionHandler handler) {
        handlers.remove(handler);
    }

    @Override
    public List<PetInteractionHandler> handlers() {
        return List.copyOf(handlers);
    }

    public boolean dispatch(InteractionContext context) {
        for (PetInteractionHandler handler : handlers) {
            if (handler.handle(context)) {
                return true;
            }
        }
        return false;
    }
}
