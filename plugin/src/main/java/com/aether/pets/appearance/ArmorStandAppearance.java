package com.aether.pets.appearance;

import com.aether.packet.MetadataWriter;

import com.aether.item.GuiItemSpec;
import com.aether.hook.skin.SkinSource;
import com.aether.pets.api.appearance.*;
import com.aether.pets.api.math.Vec3;
import com.aether.pets.config.MainConfig;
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
    private final MainConfig.ArmorStandPosePresets posePresets;

    public ArmorStandAppearance(
        double scale,
        boolean visible,
        boolean small,
        boolean arms,
        boolean marker,
        List<MetadataTrait> traits,
        Map<EquipmentSlot, GuiItemSpec> equipment
    ) {
        this(scale, visible, small, arms, marker, traits, equipment, MainConfig.ArmorStandPosePresets.DEFAULT);
    }

    public ArmorStandAppearance(
        double scale,
        boolean visible,
        boolean small,
        boolean arms,
        boolean marker,
        List<MetadataTrait> traits,
        Map<EquipmentSlot, GuiItemSpec> equipment,
        MainConfig.ArmorStandPosePresets posePresets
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
        this.posePresets = posePresets != null ? posePresets : MainConfig.ArmorStandPosePresets.DEFAULT;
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
        if (pose == EntityPose.CROUCHING) {
            applyPreset(writer, posePresets.crouching());
        } else if (pose == EntityPose.SITTING) {
            applyPreset(writer, posePresets.sitting());
        } else if (pose == EntityPose.SLEEPING) {
            applyPreset(writer, posePresets.sleeping());
        } else {
            applyDefaultLimbs(writer);
        }
    }

    private void applyDefaultLimbs(MetadataWriter writer) {
        applyPreset(writer, posePresets.standing());
    }

    private static void applyPreset(MetadataWriter writer, MainConfig.ArmorStandPosePreset preset) {
        Vec3 h = preset.head();
        Vec3 b = preset.body();
        Vec3 la = preset.leftArm();
        Vec3 ra = preset.rightArm();
        Vec3 ll = preset.leftLeg();
        Vec3 rl = preset.rightLeg();
        writer.setArmorStandHeadRotation((float) h.x(), (float) h.y(), (float) h.z());
        writer.setArmorStandBodyRotation((float) b.x(), (float) b.y(), (float) b.z());
        writer.setArmorStandLeftArmRotation((float) la.x(), (float) la.y(), (float) la.z());
        writer.setArmorStandRightArmRotation((float) ra.x(), (float) ra.y(), (float) ra.z());
        writer.setArmorStandLeftLegRotation((float) ll.x(), (float) ll.y(), (float) ll.z());
        writer.setArmorStandRightLegRotation((float) rl.x(), (float) rl.y(), (float) rl.z());
    }
}
