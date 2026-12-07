package com.aether.pets;

import com.aether.pets.action.ActionContextImpl;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.action.ActionStateMachineImpl;
import com.aether.pets.api.action.ActionCategory;
import com.aether.pets.api.action.ActionStateMachine;
import com.aether.pets.api.action.PetAction;
import com.aether.pets.api.appearance.AppearanceRegistry;
import com.aether.pets.api.appearance.PetAppearance;
import com.aether.pets.api.math.Rotation;
import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.navigation.PetNavigator;
import com.aether.pets.api.navigation.TargetProvider;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.appearance.AppearanceRegistryImpl;
import com.aether.pets.appearance.DisplayAppearance;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.pets.appearance.EyeHeightRegistry;
import com.aether.pets.appearance.MobAppearance;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketDispatcher;
import com.aether.pets.packet.VirtualEntityGroup;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Automated Paper 26.3+ entity support, equipment slot routing, and cross-archetype
 * action reasonableness audit suite.
 */
class ActionAuditAndVersionTest {

    @BeforeAll
    static void setupPacketEvents() {
        TestPacketEventsBootstrap.ensureLoaded();
    }

    @Test
    void serverVersion263SupportsAllModernEntitiesAndRejectsNull() {
        MetadataSchemaRegistry v263 = new MetadataSchemaRegistry(ServerVersion.V_26_3);
        assertEquals(ServerVersion.V_26_3, v263.serverVersion());
        assertFalse(v263.isEntitySupported(null));

        for (EntityType entity : List.of(
            EntityTypes.ALLAY,
            EntityTypes.CREAKING,
            EntityTypes.HAPPY_GHAST,
            EntityTypes.COPPER_GOLEM,
            EntityTypes.MANNEQUIN,
            EntityTypes.NAUTILUS,
            EntityTypes.ZOMBIE_NAUTILUS,
            EntityTypes.CAMEL_HUSK,
            EntityTypes.PARCHED
        )) {
            assertTrue(v263.isEntitySupported(entity), "Expected Paper 26.3 to support " + entity.getName());
        }
    }

    @Test
    void modernEntityCapabilitiesAndAppearanceRoutingWorkForAllTypes() {
        assertEquals(Optional.of(EquipmentSlot.HELMET),
            EntityCapabilities.resolveEquipmentSlot(EntityTypes.MANNEQUIN, org.bukkit.inventory.EquipmentSlot.HEAD, false));
        assertEquals(Optional.of(EquipmentSlot.MAIN_HAND),
            EntityCapabilities.resolveEquipmentSlot(EntityTypes.PARCHED, null, false));
        assertEquals(Optional.of(EquipmentSlot.MAIN_HAND),
            EntityCapabilities.resolveEquipmentSlot(EntityTypes.COPPER_GOLEM, null, false));

        assertEquals(Optional.of(EquipmentSlot.BODY),
            EntityCapabilities.resolveEquipmentSlot(EntityTypes.HAPPY_GHAST, org.bukkit.inventory.EquipmentSlot.BODY, false));
        assertEquals(Optional.of(EquipmentSlot.SADDLE),
            EntityCapabilities.resolveEquipmentSlot(EntityTypes.HORSE, org.bukkit.inventory.EquipmentSlot.SADDLE, false));
        assertEquals(Optional.of(EquipmentSlot.SADDLE),
            EntityCapabilities.resolveEquipmentSlot(EntityTypes.NAUTILUS, org.bukkit.inventory.EquipmentSlot.SADDLE, false));
        assertEquals(Optional.of(EquipmentSlot.SADDLE),
            EntityCapabilities.resolveEquipmentSlot(EntityTypes.HAPPY_GHAST, org.bukkit.inventory.EquipmentSlot.SADDLE, false));
        assertTrue(
            EntityCapabilities.resolveEquipmentSlot(EntityTypes.BEE, org.bukkit.inventory.EquipmentSlot.SADDLE, false).isEmpty()
        );
        assertEquals(EquipmentSlot.SADDLE, AppearanceRegistryImpl.parseSlot("saddle"));

        AppearanceRegistryImpl registry = new AppearanceRegistryImpl(new EyeHeightRegistry());
        PetAppearance blockApp = registry.resolve(new AppearanceRegistry.AppearanceSpec(
            "auto", "block_display", 0.7, true, false, false, false, false, false, null, null, Map.of(), Map.of()
        ));
        assertInstanceOf(DisplayAppearance.class, blockApp);
        assertEquals("block_display", blockApp.typeId());

        for (String name : List.of("happy_ghast", "copper_golem", "mannequin", "camel_husk", "nautilus", "zombie_nautilus", "parched", "creaking")) {
            PetAppearance app = registry.resolve(new AppearanceRegistry.AppearanceSpec(
                "auto", name, 1.0, true, false, false, false, false, false, null, null, Map.of(), Map.of()
            ));
            assertEquals("mob", app.typeId());
            assertEquals("minecraft:" + name, app.entityType().getName().toString());
        }
    }

