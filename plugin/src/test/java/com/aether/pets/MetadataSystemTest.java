package com.aether.pets;

import com.aether.pets.packet.MetadataContainer;
import com.aether.pets.packet.MetadataSchemaRegistry;
import com.aether.pets.packet.VirtualEntity;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MetadataSystemTest {

    @BeforeAll
    static void setupPacketEvents() {
        TestPacketEventsBootstrap.ensureLoaded();
    }

    @Test
    void dirtyTrackingDrainsOnlyChangedEntries() {
        MetadataContainer container = new MetadataContainer(new MetadataSchemaRegistry(ServerVersion.V_1_21_4));
        container.setSilent(true);
        container.setNoGravity(true);

        List<EntityData<?>> firstDrain = container.drainDirty();
        assertEquals(2, firstDrain.size());
        assertFalse(container.hasDirty());

        container.setSilent(true);
        assertFalse(container.hasDirty());

        container.setGlowing(true);
        List<EntityData<?>> secondDrain = container.drainDirty();
        assertEquals(1, secondDrain.size());
        assertEquals(MetadataSchemaRegistry.ENTITY_FLAGS, secondDrain.getFirst().getIndex());
    }

    @Test
    void overlayRollbackRestoresOriginalValues() {
        MetadataContainer container = new MetadataContainer(new MetadataSchemaRegistry(ServerVersion.V_1_21_4));
        container.setPose(EntityPose.STANDING);
        container.drainDirty();

        container.beginOverlay();
        container.setPose(EntityPose.SITTING);
        container.endOverlay();

        assertEquals(EntityPose.SITTING, container.getRawValue(MetadataSchemaRegistry.ENTITY_POSE));
        assertEquals(1, container.drainDirty().size());

        container.clearOverlays();
        assertEquals(EntityPose.STANDING, container.getRawValue(MetadataSchemaRegistry.ENTITY_POSE));
        List<EntityData<?>> restored = container.drainDirty();
        assertEquals(1, restored.size());
        assertEquals(EntityPose.STANDING, restored.getFirst().getValue());
    }

    @Test
    void playerSkinIndexAdaptsAcrossVersions() {
        MetadataSchemaRegistry v1214 = new MetadataSchemaRegistry(ServerVersion.V_1_21_4);
        MetadataSchemaRegistry v1219 = new MetadataSchemaRegistry(ServerVersion.V_1_21_9);

        assertEquals(17, v1214.playerSkinPartsIndex());
        assertEquals(16, v1219.playerSkinPartsIndex());
        assertEquals(18, v1214.playerMainHandIndex());
        assertEquals(15, v1219.playerMainHandIndex());
    }

    @Test
    void equipmentOverlayRestoresBaseAndClearsTransientSlots() {
        VirtualEntity entity = new VirtualEntity(
            100,
            UUID.randomUUID(),
            EntityTypes.ALLAY,
            new MetadataSchemaRegistry(ServerVersion.V_1_21_4)
        );
        ItemStack baseSword = ItemStack.builder().type(ItemTypes.DIAMOND_SWORD).build();
        ItemStack berrySnack = ItemStack.builder().type(ItemTypes.SWEET_BERRIES).build();
        List<PacketWrapper<?>> out = new ArrayList<>();

        entity.setEquipment(EquipmentSlot.MAIN_HAND, baseSword);
        entity.appendDirtyPackets(out);
        assertEquals(1, out.size());
        out.clear();

        entity.setEquipmentOverlay(EquipmentSlot.MAIN_HAND, berrySnack);
        entity.setEquipmentOverlay(EquipmentSlot.OFF_HAND, berrySnack);
        assertEquals(berrySnack, entity.effectiveEquipment(EquipmentSlot.MAIN_HAND));
        assertEquals(berrySnack, entity.effectiveEquipment(EquipmentSlot.OFF_HAND));
        entity.appendDirtyPackets(out);
        assertEquals(1, out.size());
        out.clear();

        entity.clearEquipmentOverlays();
        assertEquals(baseSword, entity.effectiveEquipment(EquipmentSlot.MAIN_HAND));
        assertEquals(ItemStack.EMPTY, entity.effectiveEquipment(EquipmentSlot.OFF_HAND));
        entity.appendDirtyPackets(out);
        assertEquals(1, out.size());
    }
}
