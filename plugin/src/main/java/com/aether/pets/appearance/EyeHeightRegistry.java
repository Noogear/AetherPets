package com.aether.pets.appearance;

import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Loads entity height & eye-height metrics for all Minecraft 1.21.4+ entities so floating
 * follow targets and nametag offsets remain accurate regardless of entity type or scale.
 */
public final class EyeHeightRegistry {

    private final Map<EntityType, EntityDimensions> dimensions = new ConcurrentHashMap<>();

    public void loadDefaults(Plugin plugin) {
        dimensions.clear();
        try (InputStream in = plugin.getResource("settings/entity-heights.yml")) {
            if (in == null) {
                return;
            }
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(
                new InputStreamReader(in, StandardCharsets.UTF_8)
            );
            for (String key : yaml.getKeys(false)) {
                ConfigurationSection section = yaml.getConfigurationSection(key);
                if (section == null) {
                    continue;
                }
                EntityType type = EntityTypes.getByName(key);
                if (type == null) {
                    continue;
                }
                double height = section.getDouble("height", 1.8);
                double eyeHeight = section.getDouble("eye-height", 1.5);
                dimensions.put(type, new EntityDimensions(height, eyeHeight));
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("Failed to load entity-heights.yml: " + ex.getMessage());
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
