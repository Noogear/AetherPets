package com.aether.pets;

import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.config.MainConfig;
import com.aether.runtime.executor.BackgroundIoExecutor;
import com.aether.pets.storage.SqlUserStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SqlUserStorageTest {

    @Test
    void sqliteWalRoundTripSavesAndLoadsUserData(@TempDir Path tempDir) {
        MainConfig.DatabaseSettings settings = new MainConfig.DatabaseSettings(
            MainConfig.DatabaseType.SQLITE,
            "localhost",
            3306,
            "aetherpets",
            "root",
            "",
            "aetherpets_",
            false,
            true,
            4,
            1200L
        );
        BackgroundIoExecutor io = new BackgroundIoExecutor("AetherPets-IO");
        SqlUserStorage storage = new SqlUserStorage(tempDir.toFile(), settings, io);
        try {
            storage.init().join();
            assertTrue(Files.exists(tempDir.resolve("data/storage.db")));

            UUID uuid = UUID.randomUUID();
            UserPetData initial = storage.load(uuid, "allay").join();
            assertEquals("allay", initial.selectedPetId());
            assertTrue(initial.enabled());

            initial.setUsername("WalTester");
            initial.setSelectedPetId("mini_me");
            initial.setEnabled(false);
            initial.setNickname("小镜像");
            initial.setNicknameVisible(true);
            initial.setRandomOnRespawn(true);
            storage.save(initial).join();

            UserPetData reloaded = storage.load(uuid, "allay").join();
            assertEquals("WalTester", reloaded.username());
            assertEquals("mini_me", reloaded.selectedPetId());
            assertFalse(reloaded.enabled());
            assertEquals("小镜像", reloaded.nickname());
            assertTrue(reloaded.nicknameVisible());
            assertTrue(reloaded.randomOnRespawn());
        } finally {
            storage.close();
            io.shutdownAndAwait(2_000L);
        }
    }
}
