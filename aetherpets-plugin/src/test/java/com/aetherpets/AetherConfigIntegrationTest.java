package com.aetherpets;

import com.aether.config.core.ConfigManager;
import com.aether.config.core.ResourceProvider;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aetherpets.api.pet.PetDefinition;
import com.aetherpets.config.MainConfig;
import com.aetherpets.config.MessageService;
import com.aetherpets.config.PluginConfig;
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

        MessageService messages = new MessageService(cm, tempDir, CLASSPATH_RESOURCES);
        assertTrue(Files.exists(tempDir.resolve("messages.yml")));
        assertFalse(messages.lastDiagnostics().hasErrors());

        Component switched = messages.message("pet-switched", MessageService.unparsed("pet", "allay"));
        String plain = PlainTextComponentSerializer.plainText().serialize(switched);
        assertTrue(plain.contains("AetherPets"));
        assertTrue(plain.contains("allay"));

        // Static zero-placeholder messages should return the cached instance
        Component cachedA = messages.message("pet-enabled");
        Component cachedB = messages.message("pet-enabled");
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
        assertEquals(MainConfig.DatabaseType.YAML, main.database().type());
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
