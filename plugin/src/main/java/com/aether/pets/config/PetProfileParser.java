package com.aether.pets.config;

import com.aether.config.diagnostic.DiagnosticCategory;
import com.aether.config.node.ConfigNode;
import com.aether.config.paper.MessageBundle;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.view.ConfigSection;
import com.aether.config.view.ConfigValue;
import com.aether.pets.api.appearance.AppearanceRegistry;
import com.aether.item.GuiItemSpec;
import com.aether.item.ItemCodecs;
import com.aether.hook.skin.SkinSource;
import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.pet.PetDefinition;
import org.bukkit.Material;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * Decodes modular pet sections under {@code pets/<file>.yml -> pets.<id>} into immutable {@link PetDefinition}s
 * with full source-span diagnostics and unknown-key suggestions via {@code aether-config}.
 */
public final class PetProfileParser {

    private static final Set<String> PET_KEYS = Set.of(
        "display-name", "permission", "appearance", "movement", "interaction", "menu-item", "actions", "nametag"
    );
    private static final Set<String> APPEARANCE_KEYS = Set.of(
        "type", "entity", "scale", "visible", "glowing", "baby", "small", "arms", "marker",
        "skin", "skin-signature", "equipment", "properties",
        "item-display-transform", "display-transform", "interpolation-duration"
    );
    private static final Set<String> EQUIPMENT_KEYS = Set.of(
        "head", "chest", "legs", "feet", "mainHand", "offHand", "body"
    );
    private static final Set<String> MOVEMENT_KEYS = Set.of(
        "height-offset", "shoulder-offset", "follow-mode",
        "comfort-radius", "stop-radius", "personal-radius",
        "bobbing-amplitude", "bobbing-frequency"
    );
    private static final Set<String> OFFSET_KEYS = Set.of("x", "y", "z");
    private static final Set<String> INTERACTION_KEYS = Set.of("enabled", "hitbox");
    private static final Set<String> HITBOX_KEYS = Set.of("width", "height");
    private static final Set<String> NAMETAG_KEYS = Set.of("y-offset");
    private static final Set<String> ITEM_KEYS = Set.of(
        "material", "amount", "name", "lore", "glow", "hide-tooltip",
        "item-model", "custom-model-data", "head", "skull", "skin",
        "color", "flags", "item-flags", "enchantments",
        "texture", "signature", "trim", "trim-material", "trim-pattern"
    );
    private static final Set<String> TRIM_KEYS = Set.of("material", "pattern");
    private static final Set<String> ACTION_KEYS = Set.of("idle", "default");

    private PetProfileParser() {
    }

    public static Optional<PetDefinition> parse(
        String rawId,
        ConfigSection section,
        MainConfig mainConfig
    ) {
        return parse(rawId, section, mainConfig, null);
    }

