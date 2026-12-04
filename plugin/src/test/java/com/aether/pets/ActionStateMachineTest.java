package com.aether.pets;

import com.aether.pets.action.ActionContextImpl;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.action.ActionStateMachineImpl;
import com.aether.pets.api.action.*;
import com.aether.pets.api.appearance.PetAppearance;
import com.aether.pets.api.math.Rotation;
import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.navigation.PetNavigator;
import com.aether.pets.api.navigation.TargetPoint;
import com.aether.pets.api.navigation.TargetProvider;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.appearance.ArmorStandAppearance;
import com.aether.pets.appearance.DisplayAppearance;
import com.aether.pets.appearance.MobAppearance;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketDispatcher;
import com.aether.pets.packet.VirtualEntityGroup;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.armadillo.ArmadilloState;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ActionStateMachineTest {

    @BeforeAll
    static void setupPacketEvents() {
        TestPacketEventsBootstrap.ensureLoaded();
    }

    @Test
    void combatPreemptsIdleAndRestoresStateOnCompletion() {
        AtomicBoolean resetCalled = new AtomicBoolean(false);
        StubPet pet = new StubPet(resetCalled, new MobAppearance(
            "mob", EntityTypes.ALLAY, 1.0, 0.36, true, List.of(), Map.of()
        ));
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_1_21_4);
        VirtualEntityGroup group = new VirtualEntityGroup(
            new EntityIdAllocator(),
            schema,
            new PacketDispatcher(),
            EntityTypes.ALLAY
        );
        group.primary().metadata().setPose(EntityPose.STANDING);
        group.primary().metadata().drainDirty();

        ActionContextImpl ctx = new ActionContextImpl(pet, group, false, null);
        ActionStateMachineImpl fsm = new ActionStateMachineImpl(ctx, false);

        AtomicBoolean idleStoppedByPreemption = new AtomicBoolean(false);
        PetAction idle = new PetAction() {
            @Override public String id() { return "idle"; }
            @Override public ActionCategory category() { return ActionCategory.IDLE; }
            @Override public ActionResult tick(ActionContext c, int t) { return ActionResult.RUNNING; }
            @Override public void onStop(ActionContext c, StopReason reason) {
                if (reason == StopReason.PREEMPTED) idleStoppedByPreemption.set(true);
            }
        };

        assertTrue(fsm.play(idle));
        fsm.tick();

        AtomicInteger strikeCount = new AtomicInteger();
        CombatAction combat = new CombatAction("test_strike", 2, 2, 1) {
            @Override
            protected TargetProvider combatTargetProvider() {
                return p -> Optional.of(new TargetPoint(null, new Vec3(10, 64, 10), 0, 0, false));
            }
            @Override
            protected void onWindup(ActionContext c, int phaseTick, int total) {
                c.setPose(EntityPose.CROUCHING);
            }
            @Override
            protected void onStrike(ActionContext c, int phaseTick, int total) {
                strikeCount.incrementAndGet();
            }
        };

        assertTrue(fsm.play(combat));
        assertTrue(idleStoppedByPreemption.get());
        assertFalse(fsm.play(idle));

        for (int i = 0; i < 6; i++) {
            fsm.tick();
        }

        assertEquals(2, strikeCount.get());
        assertTrue(fsm.getCurrentAction().isEmpty());
        assertTrue(resetCalled.get());
        assertEquals(EntityPose.STANDING, group.primary().metadata().getRawValue(MetadataSchemaRegistry.ENTITY_POSE));
    }

    @Test
    void speciesRoutingArmadilloTimelineAndDisplayDecimation() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_1_21_4);
        ActionRegistryImpl registry = ActionRegistryImpl.loadClasspathDefaults(schema);

        assertTrue(Set.of("allay_dance", "celebrate").contains(registry.createForEntity("special", EntityTypes.ALLAY).orElseThrow().id()));
        assertEquals("armadillo_roll", registry.createForEntity("special", EntityTypes.ARMADILLO).orElseThrow().id());
        assertEquals("warden_roar", registry.createForEntity("special", EntityTypes.WARDEN).orElseThrow().id());
        assertEquals("display_gyro", registry.createForEntity("special", EntityTypes.ITEM_DISPLAY).orElseThrow().id());
        assertEquals("special", registry.createForEntity("special", EntityTypes.PIG).orElseThrow().id());

        // Verify Armadillo roll timeline progression & clean IDLE rollback
        VirtualEntityGroup armadilloGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.ARMADILLO
        );
        armadilloGroup.primary().metadata().setArmadilloState("IDLE");
        StubPet armadilloPet = new StubPet(new AtomicBoolean(), new MobAppearance(
            "mob", EntityTypes.ARMADILLO, 1.0, 0.26, true, List.of(), Map.of()
        ));
        ActionStateMachineImpl armadilloFsm = new ActionStateMachineImpl(
            new ActionContextImpl(armadilloPet, armadilloGroup, false, null), false
        );
        assertTrue(armadilloFsm.play(registry.createForEntity("armadillo_roll", EntityTypes.ARMADILLO).orElseThrow()));
        assertEquals(ArmadilloState.ROLLING, armadilloGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.ARMADILLO_STATE));
        for (int i = 0; i < 16; i++) armadilloFsm.tick();
        assertEquals(ArmadilloState.SCARED, armadilloGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.ARMADILLO_STATE));
        for (int i = 0; i < 56; i++) armadilloFsm.tick();
        assertTrue(armadilloFsm.getCurrentAction().isEmpty());
        assertEquals(ArmadilloState.IDLE, armadilloGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.ARMADILLO_STATE));

        // Verify display_gyro updates transform only every 4 ticks
        VirtualEntityGroup displayGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.ITEM_DISPLAY
        );
        displayGroup.primary().metadata().drainDirty();
        StubPet displayPet = new StubPet(new AtomicBoolean(), new DisplayAppearance(
            EntityTypes.ITEM_DISPLAY, 0.7, null, (byte) 0, null, (byte) 8, 2, List.of()
        ));
        ActionStateMachineImpl displayFsm = new ActionStateMachineImpl(
            new ActionContextImpl(displayPet, displayGroup, false, null), false
        );
        PetAction gyro = registry.createForEntity("display_gyro", EntityTypes.ITEM_DISPLAY).orElseThrow();
        assertTrue(displayFsm.play(gyro));
        int metadataPushCount = 0;
        for (int i = 0; i < 20; i++) {
            displayFsm.tick();
            if (!displayGroup.primary().metadata().drainDirty().isEmpty()) {
                metadataPushCount++;
            }
        }
        assertEquals(5, metadataPushCount);

        // Verify armor_stand_cheer animates limbs and idle_figure_eight computes non-zero curve
        VirtualEntityGroup standGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.ARMOR_STAND
        );
        StubPet standPet = new StubPet(new AtomicBoolean(), new ArmorStandAppearance(
            0.6, true, true, true, true, List.of(), Map.of(), com.aether.pets.config.MainConfig.ArmorStandPosePresets.DEFAULT
        ));
        ActionContextImpl standCtx = new ActionContextImpl(standPet, standGroup, false, null);
        ActionStateMachineImpl standFsm = new ActionStateMachineImpl(standCtx, false);
        assertTrue(standFsm.play(registry.createForEntity("armor_stand_cheer", EntityTypes.ARMOR_STAND).orElseThrow()));
        for (int i = 0; i < 12; i++) standFsm.tick();
        assertNotNull(standGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.ARMOR_STAND_LEFT_ARM_ROT));

        standFsm.stopCurrent();
        assertTrue(standFsm.play(registry.createOrNull("idle_figure_eight")));
        for (int i = 0; i < 10; i++) standFsm.tick();
        assertTrue(standCtx.frameOffset().lengthSquared() > 0.01);
    }

    private static final class StubPet implements ActivePet {
        private final AtomicBoolean resetCalled;
        private final PetNavigator navigator;
        private final PetAppearance appearance;

        StubPet(AtomicBoolean resetCalled, PetAppearance appearance) {
            this.resetCalled = resetCalled;
            this.appearance = appearance;
            this.navigator = new PetNavigator() {
                private TargetProvider provider = p -> Optional.empty();
                @Override public TargetProvider getTargetProvider() { return provider; }
                @Override public void setTargetProvider(TargetProvider p) { this.provider = p; }
                @Override public void resetToDefaultTarget() { resetCalled.set(true); }
                @Override public Vec3 getCurrentVelocity() { return Vec3.ZERO; }
                @Override public boolean isStuck() { return false; }
                @Override public boolean isOwnerStationary() { return true; }
                @Override public int getOwnerStationaryTicks() { return 0; }
            };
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
        @Override public void setCustomEquipment(com.github.retrooper.packetevents.protocol.player.EquipmentSlot slot, org.bukkit.inventory.ItemStack item) {}
        @Override public void clearCustomEquipment() {}
        @Override public boolean playAction(PetAction action) { return false; }
        @Override public boolean stopAction(String actionId) { return false; }
        @Override public void teleport(World world, Vec3 position) {}
        @Override public void despawn() {}
        public EntityType type() { return appearance.entityType(); }
    }
}
