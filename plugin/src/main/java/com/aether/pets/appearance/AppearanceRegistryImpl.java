package com.aether.pets.appearance;

import com.aether.item.GuiItemSpec;
import com.aether.hook.skin.SkinSource;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketItemFactory;
import com.aether.pets.api.appearance.*;
import com.aether.pets.config.MainConfig;
import com.github.retrooper.packetevents.protocol.entity.axolotl.AxolotlVariants;
import com.github.retrooper.packetevents.protocol.entity.cat.CatVariants;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.fox.FoxVariants;
import com.github.retrooper.packetevents.protocol.entity.frog.FrogVariants;
import com.github.retrooper.packetevents.protocol.entity.horse.HorseVariants;
import com.github.retrooper.packetevents.protocol.entity.llama.LlamaVariants;
import com.github.retrooper.packetevents.protocol.entity.mooshroom.MooshroomVariants;
import com.github.retrooper.packetevents.protocol.entity.parrot.ParrotVariants;
import com.github.retrooper.packetevents.protocol.entity.rabbit.RabbitVariants;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.entity.wolfvariant.WolfVariants;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import org.bukkit.DyeColor;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Default {@link AppearanceRegistry} supporting {@code mob}, {@code armor_stand}, {@code player},
 * {@code item_display}, and custom third-party extensions.
 */
public final class AppearanceRegistryImpl implements AppearanceRegistry {

    private final Map<String, AppearanceFactory> factories = new ConcurrentHashMap<>();
    private final Map<AppearanceSpec, PetAppearance> appearanceCache = new ConcurrentHashMap<>();
    private final EyeHeightRegistry eyeHeightRegistry;
    private final PacketItemFactory itemFactory;
    private volatile Supplier<MainConfig.VisualSettings> visualSettingsSupplier = () -> MainConfig.VisualSettings.DEFAULT;
    private volatile ClientVersion clientVersion = ClientVersion.V_26_3;

    public AppearanceRegistryImpl(EyeHeightRegistry eyeHeightRegistry) {
        this(eyeHeightRegistry, new PacketItemFactory());
    }

    public AppearanceRegistryImpl(EyeHeightRegistry eyeHeightRegistry, PacketItemFactory itemFactory) {
        this.eyeHeightRegistry = eyeHeightRegistry;
        this.itemFactory = itemFactory != null ? itemFactory : new PacketItemFactory();
        registerBuiltins();
    }

    public void setVisualSettingsSupplier(@Nullable Supplier<MainConfig.VisualSettings> visualSettingsSupplier) {
        this.visualSettingsSupplier = visualSettingsSupplier != null ? visualSettingsSupplier : () -> MainConfig.VisualSettings.DEFAULT;
        appearanceCache.clear();
    }

    public void setClientVersion(@Nullable ClientVersion clientVersion) {
        if (clientVersion != null) {
            this.clientVersion = clientVersion;
            appearanceCache.clear();
        }
    }

    public void clearCache() {
        appearanceCache.clear();
    }

