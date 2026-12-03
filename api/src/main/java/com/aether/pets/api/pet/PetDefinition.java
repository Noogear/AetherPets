package com.aether.pets.api.pet;

import com.aether.pets.api.appearance.AppearanceRegistry;
import com.aether.item.GuiItemSpec;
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
    GuiItemSpec displayItem,
    List<String> idleActions,
    @Nullable String defaultAction,
    @Nullable String followModeOverride,
    @Nullable Double comfortRadiusOverride,
    @Nullable Double stopRadiusOverride,
    @Nullable Double personalRadiusOverride,
    @Nullable Double bobbingAmplitudeOverride,
    @Nullable Double bobbingFrequencyOverride,
    @Nullable Float nametagYOffsetOverride
) {
    public PetDefinition {
        idleActions = idleActions == null ? List.of() : List.copyOf(idleActions);
    }

    public PetDefinition(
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
        GuiItemSpec displayItem,
        List<String> idleActions,
        @Nullable String defaultAction
    ) {
        this(
            id, displayName, permission, appearanceSpec, scale, heightOffset, shoulderOffset,
            interactable, hitboxWidth, hitboxHeight, displayItem, idleActions, defaultAction,
            null, null, null, null, null, null, null
        );
    }
}
