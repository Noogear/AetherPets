package com.aether.pets;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.paper.MessageBundle;
import com.aether.item.GuiItemSpec;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketDispatcher;
import com.aether.pets.action.ActionContextImpl;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.action.ActionStateMachineImpl;
import com.aether.pets.action.script.ActionCatalogLoader;
import com.aether.pets.action.script.ActionTriggerConfig;
import com.aether.pets.action.script.CompiledActionPool;
import com.aether.pets.api.action.*;
import com.aether.pets.api.appearance.AppearanceRegistry;
import com.aether.pets.api.appearance.PetAppearance;
import com.aether.pets.api.math.Rotation;
import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.navigation.PetNavigator;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.appearance.*;
import com.aether.pets.config.MainConfig;
import com.aether.pets.config.PluginConfig;
import com.aether.pets.navigation.FloatingNavigatorImpl;
import com.aether.pets.navigation.OwnerTargetProvider;
import com.aether.pets.navigation.ShoulderOffsetFormation;
import com.aether.pets.packet.VirtualEntityGroup;
import com.aether.pets.reaction.OwnerReactionController;
import com.aether.pets.runtime.OwnerStateBuffer;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.util.Vector3f;
import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies P0-P3 configurability extensions, priority preemption fixes, localized script
 * diagnostics, equip slot matching, and MC 1.21.4+ entity variant traits in {@code AetherPets}.
 */
class ConfigurabilityAndVariantsTest {

    private static final ResourceProvider CLASSPATH_RESOURCES =
        path -> ConfigurabilityAndVariantsTest.class.getClassLoader().getResourceAsStream(path);

    @BeforeAll
    static void setupPacketEvents() {
        TestPacketEventsBootstrap.ensureLoaded();
    }

    @Test
    void idleDelayTicksAndPersonalRadiusAreConfigurable() {
        OwnerTargetProvider fastIdle = new OwnerTargetProvider(3);
        assertEquals(3, fastIdle.idleDelayTicks());
        for (int i = 0; i < 3; i++) {
            fastIdle.updateStationary(10.0, 64.0, 10.0);
        }
        assertFalse(fastIdle.isStationary(), "2 increments after initial position should be < 3");
        fastIdle.updateStationary(10.0, 64.0, 10.0);
        assertTrue(fastIdle.isStationary(), "3rd stationary tick must satisfy idleDelayTicks=3");

        OwnerTargetProvider slowIdle = new OwnerTargetProvider(10);
        for (int i = 0; i < 6; i++) {
            slowIdle.updateStationary(10.0, 64.0, 10.0);
        }
        assertFalse(slowIdle.isStationary(), "5 stationary ticks must still be non-idle when idleDelayTicks=10");

        World mockWorld = createWorldProxy("world");
        OwnerStateBuffer.OwnerState state = new OwnerStateBuffer.OwnerState();
        state.world = mockWorld;
        state.worldId = mockWorld.getUID();
        state.eyeX = 10.0;
        state.eyeY = 65.62;
        state.eyeZ = 10.0;
        state.alive = true;

        // Pet at horizontal distance 1.6 from owner: with personalRadius=2.0 it is inside personal space
        // and must be pushed out toward stopRadius=2.2 instead of sitting idle at distance 1.6.
        PetAppearance allay = new AppearanceRegistryImpl(new EyeHeightRegistry()).resolve(
            spec("allay", "auto", Map.of())
        );
        FloatingNavigatorImpl largePersonal = new FloatingNavigatorImpl(
            new Vec3(11.6, 65.2, 10.0),
            new ShoulderOffsetFormation(new Vec3(0.9, 0.35, -0.75)),
            MainConfig.FollowMode.COMFORT_HOVER,
            3.0,
            2.2,
            26.0,
            9.8,
            11.0,
            0.0,
            0.12,
            24.0,
            0.0,
            2.0,
            4
        );
        StubPet pet = new StubPet(mockWorld, allay);
        pet.setNavigator(largePersonal);
        for (int t = 0; t < 15; t++) {
            largePersonal.tickAsync(pet, state, false);
        }
        assertTrue(largePersonal.locomotion().physicsX() > 11.75,
            "Pet inside configured personalRadius=2.0 should back off toward stopRadius=2.2");
    }

