package com.aether.pets;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.yaml.YamlFormat;
import com.aether.pets.action.ActionContextImpl;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.action.ActionStateMachineImpl;
import com.aether.pets.action.script.ActionCatalogLoader;
import com.aether.pets.action.script.ActionOp;
import com.aether.pets.action.script.ActionScriptCompiler;
import com.aether.pets.action.script.ActionTriggerConfig;
import com.aether.pets.action.script.CompiledActionBlueprint;
import com.aether.math.MathEngine;
import com.aether.pets.action.script.CompiledActionPool;
import com.aether.pets.action.script.MotionSegment;
import com.aether.pets.action.script.SpecializedActionPlan;
import com.aether.pets.api.action.PetAction;
import com.aether.pets.api.appearance.PetAppearance;
import com.aether.pets.api.math.Rotation;
import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.navigation.PetNavigator;
import com.aether.pets.api.navigation.TargetProvider;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.appearance.MobAppearance;
import com.aether.pets.config.PluginConfig;
import com.aether.packet.EntityIdAllocator;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketDispatcher;
import com.aether.pets.packet.VirtualEntityGroup;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ActionScriptEngineTest {

    private static final ResourceProvider CLASSPATH_RESOURCES =
        path -> ActionScriptEngineTest.class.getClassLoader().getResourceAsStream(path);

    @BeforeAll
    static void bootstrapPacketEvents() {
        TestPacketEventsBootstrap.ensureLoaded();
    }

    @Test
    void mathEngineCompilesAndFoldsZeroAllocActionMathAccurately() {
        MathEngine.Expr3 expr = (MathEngine.Expr3) MathEngine.compileSafe(
            "sin(p * pi * 2) * (0.25 + 0.15) + clamp(env * 2 - 1, -1, 1) * 0.1",
            "t", "p", "env"
        );
        assertNotNull(expr);

        double val0 = expr.eval(0.0, 0.25, 0.5);
        double expected0 = Math.sin(0.25 * Math.PI * 2.0) * 0.40 + 0.0;
        assertEquals(expected0, val0, 1e-4);

        double val1 = expr.eval(10.0, 0.5, 1.0);
        double expected1 = Math.sin(Math.PI) * 0.40 + 0.1;
        assertEquals(expected1, val1, 1e-4);

        MathEngine.Expr3 stepExpr = (MathEngine.Expr3) MathEngine.compileSafe(
            "smoothstep(p) + min(1.5, abs(-1.0))",
            "t", "p", "env"
        );
        assertNotNull(stepExpr);
        assertEquals(0.5 + 1.0, stepExpr.eval(0.0, 0.5, 1.0), 1e-5);
        assertEquals(0.972 + 1.0, stepExpr.eval(0.0, 0.9, 1.0), 1e-5);
    }

    @Test
    void classpathActionCatalogCompilesWithoutDiagnosticsAndBuildsDistinctMotionCurves() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_1_21_4);
        ActionCatalogLoader.LoadedCatalog catalog = ActionCatalogLoader.loadClasspathOnly(
            PluginConfig.createConfigManager(),
            CLASSPATH_RESOURCES,
            schema
        );
        assertFalse(catalog.diagnostics().hasErrors(), "Catalog errors: " + catalog.diagnostics().entries());
        assertFalse(catalog.diagnostics().hasWarnings(), "Catalog warnings: " + catalog.diagnostics().entries());
        assertTrue(catalog.blueprints().containsKey("custom_star_vortex"));
        assertTrue(catalog.blueprints().containsKey("celebrate"));
        assertTrue(catalog.blueprints().containsKey("shy_dodge"));
        assertTrue(catalog.blueprints().containsKey("petted"));

        ActionRegistryImpl registry = new ActionRegistryImpl();
        registry.applyCompiledCatalog(catalog.blueprints(), catalog.triggers());

        // Compare trajectories of three high-distinction curves over their durations
        Vec3 peakHelix = measurePeakDisplacement(registry, schema, "celebrate", EntityTypes.ALLAY);
        Vec3 peakBounce = measurePeakDisplacement(registry, schema, "petted", EntityTypes.WOLF);
        Vec3 peakZigzag = measurePeakDisplacement(registry, schema, "shy_dodge", EntityTypes.BEE);
        assertTrue(peakHelix.y() > 0.55, "celebrate (helix_ascent) should climb noticeably, got y=" + peakHelix.y());
        assertTrue(peakBounce.x() < 0.05 && peakBounce.y() > 0.25, "petted (spring_bounce) expected vertical bounce, got " + peakBounce);
        assertTrue(peakZigzag.x() > 0.25 && peakZigzag.z() < -0.10, "shy_dodge (zigzag_dart) expected lateral + back dart, got " + peakZigzag);
    }

    @Test
    void specializationStripsDisabledEffectsAndNonApplicableMetadata() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_1_21_4);
        ConfigManager cm = PluginConfig.createConfigManager();
        ConfigDiagnostics diag = new ConfigDiagnostics();
        var sec = cm.parseSection(
            "test-spec.yml",
            new StringReader("""
                actions:
                  fox_specialized:
                    category: EMOTE
                    duration: 24
                    entities: [fox]
                    timeline:
                      0:
                        - 'sound entity.fox.ambient 0.7 1.1'
                        - 'particle heart 0,0.5,0 count=2'
                        - 'trait fox_flags=POUNCING'
                        - 'pose SLEEPING'
                """),
            diag
        );
        Map<String, com.aether.config.view.ConfigSection> raw = Map.of(
            "fox_specialized", sec.section("actions").section("fox_specialized")
        );

        ActionTriggerConfig.GlobalSettings muted = new ActionTriggerConfig.GlobalSettings(false, 1.0f, false, 1.0f);
        Map<String, CompiledActionBlueprint> compiled = ActionScriptCompiler.compileAll(raw, muted, schema, diag);
        assertFalse(diag.hasErrors(), "Compile errors: " + diag);

        CompiledActionBlueprint bp = compiled.get("fox_specialized");
        assertNotNull(bp);

        // Compile-time sound & particle toggles must strip OP_SOUND / OP_PARTICLE from specialized plan
        SpecializedActionPlan foxPlan = bp.specialize(EntityTypes.FOX);
        assertEquals(0, countEffectOps(foxPlan), "Muted global flags should strip sound/particle ops");

        // Specializing for ARMOR_STAND removes fox-only trait & living pose
        SpecializedActionPlan standPlan = bp.specialize(EntityTypes.ARMOR_STAND);
        assertTrue(countAllOps(standPlan) < countAllOps(foxPlan), "Non-applicable ops should be stripped per entity");
    }

    @Test
    void scriptInheritanceAndEnabledToggleWorkAsExpected() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_1_21_4);
        ConfigManager cm = PluginConfig.createConfigManager();
        ConfigDiagnostics diag = new ConfigDiagnostics();
        var root = cm.parseSection(
            "inherit.yml",
            new StringReader("""
                actions:
                  base_dance:
                    category: EMOTE
                    description: 'base'
                    duration: 40
                    suppress-bobbing: true
                    motion:
                      - type: spin
                        turns: 1.0
                  child_dance:
                    extends: base_dance
                    description: 'child override'
                    motion:
                      - type: hop
                        height: 0.3
                        bounces: 2.0
                  disabled_action:
                    enabled: false
                    duration: 20
                """),
            diag
        );
        var actionsSec = root.section("actions");
        Map<String, com.aether.config.view.ConfigSection> raw = Map.of(
            "base_dance", actionsSec.section("base_dance"),
            "child_dance", actionsSec.section("child_dance"),
            "disabled_action", actionsSec.section("disabled_action")
        );

        Map<String, CompiledActionBlueprint> compiled = ActionScriptCompiler.compileAll(
            raw, ActionTriggerConfig.GlobalSettings.DEFAULT, schema, diag
        );
        assertFalse(diag.hasErrors(), "Compile errors: " + diag);
        assertFalse(compiled.containsKey("disabled_action"), "enabled: false action must be omitted");

        CompiledActionBlueprint child = compiled.get("child_dance");
        assertNotNull(child);
        assertEquals(40, child.durationTicks(), "Child should inherit duration from base");
        assertTrue(child.suppressesBobbing(), "Child should inherit suppress-bobbing from base");
        SpecializedActionPlan childPlan = child.specialize(EntityTypes.PIG);
        assertEquals(1, childPlan.motionSegments().length, "Explicit child motion overrides parent motion");
        assertEquals(MotionSegment.KIND_HOP, childPlan.motionSegments()[0].kind());
    }

    @Test
    void weightedRandomActionPoolAndEntityBindingRespectWeights() {
        MetadataSchemaRegistry schema = new MetadataSchemaRegistry(ServerVersion.V_1_21_4);
        ActionRegistryImpl registry = ActionRegistryImpl.loadClasspathDefaults(schema);

        CompiledActionPool pool = CompiledActionPool.parse(List.of("petted:1", "celebrate:9", "missing_id:10"));
        CompiledActionPool.BoundPool bound = pool.bind(registry, EntityTypes.PIG);
        assertFalse(bound.isEmpty());

        int celebrateCount = 0;
        int pettedCount = 0;
        for (int i = 0; i < 600; i++) {
            PetAction action = bound.createRandom();
            assertNotNull(action);
            if ("celebrate".equals(action.id())) {
                celebrateCount++;
            } else if ("petted".equals(action.id())) {
                pettedCount++;
            } else {
                fail("Unexpected action picked: " + action.id());
            }
        }
        assertTrue(celebrateCount > pettedCount * 3,
            "Weighted 9:1 pool should strongly favor celebrate, got celebrate=" + celebrateCount + ", petted=" + pettedCount);
    }

    @Test
    void invalidScriptsEmitDiagnosticsGracefullyAndReloadAppliesDiskEdits(@TempDir Path tempDir) throws Exception {
        ConfigManager cm = PluginConfig.createConfigManager();
        PluginConfig cfg = new PluginConfig(cm, tempDir, CLASSPATH_RESOURCES, d -> {}, msg -> {});
        assertFalse(cfg.lastDiagnostics().hasErrors());

        Path customYml = tempDir.resolve("actions/custom.yml");
        Path triggersYml = tempDir.resolve("actions/triggers.yml");
        assertTrue(Files.exists(customYml));
        assertTrue(Files.exists(triggersYml));

        // Append a valid custom script plus an invalid RPN action
        String updatedCustom = Files.readString(customYml) + """

              my_custom_dash:
                category: EMOTE
                duration: 20
                motion:
                  - type: lunge
                    forward: 0.45
              broken_math:
                duration: 20
                motion:
                  - type: expr
                    right: 'sin(('
            """;
        Files.writeString(customYml, updatedCustom);

        String updatedTriggers = Files.readString(triggersYml)
            .replace("delay-ticks: 100", "delay-ticks: 60")
            .replaceFirst("(?m)(feed:\\s*\\r?\\n\\s*enabled:\\s*)true", "$1false");
        Files.writeString(triggersYml, updatedTriggers);

        PluginConfig.ReloadReport report = cfg.reload();
        assertTrue(report.diagnostics().hasErrors(), "Malformed expression should emit error diagnostic without throwing");
        assertEquals(60, cfg.triggers().idle().delayTicks());
        assertFalse(cfg.triggers().interaction().feedEnabled());

        ActionRegistryImpl registry = new ActionRegistryImpl();
        registry.applyCompiledCatalog(cfg.actionCatalog().blueprints(), cfg.triggers());
        assertTrue(registry.createOrNull("my_custom_dash") != null, "Valid custom script should still compile");
    }

    private static Vec3 measurePeakDisplacement(
        ActionRegistryImpl registry,
        MetadataSchemaRegistry schema,
        String actionId,
        EntityType entityType
    ) {
        VirtualEntityGroup group = new VirtualEntityGroup(
            new EntityIdAllocator(), schema, new PacketDispatcher(), entityType
        );
        PetAppearance app = new MobAppearance("mob", entityType, 1.0, 0.5, true, List.of(), Map.of());
        ActionContextImpl ctx = new ActionContextImpl(new TestStubPet(app), group, false, null);
        ActionStateMachineImpl fsm = new ActionStateMachineImpl(ctx, false);

        PetAction action = registry.createForEntity(actionId, entityType).orElseThrow();
        assertTrue(fsm.play(action));
        double maxAbsX = 0.0;
        double maxY = 0.0;
        double minZ = 0.0;
        double maxZ = 0.0;
        for (int i = 0; i < 120; i++) {
            fsm.tick();
            Vec3 off = ctx.frameOffset();
            maxAbsX = Math.max(maxAbsX, Math.abs(off.x()));
            maxY = Math.max(maxY, off.y());
            minZ = Math.min(minZ, off.z());
            maxZ = Math.max(maxZ, off.z());
            if (fsm.getCurrentAction().isEmpty()) {
                break;
            }
        }
        return new Vec3(maxAbsX, maxY, Math.abs(minZ) > Math.abs(maxZ) ? minZ : maxZ);
    }

    private static int countEffectOps(SpecializedActionPlan plan) {
        int count = 0;
        for (var kf : plan.keyframes()) {
            ActionOp op = kf.op();
            if (op.kind() == ActionOp.OP_SOUND || op.kind() == ActionOp.OP_PARTICLE) {
                count++;
            }
        }
        return count;
    }

    private static int countAllOps(SpecializedActionPlan plan) {
        return plan.keyframes().length;
    }

    private static final PetNavigator STUB_NAVIGATOR = new PetNavigator() {
        private TargetProvider provider = p -> Optional.empty();
        @Override public TargetProvider getTargetProvider() { return provider; }
        @Override public void setTargetProvider(TargetProvider p) { this.provider = p; }
        @Override public void resetToDefaultTarget() {}
        @Override public Vec3 getCurrentVelocity() { return Vec3.ZERO; }
        @Override public boolean isStuck() { return false; }
        @Override public boolean isOwnerStationary() { return true; }
        @Override public int getOwnerStationaryTicks() { return 0; }
    };

    private record TestStubPet(PetAppearance appearance) implements ActivePet {
        @Override public UUID ownerUuid() { return UUID.randomUUID(); }
        @Override public Player owner() { return null; }
        @Override public PetDefinition definition() { return null; }
        @Override public World world() { return null; }
        @Override public Vec3 physicsPosition() { return Vec3.ZERO; }
        @Override public Vec3 renderPosition() { return Vec3.ZERO; }
        @Override public Rotation rotation() { return Rotation.ZERO; }
        @Override public boolean isSpawned() { return true; }
        @Override public int primaryEntityId() { return 1; }
        @Override public Integer hitboxEntityId() { return null; }
        @Override public Set<UUID> viewers() { return Set.of(); }
        @Override public PetNavigator navigator() { return STUB_NAVIGATOR; }
        @Override public com.aether.pets.api.action.ActionStateMachine actionMachine() { return null; }
        @Override public void setNickname(String nickname, boolean visible) {}
        @Override public void setCustomEquipment(EquipmentSlot slot, ItemStack item) {}
        @Override public void clearCustomEquipment() {}
        @Override public boolean playAction(PetAction action) { return false; }
        @Override public boolean stopAction(String actionId) { return false; }
        @Override public void teleport(World world, Vec3 position) {}
        @Override public void despawn() {}
    }
}
