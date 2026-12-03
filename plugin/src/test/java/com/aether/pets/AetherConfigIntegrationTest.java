package com.aether.pets;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.config.MainConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.pets.config.PluginConfig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class AetherConfigIntegrationTest {

    private static final ResourceProvider CLASSPATH_RESOURCES =
        path -> AetherConfigIntegrationTest.class.getClassLoader().getResourceAsStream(path);

    @Test
    void loadsMainConfigMessagesAndModularPetProfiles(@TempDir Path tempDir) throws Exception {
        TestPacketEventsBootstrap.ensureLoaded();
        ConfigManager cm = PluginConfig.createConfigManager();

        MessageBundle messages = MessageBundle.loadDefault(cm, tempDir, CLASSPATH_RESOURCES, "zh_CN", "lang/zh_CN.yml", "lang/en_US.yml");
        assertTrue(Files.exists(tempDir.resolve("lang/zh_CN.yml")));
        assertFalse(messages.diagnostics().hasErrors());

        Component switched = messages.message("pet.switched", MessageBundle.unparsed("pet", "allay"));
        String plain = PlainTextComponentSerializer.plainText().serialize(switched);
        assertTrue(plain.contains("AetherPets"));
        assertTrue(plain.contains("allay"));

        // Static zero-placeholder messages should return the cached instance
        Component cachedA = messages.message("pet.enabled");
        Component cachedB = messages.message("pet.enabled");
        assertSame(cachedA, cachedB);

        ConfigDiagnostics recorded = new ConfigDiagnostics();
        PluginConfig pluginConfig = new PluginConfig(
            cm,
            tempDir,
            CLASSPATH_RESOURCES,
            recorded::addAll,
            msg -> {}
        );

        assertFalse(recorded.hasErrors());
        assertTrue(Files.exists(tempDir.resolve("config.yml")));
        assertTrue(Files.exists(tempDir.resolve("pets/mobs.yml")));
        assertTrue(Files.exists(tempDir.resolve("pets/cosmetics.yml")));

        MainConfig main = pluginConfig.main();
        assertEquals("allay", main.settings().defaultPet());
        assertEquals("YAML", main.database().normalizedType());
        assertEquals(MainConfig.HitboxMode.INTERACTION_ENTITY, main.interaction().hitboxMode());

        PetDefinition allay = pluginConfig.pet("allay");
        assertNotNull(allay);
        assertEquals("allay", allay.appearanceSpec().entityTypeName());

        PetDefinition miniMe = pluginConfig.pet("mini_me");
        assertNotNull(miniMe);
        assertEquals("player", miniMe.appearanceSpec().appearanceType());
        assertNotNull(miniMe.appearanceSpec().skin());
    }
}
