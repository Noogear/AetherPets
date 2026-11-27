package com.aetherpets.skin;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * Zero-dependency reflection bridge for optional {@code SkinsRestorer} v15+ integration.
 * Resolves signed skins on offline/proxy servers and subscribes to live skin change events.
 */
public final class SkinsRestorerBridge {

    private volatile boolean available;
    private @Nullable Object apiInstance;
    private @Nullable Object playerStorage;
    private @Nullable Object skinStorage;

    private @Nullable Method getSkinForPlayerMethod;
    private @Nullable Method findOrCreateSkinDataMethod;
    private @Nullable Method inputDataGetPropertyMethod;
    private @Nullable Method skinPropGetValueMethod;
    private @Nullable Method skinPropGetSignatureMethod;
    private @Nullable Method applyEventGetPlayerMethod;

    public boolean init(Plugin plugin, Logger logger, Consumer<UUID> onPlayerSkinChanged) {
        if (Bukkit.getServer() == null || !Bukkit.getPluginManager().isPluginEnabled("SkinsRestorer")) {
            this.available = false;
            return false;
        }
        try {
            Class<?> providerClass = Class.forName("net.skinsrestorer.api.SkinsRestorerProvider");
            Method getMethod = providerClass.getMethod("get");
            Object api = getMethod.invoke(null);

            Object pStorage = api.getClass().getMethod("getPlayerStorage").invoke(api);
            Object sStorage = api.getClass().getMethod("getSkinStorage").invoke(api);

            this.getSkinForPlayerMethod = pStorage.getClass().getMethod("getSkinForPlayer", UUID.class, String.class);
            this.findOrCreateSkinDataMethod = sStorage.getClass().getMethod("findOrCreateSkinData", String.class);

            Class<?> skinPropertyClass = Class.forName("net.skinsrestorer.api.property.SkinProperty");
            this.skinPropGetValueMethod = skinPropertyClass.getMethod("getValue");
            this.skinPropGetSignatureMethod = skinPropertyClass.getMethod("getSignature");

            Class<?> inputDataClass = Class.forName("net.skinsrestorer.api.property.InputDataResult");
            this.inputDataGetPropertyMethod = inputDataClass.getMethod("getProperty");

            this.apiInstance = api;
            this.playerStorage = pStorage;
            this.skinStorage = sStorage;
            this.available = true;

            subscribeSkinEvents(plugin, api, onPlayerSkinChanged);
            logger.info("已检测到 SkinsRestorer，启用皮肤缓存软联动（离线服小镜像与 URL/玩家名皮肤同步加速）。");
            return true;
        } catch (Throwable ignored) {
            this.available = false;
            return false;
        }
    }

    private void subscribeSkinEvents(Plugin plugin, Object api, Consumer<UUID> onPlayerSkinChanged) {
        try {
            Object eventBus = api.getClass().getMethod("getEventBus").invoke(api);
            Class<?> eventClass = Class.forName("net.skinsrestorer.api.event.SkinApplyEvent");
            this.applyEventGetPlayerMethod = eventClass.getMethod("getPlayer", Class.class);

            Method subscribeMethod = eventBus.getClass().getMethod(
                "subscribe",
                Object.class,
                Class.class,
                Consumer.class
            );
            Consumer<Object> listener = event -> {
                try {
                    Object playerObj = applyEventGetPlayerMethod.invoke(event, Player.class);
                    if (playerObj instanceof Player player) {
                        onPlayerSkinChanged.accept(player.getUniqueId());
                    }
                } catch (Throwable ignored) {
                }
            };
            subscribeMethod.invoke(eventBus, plugin, eventClass, listener);
        } catch (Throwable ignored) {
            // Optional live listener; lookup methods remain fully usable
        }
    }

    public boolean isAvailable() {
        return available;
    }

    public Optional<ResolvedSkin> getPlayerSkin(UUID uuid, String playerName) {
        if (!available || playerStorage == null || getSkinForPlayerMethod == null) {
            return Optional.empty();
        }
        try {
            Object optObj = getSkinForPlayerMethod.invoke(playerStorage, uuid, playerName);
            if (optObj instanceof Optional<?> opt && opt.isPresent()) {
                return extractSkinProperty(opt.get());
            }
        } catch (Throwable ignored) {
        }
        return Optional.empty();
    }

    public Optional<ResolvedSkin> findOrCreateSkin(String input) {
        if (!available || skinStorage == null || findOrCreateSkinDataMethod == null) {
            return Optional.empty();
        }
        try {
            Object optObj = findOrCreateSkinDataMethod.invoke(skinStorage, input);
            if (optObj instanceof Optional<?> opt && opt.isPresent()) {
                Object inputResult = opt.get();
                Object prop = inputDataGetPropertyMethod.invoke(inputResult);
                return extractSkinProperty(prop);
            }
        } catch (Throwable ignored) {
        }
        return Optional.empty();
    }

    private Optional<ResolvedSkin> extractSkinProperty(@Nullable Object property) {
        if (property == null || skinPropGetValueMethod == null || skinPropGetSignatureMethod == null) {
            return Optional.empty();
        }
        try {
            Object valObj = skinPropGetValueMethod.invoke(property);
            Object sigObj = skinPropGetSignatureMethod.invoke(property);
            if (valObj instanceof String val && !val.isBlank()) {
                return Optional.of(new ResolvedSkin(val, sigObj instanceof String s ? s : null));
            }
        } catch (Throwable ignored) {
        }
        return Optional.empty();
    }
}
