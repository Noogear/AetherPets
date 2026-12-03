package com.aether.pets.appearance;

import com.aether.pets.runtime.AetherPetsRuntime;

import com.aether.packet.MetadataWriter;

import com.aether.item.GuiItemSpec;
import com.aether.hook.skin.SkinSource;
import com.aether.pets.api.appearance.*;
import com.aether.packet.MetadataSchemaRegistry;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Display-entity-backed pet appearance ({@code ITEM_DISPLAY} / {@code BLOCK_DISPLAY}), enabling
 * custom modeled item pets or floating crystals without needing an ArmorStand.
 */
public final class DisplayAppearance implements PetAppearance {

    private final EntityType entityType;
    private final double scale;
    private final @Nullable GuiItemSpec displayItem;
    private final byte billboardOrdinal;
    private final @Nullable String blockStateSpec;
    private final byte itemDisplayTransform;
    private final int interpolationDuration;
    private final List<MetadataTrait> traits;

    public DisplayAppearance(
        EntityType entityType,
        double scale,
        @Nullable GuiItemSpec displayItem,
        byte billboardOrdinal,
        List<MetadataTrait> traits
    ) {
        this(entityType, scale, displayItem, billboardOrdinal, null, (byte) 8, 2, traits);
    }

    public DisplayAppearance(
        EntityType entityType,
        double scale,
        @Nullable GuiItemSpec displayItem,
        byte billboardOrdinal,
        @Nullable String blockStateSpec,
        List<MetadataTrait> traits
    ) {
        this(entityType, scale, displayItem, billboardOrdinal, blockStateSpec, (byte) 8, 2, traits);
    }

    public DisplayAppearance(
        EntityType entityType,
        double scale,
        @Nullable GuiItemSpec displayItem,
        byte billboardOrdinal,
        @Nullable String blockStateSpec,
        byte itemDisplayTransform,
        int interpolationDuration,
        List<MetadataTrait> traits
    ) {
        this.entityType = entityType;
        this.scale = scale;
        this.displayItem = displayItem;
        this.billboardOrdinal = billboardOrdinal;
        this.blockStateSpec = blockStateSpec;
        this.itemDisplayTransform = itemDisplayTransform;
        this.interpolationDuration = Math.max(0, interpolationDuration);
        this.traits = List.copyOf(traits);
    }

    public @Nullable GuiItemSpec displayItem() {
        return displayItem;
    }

    @Override
    public String typeId() {
        return entityType.equals(EntityTypes.BLOCK_DISPLAY) ? "block_display" : "item_display";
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
        return 0.5;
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
        return Map.of();
    }

    @Override
    public void applyInitialState(MetadataWriter writer, Player owner) {
        writer.setSilent(true);
        writer.setNoGravity(true);
        float s = (float) scale;
        writer.setDisplayScale(s, s, s);
        writer.setTextDisplayBillboard(billboardOrdinal);
        writer.setCustomRaw(MetadataSchemaRegistry.DISPLAY_POS_ROT_INTERP_DURATION, EntityDataTypes.INT, interpolationDuration);
        writer.setCustomRaw(MetadataSchemaRegistry.DISPLAY_TRANSFORM_INTERP_DURATION, EntityDataTypes.INT, interpolationDuration);

        if (entityType.equals(EntityTypes.ITEM_DISPLAY) && displayItem != null) {
            writer.setCustomRaw(
                MetadataSchemaRegistry.ITEM_DISPLAY_ITEM,
                EntityDataTypes.ITEMSTACK,
                AetherPetsRuntime.ITEM_FACTORY.toPacket(displayItem, owner)
            );
            writer.setCustomRaw(MetadataSchemaRegistry.ITEM_DISPLAY_TYPE, EntityDataTypes.BYTE, itemDisplayTransform);
        } else if (entityType.equals(EntityTypes.BLOCK_DISPLAY)) {
            int stateId = resolveBlockStateId();
            writer.setCustomRaw(MetadataSchemaRegistry.BLOCK_DISPLAY_STATE, EntityDataTypes.BLOCK_STATE, stateId);
        }

        for (MetadataTrait trait : traits) {
            trait.apply(writer, entityType);
        }
    }

    @Override
    public void applyPose(MetadataWriter writer, EntityPose pose) {
        // Display entities do not have skeletal poses; ignore safely.
    }

    private int resolveBlockStateId() {
        if (blockStateSpec != null && !blockStateSpec.isBlank()) {
            try {
                WrappedBlockState parsed = WrappedBlockState.getByString(blockStateSpec);
                if (parsed != null) {
                    return parsed.getGlobalId();
                }
            } catch (Throwable ignored) {
                // Fall back to default amethyst block state
            }
        }
        return StateTypes.AMETHYST_BLOCK.createBlockState().getGlobalId();
    }
}
