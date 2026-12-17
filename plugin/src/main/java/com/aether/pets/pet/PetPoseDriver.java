package com.aether.pets.pet;

import com.aether.common.math.FastTrig;
import com.aether.packet.SpatialViewerTracker;
import com.aether.packet.WorldSpatialGrid;
import com.aether.pets.action.ActionContextImpl;
import com.aether.pets.action.ActionRenderSmoother;
import com.aether.pets.action.script.ActionTriggerConfig;
import com.aether.pets.api.appearance.PetAppearance;
import com.aether.math.spatial.Rotation;
import com.aether.math.spatial.Vec3;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.config.MainConfig;
import com.aether.pets.navigation.FloatingNavigatorImpl;
import com.aether.pets.navigation.ShoulderOffsetFormation;
import com.aether.pets.packet.VirtualEntityGroup;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.pets.runtime.OwnerStateChannel;
import com.aether.pets.runtime.VoxelPassabilityMask;
import com.aether.runtime.PlayerVisibility;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * EventLoop-exclusive spatial pose, smoother, voxel mask sampler, viewer tracker, and LOD packet
 * driver for an {@link ActivePetImpl}.
 */
final class PetPoseDriver {

    private final AetherPetsRuntime runtime;
    private final UUID ownerUuid;
    private final PetAppearance appearance;
    private final VirtualEntityGroup entityGroup;
    private final FloatingNavigatorImpl navigator;
    private final OwnerStateChannel stateBuffer;
    private final AtomicBoolean spawned;

    private final ActionRenderSmoother renderSmoother = new ActionRenderSmoother();
    private final double[] renderScratch = new double[3];
    private final double[] actionOffsetScratch = new double[3];
    private final AtomicBoolean maskInFlight = new AtomicBoolean();
    private final int phaseSeed;

    private volatile World world;
    private volatile UUID worldId;
    private volatile double renderX;
    private volatile double renderY;
    private volatile double renderZ;
    private volatile float renderYaw;
    private volatile float renderPitch;

    private boolean ownerHidden;
    private long tickCounter;
    private long lastViewerCheckTick;
    private long lastViewerTopologyVersion = -1L;
    private double lastViewerCheckX;
    private double lastViewerCheckY;
    private double lastViewerCheckZ;
    private float lastSentArmorStandHeadPitch = Float.NaN;

    PetPoseDriver(
        AetherPetsRuntime runtime,
        UUID ownerUuid,
        PetAppearance appearance,
        VirtualEntityGroup entityGroup,
        FloatingNavigatorImpl navigator,
        OwnerStateChannel stateBuffer,
        AtomicBoolean spawned,
        World initialWorld,
        Vec3 initialPos
    ) {
        this.runtime = runtime;
        this.ownerUuid = ownerUuid;
        this.appearance = appearance;
        this.entityGroup = entityGroup;
        this.navigator = navigator;
        this.stateBuffer = stateBuffer;
        this.spawned = spawned;
        this.phaseSeed = entityGroup.primary().entityId() & 0xFF;
        this.world = initialWorld;
        this.worldId = initialWorld.getUID();
        this.renderX = initialPos.x();
        this.renderY = initialPos.y();
        this.renderZ = initialPos.z();
    }

