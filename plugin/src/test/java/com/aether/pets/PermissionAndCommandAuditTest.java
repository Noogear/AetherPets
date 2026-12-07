package com.aether.pets;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.api.appearance.AppearanceRegistry;
import com.aether.item.GuiItemSpec;
import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.pets.config.MainConfig;
import com.aether.pets.config.PluginConfig;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.VirtualEntity;
import com.aether.pets.hook.PermissionService;
import com.aether.common.math.FastTrig;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies pure Bukkit TTL permission caching, config toggles, per-entity action discovery
 * for command inspection/testing, {@link FastTrig} accuracy, and minimal equipment serialization.
 */
class PermissionAndCommandAuditTest {

    private static final ResourceProvider CLASSPATH_RESOURCES =
        path -> PermissionAndCommandAuditTest.class.getClassLoader().getResourceAsStream(path);

    @BeforeAll
    static void setupPacketEvents() {
        TestPacketEventsBootstrap.ensureLoaded();
    }

    @Test
    void permissionServiceCachesUnlockedPetsAndHonorsConfigToggles(@TempDir Path tempDir) throws Exception {
        ConfigManager cm = PluginConfig.createConfigManager();
        PluginConfig cfg = new PluginConfig(cm, tempDir, CLASSPATH_RESOURCES, d -> {}, msg -> {});
        assertTrue(cfg.permissions().cacheUnlockedPets());
        assertEquals(5000L, cfg.permissions().cacheTtlMs());
        assertTrue(cfg.hooks().placeholderApiEnabled());
        assertTrue(cfg.hooks().parseExternalPlaceholders());

        AtomicReference<MainConfig.PermissionSettings> settingsRef = new AtomicReference<>(
            new MainConfig.PermissionSettings(true, 10_000L)
        );
        PermissionService service = new PermissionService(settingsRef::get);
        assertTrue(service.backendDescription().contains("10000ms"));

        AtomicInteger bukkitPermChecks = new AtomicInteger();
        UUID playerUuid = UUID.randomUUID();
        Set<String> granted = new HashSet<>(Set.of("aetherpets.pet.allay"));
        Player mockPlayer = (Player) Proxy.newProxyInstance(
            Player.class.getClassLoader(),
            new Class<?>[]{Player.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> playerUuid;
                case "hasPermission" -> {
                    bukkitPermChecks.incrementAndGet();
                    yield granted.contains(String.valueOf(args[0]));
                }
                case "equals" -> proxy == args[0];
                case "hashCode" -> playerUuid.hashCode();
                default -> null;
            }
        );

        List<PetDefinition> catalog = List.of(
            dummyPet("allay", "aetherpets.pet.allay"),
            dummyPet("fox", "aetherpets.pet.fox")
        );

        // First call evaluates 2 pets -> 2 permission checks
        List<PetDefinition> first = service.getUnlockedDefinitions(mockPlayer, catalog, d -> true, 1L);
        assertEquals(1, first.size());
        assertEquals("allay", first.getFirst().id());
        assertEquals(2, bukkitPermChecks.get());

        // Second call within TTL hits O(1) cache -> 0 additional permission checks
        List<PetDefinition> second = service.getUnlockedDefinitions(mockPlayer, catalog, d -> true, 1L);
        assertSame(first, second);
        assertEquals(2, bukkitPermChecks.get());

        // Grant permission & invalidate explicitly -> cache refreshes
        granted.add("aetherpets.pet.fox");
        service.invalidate(playerUuid);
        List<PetDefinition> third = service.getUnlockedDefinitions(mockPlayer, catalog, d -> true, 1L);
        assertEquals(2, third.size());
        assertEquals(4, bukkitPermChecks.get());

        // Bumping catalog revision also invalidates stale snapshot
        service.getUnlockedDefinitions(mockPlayer, catalog, d -> true, 2L);
        assertEquals(6, bukkitPermChecks.get());

        // invalidateAll clears cached snapshots across all players
        service.invalidateAll();
        service.getUnlockedDefinitions(mockPlayer, catalog, d -> true, 2L);
        assertEquals(8, bukkitPermChecks.get());

        // Zero TTL dynamically bypasses cache even when cacheUnlockedPets is enabled
        settingsRef.set(new MainConfig.PermissionSettings(true, 0L));
        service.getUnlockedDefinitions(mockPlayer, catalog, d -> true, 2L);
        assertEquals(10, bukkitPermChecks.get());

        // Turning off cacheUnlockedPets bypasses snapshot cache
        settingsRef.set(new MainConfig.PermissionSettings(false, 0L));
        service.getUnlockedDefinitions(mockPlayer, catalog, d -> true, 2L);
        assertEquals(12, bukkitPermChecks.get());
        service.close();
    }

