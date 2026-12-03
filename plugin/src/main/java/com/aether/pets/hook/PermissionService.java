package com.aether.pets.hook;

import com.aether.hook.permission.LuckPermsBridge;

import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.config.MainConfig;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * High-performance permission resolver supporting configurable LuckPerms {@code CachedPermissionData}
 * direct lookups plus event-driven (or short-TTL fallback) unlocked-pet list caching.
 */
public final class PermissionService {

    private final @Nullable LuckPermsBridge luckPermsBridge;
    private final Supplier<MainConfig.PermissionSettings> settingsSupplier;
    private final ConcurrentHashMap<UUID, CachedUnlockedPets> unlockedCache = new ConcurrentHashMap<>();

    public PermissionService(
        @Nullable LuckPermsBridge luckPermsBridge,
        Supplier<MainConfig.PermissionSettings> settingsSupplier
    ) {
        this.luckPermsBridge = luckPermsBridge;
        this.settingsSupplier = settingsSupplier;
    }

    public boolean isLuckPermsActive() {
        return settingsSupplier.get().useLuckperms()
            && luckPermsBridge != null
            && luckPermsBridge.isAvailable();
    }

    public String backendDescription() {
        return backendDescription(null);
    }

    public String backendDescription(@Nullable com.aether.config.paper.MessageBundle messages) {
        return backendDescription(messages, null);
    }

    public String backendDescription(@Nullable com.aether.config.paper.MessageBundle messages, @Nullable java.util.Locale locale) {
        MainConfig.PermissionSettings settings = settingsSupplier.get();
        if (isLuckPermsActive()) {
            if (messages != null) {
                String k = settings.cacheUnlockedPets() ? "debug.backend-lp-cached" : "debug.backend-lp-direct";
                String v = messages.raw(locale, k);
                if (!v.isEmpty()) return v;
            }
            return settings.cacheUnlockedPets()
                ? "LuckPerms (CachedData + Event Cache)"
                : "LuckPerms (CachedData)";
        }
        if (messages != null) {
            String k = settings.cacheUnlockedPets() ? "debug.backend-bukkit-cached" : "debug.backend-bukkit-direct";
            String v = messages.raw(locale, k);
            if (!v.isEmpty()) {
                return v.replace("{ttl}", String.valueOf(settings.fallbackCacheTtlMs()));
            }
        }
        return settings.cacheUnlockedPets()
            ? "Bukkit (TTL=" + settings.fallbackCacheTtlMs() + "ms Cache)"
            : "Bukkit (Direct)";
    }

    public boolean hasPermission(@Nullable CommandSender sender, @Nullable String permission) {
        if (sender == null) {
            return false;
        }
        if (permission == null || permission.isBlank()) {
            return true;
        }
        if (sender instanceof Player player && isLuckPermsActive()) {
            Optional<Boolean> lpResult = luckPermsBridge.checkPermission(player.getUniqueId(), permission);
            if (lpResult.isPresent()) {
                return lpResult.get();
            }
        }
        return sender.hasPermission(permission);
    }

    /**
     * Returns all unlocked and server-supported pet definitions for {@code player}, using an O(1)
     * per-player snapshot cache invalidated immediately by LuckPerms recalculations or catalog reloads.
     */
    public List<PetDefinition> getUnlockedDefinitions(
        Player player,
        Collection<PetDefinition> allDefinitions,
        Predicate<PetDefinition> serverSupportFilter,
        long catalogRevision
    ) {
        MainConfig.PermissionSettings settings = settingsSupplier.get();
        if (!settings.cacheUnlockedPets()) {
            return evaluateUnlocked(player, allDefinitions, serverSupportFilter);
        }

        UUID uuid = player.getUniqueId();
        boolean lpActive = isLuckPermsActive();
        long nowMs = lpActive ? 0L : System.currentTimeMillis();
        long ttlMs = settings.fallbackCacheTtlMs();

        CachedUnlockedPets cached = unlockedCache.get(uuid);
        if (cached != null && cached.revision == catalogRevision) {
            if (lpActive) {
                return cached.definitions;
            }
            if (ttlMs > 0L && (nowMs - cached.populatedAtMs) < ttlMs) {
                return cached.definitions;
            }
        }

        List<PetDefinition> computed = evaluateUnlocked(player, allDefinitions, serverSupportFilter);
        unlockedCache.put(uuid, new CachedUnlockedPets(computed, catalogRevision, nowMs));
        return computed;
    }

    private List<PetDefinition> evaluateUnlocked(
        Player player,
        Collection<PetDefinition> allDefinitions,
        Predicate<PetDefinition> serverSupportFilter
    ) {
        List<PetDefinition> list = new ArrayList<>(allDefinitions.size());
        for (PetDefinition def : allDefinitions) {
            if (!serverSupportFilter.test(def)) {
                continue;
            }
            if (hasPermission(player, def.permission())) {
                list.add(def);
            }
        }
        return List.copyOf(list);
    }

    public void invalidate(@Nullable UUID uuid) {
        if (uuid != null) {
            unlockedCache.remove(uuid);
        }
    }

    public void invalidateAll() {
        unlockedCache.clear();
    }

    public void close() {
        unlockedCache.clear();
        if (luckPermsBridge != null) {
            luckPermsBridge.close();
        }
    }

    private record CachedUnlockedPets(List<PetDefinition> definitions, long revision, long populatedAtMs) {
    }
}
