package com.aether.pets.pet;

import com.aether.pets.action.ActionContextImpl;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.action.ActionRenderSmoother;
import com.aether.pets.action.ActionStateMachineImpl;
import com.aether.pets.action.script.ActionTriggerConfig;
import com.aether.pets.action.script.CompiledActionPool;
import com.aether.pets.api.action.ActionStateMachine;
import com.aether.pets.api.action.PetAction;
import com.aether.item.GuiItemSpec;
import com.aether.pets.api.appearance.PetAppearance;
import com.aether.hook.skin.SkinSource;
import com.aether.pets.api.event.PetDespawnEvent;
import com.aether.pets.api.math.Rotation;
import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.navigation.PetNavigator;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.appearance.ArmorStandAppearance;
import com.aether.pets.appearance.DisplayAppearance;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.pets.appearance.PlayerAppearance;
import com.aether.pets.config.MainConfig;
import com.aether.config.paper.MessageBundle;
import com.aether.text.placeholder.CompiledPlaceholderTemplate;
import com.aether.text.placeholder.ExternalPlaceholderBackend;
import com.aether.text.placeholder.PlaceholderEvalScope;
import com.aether.pets.interaction.DefaultInteractionHandlers;
import com.aether.pets.navigation.FloatingNavigatorImpl;
import com.aether.pets.navigation.ShoulderOffsetFormation;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.pets.packet.VirtualEntityGroup;
import com.aether.pets.reaction.OwnerReactionController;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.pets.runtime.OwnerStateBuffer;
import com.aether.loop.ShardedEventLoop;
import com.aether.pets.runtime.VoxelPassabilityMask;
import com.aether.packet.SpatialViewerTracker;
import com.aether.packet.WorldSpatialGrid;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runtime instance of a floating virtual pet integrating triple-buffered owner sensing,
 * right-click persistent equipment, native Paper {@code PlayerProfile} skin refreshes,
 * and species-polymorphic owner reaction triggers on its assigned {@link ShardedEventLoop} shard.
 */
public final class ActivePetImpl implements ActivePet {

    private final AetherPetsRuntime runtime;
    private final ShardedEventLoop eventLoop;
    private final UUID ownerUuid;
    private final PetDefinition definition;
    private final PetAppearance appearance;
    private final VirtualEntityGroup entityGroup;
    private final FloatingNavigatorImpl navigator;
    private final ActionContextImpl actionContext;
    private final ActionStateMachineImpl actionMachine;
    private final OwnerReactionController reactionController;
    private final OwnerStateBuffer stateBuffer = new OwnerStateBuffer();
    private final ActionRenderSmoother renderSmoother = new ActionRenderSmoother();
    private final double[] renderScratch = new double[3];
    private final double[] actionOffsetScratch = new double[3];

    private final AtomicBoolean spawned = new AtomicBoolean(false);
    private volatile World world;
    private volatile UUID worldId;
    private volatile double renderX;
    private volatile double renderY;
    private volatile double renderZ;
    private volatile float renderYaw;
    private volatile float renderPitch;
    private volatile @Nullable OwnerStateBuffer.OwnerState latestReaderState;
    private volatile @Nullable ScheduledTask snapshotTask;

    // Region-thread cached voxel mask metadata (zero-alloc)
    private @Nullable UUID cachedMaskWorldId;
    private int cachedMaskBaseX = Integer.MIN_VALUE;
    private int cachedMaskBaseY = Integer.MIN_VALUE;
    private int cachedMaskBaseZ = Integer.MIN_VALUE;
    private int cachedMask27 = VoxelPassabilityMask.ALL_PASSABLE_MASK;
    private int maskSampleCooldown;

    // EventLoop-exclusive simulation state
    private boolean ownerHidden;
    private long tickCounter;
    private long lastViewerTopologyVersion = -1L;
    private double lastViewerCheckX;
    private double lastViewerCheckY;
    private double lastViewerCheckZ;
    private float lastSentArmorStandHeadPitch = Float.NaN;
    private int lastIdleAttemptTick;
    private final int phaseSeed;
    private CompiledActionPool.BoundPool boundIdlePool = CompiledActionPool.BoundPool.EMPTY;
    private long boundIdleTriggerRev = -1L;
    private long boundIdleRegistryRev = -1L;

    // Compiled nametag placeholder state (evaluated strictly on owner's entity thread!)
    private final CompiledPlaceholderTemplate compiledDisplayName;
    private volatile @Nullable String cachedNametagFormatRaw;
    private volatile CompiledPlaceholderTemplate compiledNametagFormat = CompiledPlaceholderTemplate.EMPTY;
    private volatile @Nullable String currentNickname;
    private volatile boolean currentNametagVisible;
    private volatile String cachedOwnerName = "";
    private volatile @Nullable String[] lastDisplayExtVals;
    private volatile @Nullable String[] lastFormatExtVals;
    private volatile @Nullable Component ownerThreadRenderedNametag;
    private int nametagExtRefreshCooldown;