    public static Optional<PetDefinition> parse(
        String rawId,
        ConfigSection section,
        MainConfig mainConfig,
        @Nullable MessageBundle messages
    ) {
        if (section == null || section.isEmpty()) {
            return Optional.empty();
        }
        section.warnUnknownKeys(PET_KEYS);

        String id = rawId.toLowerCase(Locale.ROOT).replace(' ', '_');
        String displayName = section.getString("display-name", rawId);
        String permission = section.getString("permission", "aetherpets.pet." + id);

        // 1. Appearance configuration
        ConfigSection appSec = section.section("appearance");
        appSec.warnUnknownKeys(APPEARANCE_KEYS);
        String appearanceType = appSec.getString("type", "auto");
        String entityType = appSec.getString("entity", "allay");
        if (entityType == null || entityType.isBlank()) {
            String msg = (messages != null && messages.hasKey(null, "diagnostics.pet-missing-entity"))
                ? messages.raw("diagnostics.pet-missing-entity")
                : "Missing required appearance.entity type.";
            section.diagnostics().error(
                DiagnosticCategory.SCHEMA,
                appSec.span(),
                appSec.fullPath("entity"),
                msg
            );
            return Optional.empty();
        }

        double scale = appSec.has("scale")
            ? appSec.getDouble("scale", mainConfig.settings().defaultScale(), 0.05, 10.0)
            : mainConfig.settings().defaultScale();
        boolean visible = appSec.getBoolean("visible", true);
        boolean glowing = appSec.getBoolean("glowing", false);
        boolean baby = appSec.getBoolean("baby", false);
        boolean small = appSec.getBoolean("small", true);
        boolean arms = appSec.getBoolean("arms", true);
        boolean defaultMarker = mainConfig.interaction().hitboxMode() != MainConfig.HitboxMode.NATIVE;
        boolean marker = appSec.getBoolean("marker", defaultMarker);
        SkinSource skin = parseSkin(appSec.getString("skin", null), appSec.getString("skin-signature", null));

        Map<String, GuiItemSpec> equipment = new LinkedHashMap<>();
        ConfigSection eqSec = appSec.section("equipment");
        if (!eqSec.isEmpty()) {
            eqSec.warnUnknownKeys(EQUIPMENT_KEYS);
            for (String slotKey : EQUIPMENT_KEYS) {
                if (eqSec.isSection(slotKey)) {
                    equipment.put(slotKey, parseItem(eqSec.section(slotKey), Material.STONE));
                }
            }
        }

        Map<String, Object> properties = new HashMap<>();
        ConfigSection propSec = appSec.section("properties");
        if (!propSec.isEmpty()) {
            for (String pKey : propSec.keys()) {
                ConfigNode node = propSec.node().entry(pKey).value();
                if (node instanceof ConfigNode.ScalarNode scalar) {
                    properties.put(pKey, scalar.value());
                }
            }
        }
        String displayTransformProp = appSec.getString("item-display-transform", appSec.getString("display-transform", null));
        if (displayTransformProp != null && !displayTransformProp.isBlank()) {
            properties.putIfAbsent("item-display-transform", displayTransformProp.trim());
        }
        if (appSec.has("interpolation-duration")) {
            properties.putIfAbsent("interpolation-duration", appSec.getInt("interpolation-duration", 2, 0, 40));
        }

        // 2. Menu display item
        GuiItemSpec displayItem = section.isSection("menu-item")
            ? parseItem(section.section("menu-item"), Material.ALLAY_SPAWN_EGG)
            : GuiItemSpec.simple("ALLAY_SPAWN_EGG");

        AppearanceRegistry.AppearanceSpec appearanceSpec = new AppearanceRegistry.AppearanceSpec(
            appearanceType,
            entityType,
            scale,
            visible,
            glowing,
            baby,
            small,
            arms,
            marker,
            skin,
            displayItem,
            equipment,
            properties
        );

        // 3. Movement & shoulder offset
        ConfigSection moveSec = section.section("movement");
        moveSec.warnUnknownKeys(MOVEMENT_KEYS);
        double heightOffset = moveSec.has("height-offset")
            ? moveSec.getDouble("height-offset", mainConfig.settings().defaultHeightOffset(), -5.0, 5.0)
            : mainConfig.settings().defaultHeightOffset();
        Vec3 shoulderOffset = mainConfig.movement().shoulderOffset();
        if (moveSec.isSection("shoulder-offset")) {
            ConfigSection sSec = moveSec.section("shoulder-offset");
            sSec.warnUnknownKeys(OFFSET_KEYS);
            shoulderOffset = new Vec3(
                sSec.getDouble("x", shoulderOffset.x(), -5.0, 5.0),
                sSec.getDouble("y", shoulderOffset.y(), -5.0, 5.0),
                sSec.getDouble("z", shoulderOffset.z(), -5.0, 5.0)
            );
        }
        String followModeOverride = moveSec.has("follow-mode")
            ? moveSec.getString("follow-mode", null) : null;
        Double comfortRadiusOverride = moveSec.has("comfort-radius")
            ? moveSec.getDouble("comfort-radius", mainConfig.movement().comfortRadius(), 1.0, 8.0) : null;
        Double stopRadiusOverride = moveSec.has("stop-radius")
            ? moveSec.getDouble("stop-radius", mainConfig.movement().stopRadius(), 0.8, 6.0) : null;
        Double personalRadiusOverride = moveSec.has("personal-radius")
            ? moveSec.getDouble("personal-radius", mainConfig.movement().personalRadius(), 0.2, 4.0) : null;
        Double bobbingAmpOverride = moveSec.has("bobbing-amplitude")
            ? moveSec.getDouble("bobbing-amplitude", mainConfig.movement().bobbingAmplitude(), 0.0, 1.5) : null;
        Double bobbingFreqOverride = moveSec.has("bobbing-frequency")
            ? moveSec.getDouble("bobbing-frequency", mainConfig.movement().bobbingFrequency(), 0.01, 1.0) : null;

        // 3b. Per-pet nametag override
        Float nametagYOffsetOverride = null;
        if (section.isSection("nametag")) {
            ConfigSection tagSec = section.section("nametag");
            tagSec.warnUnknownKeys(NAMETAG_KEYS);
            if (tagSec.has("y-offset")) {
                nametagYOffsetOverride = (float) tagSec.getDouble("y-offset", mainConfig.nametag().yOffset(), -2.0, 4.0);
            }
        }

        // 4. Interaction & hitbox
        ConfigSection interSec = section.section("interaction");
        interSec.warnUnknownKeys(INTERACTION_KEYS);
        boolean interactable = interSec.getBoolean("enabled", true);
        float hitboxWidth = mainConfig.interaction().defaultHitboxWidth();
        float hitboxHeight = mainConfig.interaction().defaultHitboxHeight();
        if (interSec.isSection("hitbox")) {
            ConfigSection hbSec = interSec.section("hitbox");
            hbSec.warnUnknownKeys(HITBOX_KEYS);
            hitboxWidth = (float) hbSec.getDouble("width", hitboxWidth, 0.2, 4.0);
            hitboxHeight = (float) hbSec.getDouble("height", hitboxHeight, 0.2, 4.0);
        }

        // 5. Actions
        ConfigSection actSec = section.section("actions");
        actSec.warnUnknownKeys(ACTION_KEYS);
        List<String> idleActions = actSec.getStringList("idle");
        String defaultAction = actSec.getString("default", null);

        return Optional.of(new PetDefinition(
            id,
            displayName,
            permission,
            appearanceSpec,
            scale,
            heightOffset,
            shoulderOffset,
            interactable,
            hitboxWidth,
            hitboxHeight,
            displayItem,
            idleActions,
            defaultAction,
            followModeOverride,
            comfortRadiusOverride,
            stopRadiusOverride,
            personalRadiusOverride,
            bobbingAmpOverride,
            bobbingFreqOverride,
            nametagYOffsetOverride
        ));
    }

