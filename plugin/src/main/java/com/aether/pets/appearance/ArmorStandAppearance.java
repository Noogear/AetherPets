package com.aether.pets.appearance;

import com.aether.packet.MetadataWriter;

import com.aether.gui.item.GuiItemSpec;
import com.aether.hook.skin.SkinSource;
import com.aether.pets.api.appearance.*;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import org.bukkit.entity.Player;

import java.util.*;

/**
 * ArmorStand-based cosmetic pet rig supporting full 6-limb rotation, small mode, invisibility,
 * marker flag, and all equipment slots.
 */
public final class ArmorStandAppearance implements PetAppearance {

    private final double scale;
    private final boolean visible;
    private final boolean small;
    private final boolean arms;
    private final boolean marker;
    private final List<MetadataTrait> traits;
    private final Map<EquipmentSlot, GuiItemSpec> equipment;

    public ArmorStandAppearance(
        double scale,
        boolean visible,
        boolean small,
        boolean arms,
        boolean marker,
        List<MetadataTrait> traits,
        Map<EquipmentSlot, GuiItemSpec> equipment
    ) {
        this.scale = scale;
        this.visible = visible;
        this.small = small;
        this.arms = arms;
        this.marker = marker;
        this.traits = List.copyOf(traits);
        EnumMap<EquipmentSlot, GuiItemSpec> copy = new EnumMap<>(EquipmentSlot.class);
        if (equipment != null) {
            copy.putAll(equipment);
        }
        this.equipment = Collections.unmodifiableMap(copy);
    }

    @Override
    public String typeId() {
        return "armor_stand";
    }

    @Override
    public EntityType entityType() {
        return EntityTypes.ARMOR_STAND;
    }

    @Override
    public double scale() {
        return scale;
    }

    @Override
    public double eyeHeight() {
        return small ? 0.8875 : 1.7775;
    }

    @Override
    public boolean supportsArmorStandRig() {
        return true;
    }

    public boolean isMarker() {
        return marker;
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
    public void applyInitialState(MetadataWriter writer, Player owner) {
        writer.setSilent(true);
        writer.setNoGravity(true);
        writer.setInvisible(!visible);
        writer.setArmorStandFlags(small, arms, true, marker);
        applyDefaultLimbs(writer);
        for (MetadataTrait trait : traits) {
            trait.apply(writer, EntityTypes.ARMOR_STAND);
        }
    }

    @Override
    public void applyPose(MetadataWriter writer, EntityPose pose) {
        if (pose == EntityPose.SITTING || pose == EntityPose.CROUCHING) {
            writer.setArmorStandHeadRotation(pose == EntityPose.CROUCHING ? 18f : 5f, 0f, 0f);
            writer.setArmorStandBodyRotation(pose == EntityPose.CROUCHING ? 15f : 0f, 0f, 0f);
            writer.setArmorStandLeftArmRotation(-45f, 0f, -10f);
            writer.setArmorStandRightArmRotation(-45f, 0f, 10f);
            writer.setArmorStandLeftLegRotation(-80f, -12f, 0f);
            writer.setArmorStandRightLegRotation(-80f, 12f, 0f);
        } else if (pose == EntityPose.SLEEPING) {
            writer.setArmorStandHeadRotation(75f, 0f, 0f);
            writer.setArmorStandBodyRotation(80f, 0f, 0f);
            writer.setArmorStandLeftArmRotation(65f, 0f, -5f);
            writer.setArmorStandRightArmRotation(65f, 0f, 5f);
            writer.setArmorStandLeftLegRotation(75f, 0f, -2f);
            writer.setArmorStandRightLegRotation(75f, 0f, 2f);
        } else {
            applyDefaultLimbs(writer);
        }
    }

    private void applyDefaultLimbs(MetadataWriter writer) {
        writer.setArmorStandHeadRotation(0f, 0f, 0f);
        writer.setArmorStandBodyRotation(0f, 0f, 0f);
        writer.setArmorStandLeftArmRotation(-10f, 0f, -10f);
        writer.setArmorStandRightArmRotation(-15f, 0f, 10f);
        writer.setArmorStandLeftLegRotation(-1f, 0f, -1f);
        writer.setArmorStandRightLegRotation(1f, 0f, 1f);
    }
}
