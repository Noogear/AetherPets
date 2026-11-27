package com.aetherpets.permission;

import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * Zero-hard-dependency MethodHandle bridge to LuckPerms API for O(1) CachedPermissionData lookups
 * and push-based invalidation via {@code UserDataRecalculateEvent}.
 */
public final class LuckPermsBridge {

    private final boolean available;
    private final @Nullable Object api;
    private final @Nullable MethodHandle getUserManagerHandle;
    private final @Nullable MethodHandle getUserHandle;
    private final @Nullable MethodHandle getCachedDataHandle;
    private final @Nullable MethodHandle getPermissionDataHandle;
    private final @Nullable MethodHandle checkPermissionHandle;
    private final @Nullable MethodHandle tristateAsBooleanHandle;
    private final @Nullable MethodHandle closeSubscriptionHandle;
    private final @Nullable Object subscription;

    public LuckPermsBridge(
        @Nullable Plugin plugin,
        @Nullable Logger logger,
        @Nullable Consumer<UUID> onUserPermissionsChanged
    ) {
        Object resolvedApi = null;
        MethodHandle userMgrH = null;
        MethodHandle getUserH = null;
        MethodHandle getCachedH = null;
        MethodHandle getPermDataH = null;
        MethodHandle checkPermH = null;
        MethodHandle asBoolH = null;
        MethodHandle closeSubH = null;
        Object subObj = null;
        boolean ok = false;

        try {
            Class<?> providerClass = Class.forName("net.luckperms.api.LuckPermsProvider");
            Class<?> lpClass = Class.forName("net.luckperms.api.LuckPerms");
            Class<?> userMgrClass = Class.forName("net.luckperms.api.model.user.UserManager");
            Class<?> userClass = Class.forName("net.luckperms.api.model.user.User");
            Class<?> cachedDataClass = Class.forName("net.luckperms.api.cacheddata.CachedDataManager");
            Class<?> permDataClass = Class.forName("net.luckperms.api.cacheddata.CachedPermissionData");
            Class<?> tristateClass = Class.forName("net.luckperms.api.util.Tristate");

            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            MethodHandle getApi = lookup.findStatic(providerClass, "get", MethodType.methodType(lpClass));
            resolvedApi = getApi.invoke();

            if (resolvedApi != null) {
                userMgrH = lookup.findVirtual(lpClass, "getUserManager", MethodType.methodType(userMgrClass));
                getUserH = lookup.findVirtual(userMgrClass, "getUser", MethodType.methodType(userClass, UUID.class));
                getCachedH = lookup.findVirtual(userClass, "getCachedData", MethodType.methodType(cachedDataClass));
                getPermDataH = lookup.findVirtual(cachedDataClass, "getPermissionData", MethodType.methodType(permDataClass));
                checkPermH = lookup.findVirtual(permDataClass, "checkPermission", MethodType.methodType(tristateClass, String.class));
                asBoolH = lookup.findVirtual(tristateClass, "asBoolean", MethodType.methodType(boolean.class));
                ok = true;

                if (plugin != null && onUserPermissionsChanged != null) {
                    subObj = subscribeRecalculate(lookup, lpClass, resolvedApi, plugin, onUserPermissionsChanged);
                    if (subObj != null) {
                        Class<?> subClass = Class.forName("net.luckperms.api.event.EventSubscription");
                        closeSubH = lookup.findVirtual(subClass, "close", MethodType.methodType(void.class));
                    }
                }
                if (logger != null) {
                    logger.info("已检测到 LuckPerms，启用 O(1) 缓存权限判定与实时变更失效联动。");
                }
            }
        } catch (Throwable ignored) {
            ok = false;
        }

        this.available = ok;
        this.api = ok ? resolvedApi : null;
        this.getUserManagerHandle = ok ? userMgrH : null;
        this.getUserHandle = ok ? getUserH : null;
        this.getCachedDataHandle = ok ? getCachedH : null;
        this.getPermissionDataHandle = ok ? getPermDataH : null;
        this.checkPermissionHandle = ok ? checkPermH : null;
        this.tristateAsBooleanHandle = ok ? asBoolH : null;
        this.closeSubscriptionHandle = closeSubH;
        this.subscription = subObj;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static @Nullable Object subscribeRecalculate(
        MethodHandles.Lookup lookup,
        Class<?> lpClass,
        Object lpApi,
        Plugin plugin,
        Consumer<UUID> onUserPermissionsChanged
    ) {
        try {
            Class<?> eventBusClass = Class.forName("net.luckperms.api.event.EventBus");
            Class<?> eventClass = Class.forName("net.luckperms.api.event.user.UserDataRecalculateEvent");
            Class<?> userClass = Class.forName("net.luckperms.api.model.user.User");
            Class<?> subClass = Class.forName("net.luckperms.api.event.EventSubscription");

            MethodHandle getBus = lookup.findVirtual(lpClass, "getEventBus", MethodType.methodType(eventBusClass));
            Object bus = getBus.invoke(lpApi);
            MethodHandle getUserFromEvent = lookup.findVirtual(eventClass, "getUser", MethodType.methodType(userClass));
            MethodHandle getUuid = lookup.findVirtual(userClass, "getUniqueId", MethodType.methodType(UUID.class));

            MethodHandle subscribe = lookup.findVirtual(
                eventBusClass,
                "subscribe",
                MethodType.methodType(subClass, Object.class, Class.class, Consumer.class)
            );
            Consumer listener = event -> {
                try {
                    Object user = getUserFromEvent.invoke(event);
                    if (user != null) {
                        UUID uuid = (UUID) getUuid.invoke(user);
                        if (uuid != null) {
                            onUserPermissionsChanged.accept(uuid);
                        }
                    }
                } catch (Throwable ignored) {
                }
            };
            return subscribe.invoke(bus, plugin, eventClass, listener);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public boolean isAvailable() {
        return available;
    }

    /**
     * Checks a permission node directly against LuckPerms' in-memory {@code CachedPermissionData}.
     * Returns empty if the user is not currently loaded in LuckPerms' memory cache.
     */
    public Optional<Boolean> checkPermission(UUID uuid, String node) {
        if (!available || api == null || uuid == null || node == null || node.isBlank()) {
            return Optional.empty();
        }
        try {
            Object userManager = getUserManagerHandle.invoke(api);
            Object user = getUserHandle.invoke(userManager, uuid);
            if (user == null) {
                return Optional.empty();
            }
            Object cachedData = getCachedDataHandle.invoke(user);
            Object permData = getPermissionDataHandle.invoke(cachedData);
            Object tristate = checkPermissionHandle.invoke(permData, node);
            boolean granted = (boolean) tristateAsBooleanHandle.invoke(tristate);
            return Optional.of(granted);
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    public void close() {
        if (subscription != null && closeSubscriptionHandle != null) {
            try {
                closeSubscriptionHandle.invoke(subscription);
            } catch (Throwable ignored) {
            }
        }
    }
}