    static Vec3 findInitialSpawnPoint(World world, double ownerX, double targetY, double ownerZ, float yaw) {
        double yawRad = Math.toRadians(yaw);
        double cos = FastTrig.cos(yawRad);
        double sin = FastTrig.sin(yawRad);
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

    static FloatingNavigatorImpl buildNavigator(
        PetDefinition definition,
        MainConfig.MovementSettings moveCfg,
        Vec3 initialPos
    ) {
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

        return new FloatingNavigatorImpl(
            initialPos,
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
    }

    void stepTick(ActivePetImpl pet, OwnerStateChannel.OwnerState state, int pulses, PetActionRunner actionRunner) {
        tickCounter++;

        var visibility = runtime.pluginConfig().visibility();
        boolean shouldHide = state.hidden || !state.alive
            || visibility.hideInCombat() && runtime.petManagerImpl().isInCombat(ownerUuid, visibility.combatHideSeconds());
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
        MainConfig.PerformanceSettings perfCfg = cfg.performance();

        if (!navigator.tickAsync(pet, state, actionRunner.isBlockingMovement())) {
            return;
        }
        requestVoxel(state);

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
        boolean hasActiveAction = actionRunner.tickReactionsAndActions(
            state,
            pulses,
            triggers,
            tickCounter,
            navigator.getOwnerStationaryTicks()
        );

        ActionContextImpl actionContext = actionRunner.actionContext();
        float baseYaw = navigator.locomotion().yaw();
        actionContext.resolveWorldOffset(baseYaw, actionOffsetScratch);
        boolean hardTeleport = worldChanged || navigator.lastTeleported();
        if (hardTeleport) {
            renderSmoother.reset();
        }
        renderSmoother.update(
            actionRunner.currentActionDirect(),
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
            actionRunner.isSuppressingBobbing(),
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

        boolean activeAfterTick = actionRunner.hasAnyActiveAction();
        boolean lodDue = tickCounter % perfCfg.lodIdleIntervalTicks() == 0;
        boolean shouldSync;
        if (lodDue) {
            shouldSync = true;
        } else {
            boolean hasDirty = entityGroup.hasPendingDirty();
            boolean isIdleStationary = navigator.isOwnerStationary()
                && !hasActiveAction
                && !activeAfterTick
                && !renderSmoother.isRecovering()
                && !hasDirty
                && navigator.locomotion().velocityLengthSquared() < 1.0e-4;
            shouldSync = hasDirty || !isIdleStationary;
        }
        var locomotion = navigator.locomotion();
        entityGroup.beginTickBatch();
        if (shouldSync) {
            entityGroup.syncPositionAndDirtyDeferred(
                nextX, nextY, nextZ, packetYaw, finalPitch,
                locomotion.physicsX(), locomotion.physicsY(), locomotion.physicsZ()
            );
        }
        actionContext.flushEffects(nextX, nextY, nextZ, finalYaw);
        entityGroup.flushTickBatch();
    }

    void refreshViewersAsync(boolean force) {
        if (ownerHidden || !spawned.get()) {
            return;
        }

        long currentTopology = runtime.viewerTracker().grid().topologyVersion();
        double dx = renderX - lastViewerCheckX;
        double dy = renderY - lastViewerCheckY;
        double dz = renderZ - lastViewerCheckZ;
        if (!force && currentTopology == lastViewerTopologyVersion && (dx * dx + dy * dy + dz * dz) < 1.0
            && tickCounter - lastViewerCheckTick < 4L * runtime.pluginConfig().performance().viewerRefreshIntervalTicks()) {
            return;
        }

        lastViewerTopologyVersion = currentTopology;
        lastViewerCheckTick = tickCounter;
        lastViewerCheckX = renderX;
        lastViewerCheckY = renderY;
        lastViewerCheckZ = renderZ;

        SpatialViewerTracker.AsyncViewerDiff diff = runtime.viewerTracker().computeViewerDiffAsync(
            worldId,
            renderX,
            renderY,
            renderZ,
            runtime.pluginConfig().performance().viewDistance(),
            3.0,
            entityGroup.viewerKeysView()
        );

        List<UUID> removed = diff.removed();
        List<WorldSpatialGrid.ViewerEntry> added = diff.added();
        if (runtime.pluginConfig().visibility().hideWhenVanished()) {
            var hiddenExisting = entityGroup.viewerKeysView().stream()
                .filter(id -> !PlayerVisibility.canSeeAsync(id, ownerUuid))
                .toList();
            if (!hiddenExisting.isEmpty()) {
                var merged = new ArrayList<UUID>(removed.size() + hiddenExisting.size());
                merged.addAll(removed);
                merged.addAll(hiddenExisting);
                removed = merged;
            }
            if (!added.isEmpty()) {
                added = added.stream().filter(e -> PlayerVisibility.canSeeAsync(e.uuid(), ownerUuid)).toList();
            }
        }

        if (!removed.isEmpty()) {
            entityGroup.removeViewers(removed);
        }
        if (!added.isEmpty()) {
            entityGroup.addViewers(
                added,
                renderX,
                renderY,
                renderZ,
                renderYaw,
                renderPitch
            );
        }
    }

    void teleportOnEventLoop(World newWorld, Vec3 position) {
        this.world = newWorld;
        this.worldId = newWorld.getUID();
        this.renderX = position.x();
        this.renderY = position.y();
        this.renderZ = position.z();
        renderSmoother.reset();
        navigator.locomotion().snapTo(position.x(), position.y(), position.z(), renderYaw, renderPitch);
        entityGroup.teleportAll(position.x(), position.y(), position.z(), renderYaw, renderPitch);
    }

    private void requestVoxel(OwnerStateChannel.OwnerState state) {
        if (navigator.isInComfortIdle()) {
            return;
        }
        int x = (int) Math.floor(renderX);
        int y = (int) Math.floor(navigator.locomotion().physicsY());
        int z = (int) Math.floor(renderZ);
        var current = stateBuffer.voxel();
        UUID id = state.worldId;
        World target = state.world;
        if (!id.equals(worldId) || current != null && current.matches(id, x, y, z)
            || !maskInFlight.compareAndSet(false, true)) {
            return;
        }
        VoxelPassabilityMask.sampleAsync(runtime.plugin(), target, x, y, z, mask -> {
            if (spawned.get()) {
                stateBuffer.setVoxel(new OwnerStateChannel.VoxelSnapshot(id, x, y, z, mask));
            }
            maskInFlight.set(false);
        });
    }

    World world() {
        return world;
    }

    UUID worldId() {
        return worldId;
    }

    double renderX() {
        return renderX;
    }

    double renderY() {
        return renderY;
    }

    double renderZ() {
        return renderZ;
    }

    float renderYaw() {
        return renderYaw;
    }

    float renderPitch() {
        return renderPitch;
    }
}
