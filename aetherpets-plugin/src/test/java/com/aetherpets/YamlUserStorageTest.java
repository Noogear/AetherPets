package com.aetherpets;

import com.aetherpets.api.pet.UserPetData;
import com.aetherpets.runtime.BackgroundIoExecutor;
import com.aetherpets.storage.YamlUserStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class YamlUserStorageTest {

    @Test
    void savesAndLoadsUserPetData(@TempDir Path tempDir) {
        BackgroundIoExecutor io = new BackgroundIoExecutor();
        YamlUserStorage storage = new YamlUserStorage(tempDir.toFile(), io.executor());
        try {
            storage.init().join();
            UUID uuid = UUID.randomUUID();

            // Missing user yields defaults
            UserPetData initial = storage.load(uuid, "allay").join();
            assertEquals("allay", initial.selectedPetId());
            assertTrue(initial.enabled());

            initial.setUsername("Tester");
            initial.setSelectedPetId("warden");
            initial.setEnabled(false);
            initial.setNickname("Tiny Boss");
            initial.setNicknameVisible(true);
            initial.setRandomOnRespawn(true);
            storage.save(initial).join();

            UserPetData reloaded = storage.load(uuid, "allay").join();
            assertEquals("Tester", reloaded.username());
            assertEquals("warden", reloaded.selectedPetId());
            assertFalse(reloaded.enabled());
            assertEquals("Tiny Boss", reloaded.nickname());
            assertTrue(reloaded.nicknameVisible());
            assertTrue(reloaded.randomOnRespawn());
        } finally {
            storage.close();
            io.shutdown(2L);
        }
    }
}
