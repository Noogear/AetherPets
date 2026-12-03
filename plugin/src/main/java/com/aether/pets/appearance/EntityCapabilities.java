package com.aether.pets.appearance;

import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import org.bukkit.Material;
import org.jetbrains.annotations.Nullable;

import java.util.IdentityHashMap;
import java.util.Optional;

/**
 * O(1) bitmask-backed entity capability and archetype registry spanning Minecraft 1.21.4 through
 * latest (1.21.11 / 26.x). Consolidates equipment slots, skeletal animation support, pose validity,
 * and body archetype classification with zero per-call {@code Set.contains} chains on hot paths.
 */
public final class EntityCapabilities {

    public enum Archetype {
        HUMANOID,
        ARMOR_STAND,
        TAMEABLE,
        QUADRUPED,
        FLYING,
        AQUATIC,
        SLIME_LIKE,
        STATIC_SHELL,
        BOSS,
        DISPLAY
    }

    public static final int FLAG_LIVING = 1;
    public static final int FLAG_ARM_SWING = 1 << 1;
    public static final int FLAG_CROUCH_POSE = 1 << 2;
    public static final int FLAG_SLEEP_POSE = 1 << 3;
    public static final int FLAG_SITTING_POSE = 1 << 4;
    public static final int FLAG_TAMEABLE_SIT = 1 << 5;
    public static final int FLAG_DISPLAY_TRANSFORM = 1 << 6;
    public static final int FLAG_HAND_ITEM = 1 << 7;
    public static final int FLAG_ITEM_DISPLAY_SWAP = 1 << 8;
    public static final int FLAG_FULL_HUMANOID = 1 << 9;
    public static final int FLAG_BODY_WEARER = 1 << 10;
    public static final int FLAG_BABY_AGEABLE = 1 << 11;
    public static final int FLAG_BABY_PIGLIN = 1 << 12;

    private static final int DEFAULT_QUADRUPED_FLAGS = FLAG_LIVING;
    private static final Profile DEFAULT_QUADRUPED = new Profile(Archetype.QUADRUPED, DEFAULT_QUADRUPED_FLAGS);
    private static final Profile NON_LIVING_INTERACTION = new Profile(Archetype.STATIC_SHELL, 0);

    private static final IdentityHashMap<EntityType, Profile> PROFILES = new IdentityHashMap<>(96);

