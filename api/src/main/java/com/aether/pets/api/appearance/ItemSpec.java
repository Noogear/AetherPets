package com.aether.pets.api.appearance;

import org.bukkit.Material;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Declarative item descriptor independent of Bukkit ItemStack instances until conversion.
 */
public record ItemSpec(
    Material material,
    @Nullable String displayName,
    List<String> lore,
    @Nullable Integer customModelData,
    @Nullable Integer leatherColorRgb,
    @Nullable SkinSpec skullSkin,
    @Nullable String trimMaterial,
    @Nullable String trimPattern
) {
    public ItemSpec {
        lore = lore == null ? List.of() : List.copyOf(lore);
    }

    public static ItemSpec simple(Material material) {
        return new ItemSpec(material, null, List.of(), null, null, null, null, null);
    }
}
