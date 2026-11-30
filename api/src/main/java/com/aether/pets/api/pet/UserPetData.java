package com.aether.pets.api.pet;

import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Persisted per-player pet settings.
 */
public final class UserPetData {
    private final UUID uuid;
    private volatile String username;
    private volatile String selectedPetId;
    private volatile boolean enabled;
    private volatile @Nullable String nickname;
    private volatile boolean nicknameVisible;
    private volatile boolean randomOnRespawn;
    private final ConcurrentHashMap<String, String> customEquipment = new ConcurrentHashMap<>();

    public UserPetData(
        UUID uuid,
        String username,
        String selectedPetId,
        boolean enabled,
        @Nullable String nickname,
        boolean nicknameVisible,
        boolean randomOnRespawn
    ) {
        this.uuid = uuid;
        this.username = username;
        this.selectedPetId = selectedPetId;
        this.enabled = enabled;
        this.nickname = nickname;
        this.nicknameVisible = nicknameVisible;
        this.randomOnRespawn = randomOnRespawn;
    }

    public UUID uuid() {
        return uuid;
    }

    public String username() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String selectedPetId() {
        return selectedPetId;
    }

    public void setSelectedPetId(String selectedPetId) {
        this.selectedPetId = selectedPetId;
    }

    public boolean enabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public @Nullable String nickname() {
        return nickname;
    }

    public void setNickname(@Nullable String nickname) {
        this.nickname = nickname;
    }

    public boolean nicknameVisible() {
        return nicknameVisible;
    }

    public void setNicknameVisible(boolean nicknameVisible) {
        this.nicknameVisible = nicknameVisible;
    }

    public boolean randomOnRespawn() {
        return randomOnRespawn;
    }

    public void setRandomOnRespawn(boolean randomOnRespawn) {
        this.randomOnRespawn = randomOnRespawn;
    }

    public Map<String, String> customEquipment() {
        return Collections.unmodifiableMap(customEquipment);
    }

    public @Nullable String customEquipment(String slotKey) {
        return slotKey != null ? customEquipment.get(slotKey) : null;
    }

    public void setCustomEquipment(String slotKey, @Nullable String base64Bytes) {
        if (slotKey == null || slotKey.isBlank()) {
            return;
        }
        if (base64Bytes == null || base64Bytes.isBlank()) {
            customEquipment.remove(slotKey);
        } else {
            customEquipment.put(slotKey, base64Bytes);
        }
    }

    public void clearCustomEquipment() {
        customEquipment.clear();
    }

    public void replaceCustomEquipment(Map<String, String> entries) {
        customEquipment.clear();
        if (entries != null && !entries.isEmpty()) {
            entries.forEach((k, v) -> {
                if (k != null && !k.isBlank() && v != null && !v.isBlank()) {
                    customEquipment.put(k, v);
                }
            });
        }
    }

    public static String scopedEquipmentKey(String petId, String slotKey) {
        String normalizedPet = (petId == null || petId.isBlank())
            ? "default"
            : petId.toLowerCase(Locale.ROOT);
        return normalizedPet + ":" + slotKey;
    }

    public Map<String, String> customEquipmentForPet(@Nullable String petId) {
        if (petId == null || petId.isBlank() || customEquipment.isEmpty()) {
            return Map.of();
        }
        String prefix = petId.toLowerCase(Locale.ROOT) + ":";
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : customEquipment.entrySet()) {
            String key = entry.getKey();
            if (key.startsWith(prefix)) {
                result.put(key.substring(prefix.length()), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(result);
    }

    public @Nullable String customEquipmentForPet(@Nullable String petId, @Nullable String slotKey) {
        if (petId == null || petId.isBlank() || slotKey == null || slotKey.isBlank()) {
            return null;
        }
        return customEquipment.get(scopedEquipmentKey(petId, slotKey));
    }

    public void setCustomEquipmentForPet(@Nullable String petId, @Nullable String slotKey, @Nullable String base64Bytes) {
        if (petId == null || petId.isBlank() || slotKey == null || slotKey.isBlank()) {
            return;
        }
        setCustomEquipment(scopedEquipmentKey(petId, slotKey), base64Bytes);
    }

    public Map<String, String> clearCustomEquipmentForPet(@Nullable String petId) {
        if (petId == null || petId.isBlank() || customEquipment.isEmpty()) {
            return Map.of();
        }
        String prefix = petId.toLowerCase(Locale.ROOT) + ":";
        Map<String, String> removed = new LinkedHashMap<>();
        var it = customEquipment.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, String> entry = it.next();
            if (entry.getKey().startsWith(prefix)) {
                removed.put(entry.getKey().substring(prefix.length()), entry.getValue());
                it.remove();
            }
        }
        return removed;
    }
}
