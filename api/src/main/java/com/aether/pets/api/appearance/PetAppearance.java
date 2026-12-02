package com.aether.pets.api.appearance;

import com.aether.gui.item.GuiItemSpec;
import com.aether.hook.skin.SkinSource;

import com.aether.packet.MetadataWriter;

import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;

/**
 * Decoupled visual representation of a floating pet. Implementations control entity metadata,
 * equipment, scale, skin/variant traits, and future custom display rigs independently of navigation or actions.
 */
public interface PetAppearance {

    String typeId();

    EntityType entityType();

    double scale();

    double eyeHeight();

    boolean supportsArmorStandRig();

    List<MetadataTrait> traits();

    Map<EquipmentSlot, GuiItemSpec> equipment();

    void applyInitialState(MetadataWriter writer, Player owner);

    default void applyPose(MetadataWriter writer, EntityPose pose) {
        writer.setPose(pose);
    }

    default void onViewerAdd(Player viewer) {
    }

    default void onViewerRemove(Player viewer) {
    }
}
