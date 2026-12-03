package com.aether.pets.storage;

import com.aether.pets.api.pet.UserPetData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import com.aether.config.core.AetherDataLayout;
import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Zero-dependency asynchronous per-player YAML storage executing all disk I/O on the shared {@code ioExecutor}.
 */
public final class YamlUserStorage implements UserStorage {

    private final File userDataDir;
    private final Executor ioExecutor;

    public YamlUserStorage(File dataFolder, Executor ioExecutor) {
        this.userDataDir = AetherDataLayout.of(dataFolder.toPath()).userDataDir().toFile();
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "ioExecutor");
    }

    @Override
    public CompletableFuture<Void> init() {
        return CompletableFuture.runAsync(() -> {
            if (!userDataDir.exists()) {
                userDataDir.mkdirs();
            }
        }, ioExecutor);
    }

    @Override
    public CompletableFuture<UserPetData> load(UUID uuid, String defaultPetId) {
        return load(uuid, defaultPetId, true, false);
    }

    @Override
    public CompletableFuture<UserPetData> load(
        UUID uuid,
        String defaultPetId,
        boolean defaultEnabled,
        boolean defaultNicknameVisible
    ) {
        return CompletableFuture.supplyAsync(() -> {
            File file = new File(userDataDir, uuid + ".yml");
            if (!file.exists()) {
                return new UserPetData(uuid, "", defaultPetId, defaultEnabled, null, defaultNicknameVisible, false);
            }
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            UserPetData data = new UserPetData(
                uuid,
                yaml.getString("username", ""),
                yaml.getString("selected-pet", defaultPetId),
                yaml.getBoolean("enabled", defaultEnabled),
                yaml.getString("nickname"),
                yaml.getBoolean("nickname-visible", defaultNicknameVisible),
                yaml.getBoolean("random-on-respawn", false)
            );
            ConfigurationSection eqSec = yaml.getConfigurationSection("custom-equipment");
            if (eqSec != null) {
                Map<String, String> loadedEq = new LinkedHashMap<>();
                for (String key : eqSec.getKeys(false)) {
                    String val = eqSec.getString(key);
                    if (val != null && !val.isBlank()) {
                        loadedEq.put(key, val);
                    }
                }
                data.replaceCustomEquipment(loadedEq);
            }
            return data;
        }, ioExecutor);
    }

    @Override
    public CompletableFuture<Void> save(UserPetData data) {
        final String username = data.username();
        final String selectedPet = data.selectedPetId();
        final boolean enabled = data.enabled();
        final String nickname = data.nickname();
        final boolean nicknameVisible = data.nicknameVisible();
        final boolean randomOnRespawn = data.randomOnRespawn();
        final Map<String, String> equipmentSnapshot = new LinkedHashMap<>(data.customEquipment());

        return CompletableFuture.runAsync(() -> {
            if (!userDataDir.exists()) {
                userDataDir.mkdirs();
            }
            File file = new File(userDataDir, data.uuid() + ".yml");
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.set("username", username);
            yaml.set("selected-pet", selectedPet);
            yaml.set("enabled", enabled);
            yaml.set("nickname", nickname);
            yaml.set("nickname-visible", nicknameVisible);
            yaml.set("random-on-respawn", randomOnRespawn);
            if (!equipmentSnapshot.isEmpty()) {
                for (Map.Entry<String, String> entry : equipmentSnapshot.entrySet()) {
                    yaml.set("custom-equipment." + entry.getKey(), entry.getValue());
                }
            }
            try {
                yaml.save(file);
            } catch (IOException ex) {
                throw new IllegalStateException("Failed to save user data for " + data.uuid(), ex);
            }
        }, ioExecutor);
    }

    @Override
    public void close() {
        // Executor lifecycle is owned by BackgroundIoExecutor
    }
}