    static {
        // Humanoid avatars with full armor, hand item, swing, crouch, sleep
        registerAll(Archetype.HUMANOID,
            FLAG_LIVING | FLAG_ARM_SWING | FLAG_CROUCH_POSE | FLAG_SLEEP_POSE | FLAG_HAND_ITEM | FLAG_FULL_HUMANOID,
            EntityTypes.PLAYER, EntityTypes.MANNEQUIN);

        // Full humanoid mobs with armor + hand item + swing
        registerAll(Archetype.HUMANOID,
            FLAG_LIVING | FLAG_ARM_SWING | FLAG_HAND_ITEM | FLAG_FULL_HUMANOID | FLAG_BABY_AGEABLE,
            EntityTypes.ZOMBIE, EntityTypes.HUSK, EntityTypes.DROWNED, EntityTypes.ZOMBIE_VILLAGER,
            EntityTypes.ZOMBIFIED_PIGLIN);

        registerAll(Archetype.HUMANOID,
            FLAG_LIVING | FLAG_ARM_SWING | FLAG_HAND_ITEM | FLAG_FULL_HUMANOID,
            EntityTypes.SKELETON, EntityTypes.STRAY, EntityTypes.BOGGED,
            EntityTypes.PARCHED, EntityTypes.WITHER_SKELETON, EntityTypes.PIGLIN_BRUTE,
            EntityTypes.GIANT);

        register(EntityTypes.PIGLIN, Archetype.HUMANOID,
            FLAG_LIVING | FLAG_ARM_SWING | FLAG_HAND_ITEM | FLAG_FULL_HUMANOID | FLAG_BABY_PIGLIN);

        // Humanoid/illager casters & villagers
        register(EntityTypes.VILLAGER, Archetype.HUMANOID,
            FLAG_LIVING | FLAG_ARM_SWING | FLAG_SLEEP_POSE | FLAG_HAND_ITEM | FLAG_BABY_AGEABLE);
        register(EntityTypes.WANDERING_TRADER, Archetype.HUMANOID,
            FLAG_LIVING | FLAG_ARM_SWING | FLAG_SLEEP_POSE | FLAG_HAND_ITEM);

        registerAll(Archetype.HUMANOID,
            FLAG_LIVING | FLAG_ARM_SWING | FLAG_HAND_ITEM,
            EntityTypes.PILLAGER, EntityTypes.VINDICATOR, EntityTypes.EVOKER,
            EntityTypes.ILLUSIONER, EntityTypes.WITCH, EntityTypes.COPPER_GOLEM);

        registerAll(Archetype.HUMANOID,
            FLAG_LIVING | FLAG_ARM_SWING,
            EntityTypes.IRON_GOLEM, EntityTypes.SNOW_GOLEM, EntityTypes.ENDERMAN, EntityTypes.CREAKING);

        registerAll(Archetype.HUMANOID, FLAG_LIVING, EntityTypes.CREEPER);

        // Armor stand rig
        register(EntityTypes.ARMOR_STAND, Archetype.ARMOR_STAND,
            FLAG_LIVING | FLAG_HAND_ITEM | FLAG_FULL_HUMANOID);

        // Display & Interaction entities (non-living)
        register(EntityTypes.ITEM_DISPLAY, Archetype.DISPLAY, FLAG_DISPLAY_TRANSFORM | FLAG_ITEM_DISPLAY_SWAP);
        registerAll(Archetype.DISPLAY, FLAG_DISPLAY_TRANSFORM,
            EntityTypes.BLOCK_DISPLAY, EntityTypes.TEXT_DISPLAY);
        PROFILES.put(EntityTypes.INTERACTION, NON_LIVING_INTERACTION);

        // Tameable animals
        register(EntityTypes.WOLF, Archetype.TAMEABLE, FLAG_LIVING | FLAG_TAMEABLE_SIT | FLAG_BODY_WEARER | FLAG_BABY_AGEABLE);
        register(EntityTypes.CAT, Archetype.TAMEABLE, FLAG_LIVING | FLAG_TAMEABLE_SIT | FLAG_BABY_AGEABLE);
        register(EntityTypes.PARROT, Archetype.FLYING, FLAG_LIVING | FLAG_TAMEABLE_SIT);

        // Flying mobs
        register(EntityTypes.ALLAY, Archetype.FLYING, FLAG_LIVING | FLAG_ARM_SWING | FLAG_HAND_ITEM);
        register(EntityTypes.VEX, Archetype.FLYING, FLAG_LIVING | FLAG_ARM_SWING | FLAG_HAND_ITEM);
        register(EntityTypes.HAPPY_GHAST, Archetype.FLYING, FLAG_LIVING | FLAG_BODY_WEARER | FLAG_BABY_AGEABLE);
        registerAll(Archetype.FLYING, FLAG_LIVING | FLAG_BABY_AGEABLE,
            EntityTypes.BEE, EntityTypes.CHICKEN);
        registerAll(Archetype.FLYING, FLAG_LIVING,
            EntityTypes.BAT, EntityTypes.PHANTOM, EntityTypes.BLAZE,
            EntityTypes.GHAST, EntityTypes.BREEZE);

        // Aquatic mobs
        register(EntityTypes.DOLPHIN, Archetype.AQUATIC, FLAG_LIVING | FLAG_HAND_ITEM);
        registerAll(Archetype.AQUATIC, FLAG_LIVING | FLAG_BODY_WEARER | FLAG_BABY_AGEABLE,
            EntityTypes.NAUTILUS, EntityTypes.ZOMBIE_NAUTILUS);
        registerAll(Archetype.AQUATIC, FLAG_LIVING | FLAG_BABY_AGEABLE,
            EntityTypes.AXOLOTL, EntityTypes.TURTLE);
        registerAll(Archetype.AQUATIC, FLAG_LIVING,
            EntityTypes.COD, EntityTypes.SALMON, EntityTypes.PUFFERFISH,
            EntityTypes.TROPICAL_FISH, EntityTypes.SQUID, EntityTypes.GLOW_SQUID,
            EntityTypes.GUARDIAN, EntityTypes.ELDER_GUARDIAN, EntityTypes.TADPOLE);

        // Slime-like, Shell, Boss
        registerAll(Archetype.SLIME_LIKE, FLAG_LIVING, EntityTypes.SLIME, EntityTypes.MAGMA_CUBE);
        register(EntityTypes.SHULKER, Archetype.STATIC_SHELL, FLAG_LIVING);
        register(EntityTypes.WARDEN, Archetype.BOSS, FLAG_LIVING | FLAG_ARM_SWING);
        registerAll(Archetype.BOSS, FLAG_LIVING, EntityTypes.ENDER_DRAGON, EntityTypes.WITHER);

        // Special quadrupeds (hand holders / body wearers / sitters / ageables)
        registerAll(Archetype.QUADRUPED, FLAG_LIVING | FLAG_HAND_ITEM | FLAG_BABY_AGEABLE, EntityTypes.FOX, EntityTypes.PANDA);
        registerAll(Archetype.QUADRUPED, FLAG_LIVING | FLAG_BODY_WEARER | FLAG_BABY_AGEABLE,
            EntityTypes.HORSE, EntityTypes.LLAMA, EntityTypes.TRADER_LLAMA);
        registerAll(Archetype.QUADRUPED, FLAG_LIVING | FLAG_SITTING_POSE | FLAG_BABY_AGEABLE,
            EntityTypes.CAMEL, EntityTypes.CAMEL_HUSK);
        registerAll(Archetype.QUADRUPED, FLAG_LIVING | FLAG_BABY_AGEABLE,
            EntityTypes.COW, EntityTypes.PIG, EntityTypes.SHEEP, EntityTypes.DONKEY, EntityTypes.MULE,
            EntityTypes.SKELETON_HORSE, EntityTypes.ZOMBIE_HORSE, EntityTypes.SNIFFER, EntityTypes.ARMADILLO,
            EntityTypes.POLAR_BEAR, EntityTypes.GOAT, EntityTypes.HOGLIN, EntityTypes.STRIDER,
            EntityTypes.OCELOT, EntityTypes.RABBIT, EntityTypes.MOOSHROOM, EntityTypes.ZOGLIN);
    }

