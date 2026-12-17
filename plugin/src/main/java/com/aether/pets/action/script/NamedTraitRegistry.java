package com.aether.pets.action.script;

import com.aether.packet.MetadataSchemaRegistry;
import com.aether.pets.api.appearance.MetadataTrait;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.pets.appearance.TraitLibrary;
import com.aether.registry.RegistrationHandle;
import com.aether.registry.SchemaDescriptor;
import com.aether.registry.TypeRegistry;
import com.github.retrooper.packetevents.protocol.entity.armadillo.ArmadilloState;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.sniffer.SnifferState;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * {@link TypeRegistry}-backed protocol-safe whitelist mapping semantic trait and entity status names
 * to precompiled metadata overlays and target entity guards, preventing invalid raw-index client disconnects.
 */
public final class NamedTraitRegistry {

    public record TraitBinding(
        String canonicalName,
        MetadataTrait trait,
        @Nullable Set<EntityType> allowedEntities,
        List<String> aliases
    ) implements SchemaDescriptor.Described {
        public TraitBinding(String canonicalName, MetadataTrait trait, @Nullable Set<EntityType> allowedEntities) {
            this(canonicalName, trait, allowedEntities, List.of());
        }

        public TraitBinding {
            aliases = aliases == null ? List.of() : List.copyOf(aliases);
        }

        public boolean supports(EntityType type) {
            return allowedEntities == null || allowedEntities.contains(type);
        }

        @Override
        public SchemaDescriptor schema() {
            var builder = SchemaDescriptor.builder(canonicalName)
                    .aliases(aliases)
                    .category("pet_trait")
                    .owner("aetherpets");
            if (allowedEntities != null) {
                builder.meta("allowedEntities", allowedEntities.stream().map(e -> e.getName().toString()).sorted().toList());
            }
            return builder.build();
        }
    }

    public record StatusBinding(
        String canonicalName,
        int statusId,
        @Nullable Set<EntityType> allowedEntities
    ) implements SchemaDescriptor.Described {
        public boolean supports(EntityType type) {
            return allowedEntities == null || allowedEntities.contains(type);
        }

        @Override
        public SchemaDescriptor schema() {
            var builder = SchemaDescriptor.builder(canonicalName)
                    .category("pet_status")
                    .owner("aetherpets")
                    .meta("statusId", statusId);
            if (allowedEntities != null) {
                builder.meta("allowedEntities", allowedEntities.stream().map(e -> e.getName().toString()).sorted().toList());
            }
            return builder.build();
        }
    }

    private static final TypeRegistry<TraitBinding> TRAITS = new TypeRegistry<>();
    private static final TypeRegistry<StatusBinding> STATUSES = new TypeRegistry<>();

    static {
        registerTrait("elytra_flying", List.of("elytra=true"), TraitLibrary.elytraFlying(true));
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
        registerTrait("shulker_peek=55", List.of("shulker_peek=open"), TraitLibrary.customRaw(MetadataSchemaRegistry.SHULKER_PEEK, EntityDataTypes.BYTE, (byte) 55), EntityTypes.SHULKER);
        registerTrait("shulker_peek=0", List.of("shulker_peek=closed"), TraitLibrary.customRaw(MetadataSchemaRegistry.SHULKER_PEEK, EntityDataTypes.BYTE, (byte) 0), EntityTypes.SHULKER);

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

    public static TypeRegistry<TraitBinding> traitRegistry() {
        return TRAITS;
    }

    public static TypeRegistry<StatusBinding> statusRegistry() {
        return STATUSES;
    }

    public static RegistrationHandle registerTrait(String key, MetadataTrait trait, EntityType... allowed) {
        return registerTrait(key, List.of(), trait, allowed);
    }

    public static RegistrationHandle registerTrait(String key, List<String> aliases, MetadataTrait trait, EntityType... allowed) {
        String normalized = key.toLowerCase(Locale.ROOT);
        Set<EntityType> set = allowed.length == 0 ? null : Set.of(allowed);
        MetadataTrait guarded = set == null ? trait : new MetadataTrait() {
            @Override
            public String id() {
                return trait.id();
            }

            @Override
            public void apply(com.aether.packet.MetadataContainer writer, EntityType entityType) {
                if (entityType == null || set.contains(entityType)) {
                    trait.apply(writer, entityType);
                }
            }
        };
        TraitBinding binding = new TraitBinding(normalized, guarded, set, aliases);
        return TRAITS.register(normalized, binding, "aetherpets", TypeRegistry.DEFAULT_PRIORITY, aliases);
    }

    public static RegistrationHandle registerStatus(String key, int statusId, EntityType... allowed) {
        String canonical = key.toUpperCase(Locale.ROOT);
        Set<EntityType> set = allowed.length == 0 ? null : Set.of(allowed);
        StatusBinding binding = new StatusBinding(canonical, statusId, set);
        return STATUSES.register(canonical, binding, "aetherpets", TypeRegistry.DEFAULT_PRIORITY, List.of());
    }

    public static @Nullable TraitBinding findTrait(@Nullable String name) {
        return TRAITS.find(name).orElse(null);
    }

    public static @Nullable StatusBinding findStatus(@Nullable String name) {
        return STATUSES.find(name).orElse(null);
    }

    public static boolean supportsLiving(EntityType type) {
        return EntityCapabilities.isLiving(type);
    }
}