    private static @Nullable SkinSource parseSkin(@Nullable String value, @Nullable String signature) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (signature != null && !signature.isBlank()) {
            return new SkinSource.Texture(value.trim(), signature.trim());
        }
        return SkinSource.parse(value);
    }
    private static GuiItemSpec parseItem(ConfigSection sec, Material fallbackMaterial) {
        sec.warnUnknownKeys(ITEM_KEYS);
        GuiItemSpec base = ItemCodecs.parseGuiItemSpec(sec);
        String mat = base.material() != null ? base.material() : fallbackMaterial.name();
        String head = base.head();
        String tex = sec.getString("texture", null);
        String sig = sec.getString("signature", null);
        if (head == null && tex != null && !tex.isBlank()) {
            head = (sig != null && !sig.isBlank()) ? "base64:" + tex.trim() + "|" + sig.trim() : tex.trim();
        }
        String trimMaterial = base.trimMaterial();
        String trimPattern = base.trimPattern();
        if (sec.isSection("trim")) {
            ConfigSection trimSec = sec.section("trim");
            trimSec.warnUnknownKeys(TRIM_KEYS);
            trimMaterial = trimSec.getString("material", trimMaterial);
            trimPattern = trimSec.getString("pattern", trimPattern);
        }
        return new GuiItemSpec(
            mat, base.amount(), base.name(), base.lore(), base.glow(), base.hideTooltip(),
            base.itemModel(), base.customModelData(), head, base.color(), base.itemFlags(),
            base.clickSound(), base.enchantments(), trimMaterial, trimPattern,
            base.glintOverride(), base.tooltipStyle(), base.rarity(), base.unbreakable(),
            base.maxStackSize(), base.damage(), base.potionType(),
            base.customModelFloats(), base.customModelFlags(), base.customModelStrings(), base.customModelColors(),
            base.bannerPatterns()
        );
    }
}
