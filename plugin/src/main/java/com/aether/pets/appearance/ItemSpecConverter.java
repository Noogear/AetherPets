package com.aether.pets.appearance;

import com.aether.pets.api.appearance.ItemSpec;
import com.aether.pets.api.appearance.SkinSpec;
import com.aether.hook.skin.SkinService.ResolvedSkin;
import com.aether.hook.skin.SkinService;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemType;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Converts declarative {@link ItemSpec} instances to Bukkit / PacketEvents stacks, caching static
 * items and resolved mirror skull heads via {@link SkinService}.
 */
public final class ItemSpecConverter {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final ConcurrentHashMap<ItemSpec, org.bukkit.inventory.ItemStack> BUKKIT_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<ItemSpec, ItemStack> PE_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, org.bukkit.inventory.ItemStack> SKULL_CACHE = new ConcurrentHashMap<>();
    private static volatile @Nullable SkinService skinService;

    private ItemSpecConverter() {
    }

    public static void bindSkinService(@Nullable SkinService service) {
        skinService = service;
    }

    public static void clearCache() {
        BUKKIT_CACHE.clear();
        PE_CACHE.clear();
        SKULL_CACHE.clear();
    }

    public static org.bukkit.inventory.ItemStack toBukkit(@Nullable ItemSpec spec, @Nullable Player owner) {
        if (spec == null || EntityCapabilities.isAir(spec.material())) {
            return new org.bukkit.inventory.ItemStack(Material.AIR);
        }
        if (spec.skullSkin() instanceof SkinSpec.Mirror && owner != null) {
            String key = spec.hashCode() + ":" + owner.getUniqueId();
            return SKULL_CACHE.computeIfAbsent(key, ignored -> buildBukkit(spec, owner)).clone();
        }
        if (spec.skullSkin() instanceof SkinSpec.Named) {
            return buildBukkit(spec, owner);
        }
        return BUKKIT_CACHE.computeIfAbsent(spec, s -> buildBukkit(s, null)).clone();
    }

    public static ItemStack toPacketEvents(@Nullable ItemSpec spec, @Nullable Player owner) {
        if (spec == null || EntityCapabilities.isAir(spec.material())) {
            return ItemStack.EMPTY;
        }
        if (isPlainMaterialOnly(spec) || Bukkit.getServer() == null) {
            return PE_CACHE.computeIfAbsent(spec, s -> toSimplePacketEvents(s.material()));
        }
        if (spec.skullSkin() instanceof SkinSpec.Mirror || spec.skullSkin() instanceof SkinSpec.Named) {
            return SpigotConversionUtil.fromBukkitItemStack(toBukkit(spec, owner));
        }
        return PE_CACHE.computeIfAbsent(spec, s -> SpigotConversionUtil.fromBukkitItemStack(toBukkit(s, null)));
    }

    private static boolean isPlainMaterialOnly(ItemSpec spec) {
        return spec.displayName() == null
            && spec.lore().isEmpty()
            && spec.customModelData() == null
            && spec.leatherColorRgb() == null
            && spec.skullSkin() == null
            && spec.trimMaterial() == null
            && spec.trimPattern() == null;
    }

    private static ItemStack toSimplePacketEvents(Material material) {
        ItemType peType = ItemTypes.getByName("minecraft:" + material.name().toLowerCase(Locale.ROOT));
        return peType != null ? ItemStack.builder().type(peType).build() : ItemStack.EMPTY;
    }

    private static org.bukkit.inventory.ItemStack buildBukkit(ItemSpec spec, @Nullable Player owner) {
        org.bukkit.inventory.ItemStack item = new org.bukkit.inventory.ItemStack(spec.material());
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }

        if (spec.displayName() != null && !spec.displayName().isBlank()) {
            meta.displayName(MINI_MESSAGE.deserialize("<!italic>" + spec.displayName()));
        }

        if (!spec.lore().isEmpty()) {
            List<Component> lore = new ArrayList<>(spec.lore().size());
            for (String line : spec.lore()) {
                lore.add(MINI_MESSAGE.deserialize("<!italic>" + line));
            }
            meta.lore(lore);
        }

        if (spec.customModelData() != null) {
            meta.setCustomModelData(spec.customModelData());
        }

        if (spec.leatherColorRgb() != null && meta instanceof LeatherArmorMeta leatherMeta) {
            leatherMeta.setColor(Color.fromRGB(spec.leatherColorRgb()));
        }

        if (spec.trimMaterial() != null && spec.trimPattern() != null && meta instanceof ArmorMeta armorMeta) {
            TrimMaterial trimMat = parseRegistry(Registry.TRIM_MATERIAL, spec.trimMaterial());
            TrimPattern trimPat = parseRegistry(Registry.TRIM_PATTERN, spec.trimPattern());
            if (trimMat != null && trimPat != null) {
                armorMeta.setTrim(new ArmorTrim(trimMat, trimPat));
            }
        }

        if (spec.skullSkin() != null && meta instanceof SkullMeta skullMeta) {
            applySkullSkin(skullMeta, spec.skullSkin(), owner);
        }

        item.setItemMeta(meta);
        return item;
    }

    private static void applySkullSkin(SkullMeta skullMeta, SkinSpec skin, @Nullable Player owner) {
        if (skin instanceof SkinSpec.Mirror) {
            if (owner != null) {
                if (skinService != null) {
                    Optional<ResolvedSkin> resolved = skinService.resolveMirror(owner);
                    if (resolved.isPresent()) {
                        PlayerProfile profile = Bukkit.createProfile(owner.getUniqueId(), owner.getName());
                        profile.setProperty(new com.destroystokyo.paper.profile.ProfileProperty("textures", resolved.get().value(), resolved.get().signature()));
                        skullMeta.setPlayerProfile(profile);
                        return;
                    }
                }
                skullMeta.setPlayerProfile(owner.getPlayerProfile());
            }
            return;
        }
        if (skin instanceof SkinSpec.Named named && skinService != null) {
            skinService.getCachedNamed(named.identifier()).ifPresent(resolved -> {
                PlayerProfile profile = Bukkit.createProfile(UUID.nameUUIDFromBytes(resolved.value().getBytes()));
                profile.setProperty(new com.destroystokyo.paper.profile.ProfileProperty("textures", resolved.value(), resolved.signature()));
                skullMeta.setPlayerProfile(profile);
            });
            return;
        }
        if (skin instanceof SkinSpec.Texture texture && texture.value() != null && !texture.value().isBlank()) {
            PlayerProfile profile = Bukkit.createProfile(UUID.nameUUIDFromBytes(texture.value().getBytes()));
            if (texture.signature() != null && !texture.signature().isBlank()) {
                profile.setProperty(new ProfileProperty("textures", texture.value(), texture.signature()));
            } else {
                profile.setProperty(new ProfileProperty("textures", texture.value()));
            }
            skullMeta.setPlayerProfile(profile);
        }
    }

    private static <T extends org.bukkit.Keyed> @Nullable T parseRegistry(Registry<T> registry, String raw) {
        NamespacedKey key = NamespacedKey.fromString(raw.toLowerCase());
        return key != null ? registry.get(key) : null;
    }
}
