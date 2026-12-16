package com.aether.pets;

import com.aether.pets.action.ActionContextImpl;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.action.ActionRenderSmoother;
import com.aether.pets.action.ActionStateMachineImpl;
import com.aether.pets.action.script.ActionTriggerConfig;
import com.aether.pets.api.action.*;
import com.aether.pets.api.appearance.AppearanceRegistry;
import com.aether.pets.api.appearance.PetAppearance;
import com.aether.math.spatial.Rotation;
import com.aether.math.spatial.Vec3;
import com.aether.pets.api.navigation.PetNavigator;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.appearance.AppearanceRegistryImpl;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.pets.appearance.EyeHeightRegistry;
import com.aether.pets.appearance.MobAppearance;
import com.aether.pets.config.MainConfig;
import com.aether.pets.navigation.FloatingNavigatorImpl;
import com.aether.pets.navigation.PassabilityGrid;
import com.aether.pets.navigation.RaycastObstacleAvoidance;
import com.aether.pets.navigation.ShoulderOffsetFormation;
import com.aether.pets.navigation.SpringLocomotion;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.MetadataContainer;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketDispatcher;
import com.aether.packet.VirtualEntity;
import com.aether.pets.packet.VirtualEntityGroup;
import com.aether.pets.reaction.OwnerReactionController;
import com.aether.pets.runtime.OwnerStateChannel;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes;
import com.github.retrooper.packetevents.util.Quaternion4f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerHurtAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSwingAnimation;
import net.kyori.adventure.text.Component;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression suite covering intuitive camera-spin immunity, eye-height vertical alignment,
 * zero idle jitter, baby form protocol safety, local-space action rotation, deferred effect
 * flushing, overlap/preemption rollback, persistent reactions, non-passenger hitboxes, and
 * per-pet equipment isolation.
 */
class BehaviorAndLogicFixTest {

    @BeforeAll
    static void setupPacketEvents() {
        TestPacketEventsBootstrap.ensureLoaded();
    }

    @Test
    void cameraSpinDoesNotMovePetInEitherModeAndTallMobsAlignToEyeHeight() {
        World mockWorld = createWorldProxy("world");
        OwnerStateChannel.OwnerState state = new OwnerStateChannel.OwnerState();
        state.world = mockWorld;
        state.worldId = mockWorld.getUID();
        state.eyeX = 10.0;
        state.eyeY = 65.62;
        state.eyeZ = 10.0;
        state.yaw = 0.0f;
        state.pitch = 0.0f;
        state.alive = true;

        // Tall mob (Warden eye height = 2.356 at scale 0.5 -> ~1.18) should align its eyes to owner eyeY
        MobAppearance wardenAppearance = new MobAppearance(
            "mob", EntityTypes.WARDEN, 0.5, 2.356, true, List.of(), Map.of()
        );

        for (MainConfig.FollowMode mode : MainConfig.FollowMode.values()) {
            NavStubPet pet = new NavStubPet(mockWorld, wardenAppearance);
            FloatingNavigatorImpl nav = new FloatingNavigatorImpl(
                new Vec3(11.4, 65.0, 10.0),
                new ShoulderOffsetFormation(new Vec3(0.9, 0.35, -0.75)),
                mode,
                2.2,
                1.5,
                26.0,
                9.8,
                11.0,
                0.14,
                0.12,
                24.0,
                16.0,
                0.85,
                20
            );
            pet.setNavigator(nav);

            for (int t = 0; t < 50; t++) {
                nav.tickAsync(pet, state, false);
            }

            double settledX = nav.locomotion().physicsX();
            double settledY = nav.locomotion().physicsY();
            double settledZ = nav.locomotion().physicsZ();
            double petEyeY = settledY + wardenAppearance.eyeHeight() * wardenAppearance.scale();
            assertTrue(Math.abs(petEyeY - (state.eyeY + 0.15)) < 0.35,
                mode + " failed eye alignment: petEyeY=" + petEyeY + " vs ownerEyeY=" + state.eyeY);

            // Rotate owner camera 360 degrees in place without walking
            float[] yaws = {45f, 90f, 135f, 180f, -135f, -90f, -45f, 0f};
            for (float yaw : yaws) {
                state.yaw = yaw;
                for (int t = 0; t < 10; t++) {
                    nav.tickAsync(pet, state, false);
                }
                double dx = nav.locomotion().physicsX() - settledX;
                double dz = nav.locomotion().physicsZ() - settledZ;
                assertTrue(Math.hypot(dx, dz) < 0.02,
                    mode + " drifted horizontally when spinning camera to yaw=" + yaw + ", drift=" + Math.hypot(dx, dz));
            }
        }
    }

