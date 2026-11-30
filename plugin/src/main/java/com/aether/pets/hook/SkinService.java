package com.aether.pets.hook;

import com.aether.hook.skin.SkinsRestorerBridge;

import com.aether.runtime.executor.BackgroundIoExecutor;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.player.TextureProperty;
import com.github.retrooper.packetevents.protocol.player.User;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Unified asynchronous skin resolution and caching service combining Paper {@link PlayerProfile},
 * PacketEvents {@link User} textures, and optional {@link SkinsRestorerBridge} lookups.
 */
public final class SkinService {

    private static final int MAX_CACHE_ENTRIES = 1024;

    private final SkinsRestorerBridge skinsRestorerBridge;
    private final BackgroundIoExecutor ioExecutor;
    private final ConcurrentHashMap<UUID, ResolvedSkin> mirrorCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ResolvedSkin> namedCache = new ConcurrentHashMap<>();

    public SkinService(SkinsRestorerBridge skinsRestorerBridge, BackgroundIoExecutor ioExecutor) {
        this.skinsRestorerBridge = skinsRestorerBridge;
        this.ioExecutor = ioExecutor;
    }

    public boolean isSkinsRestorerActive() {
        return skinsRestorerBridge.isAvailable();
    }

    public Optional<ResolvedSkin> resolveMirror(@Nullable Player owner) {
        if (owner == null) {
            return Optional.empty();
        }
        UUID uuid = owner.getUniqueId();
        ResolvedSkin cached = mirrorCache.get(uuid);
        if (cached != null) {
            return Optional.of(cached);
        }

        // 1. Check Paper's live PlayerProfile first
        try {
            PlayerProfile profile = owner.getPlayerProfile();
            for (ProfileProperty prop : profile.getProperties()) {
                if ("textures".equals(prop.getName()) && prop.getValue() != null && !prop.getValue().isBlank()) {
                    ResolvedSkin resolved = new ResolvedSkin(prop.getValue(), prop.getSignature());
                    putMirrorCache(uuid, resolved);
                    return Optional.of(resolved);
                }
            }
        } catch (Throwable ignored) {
        }

        // 2. Check PacketEvents User texture profile
        try {
            User user = PacketEvents.getAPI().getPlayerManager().getUser(owner);
            if (user != null && user.getProfile() != null) {
                for (TextureProperty prop : user.getProfile().getTextureProperties()) {
                    if ("textures".equals(prop.getName()) && prop.getValue() != null && !prop.getValue().isBlank()) {
                        ResolvedSkin resolved = new ResolvedSkin(prop.getValue(), prop.getSignature());
                        putMirrorCache(uuid, resolved);
                        return Optional.of(resolved);
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        // 3. Fall back to SkinsRestorer storage cache (fixes offline servers)
        Optional<ResolvedSkin> srSkin = skinsRestorerBridge.getPlayerSkin(uuid, owner.getName()).map(p -> new ResolvedSkin(p.value(), p.signature()));
        srSkin.ifPresent(resolved -> putMirrorCache(uuid, resolved));
        return srSkin;
    }

    public Optional<ResolvedSkin> getCachedNamed(String identifier) {
        if (identifier == null || identifier.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(namedCache.get(normalizeKey(identifier)));
    }

    public CompletableFuture<Optional<ResolvedSkin>> resolveNamedAsync(String identifier) {
        if (identifier == null || identifier.isBlank()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        String key = normalizeKey(identifier);
        ResolvedSkin cached = namedCache.get(key);
        if (cached != null) {
            return CompletableFuture.completedFuture(Optional.of(cached));
        }

        return ioExecutor.supplyAsync(() -> {
            ResolvedSkin rechecked = namedCache.get(key);
            if (rechecked != null) {
                return Optional.of(rechecked);
            }

            String lookupInput = stripPrefix(identifier.trim());
            Optional<ResolvedSkin> srSkin = skinsRestorerBridge.findOrCreateSkin(lookupInput).map(p -> new ResolvedSkin(p.value(), p.signature()));
            if (srSkin.isPresent()) {
                putNamedCache(key, srSkin.get());
                return srSkin;
            }

            // Fall back to Paper profile lookup for plain player names (URLs require SkinsRestorer)
            if (!lookupInput.startsWith("http://") && !lookupInput.startsWith("https://") && Bukkit.getServer() != null) {
                try {
                    PlayerProfile profile = Bukkit.createProfile(lookupInput);
                    if (profile.complete(true)) {
                        for (ProfileProperty prop : profile.getProperties()) {
                            if ("textures".equals(prop.getName()) && prop.getValue() != null && !prop.getValue().isBlank()) {
                                ResolvedSkin resolved = new ResolvedSkin(prop.getValue(), prop.getSignature());
                                putNamedCache(key, resolved);
                                return Optional.of(resolved);
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            return Optional.empty();
        });
    }

    public void invalidateMirror(UUID uuid) {
        if (uuid != null) {
            mirrorCache.remove(uuid);
        }
    }

    public void clearCaches() {
        mirrorCache.clear();
        namedCache.clear();
    }

    private void putMirrorCache(UUID uuid, ResolvedSkin skin) {
        if (mirrorCache.size() >= MAX_CACHE_ENTRIES) {
            mirrorCache.clear();
        }
        mirrorCache.put(uuid, skin);
    }

    private void putNamedCache(String key, ResolvedSkin skin) {
        if (namedCache.size() >= MAX_CACHE_ENTRIES) {
            namedCache.clear();
        }
        namedCache.put(key, skin);
    }

    private static String normalizeKey(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    private static String stripPrefix(String raw) {
        if (raw.regionMatches(true, 0, "name:", 0, 5)) {
            return raw.substring(5).trim();
        }
        if (raw.regionMatches(true, 0, "url:", 0, 4)) {
            return raw.substring(4).trim();
        }
        return raw;
    }
}