    public ActivePetImpl(
        AetherPetsRuntime runtime,
        Player owner,
        PetDefinition definition,
        PetAppearance appearance,
        UserPetData userData
    ) {
        this.runtime = runtime;
        this.ownerUuid = owner.getUniqueId();
        this.cachedOwnerName = owner.getName();
        this.eventLoop = runtime.eventLoops().assignShard(ownerUuid);
        this.definition = definition;
        this.compiledDisplayName = CompiledPlaceholderTemplate.compile(
            MessageBundle.normalizePlaceholders(definition.displayName(), net.kyori.adventure.text.minimessage.tag.resolver.TagResolver.empty())
        );
        this.appearance = appearance;

        MainConfig.MovementSettings moveCfg = runtime.pluginConfig().movement();
        MainConfig.PerformanceSettings perfCfg = runtime.pluginConfig().performance();

        this.world = owner.getWorld();
        this.worldId = this.world.getUID();
        Location loc = owner.getLocation();
        double petEyeHeight = appearance.eyeHeight() * appearance.scale();
        double startY = Math.max(
            loc.getY() + 0.1,
            loc.getY() + owner.getEyeHeight() + definition.heightOffset() + 0.15 - petEyeHeight
        );
        Vec3 initialSafe = findInitialSpawnPoint(this.world, loc.getX(), startY, loc.getZ(), loc.getYaw());
        double startX = initialSafe.x();
        startY = initialSafe.y();
        double startZ = initialSafe.z();
        this.renderX = startX;
        this.renderY = startY;
        this.renderZ = startZ;

        this.entityGroup = new VirtualEntityGroup(
            runtime.idAllocator(),
            runtime.schemaRegistry(),
            runtime.packetDispatcher(),
            appearance.entityType(),
            perfCfg
        );
        this.phaseSeed = entityGroup.primary().entityId() & 0xFF;

        MainConfig.FollowMode followMode = moveCfg.followMode();
        if (definition.followModeOverride() != null && !definition.followModeOverride().isBlank()) {
            try {
                followMode = MainConfig.FollowMode.valueOf(
                    definition.followModeOverride().trim().toUpperCase(Locale.ROOT).replace('-', '_')
                );
            } catch (IllegalArgumentException ignored) {
            }
        }
        double comfortRadius = definition.comfortRadiusOverride() != null
            ? definition.comfortRadiusOverride()
            : moveCfg.comfortRadius();
        double stopRadius = definition.stopRadiusOverride() != null
            ? definition.stopRadiusOverride()
            : moveCfg.stopRadius();
        double personalRadius = definition.personalRadiusOverride() != null
            ? definition.personalRadiusOverride()
            : moveCfg.personalRadius();
        double bobbingAmp = definition.bobbingAmplitudeOverride() != null
            ? definition.bobbingAmplitudeOverride()
            : moveCfg.bobbingAmplitude();
        double bobbingFreq = definition.bobbingFrequencyOverride() != null
            ? definition.bobbingFrequencyOverride()
            : moveCfg.bobbingFrequency();

        this.navigator = new FloatingNavigatorImpl(
            new Vec3(startX, startY, startZ),
            new ShoulderOffsetFormation(definition.shoulderOffset() != null ? definition.shoulderOffset() : moveCfg.shoulderOffset()),
            followMode,
            comfortRadius,
            stopRadius,
            moveCfg.springStiffness(),
            moveCfg.springDamping(),
            moveCfg.maxSpeed(),
            bobbingAmp,
            bobbingFreq,
            moveCfg.teleportDistance(),
            moveCfg.avoidanceStrength(),
            personalRadius,
            moveCfg.idleDelayTicks()
        );

        this.actionContext = new ActionContextImpl(this, entityGroup, true, runtime.viewerTracker().grid());
        this.actionMachine = new ActionStateMachineImpl(
            actionContext,
            true,
            this::runOnOwnerThread,
            eventLoop::execute,
            eventLoop::inEventLoop
        );
        this.reactionController = new OwnerReactionController(
            runtime.actionRegistry(),
            actionMachine,
            appearance.entityType()
        );

        initializeVirtualEntity(owner, userData);
    }

    private void initializeVirtualEntity(Player owner, UserPetData userData) {
        var primary = entityGroup.primary();
        if (appearance instanceof PlayerAppearance playerApp) {
            primary.setPlayerProfile(playerApp.buildUserProfile(primary.uuid(), owner, runtime.skinService()));
        }

        appearance.applyInitialState(primary.metadata(), owner);
        primary.setAttribute(Attributes.SCALE, appearance.scale());

        applyTemplateAndUserEquipment(owner, userData);

        primary.resetPositionTracking(renderX, renderY, renderZ, 0.0f, 0.0f);
        this.currentNickname = userData.nickname();
        this.currentNametagVisible = userData.nicknameVisible();
        sampleNametagPlaceholdersOnOwnerThread(owner, true);
        applyNametagConfig(userData.nickname(), userData.nicknameVisible());

        MainConfig.HitboxMode mode = runtime.pluginConfig().interaction().hitboxMode();
        if (definition.interactable() && mode == MainConfig.HitboxMode.INTERACTION_ENTITY) {
            entityGroup.configureHitbox(true, definition.hitboxWidth(), definition.hitboxHeight());
        } else {
            entityGroup.configureHitbox(false, 0f, 0f);
        }
    }

