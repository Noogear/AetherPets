package com.aether.pets;

import com.aether.database.DatabaseConfig;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.pets.action.ActionContextImpl;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.action.ActionStateMachineImpl;
import com.aether.pets.action.script.ActionTriggerConfig;
import com.aether.pets.action.script.ActionTriggerConfig.*;
import com.aether.pets.api.action.*;
import com.aether.pets.api.appearance.PetAppearance;
import com.aether.hook.skin.SkinSource;
import com.aether.pets.api.math.Rotation;
import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.navigation.PetNavigator;
import com.aether.pets.api.navigation.TargetProvider;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.pets.appearance.MobAppearance;
import com.aether.pets.config.MainConfig;
import com.aether.pets.config.PluginConfig;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketDispatcher;
import com.aether.pets.packet.VirtualEntityGroup;
import com.aether.pets.reaction.OwnerGestureDetector;
import com.aether.pets.reaction.OwnerReactionController;
import com.aether.loop.BackgroundIoExecutor;
import com.aether.pets.runtime.OwnerStateChannel;
import com.aether.hook.skin.SkinService;
import com.aether.pets.storage.SqlUserStorage;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class FeatureExpansionTest {

    private static final ResourceProvider CLASSPATH_RESOURCES =
        path -> FeatureExpansionTest.class.getClassLoader().getResourceAsStream(path);

    @BeforeAll
    static void setupPacketEvents() {
        TestPacketEventsBootstrap.ensureLoaded();
    }

    @Test
    void pillar1SkinServiceWorksNativelyWithSeededTexturesAndNamedSkins() {
        BackgroundIoExecutor io = new BackgroundIoExecutor("AetherPets-IO");
        try {
            SkinService skinService = new SkinService();
            assertTrue(skinService.resolveMirror(null).isEmpty());
            assertTrue(skinService.resolveByNameAsync("name:Notch").join().isEmpty());

            UUID ownerId = UUID.randomUUID();
            skinService.seedPlayerTexture(ownerId, "Alex", "base64Texture", "sig123");
            var seeded = skinService.getCachedPlayer(ownerId);
            assertTrue(seeded.isPresent());
            assertEquals("base64Texture", seeded.get().value());
            assertEquals("sig123", seeded.get().signature());

            assertInstanceOf(SkinSource.Named.class, new SkinSource.Named("name:Notch"));
        } finally {
            io.shutdownAndAwait(2_000L);
        }
    }

    @Test
    void pillar2EquipmentCapabilityResolvesValidSlotsAndPersistsCustomEquipment(@TempDir Path tempDir) {
        assertEquals(Optional.of(EquipmentSlot.HELMET),
            EntityCapabilities.resolveEquipmentSlot(EntityTypes.PLAYER, org.bukkit.inventory.EquipmentSlot.HEAD, false));
        assertEquals(Optional.of(EquipmentSlot.CHEST_PLATE),
            EntityCapabilities.resolveEquipmentSlot(EntityTypes.ARMOR_STAND, org.bukkit.inventory.EquipmentSlot.CHEST, false));
        assertEquals(Optional.of(EquipmentSlot.MAIN_HAND),
            EntityCapabilities.resolveEquipmentSlot(EntityTypes.ALLAY, null, false));
        assertEquals(Optional.of(EquipmentSlot.BODY),
            EntityCapabilities.resolveEquipmentSlot(EntityTypes.WOLF, org.bukkit.inventory.EquipmentSlot.BODY, false));
        assertEquals(Optional.of(EquipmentSlot.MAIN_HAND),
            EntityCapabilities.resolveEquipmentSlot(EntityTypes.ITEM_DISPLAY, null, false));
        assertTrue(EntityCapabilities.resolveEquipmentSlot(EntityTypes.BEE, null, false).isEmpty());

        BackgroundIoExecutor io = new BackgroundIoExecutor("AetherPets-IO");
        DatabaseConfig settings = DatabaseConfig.defaults("aetherpets", "SQLITE", "data/pets-test.db", 4);
        SqlUserStorage storage = new SqlUserStorage(tempDir.toFile(), settings, io);
        try {
            storage.init().join();
            UUID uuid = UUID.randomUUID();
            UserPetData data = storage.load(uuid, "allay").join();
            data.setCustomEquipment("MAIN_HAND", "TEST_BASE64_PAYLOAD");
            data.setCustomEquipment("HELMET", "HELMET_BASE64_PAYLOAD");
            storage.save(data).join();

            UserPetData reloaded = storage.load(uuid, "allay").join();
            assertEquals("TEST_BASE64_PAYLOAD", reloaded.customEquipment("MAIN_HAND"));
            assertEquals("HELMET_BASE64_PAYLOAD", reloaded.customEquipment("HELMET"));
        } finally {
            storage.close();
            io.shutdownAndAwait(2_000L);
        }
    }

    @Test
    void pillar3ExpandedSpeciesActionsAndTimelineRollbackWorkCleanly() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_26_3);
        ActionRegistryImpl registry = ActionRegistryImpl.loadClasspathDefaults(schema);

        EntityType[] newSpecies = {
            EntityTypes.PANDA, EntityTypes.AXOLOTL, EntityTypes.BREEZE, EntityTypes.FROG,
            EntityTypes.PUFFERFISH, EntityTypes.SHULKER, EntityTypes.ENDERMAN, EntityTypes.IRON_GOLEM,
            EntityTypes.EVOKER, EntityTypes.BLAZE, EntityTypes.GHAST, EntityTypes.VEX,
            EntityTypes.PIGLIN, EntityTypes.CAMEL, EntityTypes.GOAT
        };
        for (EntityType type : newSpecies) {
            PetAction special = registry.createForEntity("special", type).orElse(null);
            assertNotNull(special, "Missing special route for " + type.getName());
            assertNotEquals("celebrate", special.id(), "Expected species override for " + type.getName());
        }

        // Verify puffer_puff timeline sets PUFFERFISH_STATE and cleans up after completion
        VirtualEntityGroup group = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.PUFFERFISH
        );
        StubPet pufferPet = new StubPet(new MobAppearance(
            "mob", EntityTypes.PUFFERFISH, 1.0, 0.35, true, List.of(), Map.of()
        ));
        ActionStateMachineImpl fsm = new ActionStateMachineImpl(
            new ActionContextImpl(pufferPet, group, false, null), false
        );

        assertTrue(fsm.play(registry.createForEntity("puffer_puff", EntityTypes.PUFFERFISH).orElseThrow()));
        assertEquals(1, group.primary().metadata().getRawValue(MetadataSchemaRegistry.PUFFERFISH_STATE));
        for (int i = 0; i < 15; i++) {
            fsm.tick();
        }
        assertEquals(2, group.primary().metadata().getRawValue(MetadataSchemaRegistry.PUFFERFISH_STATE));
        for (int i = 0; i < 45; i++) {
            fsm.tick();
        }
        assertTrue(fsm.getCurrentAction().isEmpty());
        assertNull(group.primary().metadata().getRawValue(MetadataSchemaRegistry.PUFFERFISH_STATE));
    }

    @Test
    void pillar4GestureDetectorAndReactionControllerRespondPolymorphically(@TempDir Path tempDir) {
        // 1. Head nod & shake recognition
        OwnerGestureDetector detector = new OwnerGestureDetector();
        assertEquals(OwnerGestureDetector.Gesture.NONE, detector.sample(0f, 0f));
        assertEquals(OwnerGestureDetector.Gesture.NONE, detector.sample(0f, 16f));
        assertEquals(OwnerGestureDetector.Gesture.NONE, detector.sample(0f, -16f));
        assertEquals(OwnerGestureDetector.Gesture.NOD, detector.sample(0f, 16f));

        // Cooldown prevents immediate double-trigger
        assertEquals(OwnerGestureDetector.Gesture.NONE, detector.sample(35f, 0f));
        for (int i = 0; i < 55; i++) {
            detector.sample(0f, 0f);
        }
        assertEquals(OwnerGestureDetector.Gesture.NONE, detector.sample(30f, 0f));
        assertEquals(OwnerGestureDetector.Gesture.NONE, detector.sample(-30f, 0f));
        assertEquals(OwnerGestureDetector.Gesture.SHAKE, detector.sample(30f, 0f));

        // 2. Reaction controller sustained debounce + release + impulse preemption
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_26_3);
        ActionRegistryImpl registry = ActionRegistryImpl.loadClasspathDefaults(schema);

        VirtualEntityGroup wolfGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.WOLF
        );
        StubPet wolfPet = new StubPet(new MobAppearance(
            "mob", EntityTypes.WOLF, 1.0, 0.68, true, List.of(), Map.of()
        ));
        ActionStateMachineImpl fsm = new ActionStateMachineImpl(
            new ActionContextImpl(wolfPet, wolfGroup, false, null), false
        );

        OwnerReactionController controller = new OwnerReactionController(registry, fsm, EntityTypes.WOLF);
        ReactionTriggerSettings reactionCfg = new ReactionTriggerSettings(
            true,
            SustainedRule.of(true, 3, "react_sleep"),
            SustainedRule.of(true, 3, "react_boost"),
            SustainedRule.of(true, 3, "react_boost"),
            SustainedRule.of(true, 3, "react_sprint"),
            SustainedRule.of(true, 3, "react_rest"),
            SustainedRule.of(true, 3, "react_rest"),
            ImpulseRule.of(true, 20, "react_alarm"),
            0.5,
            ImpulseRule.of(true, 20, "react_strike"),
            false,
            ImpulseRule.of(true, 20, "react_beg"),
            ImpulseRule.of(true, 20, "react_hop"),
            true,
            ImpulseRule.of(true, 20, "react_nod"),
            10.0f, 18, 50,
            ImpulseRule.of(true, 20, "react_shake"),
            18.0f, 18, 50
        );
        ActionTriggerConfig cfg = new ActionTriggerConfig(
            1L,
            GlobalSettings.DEFAULT,
            IdleSettings.DEFAULT,
            InteractionTriggerSettings.DEFAULT,
            reactionCfg,
            Map.of()
        );
        OwnerStateChannel.OwnerState state = new OwnerStateChannel.OwnerState();
        state.alive = true;
        state.hidden = false;

        // Holding sneak for < holdTicks must not fire yet
        state.stateFlags = OwnerStateChannel.FLAG_SNEAKING;
        controller.tick(state, 0, cfg);
        controller.tick(state, 0, cfg);
        assertTrue(fsm.getCurrentAction().isEmpty());

        // 3rd tick meets holdTicks -> wolf starts react_rest
        controller.tick(state, 0, cfg);
        assertTrue(fsm.getCurrentAction().isPresent());
        assertEquals("react_rest", fsm.getCurrentAction().get().id());
        assertEquals(ActionCategory.REACTION, fsm.getCurrentAction().get().category());

        // Releasing sneak stops sustained reaction immediately
        state.stateFlags = 0;
        controller.tick(state, 0, cfg);
        assertTrue(fsm.getCurrentAction().isEmpty());

        // Consume impulse triggers Wolf begging (WOLF_BEGGING metadata set)
        controller.tick(state, OwnerStateChannel.PULSE_CONSUME, cfg);
        assertTrue(fsm.getCurrentAction().isPresent());
        assertEquals("react_beg_wolf", fsm.getCurrentAction().get().id());
        assertEquals(Boolean.TRUE, wolfGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.WOLF_BEGGING));

        // Also validate new config + trigger defaults load cleanly
        ConfigManager cm = PluginConfig.createConfigManager();
        PluginConfig loadedCfg = new PluginConfig(cm, tempDir, CLASSPATH_RESOURCES, d -> {}, msg -> {});
        assertTrue(loadedCfg.main().interaction().equipEnabled());
        assertEquals(MainConfig.EquipMode.COSMETIC, loadedCfg.main().interaction().equipMode());
        assertTrue(loadedCfg.triggers().reactions().enabled());
        assertTrue(loadedCfg.triggers().interaction().feedEnabled());
    }

    private static final class StubPet implements ActivePet {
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

        StubPet(PetAppearance appearance) {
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
