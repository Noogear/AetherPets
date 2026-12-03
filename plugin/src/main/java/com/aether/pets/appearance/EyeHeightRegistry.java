package com.aether.pets.appearance;

import com.aether.config.core.ConfigManager;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.view.ConfigSection;
import com.aether.config.yaml.YamlFormat;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import org.bukkit.plugin.Plugin;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Loads entity height &amp; eye-height metrics for all Minecraft 1.21.4+ entities via {@code aether-config}
 * so floating follow targets and nametag offsets remain accurate regardless of entity type or scale.
 */
public final class EyeHeightRegistry {

    private static final String RESOURCE_PATH = "settings/entity-heights.yml";

    private final Map<EntityType, EntityDimensions> dimensions = new ConcurrentHashMap<>();

    public void loadDefaults(Plugin plugin) {
        dimensions.clear();
        Path diskFile = plugin.getDataFolder().toPath().resolve(RESOURCE_PATH);
        try {
            if (!Files.exists(diskFile)) {
                try (InputStream bundled = plugin.getResource(RESOURCE_PATH)) {
                    if (bundled != null) {
                        Files.createDirectories(diskFile.getParent());
                        Files.copy(bundled, diskFile);
                    }
                }
            }
            if (Files.exists(diskFile)) {
                try (Reader reader = Files.newBufferedReader(diskFile, StandardCharsets.UTF_8)) {
                    parseInto(reader);
                }
                return;
            }
            try (InputStream in = plugin.getResource(RESOURCE_PATH)) {
                if (in == null) {
                    return;
                }
                parseInto(new InputStreamReader(in, StandardCharsets.UTF_8));
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("Failed to load entity-heights.yml: " + ex.getMessage());
        }
    }

    private void parseInto(Reader reader) {
        ConfigManager cm = ConfigManager.builder().format(YamlFormat.create()).build();
        ConfigSection root = cm.parseSection(
            RESOURCE_PATH,
            reader,
            new ConfigDiagnostics()
        );
        for (String key : root.keys()) {
            if (!root.isSection(key)) {
                continue;
            }
            ConfigSection section = root.section(key);
            EntityType type = EntityTypes.getByName(key);
            if (type == null) {
                continue;
            }
            double height = section.getDouble("height", 1.8);
            double eyeHeight = section.getDouble("eye-height", 1.5);
            dimensions.put(type, new EntityDimensions(height, eyeHeight));
        }
    }

    public double getEyeHeight(EntityType type) {
        EntityDimensions dim = dimensions.get(type);
        return dim != null ? dim.eyeHeight() : 1.5;
    }

    public double getHeight(EntityType type) {
        EntityDimensions dim = dimensions.get(type);
        return dim != null ? dim.height() : 1.8;
    }

    public Set<EntityType> registeredEntities() {
        return Set.copyOf(dimensions.keySet());
    }

    public record EntityDimensions(double height, double eyeHeight) {
    }
}
