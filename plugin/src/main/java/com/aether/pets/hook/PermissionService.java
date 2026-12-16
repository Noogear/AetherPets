package com.aether.pets.hook;

import com.aether.hook.permission.UnifiedPermissionService;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.config.MainConfig;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Pure Bukkit permission resolver with configurable short-TTL per-player unlocked-pet
 * snapshot caching to avoid repeated full catalog scans when opening menus or tab-completing.
 */
public final class PermissionService {

    private static final long MAX_CACHE_ENTRIES = 4_096L;

    private final Supplier<MainConfig.PermissionSettings> settingsSupplier;
    private final @Nullable UnifiedPermissionService sharedPermissions;
    private final Cache<UUID, CachedUnlockedPets> unlockedCache;

    public PermissionService(Supplier<MainConfig.PermissionSettings> settingsSupplier) {
        this(settingsSupplier, null);
    }

    public PermissionService(
        Supplier<MainConfig.PermissionSettings> settingsSupplier,
        @Nullable UnifiedPermissionService sharedPermissions
    ) {
        this.settingsSupplier = settingsSupplier;
        this.sharedPermissions = sharedPermissions;
        this.unlockedCache = Caffeine.newBuilder()
            .maximumSize(MAX_CACHE_ENTRIES)
            .expireAfter(Expiry.<UUID, CachedUnlockedPets>writing((_, _) ->
                Duration.ofMillis(Math.max(0L, settingsSupplier.get().cacheTtlMs()))))
            .build();
    }

    public String backendDescription() {
        return backendDescription(null);
    }

    public String backendDescription(@Nullable com.aether.config.paper.MessageBundle messages) {
        return backendDescription(messages, null);
    }

    public String backendDescription(@Nullable com.aether.config.paper.MessageBundle messages, @Nullable java.util.Locale locale) {
        MainConfig.PermissionSettings settings = settingsSupplier.get();
        if (messages != null) {
            String k = settings.cacheUnlockedPets() ? "debug.backend-bukkit-cached" : "debug.backend-bukkit-direct";
            String v = messages.raw(locale, k);
            if (!v.isEmpty()) {
                return v.replace("{ttl}", String.valueOf(settings.cacheTtlMs()));
            }
        }
        return settings.cacheUnlockedPets()
            ? "Bukkit (TTL=" + settings.cacheTtlMs() + "ms Cache)"
            : "Bukkit (Direct)";
    }

    public boolean hasPermission(@Nullable CommandSender sender, @Nullable String permission) {
        if (sharedPermissions != null) {
            return sharedPermissions.hasPermission(sender, permission);
        }
        if (sender == null) {
            return false;
        }
        if (permission == null || permission.isBlank()) {
            return true;
        }
        return sender.hasPermission(permission);
    }

    /**
     * Returns all unlocked and server-supported pet definitions for {@code player}, using an O(1)
     * short-TTL per-player snapshot cache invalidated on catalog reloads or player logout.
     */
    public List<PetDefinition> getUnlockedDefinitions(
        Player player,
        Collection<PetDefinition> allDefinitions,
        Predicate<PetDefinition> serverSupportFilter,
        long catalogRevision
    ) {
        MainConfig.PermissionSettings settings = settingsSupplier.get();
        if (!settings.cacheUnlockedPets() || settings.cacheTtlMs() <= 0L) {
            return evaluateUnlocked(player, allDefinitions, serverSupportFilter);
        }

        UUID uuid = player.getUniqueId();
        CachedUnlockedPets cached = unlockedCache.getIfPresent(uuid);
        if (cached != null && cached.revision() == catalogRevision) {
            return cached.definitions();
        }

        List<PetDefinition> computed = evaluateUnlocked(player, allDefinitions, serverSupportFilter);
        unlockedCache.put(uuid, new CachedUnlockedPets(computed, catalogRevision));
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
            unlockedCache.invalidate(uuid);
        }
    }

    public void invalidateAll() {
        unlockedCache.invalidateAll();
    }

    public void close() {
        unlockedCache.invalidateAll();
        unlockedCache.cleanUp();
    }

    private record CachedUnlockedPets(List<PetDefinition> definitions, long revision) {
    }
}
