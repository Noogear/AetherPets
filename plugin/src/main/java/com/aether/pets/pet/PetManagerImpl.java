package com.aether.pets.pet;

import com.aether.pets.api.appearance.PetAppearance;
import com.aether.pets.api.event.PetSpawnEvent;
import com.aether.pets.api.event.PetSwitchEvent;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.api.pet.PetManager;
import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.appearance.AppearanceRegistryImpl;
import com.aether.pets.config.PluginConfig;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.runtime.PlayerSessionFence;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Central single-pet lifecycle manager handling user cache, session-guarded async loads,
 * dirty auto-save scheduling on the primary {@code PetEventLoop}, and Folia-safe entity operations.
 * Delegates ephemeral preview showcases to {@link PetPreviewController} and nickname validation
 * to {@link PetNicknameService}.
 */
public final class PetManagerImpl implements PetManager {

    private final AetherPetsRuntime runtime;
    private final ConcurrentHashMap<UUID, UserPetData> userCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, ActivePetImpl> activePets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Long> lastCombatMillis = new ConcurrentHashMap<>();
    private final PetUserWrites writes = new PetUserWrites();
    private final PlayerSessionFence sessionFence = new PlayerSessionFence();
    private final PetNicknameService nicknameService;
    private final PetPreviewController previewController;
    private volatile boolean stopping;
    private final AtomicInteger autoSaveGeneration = new AtomicInteger(0);

    public PetManagerImpl(AetherPetsRuntime runtime) {
        this.runtime = runtime;
        this.nicknameService = new PetNicknameService(runtime);
        this.previewController = new PetPreviewController(runtime, this);
    }

    public PluginConfig pluginConfig() {
        return runtime.pluginConfig();
    }

    public void startAutoSaveLoop() {
        int gen = autoSaveGeneration.incrementAndGet();
        scheduleNextAutoSave(gen);
    }

    private void scheduleNextAutoSave(int generation) {
        long intervalTicks = runtime.pluginConfig().database().autoSaveIntervalTicks();
        if (intervalTicks <= 0L) {
            return;
        }
        long intervalMs = Math.max(1000L, intervalTicks * 50L);
        runtime.eventLoops().primaryShard().scheduleDelayedMillis(() -> {
            if (autoSaveGeneration.get() != generation || !runtime.eventLoops().primaryShard().isRunning()) {
                return;
            }
            if (writes.isDirty()) {
                flushDirtyAsync();
            }
            scheduleNextAutoSave(generation);
        }, intervalMs);
    }

    public CompletableFuture<Integer> flushDirtyAsync() {
        return writes.flush(runtime.userStorage());
    }

    public CompletableFuture<UserPetData> loadUser(Player player) {
        UUID id = player.getUniqueId();
        PlayerSessionFence.Claim claim = sessionFence.claim(id);
        var settings = runtime.pluginConfig().settings();
        var result = new CompletableFuture<UserPetData>();
        var pending = writes.latest(id);
        var load = pending != null
            ? CompletableFuture.completedFuture(pending)
            : claim.waitBeforeLoad().thenCompose(_ -> {
                if (stopping || !sessionFence.isCurrent(id, claim.epoch())) {
                    return CompletableFuture.failedFuture(new java.util.concurrent.CancellationException());
                }
                var latest = writes.latest(id);
                return latest != null ? CompletableFuture.completedFuture(latest) : runtime.userStorage()
                    .load(id, settings.defaultPet(), settings.defaultEnabled(), settings.defaultNicknameVisible());
            });
        load.whenComplete((data, failure) -> {
            if (failure != null) {
                if (failure instanceof java.util.concurrent.CancellationException
                        || failure.getCause() instanceof java.util.concurrent.CancellationException) {
                    result.cancel(false);
                } else {
                    result.completeExceptionally(failure);
                }
                return;
            }
            if (stopping || !sessionFence.isCurrent(id, claim.epoch())) {
                result.cancel(false);
                return;
            }
            try {
                var scheduled = runtime.scheduler().runForEntityLater(player, () -> {
                    if (!player.isOnline() || stopping || !sessionFence.isCurrent(id, claim.epoch())) {
                        result.cancel(false);
                        return;
                    }
                    userCache.put(id, data);
                    if (!player.getName().equals(data.username())) {
                        data.setUsername(player.getName());
                        writes.mark(data);
                    }
                    result.complete(data);
                }, () -> result.cancel(false), 1L);
                if (scheduled == null) result.cancel(false);
            } catch (RuntimeException error) {
                result.completeExceptionally(error);
            }
        });
        return result;
    }