    @Test
    void corridorAvoidanceSuppressesVerticalPingPongAndVirtualEntityEliminatesIdleTeleportSnap() {
        // 2-block corridor: floor blocked below y-0.45, ceiling blocked above y+0.75
        PassabilityGrid corridor = (x, y, z) -> y >= 64 && y <= 65;
        double[] force = new double[3];
        RaycastObstacleAvoidance.computeAvoidanceForce(corridor, 0.5, 64.5, 0.5, 0.4, 16.0, force);
        assertEquals(0.0, force[1], 1.0e-9, "Opposing floor+ceiling forces in 2-block corridor must cancel out");

        VirtualEntity entity = new VirtualEntity(
            50,
            UUID.randomUUID(),
            EntityTypes.ALLAY,
            new MetadataSchemaRegistry(ServerVersion.V_26_3)
        );
        entity.resetPositionTracking(10.0, 65.0, 10.0, 0.0f, 0.0f);

        List<PacketWrapper<?>> out = new ArrayList<>();
        // Calling 100 times with unchanged transform must NOT emit periodic teleport resyncs
        for (int i = 0; i < 100; i++) {
            entity.appendMovePackets(10.0, 65.0, 10.0, 0.0f, 0.0f, out);
        }
        assertTrue(out.isEmpty(), "Stationary VirtualEntity should emit 0 packets, got " + out.size());

        // Rotation-only update uses EntityRotation + HeadLook without EntityTeleport
        entity.appendMovePackets(10.0, 65.0, 10.0, 45.0f, -10.0f, out);
        assertEquals(2, out.size());
        assertInstanceOf(WrapperPlayServerEntityRotation.class, out.get(0));
        assertInstanceOf(WrapperPlayServerEntityHeadLook.class, out.get(1));
    }

    @Test
    void restingActionsSuppressBobbingAndAttenuateRenderAmplitude() {
        ActionRegistryImpl registry = ActionRegistryImpl.loadClasspathDefaults(new MetadataSchemaRegistry(ServerVersion.V_26_3));

        for (String id : List.of(
            "sit", "idle_nap", "react_rest", "react_sleep",
            "armadillo_roll", "cat_stretch", "camel_rest", "axolotl_play_dead", "bat_hang"
        )) {
            PetAction action = registry.createOrNull(id);
            assertNotNull(action, "Missing action " + id);
            assertTrue(action.suppressesBobbing(), id + " must suppress hovering bobbing");
        }

        SpringLocomotion loco = new SpringLocomotion(new Vec3(0, 64, 0), 26.0, 9.8, 11.0, 0.14, 0.12);
        double[] out = new double[3];
        for (int i = 0; i < 6; i++) {
            loco.computeRenderPosition(i, 7, 0.0, 0.0, 0.0, true, out);
        }
        assertEquals(0.0, loco.currentBobbingFactor(), 1.0e-9);
        assertEquals(64.0, out[1], 1.0e-9);
    }

