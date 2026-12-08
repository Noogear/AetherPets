package com.aether.pets.appearance;

import com.aether.packet.MetadataContainer;

import com.aether.item.GuiItemSpec;
import com.aether.hook.skin.SkinSource;
import com.aether.pets.api.appearance.*;
import com.aether.packet.MetadataSchemaRegistry;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import org.bukkit.entity.Player;

import java.util.*;

/**
 * Generic appearance supporting every Minecraft 26.3+ living/non-living mob entity type via
 * {@link MetadataTrait} composition, capability-aware pose routing, and {@code Attributes.SCALE}.
 */
public class MobAppearance implements PetAppearance {

    private static final byte ALL_SKIN_LAYERS = 0x7F;

    private final String typeId;
    private final EntityType entityType;
    private final int capabilityFlags;
    private final double scale;
    private final double eyeHeight;
    private final boolean visible;
    private final List<MetadataTrait> traits;
    private final Map<EquipmentSlot, GuiItemSpec> equipment;

    public MobAppearance(
        String typeId,
        EntityType entityType,
        double scale,
        double eyeHeight,
        boolean visible,
        List<MetadataTrait> traits,
        Map<EquipmentSlot, GuiItemSpec> equipment
    ) {
        this.typeId = typeId;
        this.entityType = entityType;
        this.capabilityFlags = EntityCapabilities.flags(entityType);
        this.scale = scale;
        this.eyeHeight = eyeHeight;
        this.visible = visible;
        this.traits = List.copyOf(traits);
        EnumMap<EquipmentSlot, GuiItemSpec> copy = new EnumMap<>(EquipmentSlot.class);
        if (equipment != null) {
            copy.putAll(equipment);
        }
        this.equipment = Collections.unmodifiableMap(copy);
    }

    @Override
    public String typeId() {
        return typeId;
    }

    @Override
    public EntityType entityType() {
        return entityType;
    }

    @Override
    public double scale() {
        return scale;
    }

    @Override
    public double eyeHeight() {
        return eyeHeight;
    }

    @Override
    public boolean supportsArmorStandRig() {
        return false;
    }

    @Override
    public List<MetadataTrait> traits() {
        return traits;
    }

    @Override
    public Map<EquipmentSlot, GuiItemSpec> equipment() {
        return equipment;
    }

    @Override
    public void applyInitialState(MetadataContainer writer, Player owner) {
        writer.setSilent(true);
        writer.setNoGravity(true);
        writer.setInvisible(!visible);
        if (entityType.equals(EntityTypes.MANNEQUIN)) {
            writer.setPlayerSkinParts(ALL_SKIN_LAYERS);
        }
        for (MetadataTrait trait : traits) {
            trait.apply(writer, entityType);
        }
    }

    @Override
    public void applyPose(MetadataContainer writer, EntityPose pose) {
        if (pose == null) {
            return;
        }
        switch (pose) {
            case STANDING -> {
                if (entityType.equals(EntityTypes.ARMADILLO)) {
                    writer.setArmadilloState("IDLE");
                } else if ((capabilityFlags & EntityCapabilities.FLAG_TAMEABLE_SIT) != 0) {
                    writer.setSitting(false);
                } else {
                    writer.setPose(EntityPose.STANDING);
                }
            }
            case SITTING, CROUCHING -> {
                if (pose == EntityPose.CROUCHING && (capabilityFlags & EntityCapabilities.FLAG_CROUCH_POSE) != 0) {
                    writer.setPose(EntityPose.CROUCHING);
                } else if (entityType.equals(EntityTypes.ARMADILLO)) {
                    writer.setArmadilloState("SCARED");
                } else if ((capabilityFlags & EntityCapabilities.FLAG_TAMEABLE_SIT) != 0) {
                    writer.setSitting(true);
                } else if (entityType.equals(EntityTypes.FOX)) {
                    writer.setCustomRaw(
                        MetadataSchemaRegistry.FOX_FLAGS,
                        EntityDataTypes.BYTE,
                        pose == EntityPose.CROUCHING ? MetadataSchemaRegistry.FOX_CROUCHING : MetadataSchemaRegistry.FOX_SITTING
                    );
                } else if (entityType.equals(EntityTypes.PANDA)) {
                    writer.setCustomRaw(MetadataSchemaRegistry.PANDA_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.PANDA_SITTING);
                } else if ((capabilityFlags & EntityCapabilities.FLAG_SITTING_POSE) != 0) {
                    writer.setPose(EntityPose.SITTING);
                } else if ((capabilityFlags & EntityCapabilities.FLAG_CROUCH_POSE) != 0) {
                    writer.setPose(EntityPose.CROUCHING);
                }
            }
            case SLEEPING -> {
                if (entityType.equals(EntityTypes.FOX)) {
                    writer.setCustomRaw(MetadataSchemaRegistry.FOX_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.FOX_SLEEPING);
                } else if (entityType.equals(EntityTypes.CAT)) {
                    writer.setCustomRaw(MetadataSchemaRegistry.CAT_LYING, EntityDataTypes.BOOLEAN, true);
                } else if (entityType.equals(EntityTypes.AXOLOTL)) {
                    writer.setCustomRaw(MetadataSchemaRegistry.AXOLOTL_PLAYING_DEAD, EntityDataTypes.BOOLEAN, true);
                } else if (entityType.equals(EntityTypes.BAT)) {
                    writer.setCustomRaw(MetadataSchemaRegistry.BAT_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.BAT_RESTING);
                } else if ((capabilityFlags & EntityCapabilities.FLAG_SLEEP_POSE) != 0) {
                    writer.setPose(EntityPose.SLEEPING);
                }
            }
            default -> {
                if (EntityCapabilities.isPoseSupported(entityType, pose)) {
                    writer.setPose(pose);
                }
            }
        }
    }
}
