package com.aether.pets.pet;

import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.api.action.ActionCategory;
import com.aether.pets.api.action.ActionContext;
import com.aether.pets.api.action.ActionResult;
import com.aether.pets.api.action.PetAction;
import com.aether.pets.api.action.StopReason;
import com.aether.pets.api.appearance.AppearanceRegistry;
import com.aether.pets.api.appearance.ItemSpec;
import com.aether.pets.api.appearance.PetAppearance;
import com.aether.pets.api.appearance.SkinSpec;
import com.aether.pets.api.event.PetSpawnEvent;
import com.aether.pets.api.event.PetSwitchEvent;
import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.api.pet.PetManager;
import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.appearance.AppearanceRegistryImpl;
import com.aether.pets.appearance.ItemSpecConverter;
import com.aether.pets.config.PluginConfig;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Central single-pet lifecycle manager handling user cache, dirty auto-save scheduling
 * on the primary {@code PetEventLoop}, Folia-safe entity operations, and async reloads via shared IO.
 */
public final class PetManagerImpl implements PetManager {

    private final AetherPetsRuntime runtime;
    private final ConcurrentHashMap<UUID, UserPetData> userCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, ActivePetImpl> activePets = new ConcurrentHashMap<>();
    private final Set<UUID> dirtyUsers = ConcurrentHashMap.newKeySet();
    private final AtomicInteger autoSaveGeneration = new AtomicInteger(0);

    public PetManagerImpl(AetherPetsRuntime runtime) {
        this.runtime = runtime;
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
        runtime.eventLoops().primaryLoop().scheduleDelayed(() -> {
            if (autoSaveGeneration.get() != generation || !runtime.eventLoops().primaryLoop().isRunning()) {
                return;
            }
            if (!dirtyUsers.isEmpty()) {
                flushDirtyAsync();
            }
            scheduleNextAutoSave(generation);
        }, intervalMs);
    }

    public CompletableFuture<Integer> flushDirtyAsync() {
        if (dirtyUsers.isEmpty()) {
            return CompletableFuture.completedFuture(0);
        }
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        Iterator<UUID> it = dirtyUsers.iterator();
        while (it.hasNext()) {
            UUID uuid = it.next();
            if (dirtyUsers.remove(uuid)) {
                UserPetData data = userCache.get(uuid);
                if (data != null) {
                    futures.add(runtime.userStorage().save(data));
                }
            }
        }
        if (futures.isEmpty()) {
            return CompletableFuture.completedFuture(0);
        }
        int count = futures.size();
        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
            .thenApply(ignored -> count);
    }

    public CompletableFuture<UserPetData> loadUser(Player player) {
        return runtime.userStorage()
            .load(player.getUniqueId(), runtime.pluginConfig().settings().defaultPet())
            .thenApply(data -> {
                if (!player.getName().equals(data.username())) {
                    data.setUsername(player.getName());
                    dirtyUsers.add(player.getUniqueId());
                }
                userCache.put(player.getUniqueId(), data);
                return data;
            });
    }

    public void unloadUser(UUID uuid) {
        despawnPet(uuid);
        UserPetData removed = userCache.remove(uuid);
        dirtyUsers.remove(uuid);
        if (removed != null) {
            runtime.userStorage().save(removed);
        }
    }

    public void markUserDirty(UUID uuid) {
        dirtyUsers.add(uuid);
    }