    private EntityCapabilities() {
    }

    private static void register(EntityType type, Archetype archetype, int flags) {
        PROFILES.put(type, new Profile(archetype, flags));
    }

    private static void registerAll(Archetype archetype, int flags, EntityType... types) {
        Profile p = new Profile(archetype, flags);
        for (EntityType type : types) {
            PROFILES.put(type, p);
        }
    }

    public static boolean isAir(@Nullable Material material) {
        return material == null
            || material == Material.AIR
            || material == Material.CAVE_AIR
            || material == Material.VOID_AIR;
    }

    public static Profile profile(@Nullable EntityType type) {
        if (type == null) {
            return DEFAULT_QUADRUPED;
        }
        return PROFILES.getOrDefault(type, DEFAULT_QUADRUPED);
    }

    public static int flags(@Nullable EntityType type) {
        return profile(type).flags();
    }

    public static Archetype archetype(@Nullable EntityType type) {
        return profile(type).archetype();
    }

    public static boolean isLiving(@Nullable EntityType type) {
        return (flags(type) & FLAG_LIVING) != 0;
    }

    public static boolean supportsArmSwing(@Nullable EntityType type) {
        return (flags(type) & FLAG_ARM_SWING) != 0;
    }

    public static boolean supportsCrouchPose(@Nullable EntityType type) {
        return (flags(type) & FLAG_CROUCH_POSE) != 0;
    }

    public static boolean supportsSleepPose(@Nullable EntityType type) {
        return (flags(type) & FLAG_SLEEP_POSE) != 0;
    }