    @Test
    void babyFormsUseExactProtocolIndicesAndGuardUnsupportedMobs() {
        EyeHeightRegistry eyeHeights = new EyeHeightRegistry();
        AppearanceRegistryImpl appearances = new AppearanceRegistryImpl(eyeHeights);

        PetAppearance adultFox = appearances.resolve(spec("fox", false));
        PetAppearance babyFox = appearances.resolve(spec("fox", true));
        assertEquals(adultFox.eyeHeight() * 0.5, babyFox.eyeHeight(), 1.0e-6);

        MetadataContainer foxMeta = new MetadataContainer(new MetadataSchemaRegistry(ServerVersion.V_26_3));
        babyFox.applyInitialState(foxMeta, null);
        assertEquals(Boolean.TRUE, foxMeta.getRawValue(MetadataSchemaRegistry.AGEABLE_IS_BABY));

        // Piglin MUST use index 17 (PIGLIN_IS_BABY) and never overwrite index 16 (IMMUNE_TO_ZOMBIFICATION)
        PetAppearance babyPiglin = appearances.resolve(spec("piglin", true));
        MetadataContainer piglinMeta = new MetadataContainer(new MetadataSchemaRegistry(ServerVersion.V_26_3));
        babyPiglin.applyInitialState(piglinMeta, null);
        assertNull(piglinMeta.getRawValue(MetadataSchemaRegistry.AGEABLE_IS_BABY));
        assertEquals(Boolean.TRUE, piglinMeta.getRawValue(MetadataSchemaRegistry.PIGLIN_IS_BABY));

        // Unsupported types must not receive boolean baby metadata at index 16 or 17
        for (String unsupported : List.of("slime", "creeper", "player", "armor_stand", "warden", "item_display")) {
            PetAppearance app = appearances.resolve(spec(unsupported, true));
            MetadataContainer meta = new MetadataContainer(new MetadataSchemaRegistry(ServerVersion.V_26_3));
            app.applyInitialState(meta, null);
            assertFalse(meta.getRawValue(16) instanceof Boolean, unsupported + " leaked boolean into index 16");
            assertFalse(meta.getRawValue(17) instanceof Boolean, unsupported + " leaked boolean into index 17");
        }
    }