    public UserPetData getOrCreateUserData(Player owner) {
        return userCache.computeIfAbsent(
            owner.getUniqueId(),
            id -> new UserPetData(id, owner.getName(), runtime.pluginConfig().settings().defaultPet(), true, null, false, false)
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
                if (runtime.pluginConfig().settings().normalizedBlacklist()
                    .contains(owner.getWorld().getName().toLowerCase(Locale.ROOT))) {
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
                ActivePetImpl pet = new ActivePetImpl(
                    runtime,
                    owner,
                    def,
                    appearance,
                    userData
                );

                activePets.put(owner.getUniqueId(), pet);
                pet.start(owner, () -> activePets.remove(owner.getUniqueId(), pet));
                future.complete(null);
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        };

        if (Bukkit.isOwnedByCurrentRegion(owner)) {
            spawnTask.run();
        } else {
            runtime.scheduler().runForEntity(owner, spawnTask, () -> future.complete(null));
        }

        return future;
    }

    @Override
    public void despawnPet(UUID ownerUuid) {
        ActivePetImpl existing = activePets.remove(ownerUuid);
        if (existing != null) {
            existing.despawn();
        }
    }

    private void despawnPetOnCurrentThread(UUID ownerUuid) {
        ActivePetImpl existing = activePets.remove(ownerUuid);
        if (existing != null) {
            existing.despawn();
        }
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

        if (Bukkit.isOwnedByCurrentRegion(owner)) {
            switchTask.run();
        } else {
            runtime.scheduler().runForEntity(owner, switchTask, () -> future.complete(false));
        }
        return future;
    }

    @Override
    public void setEnabled(Player owner, boolean enabled) {
        UserPetData data = userCache.computeIfAbsent(
            owner.getUniqueId(),
            id -> new UserPetData(id, owner.getName(), runtime.pluginConfig().settings().defaultPet(), enabled, null, false, false)
        );
        data.setEnabled(enabled);
        markUserDirty(owner.getUniqueId());

        if (enabled) {
            spawnPet(owner, data.selectedPetId());
        } else {
            despawnPet(owner.getUniqueId());
        }
    }

    @Override
    public void setNickname(Player owner, String nickname) {
        UserPetData data = userCache.computeIfAbsent(
            owner.getUniqueId(),
            id -> new UserPetData(id, owner.getName(), runtime.pluginConfig().settings().defaultPet(), true, nickname, true, false)
        );
        data.setNickname(nickname);
        data.setNicknameVisible(nickname != null && !nickname.isBlank());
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
        UserPetData data = userCache.computeIfAbsent(
            owner.getUniqueId(),
            id -> new UserPetData(id, owner.getName(), runtime.pluginConfig().settings().defaultPet(), true, null, false, random)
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

    /**
     * Spawns an ephemeral live preview pet for ANY supported {@link EntityType} without modifying
     * persisted {@link UserPetData}, optionally executing one action or a sequential {@code "all"} showcase.
     */
    public CompletableFuture<Boolean> spawnPreviewPet(
        Player owner,
        EntityType entityType,
        @Nullable String actionOrAll
    ) {
        return spawnPreviewPet(owner, entityType, false, actionOrAll);
    }

    /**
     * Spawns an ephemeral live preview pet for ANY supported {@link EntityType} (optionally as
     * a baby variant) without modifying persisted {@link UserPetData}, optionally executing one
     * action or a sequential {@code "all"} showcase.
     */
    public CompletableFuture<Boolean> spawnPreviewPet(
        Player owner,
        EntityType entityType,
        boolean baby,
        @Nullable String actionOrAll
    ) {
        if (owner == null || entityType == null || !runtime.schemaRegistry().isEntitySupported(entityType)) {
            return CompletableFuture.completedFuture(false);
        }
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        Runnable task = () -> {
            try {
                if (!owner.isOnline() || owner.isDead()) {
                    future.complete(false);
                    return;
                }
                despawnPetOnCurrentThread(owner.getUniqueId());

                String shortName = entityType.getName().getKey();
                boolean effectiveBaby = baby && com.aether.pets.appearance.EntityCapabilities.supportsBaby(entityType);
                double previewScale = previewScaleFor(entityType);
                AppearanceRegistry.AppearanceSpec spec = new AppearanceRegistry.AppearanceSpec(
                    "auto",
                    entityType.getName().toString(),
                    previewScale,
                    true,
                    false,
                    effectiveBaby,
                    true,
                    true,
                    true,
                    entityType.equals(EntityTypes.PLAYER) ? SkinSpec.mirror() : null,
                    entityType.equals(EntityTypes.ITEM_DISPLAY) ? ItemSpec.simple(Material.AMETHYST_CLUSTER) : null,
                    Map.of(),
                    Map.of()
                );

                String tagName = effectiveBaby ? "<aqua>[预览] baby " + shortName + "</aqua>" : "<aqua>[预览] " + shortName + "</aqua>";
                PetDefinition previewDef = new PetDefinition(
                    "preview:" + shortName + (effectiveBaby ? ":baby" : ""),
                    tagName,
                    "",
                    spec,
                    previewScale,
                    0.0,
                    runtime.pluginConfig().movement().shoulderOffset(),
                    true,
                    0.8f,
                    0.9f,
                    ItemSpec.simple(Material.AMETHYST_CLUSTER),
                    List.of(),
                    null
                );

                PetAppearance appearance = runtime.appearanceRegistryImpl().resolve(spec);
                UserPetData tempData = new UserPetData(owner.getUniqueId(), owner.getName(), previewDef.id(), true, null, false, false);
                ActivePetImpl pet = new ActivePetImpl(runtime, owner, previewDef, appearance, tempData);
                activePets.put(owner.getUniqueId(), pet);
                pet.start(owner, () -> activePets.remove(owner.getUniqueId(), pet));

                String targetAction = (actionOrAll == null || actionOrAll.isBlank()) ? "special" : actionOrAll;
                if (targetAction.equalsIgnoreCase("all")) {
                    List<String> sequence = buildShowcaseSequence(entityType);
                    pet.playAction(new ShowcaseAction(runtime, owner.getUniqueId(), sequence));
                } else {
                    runtime.actionRegistry().createForEntity(targetAction, entityType).ifPresent(pet::playAction);
                }
                future.complete(true);
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        };

        if (Bukkit.isOwnedByCurrentRegion(owner)) {
            task.run();
        } else {
            runtime.scheduler().runForEntity(owner, task, () -> future.complete(false));
        }
        return future;
    }

    /**
     * Exits ephemeral preview mode and restores the player's persisted pet (or despawns if disabled).
     */
    public CompletableFuture<Void> restorePersistedPet(Player owner) {
        UserPetData data = userCache.get(owner.getUniqueId());
        if (data == null || !data.enabled()) {
            despawnPet(owner.getUniqueId());
            return CompletableFuture.completedFuture(null);
        }
        return spawnPet(owner, data.selectedPetId());
    }

    private List<String> buildShowcaseSequence(EntityType entityType) {
        ActionRegistryImpl registry = (ActionRegistryImpl) runtime.actionRegistry();
        ActionRegistryImpl.EntityActionProfile profile = registry.describeForEntity(entityType);
        LinkedHashSet<String> seq = new LinkedHashSet<>();
        for (var meta : profile.exclusiveActions()) {
            seq.add(meta.id());
        }
        seq.add(profile.specialActionId());
        seq.add("wave_hello");
        seq.add("sit");
        seq.add("idle_nap");
        seq.add("petted");
        seq.add("celebrate");
        seq.add("react_rest");
        seq.add("react_alarm");
        seq.add("react_strike");
        return List.copyOf(seq);
    }

    private static double previewScaleFor(EntityType type) {
        if (type.equals(EntityTypes.ENDER_DRAGON) || type.equals(EntityTypes.GIANT)) return 0.14;
        if (type.equals(EntityTypes.GHAST) || type.equals(EntityTypes.HAPPY_GHAST)) return 0.25;
        if (type.equals(EntityTypes.WITHER)) return 0.32;
        if (type.equals(EntityTypes.WARDEN) || type.equals(EntityTypes.RAVAGER)
            || type.equals(EntityTypes.IRON_GOLEM) || type.equals(EntityTypes.CREAKING)
            || type.equals(EntityTypes.ELDER_GUARDIAN)) return 0.42;
        if (type.equals(EntityTypes.CAMEL) || type.equals(EntityTypes.CAMEL_HUSK)
            || type.equals(EntityTypes.SNIFFER)) return 0.55;
        return 0.85;
    }

    private static final class ShowcaseAction implements PetAction {

        private static final int STEP_TICKS = 45;
        private final AetherPetsRuntime runtime;
        private final UUID ownerUuid;
        private final List<String> actionIds;
        private int stepIndex = -1;
        private int stepTick = 0;
        private @Nullable PetAction currentSub;

        private ShowcaseAction(AetherPetsRuntime runtime, UUID ownerUuid, List<String> actionIds) {
            this.runtime = runtime;
            this.ownerUuid = ownerUuid;
            this.actionIds = actionIds;
        }

        @Override
        public String id() {
            return "showcase";
        }

        @Override
        public ActionCategory category() {
            return ActionCategory.EMOTE;
        }

        @Override
        public boolean suppressesBobbing() {
            return currentSub != null && currentSub.suppressesBobbing();
        }

        @Override
        public void onStart(ActionContext ctx) {
            advanceStep(ctx);
        }

        @Override
        public ActionResult tick(ActionContext ctx, int elapsedTicks) {
            if (currentSub == null) {
                return ActionResult.FINISHED;
            }
            ActionResult res = currentSub.tick(ctx, stepTick++);
            if (res == ActionResult.FINISHED || stepTick >= STEP_TICKS) {
                finishCurrentSub(ctx, StopReason.COMPLETED);
                if (!advanceStep(ctx)) {
                    return ActionResult.FINISHED;
                }
            }
            return ActionResult.RUNNING;
        }

        @Override
        public void onStop(ActionContext ctx, StopReason reason) {
            finishCurrentSub(ctx, reason);
        }

        private boolean advanceStep(ActionContext ctx) {
            ActionRegistryImpl registry = (ActionRegistryImpl) runtime.actionRegistry();
            EntityType entityType = ctx.pet().appearance().entityType();
            while (stepIndex + 1 < actionIds.size()) {
                stepIndex++;
                String nextId = actionIds.get(stepIndex);
                PetAction next = registry.createForEntityOrNull(nextId, entityType);
                if (next != null) {
                    currentSub = next;
                    stepTick = 0;
                    next.onStart(ctx);
                    int displayNum = stepIndex + 1;
                    int total = actionIds.size();
                    Player owner = Bukkit.getPlayer(ownerUuid);
                    if (owner != null && owner.isOnline()) {
                        owner.sendActionBar(Component.text(
                            "[预览动作 " + displayNum + "/" + total + "] " + nextId,
                            NamedTextColor.AQUA
                        ));
                    }
                    return true;
                }
            }
            return false;
        }

        private void finishCurrentSub(ActionContext ctx, StopReason reason) {
            if (currentSub != null) {
                currentSub.onStop(ctx, reason);
                ctx.clearTraitOverlays();
                ctx.clearEquipmentOverlays();
                ctx.restoreDefaultTargetProvider();
                currentSub = null;
            }
        }
    }

    @Override
    public void reload() {
        reloadWithReport();
    }

    public PluginConfig.ReloadReport reloadWithReport() {
        ItemSpecConverter.clearCache();
        PluginConfig.ReloadReport report = runtime.pluginConfig().reload();
        applyPostReloadUpdates();
        return report;
    }

    public CompletableFuture<PluginConfig.ReloadReport> reloadAsync() {
        return runtime.ioExecutor().supplyAsync(() -> {
            ItemSpecConverter.clearCache();
            return runtime.pluginConfig().reload();
        }).thenApply(report -> {
            applyPostReloadUpdates();
            return report;
        });
    }

    public void applyPostReloadUpdates() {
        runtime.interactionRouter().setDebounceWindowMs(runtime.pluginConfig().interaction().debounceMs());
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
        autoSaveGeneration.incrementAndGet();
        for (ActivePetImpl pet : List.copyOf(activePets.values())) {
            pet.despawn();
        }
        activePets.clear();
        try {
            flushDirtyAsync().orTimeout(10, TimeUnit.SECONDS).join();
        } catch (Exception ignored) {
            // Best-effort flush on shutdown; avoid stalling indefinitely on unreachable SQL servers
        }
        userCache.clear();
    }
}