    @Test
    void everyActionExecutesSafelyAcrossAllArchetypesWithoutIllegalMetadata() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_26_3);
        ActionRegistryImpl actions = ActionRegistryImpl.loadClasspathDefaults(schema);

        List<String> allIds = new ArrayList<>(actions.getIds());
        Collections.sort(allIds);
        assertTrue(allIds.size() >= 45, "Expected consolidated general + species + reaction actions, found " + allIds.size());

        List<EntityType> sampleEntities = List.of(
            EntityTypes.PLAYER,
            EntityTypes.MANNEQUIN,
            EntityTypes.ARMOR_STAND,
            EntityTypes.ITEM_DISPLAY,
            EntityTypes.BLOCK_DISPLAY,
            EntityTypes.ALLAY,
            EntityTypes.WOLF,
            EntityTypes.CAT,
            EntityTypes.FOX,
            EntityTypes.PANDA,
            EntityTypes.BEE,
            EntityTypes.SLIME,
            EntityTypes.PUFFERFISH,
            EntityTypes.SHULKER,
            EntityTypes.WARDEN,
            EntityTypes.BREEZE,
            EntityTypes.CREAKING,
            EntityTypes.HAPPY_GHAST,
            EntityTypes.COPPER_GOLEM,
            EntityTypes.NAUTILUS,
            EntityTypes.ENDER_DRAGON
        );

        AppearanceRegistryImpl appearances = new AppearanceRegistryImpl(new EyeHeightRegistry());

        for (EntityType entityType : sampleEntities) {
            PetAppearance appearance = appearances.resolve(new AppearanceRegistry.AppearanceSpec(
                "auto", entityType.getName().toString(), 1.0, true, false, false, true, true, false,
                null, null, Map.of(), Map.of()
            ));
            AuditStubPet pet = new AuditStubPet(appearance);
            VirtualEntityGroup group = new VirtualEntityGroup(
                new EntityIdAllocator(), schema, new PacketDispatcher(), entityType
            );
            ActionContextImpl ctx = new ActionContextImpl(pet, group, false, null);
            ActionStateMachineImpl fsm = new ActionStateMachineImpl(ctx, false);

            for (String actionId : allIds) {
                PetAction action = actions.createForEntity(actionId, entityType).orElseThrow();
                assertTrue(fsm.play(action), "Failed to start " + actionId + " on " + entityType.getName());
                for (int t = 0; t < 160; t++) {
                    fsm.tick();
                    if (action.category() == ActionCategory.EMOTE || action.category() == ActionCategory.REACTION) {
                        Object pose = group.primary().metadata().getRawValue(MetadataSchemaRegistry.ENTITY_POSE);
                        if (!EntityCapabilities.isLiving(entityType) || entityType.equals(EntityTypes.ARMOR_STAND)) {
                            assertNull(pose, "Non-living or ArmorStand received ENTITY_POSE during " + actionId + " on " + entityType.getName());
                        } else if (!EntityCapabilities.supportsCrouchPose(entityType)) {
                            assertNotEquals(EntityPose.CROUCHING, pose,
                                entityType.getName() + " illegally received CROUCHING during " + actionId);
                        }
                        if (!EntityCapabilities.supportsSleepPose(entityType)) {
                            assertNotEquals(EntityPose.SLEEPING, pose,
                                entityType.getName() + " illegally received SLEEPING during " + actionId);
                        }
                    }
                    if (fsm.getCurrentAction().isEmpty()) {
                        break;
                    }
                }
                if (fsm.getCurrentAction().isPresent()) {
                    fsm.stopCurrent();
                }
            }
        }
    }

    @Test
    void auditedSpeciesReasonablenessFixesHold() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_26_3);
        ActionRegistryImpl actions = ActionRegistryImpl.loadClasspathDefaults(schema);
        AppearanceRegistryImpl appearances = new AppearanceRegistryImpl(new EyeHeightRegistry());

        // 1. FOX idle_nap uses FOX_FLAGS = FOX_SLEEPING rather than invalid EntityPose.SLEEPING
        VirtualEntityGroup foxGroup = new VirtualEntityGroup(new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.FOX);
        ActionStateMachineImpl foxFsm = new ActionStateMachineImpl(
            new ActionContextImpl(new AuditStubPet(appearances.resolve(spec("fox"))), foxGroup, false, null), false
        );
        assertTrue(foxFsm.play(actions.createForEntity("idle_nap", EntityTypes.FOX).orElseThrow()));
        assertEquals(MetadataSchemaRegistry.FOX_SLEEPING, foxGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.FOX_FLAGS));
        assertNull(foxGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.ENTITY_POSE));

        // 2. CAT react_sleep uses CAT_LYING = true rather than EntityPose.SLEEPING
        VirtualEntityGroup catGroup = new VirtualEntityGroup(new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.CAT);
        ActionStateMachineImpl catFsm = new ActionStateMachineImpl(
            new ActionContextImpl(new AuditStubPet(appearances.resolve(spec("cat"))), catGroup, false, null), false
        );
        assertTrue(catFsm.play(actions.createForEntity("react_sleep", EntityTypes.CAT).orElseThrow()));
        assertEquals(Boolean.TRUE, catGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.CAT_LYING));
        assertNull(catGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.ENTITY_POSE));

        // 3. Running panda_play on a WOLF never writes PANDA_FLAGS (index 22)
        VirtualEntityGroup wolfGroup = new VirtualEntityGroup(new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.WOLF);
        ActionStateMachineImpl wolfFsm = new ActionStateMachineImpl(
            new ActionContextImpl(new AuditStubPet(appearances.resolve(spec("wolf"))), wolfGroup, false, null), false
        );
        assertTrue(wolfFsm.play(actions.create("panda_play").orElseThrow()));
        for (int i = 0; i < 40; i++) wolfFsm.tick();
        assertNull(wolfGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.PANDA_FLAGS));
    }

    private static AppearanceRegistry.AppearanceSpec spec(String entity) {
        return new AppearanceRegistry.AppearanceSpec(
            "auto", entity, 1.0, true, false, false, false, false, false, null, null, Map.of(), Map.of()
        );
    }

    private static final class AuditStubPet implements ActivePet {
        private final PetAppearance appearance;
        private final PetNavigator navigator = new PetNavigator() {
            private TargetProvider provider = p -> Optional.empty();
            @Override public TargetProvider getTargetProvider() { return provider; }
            @Override public void setTargetProvider(TargetProvider p) { this.provider = p; }
            @Override public void resetToDefaultTarget() {}
            @Override public Vec3 getCurrentVelocity() { return Vec3.ZERO; }
            @Override public boolean isStuck() { return false; }
            @Override public boolean isOwnerStationary() { return true; }
            @Override public int getOwnerStationaryTicks() { return 0; }
        };

        AuditStubPet(PetAppearance appearance) {
            this.appearance = appearance;
        }

        @Override public UUID ownerUuid() { return UUID.randomUUID(); }
        @Override public Player owner() { return null; }
        @Override public PetDefinition definition() { return null; }
        @Override public PetAppearance appearance() { return appearance; }
        @Override public World world() { return null; }
        @Override public Vec3 physicsPosition() { return Vec3.ZERO; }
        @Override public Vec3 renderPosition() { return Vec3.ZERO; }
        @Override public Rotation rotation() { return Rotation.ZERO; }
        @Override public boolean isSpawned() { return true; }
        @Override public int primaryEntityId() { return 1; }
        @Override public Integer hitboxEntityId() { return null; }
        @Override public Set<UUID> viewers() { return Set.of(); }
        @Override public PetNavigator navigator() { return navigator; }
        @Override public ActionStateMachine actionMachine() { return null; }
        @Override public void setNickname(String nickname, boolean visible) {}
        @Override public void setCustomEquipment(EquipmentSlot slot, ItemStack item) {}
        @Override public void clearCustomEquipment() {}
        @Override public boolean playAction(PetAction action) { return false; }
        @Override public boolean stopAction(String actionId) { return false; }
        @Override public void teleport(World world, Vec3 position) {}
        @Override public void despawn() {}
    }
}
