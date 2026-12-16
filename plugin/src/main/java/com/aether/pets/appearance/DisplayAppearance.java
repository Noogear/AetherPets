package com.aether.pets.appearance;

import com.aether.packet.MetadataContainer;
import com.aether.packet.PacketItemFactory;

import com.aether.item.GuiItemSpec;
import com.aether.hook.skin.SkinSource;
import com.aether.pets.api.appearance.*;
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
    private final int globalBlockStateId;
    private final byte itemDisplayTransform;
    private final int interpolationDuration;
    private final List<MetadataTrait> traits;
    private final PacketItemFactory itemFactory;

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
        this(
            entityType,
            scale,
            displayItem,
            billboardOrdinal,
            blockStateSpec,
            itemDisplayTransform,
            interpolationDuration,
            traits,
            new PacketItemFactory()
        );
    }

    public DisplayAppearance(
        EntityType entityType,
        double scale,
        @Nullable GuiItemSpec displayItem,
        byte billboardOrdinal,
        @Nullable String blockStateSpec,
        byte itemDisplayTransform,
        int interpolationDuration,
        List<MetadataTrait> traits,
        PacketItemFactory itemFactory
    ) {
        this.entityType = entityType;
        this.scale = scale;
        this.displayItem = displayItem;
        this.billboardOrdinal = billboardOrdinal;
        this.globalBlockStateId = resolveBlockStateId(blockStateSpec);
        this.itemDisplayTransform = itemDisplayTransform;
        this.interpolationDuration = Math.max(0, interpolationDuration);
        this.traits = List.copyOf(traits);
        this.itemFactory = itemFactory != null ? itemFactory : new PacketItemFactory();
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
    public void applyInitialState(MetadataContainer writer, Player owner) {
        writer.setSilent(true);
        writer.setNoGravity(true);
        float s = (float) scale;
        writer.setDisplayScale(s, s, s);
        writer.setDisplayBillboard(billboardOrdinal);
        writer.setDisplayInterpolation(0, interpolationDuration, interpolationDuration);

        if (entityType.equals(EntityTypes.ITEM_DISPLAY) && displayItem != null) {
            writer.setDisplayItem(itemFactory.toPacket(displayItem, owner), itemDisplayTransform);
        } else if (entityType.equals(EntityTypes.BLOCK_DISPLAY)) {
            writer.setDisplayBlockState(globalBlockStateId);
        }

        for (MetadataTrait trait : traits) {
            trait.apply(writer, entityType);
        }
    }

    @Override
    public void applyPose(MetadataContainer writer, EntityPose pose) {
        // Display entities do not have skeletal poses; ignore safely.
    }

    private static int resolveBlockStateId(@Nullable String blockStateSpec) {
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