    private void applyTemplateAndUserEquipment(Player owner, UserPetData userData) {
        var primary = entityGroup.primary();
        for (Map.Entry<EquipmentSlot, GuiItemSpec> entry : appearance.equipment().entrySet()) {
            primary.setEquipment(entry.getKey(), AetherPetsRuntime.ITEM_FACTORY.toPacket(entry.getValue(), owner));
        }

        if (userData == null) {
            return;
        }
        Map<String, String> scoped = userData.customEquipmentForPet(definition.id());
        if (scoped.isEmpty()) {
            return;
        }
        for (Map.Entry<String, String> entry : scoped.entrySet()) {
            ItemStack item = DefaultInteractionHandlers.deserializeItem(entry.getValue());
            if (item == null || EntityCapabilities.isAir(item.getType())) {
                continue;
            }
            if (EntityCapabilities.supportsItemDisplaySwap(appearance.entityType())) {
                primary.metadata().set(
                    MetadataSchemaRegistry.ITEM_DISPLAY_ITEM,
                    EntityDataTypes.ITEMSTACK,
                    SpigotConversionUtil.fromBukkitItemStack(item)
                );
                continue;
            }
            try {
                EquipmentSlot slot = EquipmentSlot.valueOf(entry.getKey());
                if (EntityCapabilities.resolveTargetSlot(appearance.entityType(), item.getType()).isPresent()) {
                    primary.setEquipment(slot, SpigotConversionUtil.fromBukkitItemStack(item));
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private static Vec3 findInitialSpawnPoint(World world, double ownerX, double targetY, double ownerZ, float yaw) {
        double yawRad = Math.toRadians(yaw);
        double cos = com.aether.common.math.FastTrig.cos(yawRad);
        double sin = com.aether.common.math.FastTrig.sin(yawRad);
        int by = (int) Math.floor(targetY);

        double rightX = ownerX - cos * 1.4;
        double rightZ = ownerZ - sin * 1.4;
        if (world.getBlockAt((int) Math.floor(rightX), by, (int) Math.floor(rightZ)).isPassable()) {
            return new Vec3(rightX, targetY, rightZ);
        }

        double leftX = ownerX + cos * 1.4;
        double leftZ = ownerZ + sin * 1.4;
        if (world.getBlockAt((int) Math.floor(leftX), by, (int) Math.floor(leftZ)).isPassable()) {
            return new Vec3(leftX, targetY, leftZ);
        }
        return new Vec3(ownerX, targetY, ownerZ);
    }

    public void start(Player owner, Runnable onRetired) {
        if (!spawned.compareAndSet(false, true)) {
            return;
        }

        sampleOwnerState(owner, true);

        if (definition.interactable()) {
            runtime.interactionRouter().registerEntity(entityGroup.primary().entityId(), this);
            if (entityGroup.hitbox() != null) {
                runtime.interactionRouter().registerEntity(entityGroup.hitbox().entityId(), this);
            }
        }

        // Resolve async named/URL skin textures off-thread without delaying initial pet spawn
        if (appearance instanceof PlayerAppearance playerApp && playerApp.skin() instanceof SkinSource.Named named) {
            if (runtime.skinService().getCachedNamed(named.identifier()).isEmpty()) {
                runtime.skinService().resolveByNameAsync(named.identifier()).thenAccept(resolvedOpt ->
                    resolvedOpt.ifPresent(resolved -> eventLoop.execute(() -> {
                        if (spawned.get()) {
                            UserProfile nextProfile = com.aether.packet.PacketSkinBridge.buildUserProfile(
                                entityGroup.primary().uuid(),
                                resolved
                            );
                            entityGroup.refreshPlayerProfile(nextProfile);
                        }
                    }))
                );
            }
        }

        eventLoop.execute(() -> {
            if (!spawned.get()) {
                return;
            }
            this.latestReaderState = stateBuffer.acquireLatest();
            if (definition.defaultAction() != null) {
                runtime.actionRegistry().createForEntity(definition.defaultAction(), appearance.entityType())
                    .ifPresent(actionMachine::play);
            }
            refreshViewersAsync(true);
        });
        eventLoop.registerTickable(ownerUuid, this::tickOnEventLoop);

        long samplePeriod = Math.max(1L, runtime.pluginConfig().performance().snapshotIntervalTicks());
        this.snapshotTask = runtime.scheduler().runForEntityTimer(
            owner,
            task -> {
                boolean deadStop = owner.isDead() && runtime.pluginConfig().settings().despawnOnDeath();
                if (!spawned.get() || !owner.isOnline() || deadStop) {
                    despawn();
                    onRetired.run();
                    return;
                }
                sampleOwnerState(owner, false);
            },
            () -> {
                despawn();
                onRetired.run();
            },
            1L,
            samplePeriod
        );
    }

    public void refreshMirrorSkinAsync() {
        if (!(appearance instanceof PlayerAppearance playerApp) || !(playerApp.skin() instanceof SkinSource.Mirror)) {
            return;
        }
        Player owner = owner();
        if (owner == null || !spawned.get()) {
            return;
        }
        runtime.ioExecutor().execute(() -> {
            if (!spawned.get()) {
                return;
            }
            runtime.skinService().resolveMirror(owner).ifPresent(resolved ->
                eventLoop.execute(() -> {
                    if (spawned.get()) {
                        UserProfile nextProfile = com.aether.packet.PacketSkinBridge.buildUserProfile(
                            entityGroup.primary().uuid(),
                            resolved
                        );
                        entityGroup.refreshPlayerProfile(nextProfile);
                    }
                })
            );
        });
    }

    public void emitOwnerPulse(int pulseBit) {
        if (spawned.get()) {
            stateBuffer.emitPulse(pulseBit);
        }
    }

    private void sampleOwnerState(Player owner, boolean forceMask) {
        Location loc = owner.getLocation(stateBuffer.reusableLocation());
        World currentWorld = loc.getWorld();
        if (currentWorld == null) {
            return;
        }
        UUID currentWorldId = currentWorld.getUID();
        String worldName = currentWorld.getName();

        var settingsCfg = runtime.pluginConfig().settings();
        var visCfg = runtime.pluginConfig().visibility();
        boolean hidden = (visCfg.hideWhenInvisible() && owner.isInvisible())
            || (visCfg.hideWhenVanished() && isVanished(owner))
            || visCfg.isGameModeHidden(owner.getGameMode())
            || (visCfg.hideInCombat() && runtime.petManagerImpl().isInCombat(ownerUuid, visCfg.combatHideSeconds()))
            || !settingsCfg.isWorldAllowed(worldName);

        int stateFlags = 0;
        if (owner.isSneaking()) stateFlags |= OwnerStateBuffer.FLAG_SNEAKING;
        if (owner.isSprinting()) stateFlags |= OwnerStateBuffer.FLAG_SPRINTING;
        if (owner.isSwimming()) stateFlags |= OwnerStateBuffer.FLAG_SWIMMING;
        if (owner.isGliding()) stateFlags |= OwnerStateBuffer.FLAG_GLIDING;
        if (owner.isSleeping()) stateFlags |= OwnerStateBuffer.FLAG_SLEEPING;
        if (owner.isHandRaised()) stateFlags |= OwnerStateBuffer.FLAG_HAND_RAISED;
        if (owner.isInsideVehicle()) stateFlags |= OwnerStateBuffer.FLAG_RIDING;
        if (!owner.isOnGround()) stateFlags |= OwnerStateBuffer.FLAG_AIRBORNE;

        int petBx = (int) Math.floor(renderX);
        int petBy = (int) Math.floor(renderY);
        int petBz = (int) Math.floor(renderZ);

        boolean needResample = forceMask
            || !currentWorldId.equals(cachedMaskWorldId)
            || petBx != cachedMaskBaseX
            || petBy != cachedMaskBaseY
            || petBz != cachedMaskBaseZ
            || maskSampleCooldown <= 0;

        if (needResample) {
            cachedMask27 = VoxelPassabilityMask.sampleMask27(currentWorld, petBx, petBy, petBz);
            cachedMaskWorldId = currentWorldId;
            cachedMaskBaseX = petBx;
            cachedMaskBaseY = petBy;
            cachedMaskBaseZ = petBz;
            maskSampleCooldown = 10;
        } else {
            maskSampleCooldown--;
        }

        OwnerStateBuffer.OwnerState slot = stateBuffer.beginWrite();
        slot.world = currentWorld;
        slot.worldId = currentWorldId;
        slot.eyeX = loc.getX();
        slot.eyeY = loc.getY() + owner.getEyeHeight();
        slot.eyeZ = loc.getZ();
        slot.yaw = loc.getYaw();
        slot.pitch = loc.getPitch();
        slot.hidden = hidden;
        slot.alive = owner.isOnline() && !owner.isDead();
        slot.stateFlags = stateFlags;
        slot.maskBaseX = cachedMaskBaseX;
        slot.maskBaseY = cachedMaskBaseY;
        slot.maskBaseZ = cachedMaskBaseZ;
        slot.mask27 = cachedMask27;
        stateBuffer.commitWrite();

        // Periodically refresh dynamic external PAPI nametag placeholders strictly on owner's entity thread
        // and only when visible & viewed, skipping MiniMessage deserialization when values are unchanged.
        if (currentNametagVisible && !hidden) {
            if (nametagExtRefreshCooldown <= 0) {
                long snapPeriod = Math.max(1L, runtime.pluginConfig().performance().snapshotIntervalTicks());
                nametagExtRefreshCooldown = (int) Math.max(1L, 20L / snapPeriod);
                if (!entityGroup.viewerSnapshot().isEmpty() && sampleNametagPlaceholdersOnOwnerThread(owner, false)) {
                    String nick = this.currentNickname;
                    boolean vis = this.currentNametagVisible;
                    eventLoop.execute(() -> {
                        if (spawned.get()) {
                            applyNametagConfig(nick, vis);
                        }
                    });
                }
            } else {
                nametagExtRefreshCooldown--;
            }
        }
    }

    private void tickOnEventLoop() {
        OwnerStateBuffer.OwnerState state = stateBuffer.acquireLatest();
        this.latestReaderState = state;
        int pulses = stateBuffer.drainPulses();
        if (!spawned.get() || state == null || !state.alive) {
            return;
        }

        tickCounter++;

        boolean shouldHide = state.hidden;
        if (shouldHide != ownerHidden) {
            ownerHidden = shouldHide;
            if (ownerHidden) {
                entityGroup.destroyAll();
            } else {
                refreshViewersAsync(true);
            }
        }
        if (ownerHidden) {
            return;
        }

        var cfg = runtime.pluginConfig();
        MainConfig.GeneralSettings genCfg = cfg.settings();
        MainConfig.PerformanceSettings perfCfg = cfg.performance();

        if (!navigator.tickAsync(this, state, actionMachine.isBlockingMovement())) {
            return;
        }

        World nextWorld = navigator.lastWorld();
        if (nextWorld == null) {
            return;
        }
        boolean worldChanged = !nextWorld.getUID().equals(this.worldId);
        if (worldChanged) {
            this.world = nextWorld;
            this.worldId = nextWorld.getUID();
            entityGroup.destroyAll();
        }

        ActionTriggerConfig triggers = cfg.triggers();

        // Universal owner pose, impulse, and gesture reactions
        reactionController.tick(state, pulses, triggers);

        ActionTriggerConfig.IdleSettings idleCfg = triggers.idle();
        boolean hasActiveAction = actionMachine.hasAnyActiveAction();
        if (!hasActiveAction
            && idleCfg.enabled()
            && navigator.getOwnerStationaryTicks() >= idleCfg.delayTicks()
            && (tickCounter - lastIdleAttemptTick) >= idleCfg.attemptIntervalTicks()) {
            lastIdleAttemptTick = (int) tickCounter;
            if (idleCfg.chance() >= 1.0 || ThreadLocalRandom.current().nextDouble() < idleCfg.chance()) {
                ActionRegistryImpl actionReg = runtime.actionRegistryImpl();
                if (triggers.revision() != boundIdleTriggerRev || actionReg.revision() != boundIdleRegistryRev) {
                    CompiledActionPool sourcePool = !definition.idleActions().isEmpty()
                        ? CompiledActionPool.parse(definition.idleActions())
                        : idleCfg.defaultPool();
                    boundIdlePool = sourcePool.bind(actionReg, appearance.entityType());
                    boundIdleTriggerRev = triggers.revision();
                    boundIdleRegistryRev = actionReg.revision();
                }
                PetAction idleAction = boundIdlePool.createRandom();
                if (idleAction != null) {
                    actionMachine.play(idleAction);
                }
                hasActiveAction = actionMachine.hasAnyActiveAction();
            }
        }

        actionMachine.tick();

        float baseYaw = navigator.locomotion().yaw();
        actionContext.resolveWorldOffset(baseYaw, actionOffsetScratch);
        boolean hardTeleport = worldChanged || navigator.lastTeleported();
        if (hardTeleport) {
            renderSmoother.reset();
        }
        renderSmoother.update(
            actionMachine.currentActionDirect(),
            actionOffsetScratch[0],
            actionOffsetScratch[1],
            actionOffsetScratch[2],
            actionContext.frameYawOffset(),
            actionContext.framePitchOffset()
        );

        navigator.locomotion().computeRenderPosition(
            tickCounter,
            phaseSeed,
            renderSmoother.x(),
            renderSmoother.y(),
            renderSmoother.z(),
            actionMachine.isSuppressingBobbing(),
            renderScratch
        );
        double nextX = renderScratch[0];
        double nextY = renderScratch[1];
        double nextZ = renderScratch[2];
        float finalYaw = Rotation.normalizeAngle(baseYaw + renderSmoother.yaw());
        float finalPitch = Math.max(-60.0f, Math.min(60.0f, navigator.locomotion().pitch() + renderSmoother.pitch()));
        float packetYaw = appearance.entityType().equals(EntityTypes.ENDER_DRAGON)
            ? Rotation.normalizeAngle(finalYaw + 180.0f)
            : finalYaw;

        if (appearance.supportsArmorStandRig() && !actionContext.isHeadLimbOverridden()) {
            if (Float.isNaN(lastSentArmorStandHeadPitch) || Math.abs(finalPitch - lastSentArmorStandHeadPitch) >= 1.5f) {
                entityGroup.primary().metadata().setArmorStandHeadRotation(finalPitch, 0.0f, 0.0f);
                lastSentArmorStandHeadPitch = finalPitch;
            }
        } else {
            lastSentArmorStandHeadPitch = Float.NaN;
        }

        this.renderX = nextX;
        this.renderY = nextY;
        this.renderZ = nextZ;
        this.renderYaw = finalYaw;
        this.renderPitch = finalPitch;

        if (hardTeleport) {
            entityGroup.teleportAll(nextX, nextY, nextZ, packetYaw, finalPitch);
            refreshViewersAsync(true);
        } else if (tickCounter % perfCfg.viewerRefreshIntervalTicks() == 0) {
            refreshViewersAsync(false);
        }

        boolean activeAfterTick = actionMachine.hasAnyActiveAction();
        boolean hasDirty = entityGroup.hasPendingDirty();
        boolean isIdleStationary = navigator.isOwnerStationary()
            && !hasActiveAction
            && !activeAfterTick
            && !renderSmoother.isRecovering()
            && !hasDirty
            && navigator.locomotion().velocityLengthSquared() < 1.0e-4;

        if (hasDirty || !isIdleStationary || (tickCounter % perfCfg.lodIdleIntervalTicks() == 0)) {
            entityGroup.syncPositionAndDirty(nextX, nextY, nextZ, packetYaw, finalPitch);
        }
        actionContext.flushEffects(nextX, nextY, nextZ, finalYaw);
    }

    private void refreshViewersAsync(boolean force) {
        if (ownerHidden || !spawned.get()) {
            return;
        }

        long currentTopology = runtime.viewerTracker().grid().topologyVersion();
        double dx = renderX - lastViewerCheckX;
        double dy = renderY - lastViewerCheckY;
        double dz = renderZ - lastViewerCheckZ;
        if (!force && currentTopology == lastViewerTopologyVersion && (dx * dx + dy * dy + dz * dz) < 1.0) {
            return;
        }

        lastViewerTopologyVersion = currentTopology;
        lastViewerCheckX = renderX;
        lastViewerCheckY = renderY;
        lastViewerCheckZ = renderZ;

        SpatialViewerTracker.AsyncViewerDiff diff = runtime.viewerTracker().computeViewerDiffAsync(
            worldId,
            renderX,
            renderY,
            renderZ,
            runtime.pluginConfig().performance().viewDistance(),
            entityGroup.viewerKeysView()
        );

        for (UUID removedId : diff.removed()) {
            entityGroup.removeViewer(removedId);
        }
        for (WorldSpatialGrid.ViewerEntry added : diff.added()) {
            entityGroup.addViewer(
                added.uuid(),
                added.user(),
                renderX,
                renderY,
                renderZ,
                renderYaw,
                renderPitch,
                delayTask -> eventLoop.scheduleDelayedMillis(delayTask, 1000L)
            );
        }
    }

    public void runOnOwnerThread(Runnable task) {
        Player owner = owner();
        if (owner == null || Bukkit.getServer() == null || Bukkit.isOwnedByCurrentRegion(owner)) {
            task.run();
        } else if (runtime.plugin().isEnabled()) {
            runtime.scheduler().runForEntity(owner, task, null);
        }
    }

    private static boolean isVanished(Player owner) {
        if (!owner.hasMetadata("vanished")) {
            return false;
        }
        for (var mv : owner.getMetadata("vanished")) {
            if (mv.asBoolean()) {
                return true;
            }
        }
        return false;
    }

    public com.aether.pets.action.script.ActionTriggerConfig.GlobalSettings globalSettings() {
        return runtime.pluginConfig().triggers().global();
    }

    public MainConfig.VisualSettings visualSettings() {
        return runtime.pluginConfig().visual();
    }

    public @Nullable OwnerStateBuffer.OwnerState latestOwnerState() {
        return latestReaderState;
    }

    public UUID worldId() {
        return worldId;
    }

    public double renderX() {
        return renderX;
    }

    public double renderY() {
        return renderY;
    }

    public double renderZ() {
        return renderZ;
    }

    @Override
    public UUID ownerUuid() {
        return ownerUuid;
    }

    @Override
    public @Nullable Player owner() {
        return Bukkit.getPlayer(ownerUuid);
    }

    @Override
    public PetDefinition definition() {
        return definition;
    }

    @Override
    public PetAppearance appearance() {
        return appearance;
    }

    @Override
    public World world() {
        return world;
    }

    @Override
    public Vec3 physicsPosition() {
        return navigator.locomotion().physicsPosition();
    }

    @Override
    public Vec3 renderPosition() {
        return new Vec3(renderX, renderY, renderZ);
    }

    @Override
    public Rotation rotation() {
        return new Rotation(renderYaw, renderPitch);
    }

    @Override
    public boolean isSpawned() {
        return spawned.get();
    }

    @Override
    public int primaryEntityId() {
        return entityGroup.primary().entityId();
    }

    @Override
    public @Nullable Integer hitboxEntityId() {
        return entityGroup.hitbox() != null ? entityGroup.hitbox().entityId() : null;
    }

    @Override
    public Set<UUID> viewers() {
        return entityGroup.viewerSnapshot();
    }

    @Override
    public PetNavigator navigator() {
        return navigator;
    }

    @Override
    public ActionStateMachine actionMachine() {
        return actionMachine;
    }

    @Override
    public void setNickname(@Nullable String nickname, boolean visible) {
        this.currentNickname = nickname;
        this.currentNametagVisible = visible;
        this.ownerThreadRenderedNametag = null;
        if (eventLoop.isRunning() && !eventLoop.inEventLoop()) {
            eventLoop.execute(() -> applyNametagConfig(nickname, visible));
        } else {
            applyNametagConfig(nickname, visible);
        }
    }

    @Override
    public void setCustomEquipment(EquipmentSlot slot, @Nullable ItemStack item) {
        if (!spawned.get()) {
            return;
        }
        com.github.retrooper.packetevents.protocol.item.ItemStack peItem =
            item != null && !EntityCapabilities.isAir(item.getType())
                ? SpigotConversionUtil.fromBukkitItemStack(item)
                : com.github.retrooper.packetevents.protocol.item.ItemStack.EMPTY;

        eventLoop.execute(() -> {
            if (!spawned.get()) {
                return;
            }
            if (appearance.entityType().equals(EntityTypes.ITEM_DISPLAY)) {
                entityGroup.primary().metadata().set(
                    MetadataSchemaRegistry.ITEM_DISPLAY_ITEM,
                    EntityDataTypes.ITEMSTACK,
                    peItem
                );
            } else if (slot != null) {
                entityGroup.primary().setEquipment(slot, peItem);
            }
        });
    }

    @Override
    public void clearCustomEquipment() {
        if (!spawned.get()) {
            return;
        }
        Player owner = owner();
        eventLoop.execute(() -> {
            if (!spawned.get()) {
                return;
            }
            var primary = entityGroup.primary();
            if (appearance instanceof DisplayAppearance displayApp
                && appearance.entityType().equals(EntityTypes.ITEM_DISPLAY)) {
                primary.metadata().set(
                    MetadataSchemaRegistry.ITEM_DISPLAY_ITEM,
                    EntityDataTypes.ITEMSTACK,
                    AetherPetsRuntime.ITEM_FACTORY.toPacket(displayApp.displayItem(), owner)
                );
                return;
            }
            primary.clearEquipment();
            for (Map.Entry<EquipmentSlot, GuiItemSpec> entry : appearance.equipment().entrySet()) {
                primary.setEquipment(entry.getKey(), AetherPetsRuntime.ITEM_FACTORY.toPacket(entry.getValue(), owner));
            }
        });
    }

    private CompiledPlaceholderTemplate ensureCompiledNametagFormat(MainConfig.NametagSettings style) {
        String rawFmt = style.format();
        if (!Objects.equals(rawFmt, this.cachedNametagFormatRaw)) {
            this.compiledNametagFormat = CompiledPlaceholderTemplate.compile(
                MessageBundle.normalizePlaceholders(rawFmt, net.kyori.adventure.text.minimessage.tag.resolver.TagResolver.empty())
            );
            this.cachedNametagFormatRaw = rawFmt;
            this.lastFormatExtVals = null;
            this.ownerThreadRenderedNametag = null;
        }
        return this.compiledNametagFormat;
    }

    private boolean sampleNametagPlaceholdersOnOwnerThread(Player owner, boolean force) {
        this.cachedOwnerName = owner.getName();
        MainConfig.NametagSettings style = runtime.pluginConfig().nametag();
        CompiledPlaceholderTemplate formatTpl = ensureCompiledNametagFormat(style);
        if (compiledDisplayName.isStatic() && formatTpl.isStatic()) {
            return false;
        }
        ExternalPlaceholderBackend extBackend = runtime.pluginConfig().hooks().parseExternalPlaceholders()
            ? runtime.messageService().externalPlaceholderBackend()
            : null;
        if (extBackend == null || !extBackend.isAvailable()) {
            return false;
        }
        try (PlaceholderEvalScope ignored = PlaceholderEvalScope.open()) {
            String[] nextDisp = !compiledDisplayName.isStatic()
                ? compiledDisplayName.evaluateTokenValues(extBackend, owner, owner)
                : null;
            String[] nextFmt = !formatTpl.isStatic()
                ? formatTpl.evaluateTokenValues(extBackend, owner, owner)
                : null;
            boolean changed = force
                || !CompiledPlaceholderTemplate.valuesEqual(this.lastDisplayExtVals, nextDisp)
                || !CompiledPlaceholderTemplate.valuesEqual(this.lastFormatExtVals, nextFmt);
            if (!changed) {
                return false;
            }
            this.lastDisplayExtVals = nextDisp;
            this.lastFormatExtVals = nextFmt;
            if (compiledDisplayName.hasNativePapiTags() || formatTpl.hasNativePapiTags()) {
                this.ownerThreadRenderedNametag = buildNametagComponent(
                    style, formatTpl, this.currentNickname, this.cachedOwnerName, extBackend, owner, nextDisp, nextFmt
                );
            } else {
                this.ownerThreadRenderedNametag = null;
            }
            return true;
        }
    }

    private void applyNametagConfig(@Nullable String nickname, boolean visible) {
        MainConfig.NametagSettings style = runtime.pluginConfig().nametag();
        if (!visible) {
            entityGroup.configureNametag(null, 0.0f, 1.0f, style);
            return;
        }
        CompiledPlaceholderTemplate formatTpl = ensureCompiledNametagFormat(style);
        Component preRendered = this.ownerThreadRenderedNametag;
        Component component;
        if (preRendered != null) {
            component = preRendered;
        } else {
            ExternalPlaceholderBackend extBackend = runtime.pluginConfig().hooks().parseExternalPlaceholders()
                ? runtime.messageService().externalPlaceholderBackend()
                : null;
            // Strictly uses pre-evaluated String[] snapshots from owner's entity thread (never calls PAPI on EventLoop!)
            component = buildNametagComponent(
                style, formatTpl, nickname, this.cachedOwnerName, extBackend, null,
                this.lastDisplayExtVals, this.lastFormatExtVals
            );
        }
        float yOffset = definition.nametagYOffsetOverride() != null
            ? definition.nametagYOffsetOverride()
            : ((appearance instanceof ArmorStandAppearance as && as.isMarker())
                ? style.markerYOffset()
                : style.yOffset());
        float tagScale = (float) Math.max(style.minScale(), appearance.scale() + style.scaleBonus());
        entityGroup.configureNametag(component, yOffset, tagScale, style);
    }

    private Component buildNametagComponent(
        MainConfig.NametagSettings style,
        CompiledPlaceholderTemplate formatTpl,
        @Nullable String nickname,
        String ownerName,
        @Nullable ExternalPlaceholderBackend extBackend,
        @Nullable Player ownerForNativeTags,
        @Nullable String[] dispVals,
        @Nullable String[] fmtVals
    ) {
        var mm = net.kyori.adventure.text.minimessage.MiniMessage.miniMessage();
        Component petDisplay = (extBackend != null && dispVals != null && !compiledDisplayName.isStatic())
            ? compiledDisplayName.renderComponentFromValues(dispVals, extBackend, ownerForNativeTags, ownerForNativeTags, mm)
            : runtime.messageService().deserialize(definition.displayName());
        boolean allowMini = runtime.pluginConfig().nickname().allowMiniMessage();
        boolean hasCustomNick = nickname != null && !nickname.isBlank();

        if (!hasCustomNick && !style.applyFormatWithoutNickname()) {
            return petDisplay;
        }
        var nickResolver = hasCustomNick
            ? (allowMini ? MessageBundle.parsed("nickname", nickname) : MessageBundle.unparsed("nickname", nickname))
            : MessageBundle.component("nickname", petDisplay);
        var localResolvers = net.kyori.adventure.text.minimessage.tag.resolver.TagResolver.resolver(
            nickResolver,
            MessageBundle.unparsed("owner", ownerName),
            MessageBundle.component("pet", petDisplay),
            MessageBundle.unparsed("pet_id", definition.id())
        );
        if (extBackend != null && fmtVals != null && !formatTpl.isStatic()) {
            return formatTpl.renderComponentFromValues(fmtVals, extBackend, ownerForNativeTags, ownerForNativeTags, mm, localResolvers);
        }
        return runtime.messageService().deserialize(style.format(), localResolvers);
    }

    @Override
    public boolean playAction(PetAction action) {
        if (!spawned.get() || action == null) {
            return false;
        }
        return actionMachine.play(action);
    }

    @Override
    public boolean stopAction(String actionId) {
        if (!spawned.get() || actionId == null) {
            return false;
        }
        boolean hasMatch = actionMachine.getCurrentAction()
            .map(a -> a.id().equalsIgnoreCase(actionId))
            .orElse(false);
        if (hasMatch && eventLoop.isRunning() && !eventLoop.inEventLoop()) {
            eventLoop.execute(() -> actionMachine.stop(actionId));
            return true;
        }
        return actionMachine.stop(actionId);
    }

    @Override
    public void teleport(World newWorld, Vec3 position) {
        if (newWorld == null || position == null) {
            return;
        }
        eventLoop.execute(() -> {
            if (!spawned.get()) {
                return;
            }
            this.world = newWorld;
            this.worldId = newWorld.getUID();
            this.renderX = position.x();
            this.renderY = position.y();
            this.renderZ = position.z();
            renderSmoother.reset();
            navigator.locomotion().snapTo(position.x(), position.y(), position.z(), renderYaw, renderPitch);
            entityGroup.teleportAll(position.x(), position.y(), position.z(), renderYaw, renderPitch);
        });
    }

    @Override
    public void despawn() {
        if (!spawned.compareAndSet(true, false)) {
            return;
        }

        ScheduledTask task = this.snapshotTask;
        if (task != null) {
            task.cancel();
            this.snapshotTask = null;
        }

        runtime.interactionRouter().unregisterEntity(entityGroup.primary().entityId());
        if (entityGroup.hitbox() != null) {
            runtime.interactionRouter().unregisterEntity(entityGroup.hitbox().entityId());
        }

        eventLoop.unregisterTickable(ownerUuid, () -> {
            actionMachine.shutdown();
            entityGroup.destroyAll();
            runtime.eventLoops().releaseShard(ownerUuid);
        });

        if (PetDespawnEvent.getHandlerList().getRegisteredListeners().length > 0) {
            runOnOwnerThread(() -> Bukkit.getPluginManager().callEvent(new PetDespawnEvent(this)));
        }
    }
}
