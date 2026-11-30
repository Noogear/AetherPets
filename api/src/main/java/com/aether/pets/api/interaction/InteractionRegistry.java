package com.aether.pets.api.interaction;

import java.util.List;

public interface InteractionRegistry {

    void register(PetInteractionHandler handler);

    void unregister(PetInteractionHandler handler);

    List<PetInteractionHandler> handlers();
}