    @Test
    void localSpaceRotatesCorrectlyAndPreemptionDiscardsQueuedEffectsAndResetsOverlays() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_26_3);
        VirtualEntityGroup group = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.FOX
        );
        PetAppearance foxApp = new MobAppearance("mob", EntityTypes.FOX, 1.0, 0.4, true, List.of(), Map.of());
        ActionContextImpl ctx = new ActionContextImpl(new NavStubPet(null, foxApp), group, false, null);

        double[] out = new double[3];
        ctx.beginFrame();
        ctx.addRenderOffset(0.0, 0.25, 1.0); // local forward +1
        ctx.resolveWorldOffset(0.0f, out);
        assertEquals(0.0, out[0], 1e-3);
        assertEquals(0.25, out[1], 1e-3);
        assertEquals(1.0, out[2], 1e-3);

        ctx.resolveWorldOffset(90.0f, out); // facing -X
        assertEquals(-1.0, out[0], 1e-3);
        assertEquals(0.0, out[2], 1e-3);

        ctx.resolveWorldOffset(180.0f, out); // facing -Z
        assertEquals(0.0, out[0], 1e-3);
        assertEquals(-1.0, out[2], 1e-3);

        ctx.resolveWorldOffset(-90.0f, out); // facing +X
        assertEquals(1.0, out[0], 1e-3);
        assertEquals(0.0, out[2], 1e-3);

        // Verify chronological queueing & preemption discard
        ActionRegistryImpl foxActions = ActionRegistryImpl.loadClasspathDefaults(schema);
        ActionStateMachineImpl fsm = new ActionStateMachineImpl(ctx, false);
        assertTrue(fsm.play(foxActions.createForEntity("fox_pounce", EntityTypes.FOX).orElseThrow()));
        assertEquals(0, ctx.pendingEffectCount(), "fox_pounce should not burst jump particles on windup start");
        for (int i = 0; i < 16; i++) {
            fsm.tick();
        }
        assertTrue(ctx.pendingEffectCount() > 0, "fox_pounce should queue pounce particles at tick 15");

        // Preempting must discard pending effects from preempted action & emit reset metadata for cleared overlays
        PetAction highPriority = new PetAction() {
            @Override public String id() { return "override"; }
            @Override public ActionCategory category() { return ActionCategory.EMOTE; }
            @Override public int priority() { return 50; }
            @Override public ActionResult tick(ActionContext c, int t) { return ActionResult.FINISHED; }
        };
        assertTrue(fsm.play(highPriority));
        assertEquals(0, ctx.pendingEffectCount(), "Preempting must clear stale queued effects");

        List<EntityData<?>> drained = group.primary().metadata().drainDirty();
        assertTrue(drained.stream().anyMatch(d ->
                d.getIndex() == MetadataSchemaRegistry.FOX_FLAGS && Byte.valueOf((byte) 0).equals(d.getValue())),
            "Clearing overlay with no base entry must send vanilla 0 reset packet to clients");

        // Display transform overlay preemption resets quaternion to identity
        VirtualEntityGroup displayGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.ITEM_DISPLAY
        );
        displayGroup.primary().metadata().drainDirty();
        ActionContextImpl displayCtx = new ActionContextImpl(
            new NavStubPet(null, new AppearanceRegistryImpl(new EyeHeightRegistry()).resolve(spec("item_display", false))),
            displayGroup, false, null
        );
        displayCtx.setDisplayTransform(1f, 1f, 1f, 0f, 1f, 0f, 0f, 4);
        displayGroup.primary().metadata().drainDirty();
        displayCtx.clearTraitOverlays();
        List<EntityData<?>> displayReset = displayGroup.primary().metadata().drainDirty();
        assertTrue(displayReset.stream().anyMatch(d ->
            d.getIndex() == MetadataSchemaRegistry.DISPLAY_LEFT_ROTATION
                && d.getValue() instanceof Quaternion4f q
                && Math.abs(q.getW() - 1.0f) < 1e-4f));
    }

    @Test
    void persistentReactionsHoldWithoutRestartAndFilterNoisyImpulses() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_26_3);
        ActionRegistryImpl registry = ActionRegistryImpl.loadClasspathDefaults(schema);
        VirtualEntityGroup playerGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.PLAYER
        );
        playerGroup.primary().metadata().setInvisible(true); // bit 0x20 on base entity flags
        playerGroup.primary().metadata().drainDirty();

        PetAppearance playerApp = new AppearanceRegistryImpl(new EyeHeightRegistry()).resolve(spec("player", false));
        ActionContextImpl ctx = new ActionContextImpl(new NavStubPet(null, playerApp), playerGroup, false, null);
        ActionStateMachineImpl fsm = new ActionStateMachineImpl(ctx, false);

        OwnerReactionController controller = new OwnerReactionController(registry, fsm, EntityTypes.PLAYER);
        ActionTriggerConfig cfg = ActionTriggerConfig.DEFAULT;
        OwnerStateChannel.OwnerState state = new OwnerStateChannel.OwnerState();
        state.alive = true;

        // PULSE_SWING alone must NOT trigger combat spam when attackIncludeSwing is disabled
        state.stateFlags = 0;
        controller.tick(state, OwnerStateChannel.PULSE_SWING, cfg);
        for (int i = 0; i < 20; i++) {
            controller.tick(state, 0, cfg);
        }
        assertTrue(fsm.getCurrentAction().isEmpty(), "Swinging without hit must not spam reactions");

        // Sustained FLAG_SPRINTING engages react_sprint after hold delay
        state.stateFlags = OwnerStateChannel.FLAG_SPRINTING;
        for (int i = 0; i < 16; i++) {
            controller.tick(state, 0, cfg);
            fsm.tick();
        }
        assertEquals("react_sprint", fsm.getCurrentAction().map(PetAction::id).orElse(null));

        // PULSE_ATTACK triggers strike
        state.stateFlags = 0;
        controller.tick(state, 0, cfg);
        controller.tick(state, OwnerStateChannel.PULSE_ATTACK, cfg);
        assertEquals("react_strike", fsm.getCurrentAction().map(PetAction::id).orElse(null));
        for (int i = 0; i < 35; i++) {
            controller.tick(state, 0, cfg);
            fsm.tick();
        }

        // Gliding preserves FLAG_INVISIBLE bit (0x20) when adding FLAG_ELYTRA (0x80) and stays active > 500 ticks
        state.stateFlags = OwnerStateChannel.FLAG_GLIDING;
        for (int i = 0; i < 15; i++) {
            controller.tick(state, 0, cfg);
            fsm.tick();
        }
        assertEquals("react_boost_elytra", fsm.getCurrentAction().map(PetAction::id).orElse(null));
        Object flagsObj = playerGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.ENTITY_FLAGS);
        assertInstanceOf(Byte.class, flagsObj);
        byte flags = (Byte) flagsObj;
        assertEquals(MetadataSchemaRegistry.FLAG_INVISIBLE | MetadataSchemaRegistry.FLAG_ELYTRA, flags);

        PetAction sustainedInstance = fsm.currentActionDirect();
        for (int i = 0; i < 500; i++) {
            controller.tick(state, 0, cfg);
            fsm.tick();
        }
        assertSame(sustainedInstance, fsm.currentActionDirect(), "Persistent reaction must not restart every 400 ticks");
    }

    @Test
    void hitboxDoesNotMountOnHeadAndPerPetEquipmentIsIsolated() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_26_3);
        VirtualEntityGroup group = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.ALLAY
        );
        group.configureNametag(Component.text("Test"), 0.25f, 1.0f, MainConfig.NametagSettings.DEFAULT);
        group.configureHitbox(true, 0.8f, 0.9f);

        List<PacketWrapper<?>> dirty = new ArrayList<>();
        group.primary().appendDirtyPackets(dirty);
        WrapperPlayServerSetPassengers passengers = dirty.stream()
            .filter(WrapperPlayServerSetPassengers.class::isInstance)
            .map(WrapperPlayServerSetPassengers.class::cast)
            .findFirst()
            .orElseThrow();
        int[] ids = passengers.getPassengers();
        assertEquals(1, ids.length);
        assertEquals(group.nametag().entityId(), ids[0]);
        assertNotEquals(group.hitbox().entityId(), ids[0]);

        UserPetData userData = new UserPetData(UUID.randomUUID(), "Tester", "allay", true, null, false, false);
        userData.setCustomEquipmentForPet("allay", "MAIN_HAND", "COOKIE_B64");
        userData.setCustomEquipmentForPet("fox", "MAIN_HAND", "BERRY_B64");

        assertEquals("COOKIE_B64", userData.customEquipmentForPet("allay", "MAIN_HAND"));
        assertEquals("BERRY_B64", userData.customEquipmentForPet("fox", "MAIN_HAND"));

        Map<String, String> clearedAllay = userData.clearCustomEquipmentForPet("allay");
        assertEquals(Map.of("MAIN_HAND", "COOKIE_B64"), clearedAllay);
        assertTrue(userData.customEquipmentForPet("allay").isEmpty());
        assertEquals("BERRY_B64", userData.customEquipmentForPet("fox", "MAIN_HAND"));
    }

    @Test
    void verticalBobbingUsesPositionOnlyMovesAndV263UsesSwingAnimationPacket() {
        // Continuous gentle vertical bobbing over 200 ticks must never trigger periodic teleport or rotation re-sends
        VirtualEntity entity = new VirtualEntity(
            61,
            UUID.randomUUID(),
            EntityTypes.ALLAY,
            new MetadataSchemaRegistry(ServerVersion.V_26_3)
        );
        entity.resetPositionTracking(10.0, 65.0, 10.0, 35.0f, 0.0f);

        List<PacketWrapper<?>> packets = new ArrayList<>();
        for (int t = 1; t <= 200; t++) {
            double bobY = 65.0 + Math.sin(t * 0.12) * 0.14;
            entity.appendMovePackets(10.0, bobY, 10.0, 35.0f, 0.0f, packets);
        }
        assertFalse(packets.isEmpty());
        assertTrue(packets.stream().allMatch(WrapperPlayServerEntityRelativeMove.class::isInstance),
            "Pure vertical bobbing must emit only WrapperPlayServerEntityRelativeMove");

        // V_26_3 animation routing: swing -> WrapperPlayServerSwingAnimation, hurt -> WrapperPlayServerHurtAnimation
        assertInstanceOf(
            WrapperPlayServerSwingAnimation.class,
            VirtualEntityGroup.buildAnimationPacket(
                61, WrapperPlayServerEntityAnimation.EntityAnimationType.SWING_MAIN_ARM
            )
        );
        assertInstanceOf(
            WrapperPlayServerSwingAnimation.class,
            VirtualEntityGroup.buildAnimationPacket(
                61, WrapperPlayServerEntityAnimation.EntityAnimationType.SWING_OFF_HAND
            )
        );
        assertInstanceOf(
            WrapperPlayServerHurtAnimation.class,
            VirtualEntityGroup.buildAnimationPacket(
                61, WrapperPlayServerEntityAnimation.EntityAnimationType.HURT
            )
        );
        assertInstanceOf(
            WrapperPlayServerEntityAnimation.class,
            VirtualEntityGroup.buildAnimationPacket(
                61, WrapperPlayServerEntityAnimation.EntityAnimationType.CRITICAL_HIT
            )
        );

        // ActionContextImpl.flushEffects resets queued effects cleanly
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_26_3);
        VirtualEntityGroup group = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.ALLAY
        );
        ActionContextImpl ctx = new ActionContextImpl(
            new NavStubPet(null, new MobAppearance("mob", EntityTypes.ALLAY, 1.0, 0.36, true, List.of(), Map.of())),
            group,
            false,
            null
        );
        ctx.playEntityAnimation(ActionContext.EntityAnimation.SWING_MAIN_ARM);
        assertEquals(1, ctx.pendingEffectCount());
        ctx.flushEffects(0.0, 64.0, 0.0, 0.0f);
        assertEquals(0, ctx.pendingEffectCount());
    }

    @Test
    void allFiniteActionsTransitionAndRecoverSmoothlyWithoutTeleportSnaps() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_26_3);
        ActionRegistryImpl registry = ActionRegistryImpl.loadClasspathDefaults(schema);
        AppearanceRegistryImpl appearances = new AppearanceRegistryImpl(new EyeHeightRegistry());
        Set<String> persistentIds = Set.of(
            "sit", "aura_halo",
            "react_rest", "react_sleep", "react_sprint", "react_boost", "react_boost_elytra"
        );

        VirtualEntityGroup group = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.ALLAY
        );
        ActionContextImpl ctx = new ActionContextImpl(
            new NavStubPet(null, appearances.resolve(spec("allay", false))), group, false, null
        );
        ActionStateMachineImpl fsm = new ActionStateMachineImpl(ctx, false);
        ActionRenderSmoother smoother = new ActionRenderSmoother();
        double[] worldOff = new double[3];

        for (String id : registry.getIds()) {
            if (persistentIds.contains(id)) {
                continue;
            }
            PetAction action = registry.createOrNull(id);
            assertNotNull(action);
            smoother.reset();
            assertTrue(fsm.play(action));

            double prevX = 0.0, prevY = 0.0, prevZ = 0.0;
            for (int t = 0; t < 200; t++) {
                fsm.tick();
                ctx.resolveWorldOffset(35.0f, worldOff);
                smoother.update(
                    fsm.currentActionDirect(),
                    worldOff[0], worldOff[1], worldOff[2],
                    ctx.frameYawOffset(), ctx.framePitchOffset()
                );
                double jump = Math.hypot(
                    Math.hypot(smoother.x() - prevX, smoother.z() - prevZ),
                    smoother.y() - prevY
                );
                assertTrue(jump <= 0.30, "Abrupt render offset jump (" + jump + ") during action " + id + " at tick " + t);
                prevX = smoother.x();
                prevY = smoother.y();
                prevZ = smoother.z();
                if (fsm.getCurrentAction().isEmpty()) {
                    break;
                }
            }
            assertTrue(fsm.getCurrentAction().isEmpty(), "Finite action " + id + " did not finish within 200 ticks");

            // Recovery back to neutral must advance smoothly in bounded steps and settle to 0
            for (int r = 0; r < 14; r++) {
                smoother.update(null, 0.0, 0.0, 0.0, 0.0f, 0.0f);
                double jump = Math.hypot(
                    Math.hypot(smoother.x() - prevX, smoother.z() - prevZ),
                    smoother.y() - prevY
                );
                assertTrue(jump <= 0.30, "Abrupt recovery snap (" + jump + ") after action " + id);
                prevX = smoother.x();
                prevY = smoother.y();
                prevZ = smoother.z();
            }
            assertFalse(smoother.isRecovering(), "Smoother did not converge back to 0 after " + id);
            assertEquals(0.0, smoother.x(), 1e-9);
            assertEquals(0.0, smoother.y(), 1e-9);
            assertEquals(0.0, smoother.z(), 1e-9);
            assertEquals(0.0f, smoother.yaw(), 1e-6f);
            assertEquals(0.0f, smoother.pitch(), 1e-6f);
        }

        // Mid-action cancellation of an offset-heavy action must decay gently over multiple ticks instead of snapping
        smoother.reset();
        assertTrue(fsm.play(registry.createOrNull("idle_orbit")));
        for (int t = 0; t < 25; t++) {
            fsm.tick();
            ctx.resolveWorldOffset(0.0f, worldOff);
            smoother.update(fsm.currentActionDirect(), worldOff[0], worldOff[1], worldOff[2],
                ctx.frameYawOffset(), ctx.framePitchOffset());
        }
        double peakRadius = Math.hypot(smoother.x(), smoother.z());
        assertTrue(peakRadius > 0.35);
        fsm.stopCurrent();
        smoother.update(null, 0.0, 0.0, 0.0, 0.0f, 0.0f);
        double firstRecoveryStep = Math.hypot(smoother.x(), smoother.z());
        assertTrue(smoother.isRecovering());
        assertTrue(firstRecoveryStep > 0.15 && firstRecoveryStep < peakRadius,
            "Mid-action stop must ease back rather than snap directly to 0");
    }

    @Test
    void nestedMetadataOverlayBatchingPreservesBaseStateAndRevertsCleanly() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_26_3);
        VirtualEntityGroup standGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.ARMOR_STAND
        );
        MetadataContainer meta = standGroup.primary().metadata();
        meta.setArmorStandHeadRotation(5f, 0f, 0f);
        meta.drainDirty();

        PetAppearance standApp = new AppearanceRegistryImpl(new EyeHeightRegistry()).resolve(spec("armor_stand", false));
        ActionContextImpl ctx = new ActionContextImpl(new NavStubPet(null, standApp), standGroup, false, null);

        ctx.beginMetadataOverlay();
        try {
            ctx.setArmorStandLimb(ActionContext.Limb.HEAD, 20f, 0f, 0f);
            ctx.beginMetadataOverlay();
            try {
                ctx.setArmorStandLimb(ActionContext.Limb.LEFT_ARM, -30f, 0f, 0f);
            } finally {
                ctx.endMetadataOverlay();
            }
            ctx.setArmorStandLimb(ActionContext.Limb.RIGHT_ARM, 45f, 0f, 0f);
        } finally {
            ctx.endMetadataOverlay();
        }

        assertTrue(meta.hasOverlayAt(MetadataSchemaRegistry.ARMOR_STAND_HEAD_ROT));
        assertTrue(meta.hasOverlayAt(MetadataSchemaRegistry.ARMOR_STAND_LEFT_ARM_ROT));
        assertTrue(meta.hasOverlayAt(MetadataSchemaRegistry.ARMOR_STAND_RIGHT_ARM_ROT));

        meta.drainDirty();
        ctx.clearTraitOverlays();
        assertFalse(meta.hasOverlayAt(MetadataSchemaRegistry.ARMOR_STAND_HEAD_ROT));
        assertFalse(meta.hasOverlayAt(MetadataSchemaRegistry.ARMOR_STAND_LEFT_ARM_ROT));
        assertFalse(meta.hasOverlayAt(MetadataSchemaRegistry.ARMOR_STAND_RIGHT_ARM_ROT));
        List<EntityData<?>> reverted = meta.drainDirty();
        assertTrue(reverted.stream().anyMatch(d -> d.getIndex() == MetadataSchemaRegistry.ARMOR_STAND_HEAD_ROT),
            "Clearing batched overlays must restore base head rotation");
    }

    private static AppearanceRegistry.AppearanceSpec spec(String entity, boolean baby) {
        return new AppearanceRegistry.AppearanceSpec(
            "auto", entity, 1.0, true, false, baby, false, false, false, null, null, Map.of(), Map.of()
        );
    }

    private static World createWorldProxy(String name) {
        UUID uid = UUID.randomUUID();
        return (World) Proxy.newProxyInstance(
            World.class.getClassLoader(),
            new Class<?>[]{World.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getUID" -> uid;
                case "getName" -> name;
                case "equals" -> proxy == args[0];
                case "hashCode" -> uid.hashCode();
                default -> null;
            }
        );
    }

    private static final class NavStubPet implements ActivePet {
        private final World world;
        private final PetAppearance appearance;
        private PetNavigator navigator = new PetNavigator() {
            private com.aether.pets.api.navigation.TargetProvider provider = p -> Optional.empty();
            @Override public com.aether.pets.api.navigation.TargetProvider getTargetProvider() { return provider; }
            @Override public void setTargetProvider(com.aether.pets.api.navigation.TargetProvider p) { this.provider = p; }
            @Override public void resetToDefaultTarget() {}
            @Override public Vec3 getCurrentVelocity() { return Vec3.ZERO; }
            @Override public boolean isStuck() { return false; }
            @Override public boolean isOwnerStationary() { return true; }
            @Override public int getOwnerStationaryTicks() { return 0; }
        };

        NavStubPet(World world, PetAppearance appearance) {
            this.world = world;
            this.appearance = appearance;
        }

        void setNavigator(PetNavigator navigator) {
            this.navigator = navigator;
        }

        @Override public UUID ownerUuid() { return UUID.randomUUID(); }
        @Override public Player owner() { return null; }
        @Override public PetDefinition definition() { return null; }
        @Override public PetAppearance appearance() { return appearance; }
        @Override public World world() { return world; }
        @Override public Vec3 physicsPosition() { return navigator != null ? Vec3.ZERO : Vec3.ZERO; }
        @Override public Vec3 renderPosition() { return Vec3.ZERO; }
        @Override public Rotation rotation() { return Rotation.ZERO; }
        @Override public boolean isSpawned() { return true; }
        @Override public int primaryEntityId() { return 1; }
        @Override public Integer hitboxEntityId() { return null; }
        @Override public Set<UUID> viewers() { return Set.of(); }
        @Override public PetNavigator navigator() { return navigator; }
        @Override public ActionStateMachine actionMachine() { return null; }
        @Override public void setNickname(String nickname, boolean visible) {}
        @Override public void setCustomEquipment(com.github.retrooper.packetevents.protocol.player.EquipmentSlot slot, ItemStack item) {}
        @Override public void clearCustomEquipment() {}
        @Override public boolean playAction(PetAction action) { return false; }
        @Override public boolean stopAction(String actionId) { return false; }
        @Override public void teleport(World world, Vec3 position) {}
        @Override public void despawn() {}
    }
}