    @Test
    void actionRegistryDescribesEntityProfilesAccuratelyForCommandInspection() {
        ActionRegistryImpl registry = ActionRegistryImpl.loadClasspathDefaults(new MetadataSchemaRegistry(ServerVersion.V_26_3));

        var fox = registry.describeForEntity(EntityTypes.FOX);
        assertEquals(EntityCapabilities.Archetype.QUADRUPED, fox.archetype());
        assertEquals("fox_pounce", fox.specialActionId());
        assertTrue(fox.exclusiveActions().stream().anyMatch(m -> m.id().equals("fox_pounce")));
        assertFalse(fox.exclusiveActions().stream().anyMatch(m -> m.id().equals("panda_play")));

        var panda = registry.describeForEntity(EntityTypes.PANDA);
        assertEquals("panda_play", panda.specialActionId());
        assertEquals("panda_play", panda.reactionRoutes().get("react_beg"));

        var copperGolem = registry.describeForEntity(EntityTypes.COPPER_GOLEM);
        assertEquals("copper_golem_spin", copperGolem.specialActionId());
        assertEquals("copper_golem_spin", copperGolem.reactionRoutes().get("react_nod"));

        var happyGhast = registry.describeForEntity(EntityTypes.HAPPY_GHAST);
        assertEquals("happy_ghast_float", happyGhast.specialActionId());

        var display = registry.describeForEntity(EntityTypes.ITEM_DISPLAY);
        assertEquals(EntityCapabilities.Archetype.DISPLAY, display.archetype());
        assertEquals("display_gyro", display.specialActionId());

        var pig = registry.describeForEntity(EntityTypes.PIG);
        assertEquals("celebrate", pig.specialActionId());
        assertTrue(pig.exclusiveActions().isEmpty());
        assertFalse(pig.generalActions().isEmpty());
    }

    @Test
    void fastTrigMatchesMathPrecisionAndVirtualEntitySerializesMinimalEquipment() {
        for (int deg = -720; deg <= 720; deg++) {
            double rad = Math.toRadians(deg);
            assertEquals(Math.sin(rad), FastTrig.sin(rad), 0.002, "sin mismatch at deg=" + deg);
            assertEquals(Math.cos(rad), FastTrig.cos(rad), 0.002, "cos mismatch at deg=" + deg);
        }

        VirtualEntity entity = new VirtualEntity(
            77,
            UUID.randomUUID(),
            EntityTypes.PLAYER,
            new MetadataSchemaRegistry(ServerVersion.V_26_3)
        );
        entity.setEquipment(EquipmentSlot.HELMET, ItemStack.builder().type(ItemTypes.DIAMOND_HELMET).build());
        List<PacketWrapper<?>> out = new ArrayList<>();
        entity.appendDirtyPackets(out);
        assertEquals(1, out.size());
        WrapperPlayServerEntityEquipment packet = assertInstanceOf(WrapperPlayServerEntityEquipment.class, out.getFirst());
        assertEquals(1, packet.getEquipment().size());
        assertEquals(EquipmentSlot.HELMET, packet.getEquipment().getFirst().getSlot());
    }

    private static PetDefinition dummyPet(String id, String perm) {
        return new PetDefinition(
            id,
            id,
            perm,
            new AppearanceRegistry.AppearanceSpec(
                "auto", "allay", 1.0, true, false, false, true, true, true, null, null, Map.of(), Map.of()
            ),
            1.0,
            0.0,
            new Vec3(0.9, 0.3, -0.7),
            true,
            0.8f,
            0.9f,
            GuiItemSpec.simple("COOKIE"),
            List.of(),
            null,
            null, null, null, null, null, null, null
        );
    }
}
