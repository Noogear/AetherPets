package com.aether.pets.action.script;

import com.aether.pets.api.appearance.MetadataTrait;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.pets.appearance.TraitLibrary;
import com.aether.pets.packet.MetadataSchemaRegistry;
import com.github.retrooper.packetevents.protocol.entity.armadillo.ArmadilloState;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.sniffer.SnifferState;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Protocol-safe whitelist mapping semantic trait and entity status names to precompiled
 * metadata overlays and target entity guards, preventing invalid raw-index client disconnects.
 */
public final class NamedTraitRegistry {

    public record TraitBinding(
        String canonicalName,
        MetadataTrait trait,
        @Nullable Set<EntityType> allowedEntities
    ) {
        public boolean supports(EntityType type) {
            return allowedEntities == null || allowedEntities.contains(type);
        }
    }

    public record StatusBinding(
        String canonicalName,
        int statusId,
        @Nullable Set<EntityType> allowedEntities
    ) {
        public boolean supports(EntityType type) {
            return allowedEntities == null || allowedEntities.contains(type);
        }
    }

    private static final Map<String, TraitBinding> TRAITS = new HashMap<>();
    private static final Map<String, StatusBinding> STATUSES = new HashMap<>();

    static {
        registerTrait("elytra_flying", TraitLibrary.elytraFlying(true));
        registerTrait("allay_dancing", TraitLibrary.customRaw(MetadataSchemaRegistry.ALLAY_DANCING, EntityDataTypes.BOOLEAN, true), EntityTypes.ALLAY);
        registerTrait("armadillo_state=ROLLING", TraitLibrary.armadilloState(ArmadilloState.ROLLING.name()), EntityTypes.ARMADILLO);
        registerTrait("armadillo_state=SCARED", TraitLibrary.armadilloState(ArmadilloState.SCARED.name()), EntityTypes.ARMADILLO);
        registerTrait("armadillo_state=UNROLLING", TraitLibrary.armadilloState(ArmadilloState.UNROLLING.name()), EntityTypes.ARMADILLO);
        registerTrait("armadillo_state=IDLE", TraitLibrary.armadilloState(ArmadilloState.IDLE.name()), EntityTypes.ARMADILLO);

        registerTrait("cat_lying", TraitLibrary.customRaw(MetadataSchemaRegistry.CAT_LYING, EntityDataTypes.BOOLEAN, true), EntityTypes.CAT);
        registerTrait("cat_stretch", TraitLibrary.custom("cat_stretch", w -> {
            w.setCustomRaw(MetadataSchemaRegistry.CAT_LYING, EntityDataTypes.BOOLEAN, true);
            w.setCustomRaw(MetadataSchemaRegistry.CAT_RELAXED, EntityDataTypes.BOOLEAN, true);
        }), EntityTypes.CAT);

        registerTrait("fox_flags=SITTING", TraitLibrary.customRaw(MetadataSchemaRegistry.FOX_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.FOX_SITTING), EntityTypes.FOX);
        registerTrait("fox_flags=CROUCHING", TraitLibrary.customRaw(MetadataSchemaRegistry.FOX_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.FOX_CROUCHING), EntityTypes.FOX);
        registerTrait("fox_flags=INTERESTED", TraitLibrary.customRaw(MetadataSchemaRegistry.FOX_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.FOX_INTERESTED), EntityTypes.FOX);
        registerTrait("fox_flags=POUNCING", TraitLibrary.customRaw(MetadataSchemaRegistry.FOX_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.FOX_POUNCING), EntityTypes.FOX);
        registerTrait("fox_flags=SLEEPING", TraitLibrary.customRaw(MetadataSchemaRegistry.FOX_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.FOX_SLEEPING), EntityTypes.FOX);

        registerTrait("bee_nectar", TraitLibrary.customRaw(MetadataSchemaRegistry.BEE_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.BEE_HAS_NECTAR), EntityTypes.BEE);
        registerTrait("creeper_charged", TraitLibrary.customRaw(MetadataSchemaRegistry.CREEPER_CHARGED, EntityDataTypes.BOOLEAN, true), EntityTypes.CREEPER);
        registerTrait("sniffer_state=SNIFFING", TraitLibrary.customRaw(MetadataSchemaRegistry.SNIFFER_STATE, EntityDataTypes.SNIFFER_STATE, SnifferState.SNIFFING), EntityTypes.SNIFFER);

        registerTrait("panda_flags=SITTING", TraitLibrary.customRaw(MetadataSchemaRegistry.PANDA_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.PANDA_SITTING), EntityTypes.PANDA);
        registerTrait("panda_flags=SNEEZE", TraitLibrary.customRaw(MetadataSchemaRegistry.PANDA_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.PANDA_SNEEZE), EntityTypes.PANDA);
        registerTrait("panda_flags=ROLLING", TraitLibrary.customRaw(MetadataSchemaRegistry.PANDA_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.PANDA_ROLLING), EntityTypes.PANDA);
        registerTrait("panda_flags=ON_BACK", TraitLibrary.customRaw(MetadataSchemaRegistry.PANDA_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.PANDA_ON_BACK), EntityTypes.PANDA);

        registerTrait("axolotl_play_dead", TraitLibrary.customRaw(MetadataSchemaRegistry.AXOLOTL_PLAYING_DEAD, EntityDataTypes.BOOLEAN, true), EntityTypes.AXOLOTL);
        registerTrait("pufferfish_state=1", TraitLibrary.customRaw(MetadataSchemaRegistry.PUFFERFISH_STATE, EntityDataTypes.INT, 1), EntityTypes.PUFFERFISH);
        registerTrait("pufferfish_state=2", TraitLibrary.customRaw(MetadataSchemaRegistry.PUFFERFISH_STATE, EntityDataTypes.INT, 2), EntityTypes.PUFFERFISH);
        registerTrait("shulker_peek=55", TraitLibrary.customRaw(MetadataSchemaRegistry.SHULKER_PEEK, EntityDataTypes.BYTE, (byte) 55), EntityTypes.SHULKER);
        registerTrait("shulker_peek=0", TraitLibrary.customRaw(MetadataSchemaRegistry.SHULKER_PEEK, EntityDataTypes.BYTE, (byte) 0), EntityTypes.SHULKER);

        registerTrait("enderman_stare", TraitLibrary.custom("enderman_stare", w -> {
            w.setCustomRaw(MetadataSchemaRegistry.ENDERMAN_SCREAMING, EntityDataTypes.BOOLEAN, true);
            w.setCustomRaw(MetadataSchemaRegistry.ENDERMAN_STARED_AT, EntityDataTypes.BOOLEAN, true);
        }), EntityTypes.ENDERMAN);
        registerTrait("evoker_spell", TraitLibrary.customRaw(MetadataSchemaRegistry.SPELLCASTER_SPELL, EntityDataTypes.BYTE, (byte) 1), EntityTypes.EVOKER, EntityTypes.ILLUSIONER);
        registerTrait("blaze_on_fire", TraitLibrary.customRaw(MetadataSchemaRegistry.BLAZE_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.BLAZE_ON_FIRE), EntityTypes.BLAZE);
        registerTrait("ghast_charging", TraitLibrary.customRaw(MetadataSchemaRegistry.GHAST_CHARGING, EntityDataTypes.BOOLEAN, true), EntityTypes.GHAST);
        registerTrait("vex_charging", TraitLibrary.customRaw(MetadataSchemaRegistry.VEX_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.VEX_CHARGING), EntityTypes.VEX);
        registerTrait("piglin_dancing", TraitLibrary.customRaw(MetadataSchemaRegistry.PIGLIN_DANCING, EntityDataTypes.BOOLEAN, true), EntityTypes.PIGLIN);
        registerTrait("creaking_active", TraitLibrary.customRaw(MetadataSchemaRegistry.CREAKING_IS_ACTIVE, EntityDataTypes.BOOLEAN, true), EntityTypes.CREAKING);
        registerTrait("bat_resting", TraitLibrary.customRaw(MetadataSchemaRegistry.BAT_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.BAT_RESTING), EntityTypes.BAT);
        registerTrait("polar_bear_standing", TraitLibrary.customRaw(MetadataSchemaRegistry.POLAR_BEAR_STANDING, EntityDataTypes.BOOLEAN, true), EntityTypes.POLAR_BEAR);
        registerTrait("strider_shaking", TraitLibrary.customRaw(MetadataSchemaRegistry.STRIDER_SHAKING, EntityDataTypes.BOOLEAN, true), EntityTypes.STRIDER);
        registerTrait("wolf_begging", TraitLibrary.customRaw(MetadataSchemaRegistry.WOLF_BEGGING, EntityDataTypes.BOOLEAN, true), EntityTypes.WOLF);

        // Aliases for ergonomic script authoring
        aliasTrait("elytra=true", "elytra_flying");
        aliasTrait("shulker_peek=open", "shulker_peek=55");
        aliasTrait("shulker_peek=closed", "shulker_peek=0");

        registerStatus("WOLF_SHAKE", MetadataSchemaRegistry.STATUS_WOLF_SHAKE, EntityTypes.WOLF);
        registerStatus("WARDEN_TENDRIL", MetadataSchemaRegistry.STATUS_WARDEN_TENDRIL, EntityTypes.WARDEN);
        registerStatus("WARDEN_SONIC", MetadataSchemaRegistry.STATUS_WARDEN_SONIC, EntityTypes.WARDEN);
        registerStatus("IRON_GOLEM_OFFER_FLOWER", MetadataSchemaRegistry.STATUS_IRON_GOLEM_OFFER_FLOWER, EntityTypes.IRON_GOLEM);
        registerStatus("IRON_GOLEM_ATTACK", MetadataSchemaRegistry.STATUS_IRON_GOLEM_ATTACK, EntityTypes.IRON_GOLEM);
        registerStatus("RAVAGER_ATTACK", MetadataSchemaRegistry.STATUS_RAVAGER_ATTACK, EntityTypes.RAVAGER);
        registerStatus("SQUID_INK", MetadataSchemaRegistry.STATUS_SQUID_INK, EntityTypes.SQUID, EntityTypes.GLOW_SQUID);
        registerStatus("SHEEP_EAT", MetadataSchemaRegistry.STATUS_SHEEP_EAT, EntityTypes.SHEEP);
        registerStatus("FOX_CHEW", MetadataSchemaRegistry.STATUS_FOX_CHEW, EntityTypes.FOX);
    }

