package com.aether.pets;

import com.aether.database.DatabaseConfig;

import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.config.MainConfig;
import com.aether.loop.BackgroundIoExecutor;
import com.aether.pets.storage.SqlUserStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SqlUserStorageTest {

    @Test
    void sqliteWalRoundTripSavesAndLoadsUserData(@TempDir Path tempDir) {
        DatabaseConfig settings = DatabaseConfig.defaults("aetherpets", "SQLITE", "data/pets-test.db", 4);
        BackgroundIoExecutor io = new BackgroundIoExecutor("AetherPets-IO");
        SqlUserStorage storage = new SqlUserStorage(tempDir.toFile(), settings, io);
        try {
            storage.init().join();
            assertTrue(Files.exists(tempDir.resolve("data/pets-test.db")));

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

    @Test
    void saveBatchPersistsMultipleChunksInTransactions(@TempDir Path tempDir) {
        DatabaseConfig settings = DatabaseConfig.defaults("aetherpets", "SQLITE", "data/pets-batch-test.db", 4);
        BackgroundIoExecutor io = new BackgroundIoExecutor("AetherPets-IO");
        SqlUserStorage storage = new SqlUserStorage(tempDir.toFile(), settings, io);
        try {
            storage.init().join();

            // Empty batch is a safe no-op
            storage.saveBatch(List.of()).join();

            // 300 rows spans 2 Gatherers.windowFixed(256) transaction chunks (256 + 44)
            List<UserPetData> batch = new ArrayList<>(300);
            for (int i = 0; i < 300; i++) {
                UserPetData data = new UserPetData(
                    UUID.randomUUID(),
                    "Player" + i,
                    (i % 2 == 0) ? "allay" : "fox",
                    i % 3 != 0,
                    (i % 5 == 0) ? null : "Nick-" + i,
                    i % 2 == 0,
                    i % 4 == 0
                );
                if (i % 10 == 0) {
                    data.setCustomEquipment("SADDLE", "SADDLE_B64_" + i);
                }
                batch.add(data);
            }
            storage.saveBatch(batch).join();

            // Spot-check across first chunk, boundary (255/256), and tail chunk
            for (int idx : new int[]{0, 10, 127, 255, 256, 299}) {
                UserPetData expected = batch.get(idx);
                UserPetData loaded = storage.load(expected.uuid(), "default").join();
                assertEquals(expected.username(), loaded.username());
                assertEquals(expected.selectedPetId(), loaded.selectedPetId());
                assertEquals(expected.enabled(), loaded.enabled());
                assertEquals(expected.nickname(), loaded.nickname());
                assertEquals(expected.nicknameVisible(), loaded.nicknameVisible());
                assertEquals(expected.randomOnRespawn(), loaded.randomOnRespawn());
                assertEquals(expected.customEquipment("SADDLE"), loaded.customEquipment("SADDLE"));
            }

            // Upsert update on an existing row via saveBatch
            UserPetData updated = batch.get(256);
            updated.setSelectedPetId("happy_ghast");
            updated.setNickname("UpdatedBatch");
            storage.saveBatch(List.of(updated)).join();

            UserPetData reloadedUpdated = storage.load(updated.uuid(), "default").join();
            assertEquals("happy_ghast", reloadedUpdated.selectedPetId());
            assertEquals("UpdatedBatch", reloadedUpdated.nickname());
        } finally {
            storage.close();
            io.shutdownAndAwait(2_000L);
        }
    }

    @Test
    void char36UuidModeRoundTripsEquipmentCodec(@TempDir Path tempDir) {
        DatabaseConfig settings = new DatabaseConfig(
                "SQLITE", "data/pets-char36.db", "127.0.0.1", 3306, "sqlite", "root", "", "aetherpets_",
                false, true, 1, 1200L, 5000L, 600_000L, 300_000L, 0L, -1, 0L,
                "WAL", 5000, java.util.Map.of(), "", "CHAR_36"
        );
        BackgroundIoExecutor io = new BackgroundIoExecutor("AetherPets-Char36");
        SqlUserStorage storage = new SqlUserStorage(tempDir.toFile(), settings, io);
        try {
            storage.init().join();
            UUID uuid = UUID.randomUUID();
            UserPetData data = new UserPetData(uuid, "CharTester", "fox", true, "Foxy", true, false);
            data.setCustomEquipment("HEAD", "ITEM_B64");
            storage.save(data).join();
            UserPetData loaded = storage.load(uuid, "allay").join();
            assertEquals("CharTester", loaded.username());
            assertEquals("ITEM_B64", loaded.customEquipment("HEAD"));
        } finally {
            storage.close();
            io.shutdownAndAwait(2_000L);
        }
    }
}
