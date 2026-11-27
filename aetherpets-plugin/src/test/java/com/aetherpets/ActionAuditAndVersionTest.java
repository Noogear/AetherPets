package com.aetherpets;

import com.aetherpets.action.ActionContextImpl;
import com.aetherpets.action.ActionRegistryImpl;
import com.aetherpets.action.ActionStateMachineImpl;
import com.aetherpets.api.action.ActionCategory;
import com.aetherpets.api.action.ActionStateMachine;
import com.aetherpets.api.action.PetAction;
import com.aetherpets.api.appearance.AppearanceRegistry;
import com.aetherpets.api.appearance.PetAppearance;
import com.aetherpets.api.math.Rotation;
import com.aetherpets.api.math.Vec3;
import com.aetherpets.api.navigation.PetNavigator;
import com.aetherpets.api.navigation.TargetProvider;
import com.aetherpets.api.pet.ActivePet;
import com.aetherpets.api.pet.PetDefinition;
import com.aetherpets.appearance.AppearanceRegistryImpl;
import com.aetherpets.appearance.DisplayAppearance;
import com.aetherpets.appearance.EntityCapabilities;
import com.aetherpets.appearance.EyeHeightRegistry;
import com.aetherpets.appearance.MobAppearance;
import com.aetherpets.packet.EntityIdAllocator;
import com.aetherpets.packet.MetadataSchemaRegistry;
import com.aetherpets.packet.PacketDispatcher;
import com.aetherpets.packet.VirtualEntityGroup;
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
 * Automated cross-version compatibility (1.21.4 -> 1.21.11+/26.x) and cross-archetype
 * action reasonableness audit suite.
 */
class ActionAuditAndVersionTest {

    @BeforeAll
    static void setupPacketEvents() {
        TestPacketEventsBootstrap.ensureLoaded();
    }

    @Test
    void versionCompatibilityGuardsProtectOlderServersAcross1214ToLatest() {
        MetadataSchemaRegistry v1214 = new MetadataSchemaRegistry(ServerVersion.V_1_21_4);
        MetadataSchemaRegistry v1216 = new MetadataSchemaRegistry(ServerVersion.V_1_21_6);
        MetadataSchemaRegistry v1219 = new MetadataSchemaRegistry(ServerVersion.V_1_21_9);
        MetadataSchemaRegistry v12111 = new MetadataSchemaRegistry(ServerVersion.V_1_21_11);
        MetadataSchemaRegistry v261 = new MetadataSchemaRegistry(ServerVersion.V_26_1);

        // 1.21.4 native entities
        assertTrue(v1214.isEntitySupported(EntityTypes.ALLAY));
        assertTrue(v1214.isEntitySupported(EntityTypes.CREAKING));

        // 1.21.6 Happy Ghast
        assertFalse(v1214.isEntitySupported(EntityTypes.HAPPY_GHAST));
        assertTrue(v1216.isEntitySupported(EntityTypes.HAPPY_GHAST));
        assertTrue(v261.isEntitySupported(EntityTypes.HAPPY_GHAST));

        // 1.21.9 Copper Golem & Mannequin
        assertFalse(v1214.isEntitySupported(EntityTypes.COPPER_GOLEM));
        assertFalse(v1214.isEntitySupported(EntityTypes.MANNEQUIN));
        assertTrue(v1219.isEntitySupported(EntityTypes.COPPER_GOLEM));
        assertTrue(v1219.isEntitySupported(EntityTypes.MANNEQUIN));
        assertTrue(v261.isEntitySupported(EntityTypes.MANNEQUIN));

        // 1.21.11 Nautilus, Zombie Nautilus, Camel Husk, Parched
        assertFalse(v1214.isEntitySupported(EntityTypes.NAUTILUS));
        assertFalse(v1219.isEntitySupported(EntityTypes.NAUTILUS));
        assertTrue(v12111.isEntitySupported(EntityTypes.NAUTILUS));
        assertTrue(v12111.isEntitySupported(EntityTypes.ZOMBIE_NAUTILUS));
        assertTrue(v12111.isEntitySupported(EntityTypes.CAMEL_HUSK));
        assertTrue(v12111.isEntitySupported(EntityTypes.PARCHED));
        assertTrue(v261.isEntitySupported(EntityTypes.NAUTILUS));
    }

    @Test
    void modernEntityCapabilitiesAndAppearanceRoutingWorkForAllTypes() {
        assertEquals(Optional.of(EquipmentSlot.HELMET),
            EntityCapabilities.resolveTargetSlot(EntityTypes.MANNEQUIN, Material.DIAMOND_HELMET));
        assertEquals(Optional.of(EquipmentSlot.MAIN_HAND),
            EntityCapabilities.resolveTargetSlot(EntityTypes.PARCHED, Material.BOW));
        assertEquals(Optional.of(EquipmentSlot.MAIN_HAND),
            EntityCapabilities.resolveTargetSlot(EntityTypes.COPPER_GOLEM, Material.COPPER_INGOT));

        // 1.21.6 harness & 1.21.11 nautilus armor check by name if Paper Material has or lacks enum on 1.21.4
        Material harness = Material.matchMaterial("WHITE_HARNESS");
        if (harness != null) {
            assertEquals(Optional.of(EquipmentSlot.BODY),
                EntityCapabilities.resolveTargetSlot(EntityTypes.HAPPY_GHAST, harness));
        }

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
        ActionRegistryImpl actions = new ActionRegistryImpl();
        ActionRegistryImpl.registerBuiltins(actions);

        List<String> allIds = new ArrayList<>(actions.getIds());
        Collections.sort(allIds);
        assertTrue(allIds.size() >= 50, "Expected consolidated general + species + reaction actions, found " + allIds.size());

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
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_26_1);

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
        ActionRegistryImpl actions = new ActionRegistryImpl();
        ActionRegistryImpl.registerBuiltins(actions);
        AppearanceRegistryImpl appearances = new AppearanceRegistryImpl(new EyeHeightRegistry());
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_1_21_11);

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