    private NamedTraitRegistry() {
    }

    private static void registerTrait(String key, MetadataTrait trait, EntityType... allowed) {
        String normalized = key.toLowerCase(Locale.ROOT);
        Set<EntityType> set = allowed.length == 0 ? null : Set.of(allowed);
        MetadataTrait guarded = set == null ? trait : new MetadataTrait() {
            @Override
            public String id() {
                return trait.id();
            }

            @Override
            public void apply(com.aether.pets.api.appearance.MetadataWriter writer, EntityType entityType) {
                if (entityType == null || set.contains(entityType)) {
                    trait.apply(writer, entityType);
                }
            }
        };
        TRAITS.put(normalized, new TraitBinding(normalized, guarded, set));
    }

    private static void aliasTrait(String alias, String target) {
        TraitBinding binding = TRAITS.get(target.toLowerCase(Locale.ROOT));
        if (binding != null) {
            TRAITS.put(alias.toLowerCase(Locale.ROOT), binding);
        }
    }

    private static void registerStatus(String key, int statusId, EntityType... allowed) {
        String normalized = key.toUpperCase(Locale.ROOT);
        Set<EntityType> set = allowed.length == 0 ? null : Set.of(allowed);
        STATUSES.put(normalized, new StatusBinding(normalized, statusId, set));
    }

    public static @Nullable TraitBinding findTrait(@Nullable String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return TRAITS.get(name.trim().toLowerCase(Locale.ROOT));
    }

    public static @Nullable StatusBinding findStatus(@Nullable String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return STATUSES.get(name.trim().toUpperCase(Locale.ROOT));
    }

    public static boolean supportsLiving(EntityType type) {
        return EntityCapabilities.isLiving(type);
    }
}
