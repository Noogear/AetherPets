package com.aether.pets.api.pet;

import com.aether.pets.api.appearance.AppearanceRegistry;
import com.aether.pets.api.appearance.ItemSpec;
import com.aether.pets.api.math.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Immutable pet configuration loaded from YAML pet profiles.
 */
public record PetDefinition(
    String id,
    String displayName,
    String permission,
    AppearanceRegistry.AppearanceSpec appearanceSpec,
    double scale,
    double heightOffset,
    Vec3 shoulderOffset,
    boolean interactable,
    float hitboxWidth,
    float hitboxHeight,
    ItemSpec displayItem,
    List<String> idleActions,
    @Nullable String defaultAction
) {
    public PetDefinition {
        idleActions = idleActions == null ? List.of() : List.copyOf(idleActions);
    }
}