    public void unloadUser(UUID uuid) {
        despawnPet(uuid);
        nicknameService.clearCooldown(uuid);
        lastCombatMillis.remove(uuid);
        UserPetData removed = userCache.remove(uuid);
        if (removed != null) {
            CompletableFuture<Void> save = writes.saveOne(runtime.userStorage(), removed)
                .whenComplete((_, failure) -> {
                    if (failure != null) runtime.logger().warn("Pet save failed for {}, queued for retry", uuid, failure);
                })
                .thenAccept(_ -> {});
            sessionFence.release(uuid, save);
        } else {
            sessionFence.invalidate(uuid);
        }
    }

    public void markInCombat(UUID ownerUuid) {
        lastCombatMillis.put(ownerUuid, System.currentTimeMillis());
    }

    public boolean isInCombat(UUID ownerUuid, int combatHideSeconds) {
        if (combatHideSeconds <= 0) {
            return false;
        }
        Long ts = lastCombatMillis.get(ownerUuid);
        return ts != null && (System.currentTimeMillis() - ts) < (combatHideSeconds * 1000L);
    }

    public void markUserDirty(UUID uuid) {
        UserPetData data = userCache.get(uuid);
        if (data != null) {
            writes.mark(data);
        }
    }

    public UserPetData getOrCreateUserData(Player owner) {
        var settings = runtime.pluginConfig().settings();
        return userCache.computeIfAbsent(
            owner.getUniqueId(),
            id -> new UserPetData(
                id,
                owner.getName(),
                settings.defaultPet(),
                settings.defaultEnabled(),
                null,
                settings.defaultNicknameVisible(),
                false
            )
        );
    }

    public void emitOwnerPulse(UUID ownerUuid, int pulseBit) {
        ActivePetImpl pet = activePets.get(ownerUuid);
        if (pet != null) {
            pet.emitOwnerPulse(pulseBit);
        }
    }

    public void refreshLiveSkin(UUID ownerUuid) {
        ActivePetImpl pet = activePets.get(ownerUuid);
        if (pet != null) {
            pet.refreshMirrorSkinAsync();
        }
    }

    @Override
    public Optional<PetDefinition> getDefinition(String petId) {
        return Optional.ofNullable(runtime.pluginConfig().pet(petId));
    }

    @Override
    public Collection<PetDefinition> getDefinitions() {
        return runtime.pluginConfig().allPets();
    }

    @Override
    public int getDefinitionCount() {
        return runtime.pluginConfig().allPets().size();
    }

    @Override
    public List<PetDefinition> getUnlockedDefinitions(Player player) {
        return runtime.permissionService().getUnlockedDefinitions(
            player,
            runtime.pluginConfig().allPets(),
            this::isEntitySupportedOnServer,
            runtime.pluginConfig().catalogRevision()
        );
    }

    private boolean isEntitySupportedOnServer(PetDefinition def) {
        var typeOpt = AppearanceRegistryImpl.resolveEntityTypeOptional(def.appearanceSpec().entityTypeName());
        return typeOpt.isPresent() && runtime.schemaRegistry().isEntitySupported(typeOpt.get());
    }

    @Override
    public Optional<ActivePet> getActivePet(UUID ownerUuid) {
        return Optional.ofNullable(activePets.get(ownerUuid));
    }

    @Override
    public Collection<ActivePet> getActivePets() {
        return List.copyOf(activePets.values());
    }

    @Override
    public int getActivePetCount() {
        return activePets.size();
    }

    @Override
    public Optional<UserPetData> getUserData(UUID ownerUuid) {
        return Optional.ofNullable(userCache.get(ownerUuid));
    }