    @Test
    void reactionPriorityPreemptionAndSustainedCooldownsAreEnforced() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_1_21_4);
        ActionRegistryImpl registry = ActionRegistryImpl.loadClasspathDefaults(schema);
        VirtualEntityGroup wolfGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.WOLF
        );
        PetAppearance wolfApp = new AppearanceRegistryImpl(new EyeHeightRegistry()).resolve(
            spec("wolf", "auto", Map.of())
        );
        ActionContextImpl ctx = new ActionContextImpl(new StubPet(null, wolfApp), wolfGroup, false, null);
        ActionStateMachineImpl fsm = new ActionStateMachineImpl(ctx, false);

        ActionTriggerConfig.ReactionTriggerSettings reactions = new ActionTriggerConfig.ReactionTriggerSettings(
            true,
            new ActionTriggerConfig.SustainedRule(true, 1, CompiledActionPool.single("react_sleep"), 0, null),
            new ActionTriggerConfig.SustainedRule(true, 1, CompiledActionPool.single("react_boost"), 0, null),
            new ActionTriggerConfig.SustainedRule(true, 1, CompiledActionPool.single("react_boost"), 0, null),
            new ActionTriggerConfig.SustainedRule(true, 1, CompiledActionPool.single("react_sprint"), 0, null),
            new ActionTriggerConfig.SustainedRule(true, 2, CompiledActionPool.single("react_rest"), 8, null),
            new ActionTriggerConfig.SustainedRule(true, 1, CompiledActionPool.single("react_rest"), 0, null),
            new ActionTriggerConfig.ImpulseRule(true, 1, CompiledActionPool.single("react_alarm"), 25),
            0.5,
            new ActionTriggerConfig.ImpulseRule(true, 1, CompiledActionPool.single("react_strike"), 5),
            false,
            new ActionTriggerConfig.ImpulseRule(true, 1, CompiledActionPool.single("react_beg"), null),
            new ActionTriggerConfig.ImpulseRule(true, 1, CompiledActionPool.single("react_hop"), null),
            true,
            new ActionTriggerConfig.ImpulseRule(true, 1, CompiledActionPool.single("react_nod"), null),
            10.0f, 18, 50,
            new ActionTriggerConfig.ImpulseRule(true, 1, CompiledActionPool.single("react_shake"), null),
            18.0f, 18, 50
        );
        ActionTriggerConfig cfg = new ActionTriggerConfig(
            99L,
            ActionTriggerConfig.GlobalSettings.DEFAULT,
            ActionTriggerConfig.IdleSettings.DEFAULT,
            ActionTriggerConfig.InteractionTriggerSettings.DEFAULT,
            reactions,
            Map.of()
        );

        OwnerReactionController controller = new OwnerReactionController(registry, fsm, EntityTypes.WOLF);
        OwnerStateBuffer.OwnerState state = new OwnerStateBuffer.OwnerState();
        state.alive = true;

        // Play priority-15 EMOTE: low-priority (5) attack impulse must NOT preempt,
        // while high-priority (25) hurt impulse MUST preempt it.
        PetAction midEmote = blockingEmote("mid_emote", 15);
        assertTrue(fsm.play(midEmote));
        controller.tick(state, OwnerStateBuffer.PULSE_ATTACK, cfg);
        assertEquals("mid_emote", fsm.getCurrentAction().map(PetAction::id).orElse(null),
            "Lower priority impulse (5) must not interrupt active priority-15 action");

        controller.tick(state, OwnerStateBuffer.PULSE_HURT, cfg);
        assertEquals("react_alarm", fsm.getCurrentAction().map(PetAction::id).orElse(null),
            "Higher priority impulse (25) must preempt active priority-15 action");

        // Let hurt impulse finish and reset
        for (int i = 0; i < 60; i++) {
            fsm.tick();
            controller.tick(state, 0, cfg);
        }

        // Test sustained rule cooldown-ticks=8 on sneak
        state.stateFlags = OwnerStateBuffer.FLAG_SNEAKING;
        controller.tick(state, 0, cfg); // holdTicks=1 (<2)
        controller.tick(state, 0, cfg); // holdTicks=2 -> fires react_rest & sets cooldown=8
        assertEquals("react_rest", fsm.getCurrentAction().map(PetAction::id).orElse(null));

        // Release sneak and immediately re-sneak while cooldownTicks=8 is active
        state.stateFlags = 0;
        controller.tick(state, 0, cfg);
        state.stateFlags = OwnerStateBuffer.FLAG_SNEAKING;
        controller.tick(state, 0, cfg);
        controller.tick(state, 0, cfg);
        assertTrue(fsm.getCurrentAction().isEmpty(),
            "Sustained reaction must stay blocked while per-slot cooldown-ticks is still positive");
    }

    @Test
    void displayAppearanceAndArmorStandPresetsAreConfigurable() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_1_21_4);
        MainConfig.ArmorStandPosePreset customStand = new MainConfig.ArmorStandPosePreset(
            new Vec3(12, 5, -3),
            new Vec3(1, 2, 3),
            new Vec3(-30, 0, 0),
            new Vec3(-40, 0, 0),
            new Vec3(-5, 0, 0),
            new Vec3(5, 0, 0)
        );
        MainConfig.ArmorStandPosePreset customSit = new MainConfig.ArmorStandPosePreset(
            new Vec3(9, 0, 0),
            Vec3.ZERO,
            new Vec3(-60, 0, 0),
            new Vec3(-60, 0, 0),
            new Vec3(-90, 0, 0),
            new Vec3(-90, 0, 0)
        );
        MainConfig.VisualSettings customVisual = new MainConfig.VisualSettings(
            "HEAD",
            7,
            0.08,
            new MainConfig.ArmorStandPosePresets(
                customStand,
                customSit,
                MainConfig.ArmorStandPosePreset.CROUCHING_DEFAULT,
                MainConfig.ArmorStandPosePreset.SLEEPING_DEFAULT
            )
        );
        assertEquals((byte) 5, customVisual.resolvedDisplayTransformOrdinal());

        AppearanceRegistryImpl registry = new AppearanceRegistryImpl(new EyeHeightRegistry());
        registry.setVisualSettingsSupplier(() -> customVisual);

        PetAppearance standApp = registry.resolve(spec("armor_stand", "armor_stand", Map.of()));
        VirtualEntityGroup standGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.ARMOR_STAND
        );
        standApp.applyInitialState(standGroup.primary().metadata(), null);
        Object headVal = standGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.ARMOR_STAND_HEAD_ROT);
        assertInstanceOf(Vector3f.class, headVal);
        assertEquals(12.0f, ((Vector3f) headVal).getX(), 1e-4f);

        standApp.applyPose(standGroup.primary().metadata(), EntityPose.SITTING);
        Object sitHeadVal = standGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.ARMOR_STAND_HEAD_ROT);
        assertInstanceOf(Vector3f.class, sitHeadVal);
        assertEquals(9.0f, ((Vector3f) sitHeadVal).getX(), 1e-4f);

        PetAppearance itemDisplay = registry.resolve(new AppearanceRegistry.AppearanceSpec(
            "item_display", "item_display", 1.0, true, false, false, false, false, false, null, null,
            Map.of(), Map.of("item-display-transform", "GUI", "interpolation-duration", 12)
        ));
        VirtualEntityGroup displayGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.ITEM_DISPLAY
        );
        itemDisplay.applyInitialState(displayGroup.primary().metadata(), null);
        assertEquals(12, displayGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.DISPLAY_POS_ROT_INTERP_DURATION));
        assertEquals(12, displayGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.DISPLAY_TRANSFORM_INTERP_DURATION));

        // Verify fallback to VisualSettings when DisplaySpec omits per-pet overrides
        PetAppearance fallbackDisplay = registry.resolve(new AppearanceRegistry.AppearanceSpec(
            "item_display", "item_display", 1.0, true, false, false, false, false, false, null,
            GuiItemSpec.simple("DIAMOND"), Map.of(), Map.of()
        ));
        assertEquals((byte) 5, customVisual.resolvedDisplayTransformOrdinal());
        VirtualEntityGroup displayFallbackGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.ITEM_DISPLAY
        );
        fallbackDisplay.applyInitialState(displayFallbackGroup.primary().metadata(), null);
        assertEquals(7, displayFallbackGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.DISPLAY_POS_ROT_INTERP_DURATION));
        assertEquals((byte) 5, displayFallbackGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.ITEM_DISPLAY_TYPE));
    }

    @Test
    void variantAndColorTraitsApplyProtocolMetadata() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_1_21_4);
        AppearanceRegistryImpl registry = new AppearanceRegistryImpl(new EyeHeightRegistry());

        PetAppearance wolf = registry.resolve(spec("wolf", "mob", Map.of(
            "wolf-variant", "ashen",
            "wolf-collar", "CYAN"
        )));
        VirtualEntityGroup wolfGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.WOLF
        );
        wolf.applyInitialState(wolfGroup.primary().metadata(), null);
        assertEquals(DyeColor.CYAN.ordinal(), wolfGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.WOLF_COLLAR));
        assertNotNull(wolfGroup.primary().metadata().getRawValue(22));
        byte wolfFlags = (Byte) wolfGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.TAMEABLE_FLAGS);
        assertTrue((wolfFlags & MetadataSchemaRegistry.TAMEABLE_TAMED) != 0);

        PetAppearance cat = registry.resolve(spec("cat", "mob", Map.of(
            "cat-variant", "siamese",
            "cat-collar", "PINK"
        )));
        VirtualEntityGroup catGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.CAT
        );
        cat.applyInitialState(catGroup.primary().metadata(), null);
        assertNotNull(catGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.CAT_VARIANT));
        assertEquals(DyeColor.PINK.ordinal(), catGroup.primary().metadata().getRawValue(22));

        PetAppearance fox = registry.resolve(spec("fox", "mob", Map.of("fox-variant", "snow")));
        VirtualEntityGroup foxGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.FOX
        );
        fox.applyInitialState(foxGroup.primary().metadata(), null);
        assertEquals(1, foxGroup.primary().metadata().getRawValue(MetadataSchemaRegistry.FOX_VARIANT));

        PetAppearance sheep = registry.resolve(spec("sheep", "mob", Map.of(
            "sheep-color", "BLUE",
            "sheared", true
        )));
        VirtualEntityGroup sheepGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.SHEEP
        );
        sheep.applyInitialState(sheepGroup.primary().metadata(), null);
        byte expectedWool = (byte) ((DyeColor.BLUE.ordinal() & 0x0F) | 0x10);
        assertEquals(expectedWool, sheepGroup.primary().metadata().getRawValue(17));

        PetAppearance horse = registry.resolve(spec("horse", "mob", Map.of(
            "horse-variant", "black",
            "horse-style", "WHITE_DOTS"
        )));
        VirtualEntityGroup horseGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.HORSE
        );
        horse.applyInitialState(horseGroup.primary().metadata(), null);
        assertEquals(4 | (3 << 8), horseGroup.primary().metadata().getRawValue(18));

        PetAppearance frog = registry.resolve(spec("frog", "mob", Map.of("frog-variant", "cold")));
        assertTrue(frog.traits().stream().anyMatch(t -> t != null));

        PetAppearance axolotl = registry.resolve(spec("axolotl", "mob", Map.of("axolotl-variant", "blue")));
        VirtualEntityGroup axoGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.AXOLOTL
        );
        axolotl.applyInitialState(axoGroup.primary().metadata(), null);
        assertEquals(4, axoGroup.primary().metadata().getRawValue(17));

        PetAppearance parrot = registry.resolve(spec("parrot", "mob", Map.of("parrot-variant", "green")));
        VirtualEntityGroup parrotGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.PARROT
        );
        parrot.applyInitialState(parrotGroup.primary().metadata(), null);
        assertEquals(2, parrotGroup.primary().metadata().getRawValue(19));

        PetAppearance mooshroom = registry.resolve(spec("mooshroom", "mob", Map.of("mooshroom-variant", "brown")));
        VirtualEntityGroup mushGroup = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), EntityTypes.MOOSHROOM
        );
        mooshroom.applyInitialState(mushGroup.primary().metadata(), null);
        assertEquals("brown", mushGroup.primary().metadata().getRawValue(17));
    }

    @Test
    void equipSlotCustomHatWorldFilterAndLocalizedScriptDiagnosticsWork(@TempDir Path tempDir) throws Exception {
        // Custom-hat slot routing on humanoid pets when allowCustomHats=true
        ItemMeta cmdMeta = (ItemMeta) Proxy.newProxyInstance(
            ItemMeta.class.getClassLoader(),
            new Class<?>[]{ItemMeta.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "hasCustomModelData" -> true;
                case "hasItemModel", "hasEquippable" -> false;
                default -> null;
            }
        );
        ItemStack customHatItem = new ItemStack() {
            @Override public Material getType() { return Material.PAPER; }
            @Override public boolean hasItemMeta() { return true; }
            @Override public ItemMeta getItemMeta() { return cmdMeta; }
        };
        assertEquals(Optional.of(EquipmentSlot.HELMET),
            EntityCapabilities.resolveTargetSlot(EntityTypes.PLAYER, customHatItem, true));
        assertEquals(Optional.of(EquipmentSlot.MAIN_HAND),
            EntityCapabilities.resolveTargetSlot(EntityTypes.PLAYER, customHatItem, false));

        // EquipFilterSettings whitelist/blacklist with ItemStack + world whitelist
        MainConfig.EquipFilterSettings whitelistFilter = new MainConfig.EquipFilterSettings(
            MainConfig.FilterMode.WHITE_LIST,
            List.of("PAPER@0", "CARVED_PUMPKIN"),
            false, false, false, "SHEARS", true
        );
        assertTrue(whitelistFilter.isMaterialAllowed(Material.CARVED_PUMPKIN));
        assertFalse(whitelistFilter.isMaterialAllowed(Material.STONE));

        MainConfig.GeneralSettings general = new MainConfig.GeneralSettings();
        assertTrue(general.isWorldAllowed("world"));
        assertFalse(general.isWorldAllowed("blacklisted_world"));
        assertFalse(general.isWorldAllowed(null));

        // Localized script diagnostics & craftengine:/MATERIAL@CMD equip parsing
        ConfigManager cm = PluginConfig.createConfigManager();
        Path zhDir = tempDir.resolve("zh");
        Path enDir = tempDir.resolve("en");
        MessageBundle zh = MessageBundle.loadDefault(cm, zhDir, CLASSPATH_RESOURCES, "zh_CN", "lang/zh_CN.yml", "lang/en_US.yml");
        MessageBundle en = MessageBundle.loadDefault(cm, enDir, CLASSPATH_RESOURCES, "en_US", "lang/zh_CN.yml", "lang/en_US.yml");

        String customScript = """
            actions:
              custom_hat_test:
                duration: 20
                timeline:
                  0:
                    - "equip HEAD DIAMOND_SWORD@123"
                    - "equip MAIN_HAND craftengine:tiny_crown"
                    - "sound invalid_sound_xyz"
            """;
        for (Path root : List.of(zhDir, enDir)) {
            Files.createDirectories(root.resolve("actions"));
            Files.writeString(root.resolve("actions/custom.yml"), customScript);
        }

        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_1_21_4);
        ActionCatalogLoader.LoadedCatalog zhCat = ActionCatalogLoader.loadFromDirectory(cm, zhDir, CLASSPATH_RESOURCES, schema, zh);
        ActionCatalogLoader.LoadedCatalog enCat = ActionCatalogLoader.loadFromDirectory(cm, enDir, CLASSPATH_RESOURCES, schema, en);

        assertTrue(zhCat.blueprints().containsKey("custom_hat_test"));
        String zhDiag = zhCat.diagnostics().entries().stream()
            .map(e -> e.message())
            .filter(m -> m.contains("invalid_sound_xyz"))
            .findFirst()
            .orElse("");
        String enDiag = enCat.diagnostics().entries().stream()
            .map(e -> e.message())
            .filter(m -> m.contains("invalid_sound_xyz"))
            .findFirst()
            .orElse("");
        assertFalse(zhDiag.isEmpty());
        assertFalse(enDiag.isEmpty());
        assertNotEquals(zhDiag, enDiag, "zh_CN and en_US script diagnostics must be localized independently");
    }

    private static AppearanceRegistry.AppearanceSpec spec(
        String entity,
        String appearanceType,
        Map<String, Object> props
    ) {
        return new AppearanceRegistry.AppearanceSpec(
            appearanceType, entity, 1.0, true, false, false, false, false, false,
            null, null, Map.of(), props
        );
    }

    private static PetAction blockingEmote(String id, int priority) {
        return new PetAction() {
            @Override public String id() { return id; }
            @Override public ActionCategory category() { return ActionCategory.EMOTE; }
            @Override public int priority() { return priority; }
            @Override public ActionResult tick(ActionContext context, int elapsedTicks) {
                return elapsedTicks < 40 ? ActionResult.RUNNING : ActionResult.FINISHED;
            }
        };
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

    private static final class StubPet implements ActivePet {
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

        StubPet(World world, PetAppearance appearance) {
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
