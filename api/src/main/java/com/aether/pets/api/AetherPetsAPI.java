package com.aether.pets.api;

import com.aether.pets.api.action.ActionRegistry;
import com.aether.pets.api.appearance.AppearanceRegistry;
import com.aether.pets.api.interaction.InteractionRegistry;
import com.aether.pets.api.pet.PetManager;

/**
 * Primary service locator for AetherPets API consumers.
 */
public final class AetherPetsAPI {

    private static volatile Provider provider;

    private AetherPetsAPI() {
    }

    public static void setProvider(Provider newProvider) {
        provider = newProvider;
    }

    public static Provider get() {
        Provider current = provider;
        if (current == null) {
            throw new IllegalStateException("AetherPetsAPI is not initialized yet.");
        }
        return current;
    }

    public static PetManager petManager() {
        return get().petManager();
    }

    public static AppearanceRegistry appearanceRegistry() {
        return get().appearanceRegistry();
    }

    public static ActionRegistry actionRegistry() {
        return get().actionRegistry();
    }

    public static InteractionRegistry interactionRegistry() {
        return get().interactionRegistry();
    }

    public interface Provider {
        PetManager petManager();

        AppearanceRegistry appearanceRegistry();

        ActionRegistry actionRegistry();

        InteractionRegistry interactionRegistry();
    }
}
