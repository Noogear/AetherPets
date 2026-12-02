package com.aether.pets.appearance;

import com.aether.gui.item.GuiItemSpec;
import com.aether.hook.skin.SkinSource;
import com.aether.pets.api.appearance.*;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Default {@link AppearanceRegistry} supporting {@code mob}, {@code armor_stand}, {@code player},
 * {@code item_display}, and custom third-party extensions.
 */
public final class AppearanceRegistryImpl implements AppearanceRegistry {

    private final Map<String, AppearanceFactory> factories = new ConcurrentHashMap<>();
    private final EyeHeightRegistry eyeHeightRegistry;

    public AppearanceRegistryImpl(EyeHeightRegistry eyeHeightRegistry) {
        this.eyeHeightRegistry = eyeHeightRegistry;
        registerBuiltins();
    }

    private void registerBuiltins() {
        register("armor_stand", spec -> new ArmorStandAppearance(
            spec.scale(),
            spec.visible(),
            spec.smallArmorStand(),
            spec.armorStandArms(),
            spec.armorStandMarker(),
            buildCommonTraits(spec),
            convertEquipment(spec.equipment())
        ));

        register("player", spec -> new PlayerAppearance(
            spec.scale(),
            spec.skin(),
            buildCommonTraits(spec),
            convertEquipment(spec.equipment())
        ));

        register("item_display", spec -> new DisplayAppearance(
            EntityTypes.ITEM_DISPLAY,
            spec.scale(),
            spec.displayItem(),
            parseByte(spec.properties().get("billboard"), (byte) 0),
            asString(spec.properties().get("block")),
            buildCommonTraits(spec)
        ));

        register("block_display", spec -> new DisplayAppearance(
            EntityTypes.BLOCK_DISPLAY,
            spec.scale(),
            spec.displayItem(),
            parseByte(spec.properties().get("billboard"), (byte) 0),
            asString(spec.properties().get("block")),
            buildCommonTraits(spec)
        ));

        register("mob", spec -> {
            EntityType entityType = resolveEntityType(spec.entityTypeName());
            double eyeHeight = eyeHeightRegistry.getEyeHeight(entityType);
            if (spec.baby() && EntityCapabilities.supportsBaby(entityType)) {
                eyeHeight *= 0.5;
            }
            return new MobAppearance(
                "mob",
                entityType,
                spec.scale(),
                eyeHeight,
                spec.visible(),
                buildCommonTraits(spec),
                convertEquipment(spec.equipment())
            );
        });
    }

    public PetAppearance resolve(AppearanceSpec spec) {
        String key = spec.appearanceType() != null ? spec.appearanceType().toLowerCase(Locale.ROOT) : "auto";
        if (key.equals("auto")) {
            EntityType type = resolveEntityType(spec.entityTypeName());
            if (type.equals(EntityTypes.ARMOR_STAND)) {
                key = "armor_stand";
            } else if (type.equals(EntityTypes.PLAYER)) {
                key = "player";
            } else if (type.equals(EntityTypes.ITEM_DISPLAY)) {
                key = "item_display";
            } else if (type.equals(EntityTypes.BLOCK_DISPLAY)) {
                key = "block_display";
            } else {
                key = "mob";
            }
        }
        AppearanceFactory factory = factories.getOrDefault(key, factories.get("mob"));
        return factory.create(spec);
    }

    @Override
    public void register(String typeId, AppearanceFactory factory) {
        factories.put(typeId.toLowerCase(Locale.ROOT), factory);
    }

    @Override
    public Optional<AppearanceFactory> get(String typeId) {
        return Optional.ofNullable(factories.get(typeId.toLowerCase(Locale.ROOT)));
    }

    @Override
    public Set<String> registeredTypes() {
        return Set.copyOf(factories.keySet());
    }

    public static Optional<EntityType> resolveEntityTypeOptional(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return Optional.empty();
        }
        String normalized = rawName.toLowerCase(Locale.ROOT);
        if (!normalized.contains(":")) {
            normalized = "minecraft:" + normalized;
        }
        return Optional.ofNullable(EntityTypes.getByName(normalized));
    }

    public static EntityType resolveEntityType(String rawName) {
        return resolveEntityTypeOptional(rawName)
            .orElseThrow(() -> new IllegalArgumentException("Unknown PacketEvents EntityType: " + rawName));
    }

    private static String asString(Object value) {
        return value != null ? String.valueOf(value) : null;
    }

    private static List<MetadataTrait> buildCommonTraits(AppearanceSpec spec) {
        List<MetadataTrait> traits = new ArrayList<>();
        if (spec.glowing()) {
            traits.add(TraitLibrary.glowing(true));
        }
        if (spec.baby()) {
            traits.add(TraitLibrary.baby(true));
        }
        Object slimeSize = spec.properties().get("slime-size");
        if (slimeSize instanceof Number n) {
            traits.add(TraitLibrary.slimeSize(n.intValue()));
        }
        Object armadilloState = spec.properties().get("armadillo-state");
        if (armadilloState instanceof String s) {
            traits.add(TraitLibrary.armadilloState(s));
        }
        return traits;
    }

    private static Map<EquipmentSlot, GuiItemSpec> convertEquipment(Map<String, GuiItemSpec> raw) {
        Map<EquipmentSlot, GuiItemSpec> result = new EnumMap<>(EquipmentSlot.class);
        if (raw == null) {
            return result;
        }
        for (Map.Entry<String, GuiItemSpec> entry : raw.entrySet()) {
            EquipmentSlot slot = parseSlot(entry.getKey());
            if (slot != null && entry.getValue() != null) {
                result.put(slot, entry.getValue());
            }
        }
        return result;
    }

    public static EquipmentSlot parseSlot(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "head", "helmet" -> EquipmentSlot.HELMET;
            case "chest", "chestplate" -> EquipmentSlot.CHEST_PLATE;
            case "legs", "leggings" -> EquipmentSlot.LEGGINGS;
            case "feet", "boots" -> EquipmentSlot.BOOTS;
            case "mainhand", "main_hand", "hand" -> EquipmentSlot.MAIN_HAND;
            case "offhand", "off_hand" -> EquipmentSlot.OFF_HAND;
            case "body" -> EquipmentSlot.BODY;
            default -> null;
        };
    }

    private static byte parseByte(Object value, byte fallback) {
        if (value instanceof Number n) {
            return n.byteValue();
        }
        return fallback;
    }
}
