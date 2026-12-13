package com.aether.pets.storage;

import com.aether.config.core.AetherDataLayout;
import com.aether.config.core.ConfigManager;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.node.ConfigDocument;
import com.aether.config.node.ConfigNode;
import com.aether.config.view.ConfigSection;
import com.aether.config.yaml.YamlFormat;
import com.aether.pets.api.pet.UserPetData;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Asynchronous per-player YAML storage backed by {@code aether-config} ({@link YamlFormat}),
 * executing all disk I/O on the shared {@code ioExecutor}.
 */
public final class YamlUserStorage implements UserStorage {

    private static final YamlFormat YAML = YamlFormat.create();
    private static final ConfigManager CONFIG_MANAGER = ConfigManager.builder().format(YAML).build();

    private final Path userDataDir;
    private final Executor ioExecutor;

    public YamlUserStorage(File dataFolder, Executor ioExecutor) {
        this.userDataDir = AetherDataLayout.of(dataFolder.toPath()).userDataDir();
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "ioExecutor");
    }

    @Override
    public CompletableFuture<Void> init() {
        return CompletableFuture.runAsync(() -> {
            try {
                Files.createDirectories(userDataDir);
            } catch (IOException ex) {
                throw new IllegalStateException("Failed to create user data directory: " + userDataDir, ex);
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
            Path file = userDataDir.resolve(uuid + ".yml");
            if (!Files.isRegularFile(file)) {
                return new UserPetData(uuid, "", defaultPetId, defaultEnabled, null, defaultNicknameVisible, false);
            }
            String raw;
            try {
                raw = Files.readString(file, StandardCharsets.UTF_8);
            } catch (IOException ex) {
                throw new IllegalStateException("Failed to read user data for " + uuid, ex);
            }
            ConfigDiagnostics diag = new ConfigDiagnostics();
            ConfigSection yaml = CONFIG_MANAGER.parseSection(file.getFileName().toString(), new StringReader(raw), diag);
            UserPetData data = new UserPetData(
                    uuid,
                    yaml.getString("username", ""),
                    yaml.getString("selected-pet", defaultPetId),
                    yaml.getBoolean("enabled", defaultEnabled),
                    yaml.getString("nickname", null),
                    yaml.getBoolean("nickname-visible", defaultNicknameVisible),
                    yaml.getBoolean("random-on-respawn", false)
            );
            yaml.optionalSection("custom-equipment").ifPresent(eqSec -> {
                Map<String, String> loadedEq = new LinkedHashMap<>();
                for (String key : eqSec.keys()) {
                    String val = eqSec.valueExact(key).asString(null);
                    if (val != null && !val.isBlank()) {
                        loadedEq.put(key, val);
                    }
                }
                data.replaceCustomEquipment(loadedEq);
            });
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
            try {
                Files.createDirectories(userDataDir);
                Map<String, Object> root = new LinkedHashMap<>();
                root.put("username", username);
                root.put("selected-pet", selectedPet);
                root.put("enabled", enabled);
                if (nickname != null) {
                    root.put("nickname", nickname);
                }
                root.put("nickname-visible", nicknameVisible);
                root.put("random-on-respawn", randomOnRespawn);
                if (!equipmentSnapshot.isEmpty()) {
                    root.put("custom-equipment", equipmentSnapshot);
                }
                ConfigNode.MapNode mapNode = (ConfigNode.MapNode) ConfigDocument.toNode(root);
                StringWriter writer = new StringWriter(256);
                YAML.write(mapNode, writer);
                Files.writeString(userDataDir.resolve(data.uuid() + ".yml"), writer.toString(), StandardCharsets.UTF_8);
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