    private void registerBuiltins() {
        register("armor_stand", spec -> new ArmorStandAppearance(
            spec.scale(),
            spec.visible(),
            spec.smallArmorStand(),
            spec.armorStandArms(),
            spec.armorStandMarker(),
            buildCommonTraits(spec, clientVersion),
            convertEquipment(spec.equipment()),
            visualSettingsSupplier.get().armorStandPoses()
        ));

        register("player", spec -> new PlayerAppearance(
            spec.scale(),
            spec.skin(),
            buildCommonTraits(spec, clientVersion),
            convertEquipment(spec.equipment())
        ));

        register("item_display", spec -> {
            MainConfig.VisualSettings vis = visualSettingsSupplier.get();
            return new DisplayAppearance(
                EntityTypes.ITEM_DISPLAY,
                spec.scale(),
                spec.displayItem(),
                parseByte(spec.properties().get("billboard"), (byte) 0),
                asString(spec.properties().get("block")),
                resolveDisplayTransform(spec, vis),
                resolveDisplayInterp(spec, vis),
                buildCommonTraits(spec, clientVersion),
                itemFactory
            );
        });

        register("block_display", spec -> {
            MainConfig.VisualSettings vis = visualSettingsSupplier.get();
            return new DisplayAppearance(
                EntityTypes.BLOCK_DISPLAY,
                spec.scale(),
                spec.displayItem(),
                parseByte(spec.properties().get("billboard"), (byte) 0),
                asString(spec.properties().get("block")),
                resolveDisplayTransform(spec, vis),
                resolveDisplayInterp(spec, vis),
                buildCommonTraits(spec, clientVersion),
                itemFactory
            );
        });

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
                buildCommonTraits(spec, clientVersion),
                convertEquipment(spec.equipment())
            );
        });
    }

    public PetAppearance resolve(AppearanceSpec spec) {
        PetAppearance cached = appearanceCache.get(spec);
        if (cached != null) {
            return cached;
        }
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
        PetAppearance created = factory.create(spec);
        PetAppearance existing = appearanceCache.putIfAbsent(spec, created);
        return existing != null ? existing : created;
    }

    @Override
    public void register(String typeId, AppearanceFactory factory) {
        factories.put(typeId.toLowerCase(Locale.ROOT), factory);
        appearanceCache.clear();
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

    private static byte resolveDisplayTransform(AppearanceSpec spec, MainConfig.VisualSettings vis) {
        Object prop = spec.properties().get("item-display-transform");
        if (prop == null) {
            prop = spec.properties().get("display-transform");
        }
        return prop != null
            ? MainConfig.VisualSettings.parseDisplayTransformOrdinal(String.valueOf(prop), vis.resolvedDisplayTransformOrdinal())
            : vis.resolvedDisplayTransformOrdinal();
    }

    private static int resolveDisplayInterp(AppearanceSpec spec, MainConfig.VisualSettings vis) {
        Object prop = spec.properties().get("interpolation-duration");
        if (prop instanceof Number n) {
            return Math.max(0, Math.min(40, n.intValue()));
        }
        if (prop != null) {
            try {
                return Math.max(0, Math.min(40, Integer.parseInt(String.valueOf(prop).trim())));
            } catch (NumberFormatException ignored) {
            }
        }
        return vis.displayInterpolationDuration();
    }

    private static List<MetadataTrait> buildCommonTraits(AppearanceSpec spec, ClientVersion clientVersion) {
        List<MetadataTrait> traits = new ArrayList<>();
        if (spec.glowing()) {
            traits.add(TraitLibrary.glowing(true));
        }
        if (spec.baby()) {
            traits.add(TraitLibrary.baby(true));
        }
        if (Boolean.TRUE.equals(spec.properties().get("tamed"))
            || "true".equalsIgnoreCase(asString(spec.properties().get("tamed")))) {
            traits.add(TraitLibrary.tamed(true));
        }
        if (Boolean.TRUE.equals(spec.properties().get("sitting"))
            || "true".equalsIgnoreCase(asString(spec.properties().get("sitting")))) {
            traits.add(TraitLibrary.sitting(true));
        }
        Object slimeSize = spec.properties().get("slime-size");
        if (slimeSize instanceof Number n) {
            traits.add(TraitLibrary.slimeSize(n.intValue()));
        }
        Object armadilloState = spec.properties().get("armadillo-state");
        if (armadilloState instanceof String s) {
            traits.add(TraitLibrary.armadilloState(s));
        }

        EntityType entityType = resolveEntityTypeOptional(spec.entityTypeName()).orElse(null);
        addVariantAndColorTraits(entityType, spec.properties(), clientVersion, traits);
        return traits;
    }

    private static void addVariantAndColorTraits(
        @Nullable EntityType entityType,
        Map<String, Object> props,
        ClientVersion clientVersion,
        List<MetadataTrait> traits
    ) {
        if (entityType == null || props == null || props.isEmpty()) {
            return;
        }
        String genericVariant = asString(props.get("variant"));
        String collarRaw = asString(props.get("collar-color"));

        if (entityType.equals(EntityTypes.WOLF)) {
            String wolfCollar = asString(props.get("wolf-collar"));
            DyeColor collar = parseDyeColor(wolfCollar != null ? wolfCollar : collarRaw);
            if (collar != null) {
                traits.add(TraitLibrary.tamed(true));
                traits.add(TraitLibrary.customRaw(MetadataSchemaRegistry.WOLF_COLLAR, EntityDataTypes.INT, collar.ordinal()));
            }
            String wolfVar = asString(props.get("wolf-variant"));
            String vKey = wolfVar != null ? wolfVar : genericVariant;
            if (vKey != null) {
                var variant = WolfVariants.getRegistry().getByName(namespaced(vKey));
                if (variant != null) {
                    traits.add(TraitLibrary.customRaw(22, EntityDataTypes.TYPED_WOLF_VARIANT, variant));
                }
            }
        } else if (entityType.equals(EntityTypes.CAT)) {
            String catVar = asString(props.get("cat-variant"));
            String vKey = catVar != null ? catVar : genericVariant;
            if (vKey != null) {
                var variant = CatVariants.getRegistry().getByName(namespaced(vKey));
                if (variant != null) {
                    traits.add(TraitLibrary.customRaw(MetadataSchemaRegistry.CAT_VARIANT, EntityDataTypes.TYPED_CAT_VARIANT, variant));
                }
            }
            String catCollar = asString(props.get("cat-collar"));
            DyeColor collar = parseDyeColor(catCollar != null ? catCollar : collarRaw);
            if (collar != null) {
                traits.add(TraitLibrary.tamed(true));
                traits.add(TraitLibrary.customRaw(22, EntityDataTypes.INT, collar.ordinal()));
            }
        } else if (entityType.equals(EntityTypes.FOX)) {
            String foxVar = asString(props.get("fox-variant"));
            String vKey = foxVar != null ? foxVar : genericVariant;
            if (vKey != null) {
                var variant = FoxVariants.getRegistry().getByName(namespaced(vKey));
                if (variant != null) {
                    traits.add(TraitLibrary.customRaw(MetadataSchemaRegistry.FOX_VARIANT, EntityDataTypes.INT, variant.getId(clientVersion)));
                }
            }
        } else if (entityType.equals(EntityTypes.FROG)) {
            String frogVar = asString(props.get("frog-variant"));
            String vKey = frogVar != null ? frogVar : genericVariant;
            if (vKey != null) {
                var variant = FrogVariants.getRegistry().getByName(namespaced(vKey));
                if (variant != null) {
                    traits.add(TraitLibrary.customRaw(17, EntityDataTypes.TYPED_FROG_VARIANT, variant));
                }
            }
        } else if (entityType.equals(EntityTypes.AXOLOTL)) {
            String axoVar = asString(props.get("axolotl-variant"));
            String vKey = axoVar != null ? axoVar : genericVariant;
            if (vKey != null) {
                var variant = AxolotlVariants.getRegistry().getByName(namespaced(vKey));
                if (variant != null) {
                    traits.add(TraitLibrary.customRaw(17, EntityDataTypes.INT, variant.getId(clientVersion)));
                }
            }
        } else if (entityType.equals(EntityTypes.PARROT)) {
            String parrotVar = asString(props.get("parrot-variant"));
            String vKey = parrotVar != null ? parrotVar : genericVariant;
            if (vKey != null) {
                var variant = ParrotVariants.getRegistry().getByName(namespaced(vKey));
                if (variant != null) {
                    traits.add(TraitLibrary.customRaw(19, EntityDataTypes.INT, variant.getId(clientVersion)));
                }
            }
        } else if (entityType.equals(EntityTypes.SHEEP)) {
            String sheepCol = asString(props.get("sheep-color"));
            if (sheepCol == null) sheepCol = asString(props.get("color"));
            if (sheepCol == null) sheepCol = genericVariant;
            DyeColor color = parseDyeColor(sheepCol);
            boolean sheared = "true".equalsIgnoreCase(asString(props.get("sheared")));
            if (color != null || sheared) {
                byte wool = (byte) (((color != null ? color.ordinal() : 0) & 0x0F) | (sheared ? 0x10 : 0));
                traits.add(TraitLibrary.customRaw(17, EntityDataTypes.BYTE, wool));
            }
        } else if (entityType.equals(EntityTypes.RABBIT)) {
            String rabbitVar = asString(props.get("rabbit-variant"));
            String vKey = rabbitVar != null ? rabbitVar : genericVariant;
            if (vKey != null) {
                var variant = RabbitVariants.getRegistry().getByName(namespaced(vKey));
                if (variant != null) {
                    traits.add(TraitLibrary.customRaw(17, EntityDataTypes.INT, variant.getId(clientVersion)));
                }
            }
        } else if (entityType.equals(EntityTypes.MOOSHROOM)) {
            String mushVar = asString(props.get("mooshroom-variant"));
            String vKey = mushVar != null ? mushVar : genericVariant;
            if (vKey != null) {
                var variant = MooshroomVariants.getRegistry().getByName(namespaced(vKey));
                if (variant != null) {
                    traits.add(TraitLibrary.customRaw(17, EntityDataTypes.STRING, variant.getName().getKey()));
                }
            }
        } else if (entityType.equals(EntityTypes.HORSE)) {
            String horseVar = asString(props.get("horse-variant"));
            String vKey = horseVar != null ? horseVar : genericVariant;
            int colorId = 0;
            boolean hasValue = false;
            if (vKey != null) {
                var variant = HorseVariants.getRegistry().getByName(namespaced(vKey));
                if (variant != null) {
                    colorId = variant.getId(clientVersion);
                    hasValue = true;
                }
            }
            int styleId = parseHorseStyle(asString(props.get("horse-style")));
            if (styleId > 0) {
                hasValue = true;
            }
            if (hasValue) {
                traits.add(TraitLibrary.customRaw(18, EntityDataTypes.INT, (colorId & 0xFF) | ((styleId & 0xFF) << 8)));
            }
        } else if (entityType.equals(EntityTypes.LLAMA) || entityType.equals(EntityTypes.TRADER_LLAMA)) {
            String llamaVar = asString(props.get("llama-variant"));
            String vKey = llamaVar != null ? llamaVar : genericVariant;
            if (vKey != null) {
                var variant = LlamaVariants.getRegistry().getByName(namespaced(vKey));
                if (variant != null) {
                    traits.add(TraitLibrary.customRaw(20, EntityDataTypes.INT, variant.getId(clientVersion)));
                }
            }
        }
    }

    private static String namespaced(String raw) {
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        return norm.contains(":") ? norm : "minecraft:" + norm;
    }

    private static @Nullable DyeColor parseDyeColor(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return DyeColor.valueOf(raw.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static int parseHorseStyle(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT).replace('-', '_')) {
            case "WHITE" -> 1;
            case "WHITEFIELD" -> 2;
            case "WHITE_DOTS" -> 3;
            case "BLACK_DOTS" -> 4;
            default -> {
                try {
                    yield Math.max(0, Math.min(4, Integer.parseInt(raw.trim())));
                } catch (NumberFormatException ignored) {
                    yield 0;
                }
            }
        };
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
            case "saddle" -> EquipmentSlot.SADDLE;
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