    @Override
    public CompletableFuture<Void> spawnPet(Player owner, String petId) {
        Optional<PetDefinition> defOpt = getDefinition(petId);
        if (defOpt.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        PetDefinition def = defOpt.get();
        CompletableFuture<Void> future = new CompletableFuture<>();

        Runnable spawnTask = () -> {
            try {
                if (!owner.isOnline() || owner.isDead()) {
                    future.complete(null);
                    return;
                }
                if (!runtime.pluginConfig().settings().isWorldAllowed(owner.getWorld().getName())) {
                    future.complete(null);
                    return;
                }
                if (!runtime.permissionService().hasPermission(owner, def.permission())) {
                    future.complete(null);
                    return;
                }
                if (!isEntitySupportedOnServer(def)) {
                    runtime.plugin().getLogger().warning(
                        "宠物模板 '" + def.id() + "' 使用的实体 " + def.appearanceSpec().entityTypeName()
                            + " 在当前服务端协议版本 " + runtime.schemaRegistry().serverVersion().name() + " 中不受支持。"
                    );
                    future.complete(null);
                    return;
                }

                PetSpawnEvent spawnEvent = new PetSpawnEvent(owner, def);
                Bukkit.getPluginManager().callEvent(spawnEvent);
                if (spawnEvent.isCancelled()) {
                    future.complete(null);
                    return;
                }

                despawnPetOnCurrentThread(owner.getUniqueId());

                UserPetData userData = getOrCreateUserData(owner);
                PetAppearance appearance = runtime.appearanceRegistryImpl().resolve(def.appearanceSpec());
                ActivePetImpl pet = new ActivePetImpl(runtime, owner, def, appearance, userData);

                activePets.put(owner.getUniqueId(), pet);
                pet.start(owner);
                future.complete(null);
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        };

        runtime.scheduler().runHereOrForEntity(owner, spawnTask, () -> future.complete(null));
        return future;
    }

    @Override
    public void despawnPet(UUID ownerUuid) {
        ActivePetImpl existing = activePets.remove(ownerUuid);
        if (existing != null) {
            existing.despawn();
        }
    }

    void despawnPetOnCurrentThread(UUID ownerUuid) {
        ActivePetImpl existing = activePets.remove(ownerUuid);
        if (existing != null) {
            existing.despawn();
        }
    }

    void putActivePet(UUID ownerUuid, ActivePetImpl pet) {
        activePets.put(ownerUuid, pet);
    }

    @Override
    public CompletableFuture<Boolean> switchPet(Player owner, String petId) {
        Optional<PetDefinition> nextOpt = getDefinition(petId);
        if (nextOpt.isEmpty()) {
            return CompletableFuture.completedFuture(false);
        }
        PetDefinition next = nextOpt.get();
        CompletableFuture<Boolean> future = new CompletableFuture<>();

        Runnable switchTask = () -> {
            PetDefinition previous = getActivePet(owner.getUniqueId()).map(ActivePet::definition).orElse(null);
            PetSwitchEvent switchEvent = new PetSwitchEvent(owner, previous, next);
            Bukkit.getPluginManager().callEvent(switchEvent);
            if (switchEvent.isCancelled()) {
                future.complete(false);
                return;
            }

            UserPetData data = userCache.computeIfAbsent(
                owner.getUniqueId(),
                id -> new UserPetData(id, owner.getName(), next.id(), true, null, false, false)
            );
            data.setSelectedPetId(next.id());
            data.setEnabled(true);
            markUserDirty(owner.getUniqueId());

            spawnPet(owner, next.id()).whenComplete((v, err) -> {
                if (err != null) {
                    future.completeExceptionally(err);
                } else {
                    future.complete(true);
                }
            });
        };

        runtime.scheduler().runHereOrForEntity(owner, switchTask, () -> future.complete(false));
        return future;
    }

    @Override
    public void setEnabled(Player owner, boolean enabled) {
        var settings = runtime.pluginConfig().settings();
        UserPetData data = userCache.computeIfAbsent(
            owner.getUniqueId(),
            id -> new UserPetData(
                id, owner.getName(), settings.defaultPet(),
                enabled, null, settings.defaultNicknameVisible(), false
            )
        );
        data.setEnabled(enabled);
        markUserDirty(owner.getUniqueId());

        if (enabled) {
            spawnPet(owner, data.selectedPetId());
        } else {
            despawnPet(owner.getUniqueId());
        }
    }

    public boolean tryApplyNickname(Player player, String rawNickname) {
        return nicknameService.tryApplyNickname(player, rawNickname, this::setNickname);
    }

    @Override
    public void setNickname(Player owner, String nickname) {
        var settings = runtime.pluginConfig().settings();
        boolean autoShow = settings.autoShowNametagOnRename();
        UserPetData data = userCache.computeIfAbsent(
            owner.getUniqueId(),
            id -> new UserPetData(
                id, owner.getName(), settings.defaultPet(),
                settings.defaultEnabled(), nickname,
                nickname != null && !nickname.isBlank() ? autoShow : settings.defaultNicknameVisible(),
                false
            )
        );
        data.setNickname(nickname);
        if (nickname == null || nickname.isBlank()) {
            data.setNicknameVisible(false);
        } else if (autoShow) {
            data.setNicknameVisible(true);
        }
        markUserDirty(owner.getUniqueId());

        ActivePetImpl pet = activePets.get(owner.getUniqueId());
        if (pet != null) {
            pet.setNickname(data.nickname(), data.nicknameVisible());
        }
    }

    @Override
    public void setNicknameVisible(Player owner, boolean visible) {
        UserPetData data = userCache.get(owner.getUniqueId());
        if (data == null) {
            return;
        }
        data.setNicknameVisible(visible);
        markUserDirty(owner.getUniqueId());

        ActivePetImpl pet = activePets.get(owner.getUniqueId());
        if (pet != null) {
            pet.setNickname(data.nickname(), visible);
        }
    }

    @Override
    public void setRandomOnRespawn(Player owner, boolean random) {
        var settings = runtime.pluginConfig().settings();
        UserPetData data = userCache.computeIfAbsent(
            owner.getUniqueId(),
            id -> new UserPetData(
                id, owner.getName(), settings.defaultPet(),
                settings.defaultEnabled(), null, settings.defaultNicknameVisible(), random
            )
        );
        data.setRandomOnRespawn(random);
        markUserDirty(owner.getUniqueId());
    }

    public String pickRandomPetId(Player owner, String fallback) {
        List<PetDefinition> unlocked = getUnlockedDefinitions(owner);
        if (unlocked.isEmpty()) {
            return fallback;
        }
        return unlocked.get(ThreadLocalRandom.current().nextInt(unlocked.size())).id();
    }

    public CompletableFuture<Boolean> spawnPreviewPet(
        Player owner,
        EntityType entityType,
        @Nullable String actionOrAll
    ) {
        return previewController.spawnPreviewPet(owner, entityType, false, actionOrAll);
    }

    public CompletableFuture<Boolean> spawnPreviewPet(
        Player owner,
        EntityType entityType,
        boolean baby,
        @Nullable String actionOrAll
    ) {
        return previewController.spawnPreviewPet(owner, entityType, baby, actionOrAll);
    }

    public CompletableFuture<Void> restorePersistedPet(Player owner) {
        UserPetData data = userCache.get(owner.getUniqueId());
        if (data == null || !data.enabled()) {
            despawnPet(owner.getUniqueId());
            return CompletableFuture.completedFuture(null);
        }
        return spawnPet(owner, data.selectedPetId());
    }

    @Override
    public void reload() {
        reloadWithReport();
    }

    public PluginConfig.ReloadReport reloadWithReport() {
        runtime.itemFactory().clearCache();
        PluginConfig.ReloadReport report = runtime.pluginConfig().reload();
        applyPostReloadUpdates();
        return report;
    }

    public CompletableFuture<PluginConfig.ReloadReport> reloadAsync() {
        return runtime.ioExecutor().supplyAsync(() -> {
            runtime.itemFactory().clearCache();
            return runtime.pluginConfig().reload();
        }).thenApply(report -> {
            applyPostReloadUpdates();
            return report;
        });
    }

    public void applyPostReloadUpdates() {
        runtime.interactionRouter().setDebounceWindowMs(runtime.pluginConfig().interaction().debounceMs());
        var appearanceRegistry = runtime.appearanceRegistryImpl();
        if (appearanceRegistry != null) {
            appearanceRegistry.clearCache();
        }
        startAutoSaveLoop();

        for (Map.Entry<UUID, ActivePetImpl> entry : List.copyOf(activePets.entrySet())) {
            UUID ownerUuid = entry.getKey();
            ActivePetImpl pet = entry.getValue();
            Player owner = Bukkit.getPlayer(ownerUuid);
            if (owner != null && owner.isOnline()) {
                runtime.scheduler().runForEntity(owner, () -> {
                    UserPetData data = userCache.get(ownerUuid);
                    String petId = data != null ? data.selectedPetId() : pet.definition().id();
                    if (data == null || data.enabled()) {
                        spawnPet(owner, petId);
                    } else {
                        despawnPetOnCurrentThread(ownerUuid);
                    }
                }, () -> activePets.remove(ownerUuid, pet));
            } else {
                activePets.remove(ownerUuid, pet);
                pet.despawn();
            }
        }
    }

    public void shutdown() {
        stopping = true;
        sessionFence.clear();
        autoSaveGeneration.incrementAndGet();
        for (ActivePetImpl pet : List.copyOf(activePets.values())) {
            pet.despawn();
        }
        activePets.clear();
        lastCombatMillis.clear();
        try {
            writes.finish(runtime.userStorage()).orTimeout(10, TimeUnit.SECONDS).join();
        } catch (Exception failure) {
            runtime.logger().error("Pet data did not finish saving during shutdown", failure);
        }
        userCache.clear();
    }
}
