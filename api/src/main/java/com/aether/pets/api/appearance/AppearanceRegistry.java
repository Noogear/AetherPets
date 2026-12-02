package com.aether.pets.api.appearance;

import com.aether.gui.item.GuiItemSpec;
import com.aether.hook.skin.SkinSource;

import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.Set;

/**
 * Registry for {@link AppearanceFactory} implementations, enabling custom mob, display, or
 * third-party model appearances without modifying core pet logic.
 */
public interface AppearanceRegistry {

    void register(String typeId, AppearanceFactory factory);

    Optional<AppearanceFactory> get(String typeId);

    Set<String> registeredTypes();

    @FunctionalInterface
    interface AppearanceFactory {
        PetAppearance create(AppearanceSpec spec);
    }

    record AppearanceSpec(
        String appearanceType,
        String entityTypeName,
        double scale,
        boolean visible,
        boolean glowing,
        boolean baby,
        boolean smallArmorStand,
        boolean armorStandArms,
        boolean armorStandMarker,
        @Nullable SkinSource skin,
        @Nullable GuiItemSpec displayItem,
        java.util.Map<String, GuiItemSpec> equipment,
        java.util.Map<String, Object> properties
    ) {
    }
}