    public static boolean supportsSittingPose(@Nullable EntityType type) {
        return (flags(type) & FLAG_SITTING_POSE) != 0;
    }

    public static boolean supportsTameableSit(@Nullable EntityType type) {
        return (flags(type) & FLAG_TAMEABLE_SIT) != 0;
    }

    public static boolean supportsDisplayTransform(@Nullable EntityType type) {
        return (flags(type) & FLAG_DISPLAY_TRANSFORM) != 0;
    }

    public static boolean supportsHandItem(@Nullable EntityType type) {
        return (flags(type) & FLAG_HAND_ITEM) != 0;
    }

    public static boolean supportsItemDisplaySwap(@Nullable EntityType entityType) {
        return (flags(entityType) & FLAG_ITEM_DISPLAY_SWAP) != 0;
    }

    public static boolean supportsAnyEquipment(@Nullable EntityType entityType) {
        return (flags(entityType) & (FLAG_FULL_HUMANOID | FLAG_HAND_ITEM | FLAG_BODY_WEARER | FLAG_ITEM_DISPLAY_SWAP)) != 0;
    }

    public static boolean supportsBaby(@Nullable EntityType type) {
        return (flags(type) & (FLAG_BABY_AGEABLE | FLAG_BABY_PIGLIN)) != 0;
    }

    /**
     * Returns the protocol DataWatcher index storing {@code isBaby} for the given entity type,
     * or {@code -1} when the entity type does not support baby metadata.
     */
    public static int babyMetadataIndex(@Nullable EntityType type) {
        int f = flags(type);
        if ((f & FLAG_BABY_PIGLIN) != 0) {
            return com.aether.packet.MetadataSchemaRegistry.PIGLIN_IS_BABY;
        }
        if ((f & FLAG_BABY_AGEABLE) != 0) {
            return com.aether.packet.MetadataSchemaRegistry.AGEABLE_IS_BABY;
        }
        return -1;
    }

    /**
     * Returns whether sending an explicit {@link EntityPose} packet is semantically meaningful
     * for the target entity's client model across MC 1.21.4+.
     */
    public static boolean isPoseSupported(@Nullable EntityType type, @Nullable EntityPose pose) {
        if (type == null || pose == null || type.equals(EntityTypes.ARMOR_STAND)) {
            return false;
        }
        int f = flags(type);
        if ((f & FLAG_LIVING) == 0) {
            return false;
        }
        return switch (pose) {
            case STANDING, SWIMMING, DYING -> true;
            case CROUCHING, FALL_FLYING, SPIN_ATTACK -> (f & FLAG_CROUCH_POSE) != 0;
            case SLEEPING -> (f & FLAG_SLEEP_POSE) != 0;
            case SITTING -> (f & FLAG_SITTING_POSE) != 0;
            case ROARING -> type.equals(EntityTypes.WARDEN);
            case SNIFFING, DIGGING -> type.equals(EntityTypes.SNIFFER) || type.equals(EntityTypes.WARDEN);
            case EMERGING -> type.equals(EntityTypes.WARDEN);
            case CROAKING, USING_TONGUE -> type.equals(EntityTypes.FROG);
            case LONG_JUMPING -> type.equals(EntityTypes.GOAT) || type.equals(EntityTypes.FROG);
            case INHALING, SHOOTING -> type.equals(EntityTypes.BREEZE);
            case SLIDING -> false;
        };
    }

    public static Optional<EquipmentSlot> resolveTargetSlot(@Nullable EntityType entityType, @Nullable Material material) {
        if (entityType == null || isAir(material)) {
            return Optional.empty();
        }
        int f = flags(entityType);
        if ((f & FLAG_ITEM_DISPLAY_SWAP) != 0) {
            return Optional.of(EquipmentSlot.MAIN_HAND);
        }

        String matName = material.name();
        if ((f & FLAG_FULL_HUMANOID) != 0) {
            if (isHelmetLike(matName)) return Optional.of(EquipmentSlot.HELMET);
            if (isChestplateLike(matName)) return Optional.of(EquipmentSlot.CHEST_PLATE);
            if (isLeggingsLike(matName)) return Optional.of(EquipmentSlot.LEGGINGS);
            if (isBootsLike(matName)) return Optional.of(EquipmentSlot.BOOTS);
            return Optional.of(EquipmentSlot.MAIN_HAND);
        }

        if ((f & FLAG_BODY_WEARER) != 0 && isBodyArmorLike(entityType, matName)) {
            return Optional.of(EquipmentSlot.BODY);
        }

        if ((f & FLAG_HAND_ITEM) != 0) {
            return Optional.of(EquipmentSlot.MAIN_HAND);
        }

        return Optional.empty();
    }

    /**
     * Resolves target equipment slot taking custom item metadata (custom model data, item model,
     * equippable component) into account so custom hats can equip on humanoid head slots.
     */
    public static Optional<EquipmentSlot> resolveTargetSlot(
        @Nullable EntityType entityType,
        @Nullable org.bukkit.inventory.ItemStack item,
        boolean allowCustomHats
    ) {
        if (entityType == null || item == null || isAir(item.getType())) {
            return Optional.empty();
        }
        int f = flags(entityType);
        if ((f & FLAG_ITEM_DISPLAY_SWAP) != 0) {
            return Optional.of(EquipmentSlot.MAIN_HAND);
        }
        String matName = item.getType().name();
        if ((f & FLAG_FULL_HUMANOID) != 0) {
            if (isHelmetLike(matName)) return Optional.of(EquipmentSlot.HELMET);
            if (isChestplateLike(matName)) return Optional.of(EquipmentSlot.CHEST_PLATE);
            if (isLeggingsLike(matName)) return Optional.of(EquipmentSlot.LEGGINGS);
            if (isBootsLike(matName)) return Optional.of(EquipmentSlot.BOOTS);
            if (allowCustomHats && isCustomHatCandidate(item)) {
                return Optional.of(EquipmentSlot.HELMET);
            }
            return Optional.of(EquipmentSlot.MAIN_HAND);
        }
        return resolveTargetSlot(entityType, item.getType());
    }

    private static boolean isCustomHatCandidate(org.bukkit.inventory.ItemStack item) {
        if (!item.hasItemMeta()) {
            return false;
        }
        org.bukkit.inventory.meta.ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return false;
        }
        try {
            if (meta.hasCustomModelData() || meta.hasItemModel()) {
                return true;
            }
            if (meta.hasEquippable()) {
                var eq = meta.getEquippable();
                return eq != null && eq.getSlot() == org.bukkit.inventory.EquipmentSlot.HEAD;
            }
        } catch (Throwable ignored) {
            return meta.hasCustomModelData();
        }
        return false;
    }

    private static boolean isHelmetLike(String name) {
        return name.endsWith("_HELMET")
            || name.equals("TURTLE_HELMET")
            || name.endsWith("_HEAD")
            || name.endsWith("_SKULL")
            || name.equals("CARVED_PUMPKIN");
    }

    private static boolean isChestplateLike(String name) {
        return name.endsWith("_CHESTPLATE") || name.equals("ELYTRA");
    }

    private static boolean isLeggingsLike(String name) {
        return name.endsWith("_LEGGINGS");
    }

    private static boolean isBootsLike(String name) {
        return name.endsWith("_BOOTS");
    }

    private static boolean isBodyArmorLike(EntityType entityType, String name) {
        if (entityType.equals(EntityTypes.WOLF)) return name.equals("WOLF_ARMOR");
        if (entityType.equals(EntityTypes.HORSE)) return name.endsWith("_HORSE_ARMOR");
        if (entityType.equals(EntityTypes.LLAMA) || entityType.equals(EntityTypes.TRADER_LLAMA)) return name.endsWith("_CARPET");
        if (entityType.equals(EntityTypes.HAPPY_GHAST)) return name.endsWith("_HARNESS");
        if (entityType.equals(EntityTypes.NAUTILUS) || entityType.equals(EntityTypes.ZOMBIE_NAUTILUS)) return name.endsWith("_NAUTILUS_ARMOR");
        return false;
    }

    public record Profile(Archetype archetype, int flags) {
    }
}
