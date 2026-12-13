package com.aether.pets.pet;

import com.aether.loop.ShardedEventLoop;
import com.aether.packet.PacketItemFactory;
import com.aether.pets.action.script.ActionTriggerConfig;
import com.aether.pets.api.action.ActionStateMachine;
import com.aether.pets.api.action.PetAction;
import com.aether.pets.api.appearance.PetAppearance;
import com.aether.pets.api.event.PetDespawnEvent;
import com.aether.pets.api.math.Rotation;
import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.navigation.PetNavigator;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.config.MainConfig;
import com.aether.pets.navigation.FloatingNavigatorImpl;
import com.aether.pets.packet.VirtualEntityGroup;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.pets.runtime.OwnerStateChannel;
import com.aether.runtime.spatial.AsyncSpatialEngine;
import com.aether.runtime.spatial.HighFreqPoseChannel;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runtime instance of a floating virtual pet coordinating {@link PetPoseDriver},
 * {@link PetEquipmentRenderer}, {@link PetNametagRenderer}, and {@link PetActionRunner}
 * on its assigned {@link ShardedEventLoop} shard.
 */
public final class ActivePetImpl implements ActivePet {

    private final AetherPetsRuntime runtime;
    private final ShardedEventLoop eventLoop;
    private final UUID ownerUuid;
    private final PetDefinition definition;
    private final PetAppearance appearance;
    private final VirtualEntityGroup entityGroup;
    private final FloatingNavigatorImpl navigator;
    private final OwnerStateChannel stateBuffer = new OwnerStateChannel();
    private final AtomicBoolean spawned = new AtomicBoolean(false);

    private final PetActionRunner actionRunner;
    private final PetEquipmentRenderer equipmentRenderer;
    private final PetNametagRenderer nametagRenderer;
    private final PetPoseDriver poseDriver;

    private volatile @Nullable OwnerStateChannel.OwnerState latestReaderState;
    private volatile @Nullable HighFreqPoseChannel ownerPose;
    private volatile @Nullable ScheduledTask metadataTask;
    private volatile @Nullable ShardedEventLoop.TickHandle tickHandle;

    public ActivePetImpl(
        AetherPetsRuntime runtime,
        Player owner,
        PetDefinition definition,
        PetAppearance appearance,
        UserPetData userData
    ) {
        this.runtime = runtime;
        this.ownerUuid = owner.getUniqueId();
        this.eventLoop = runtime.eventLoops().spatialShard(ownerUuid);
        this.definition = definition;
        this.appearance = appearance;

        MainConfig.MovementSettings moveCfg = runtime.pluginConfig().movement();
        MainConfig.PerformanceSettings perfCfg = runtime.pluginConfig().performance();

        World initialWorld = owner.getWorld();
        Location loc = owner.getLocation();
        double petEyeHeight = appearance.eyeHeight() * appearance.scale();
        double startY = Math.max(
            loc.getY() + 0.1,
            loc.getY() + owner.getEyeHeight() + definition.heightOffset() + 0.15 - petEyeHeight
        );
        Vec3 initialSafe = PetPoseDriver.findInitialSpawnPoint(initialWorld, loc.getX(), startY, loc.getZ(), loc.getYaw());

        this.entityGroup = new VirtualEntityGroup(
            runtime.idAllocator(),
            runtime.schemaRegistry(),
            runtime.packetDispatcher(),
            appearance.entityType(),
            perfCfg
        );
        this.navigator = PetPoseDriver.buildNavigator(definition, moveCfg, initialSafe);
        this.actionRunner = new PetActionRunner(
            runtime, this, definition, appearance, entityGroup, eventLoop, this::runOnOwnerThread
        );
        this.equipmentRenderer = new PetEquipmentRenderer(
            runtime, definition, appearance, entityGroup, eventLoop, spawned
        );
        this.nametagRenderer = new PetNametagRenderer(runtime, definition, appearance, owner.getName());
        this.poseDriver = new PetPoseDriver(
            runtime, ownerUuid, appearance, entityGroup, navigator, eventLoop, stateBuffer, spawned, initialWorld, initialSafe
        );

        equipmentRenderer.initializeVirtualEntity(
            owner, userData, nametagRenderer, initialSafe.x(), initialSafe.y(), initialSafe.z()
        );
    }

    public void start(Player owner) {
        if (!spawned.compareAndSet(false, true)) {
            return;
        }

        ownerPose = AsyncSpatialEngine.sharedOrLocal(runtime.plugin()).enableHighFreq(runtime.plugin(), ownerUuid);
        stateBuffer.bind(ownerPose);
        eventLoop.incrementAssignedLoad();
        refreshOwnerContext(owner, true);
        refreshOwnerPoseFlags(owner);

        if (definition.interactable()) {
            runtime.interactionRouter().registerEntity(entityGroup.primary().entityId(), this);
            if (entityGroup.hitbox() != null) {
                runtime.interactionRouter().registerEntity(entityGroup.hitbox().entityId(), this);
            }
        }

        equipmentRenderer.resolveNamedSkinAsync();

        eventLoop.execute(() -> {
            if (!spawned.get()) {
                return;
            }
            this.latestReaderState = stateBuffer.acquireLatest();
            actionRunner.startDefaultAction();
            poseDriver.refreshViewersAsync(true);
        });
        this.tickHandle = eventLoop.registerTickHandle(ownerUuid, this::tickOnEventLoop);

        boolean dynamic = nametagRenderer.isDynamic(runtime.pluginConfig().nametag());
        if (dynamic || runtime.pluginConfig().visibility().hideWhenVanished()) {
            metadataTask = runtime.scheduler().runForEntityTimer(owner, task -> {
                refreshOwnerContext(owner, null);
                if (dynamic && nametagRenderer.isVisible() && !entityGroup.viewerSnapshot().isEmpty()
                    && nametagRenderer.sampleOnOwnerThread(owner, false)) {
                    eventLoop.execute(() -> {
                        if (spawned.get()) {
                            nametagRenderer.applyCurrent(entityGroup);
                        }
                    });
                }
            }, null, 20L, 20L);
        }
    }

    public void refreshMirrorSkinAsync() {
        equipmentRenderer.refreshMirrorSkinAsync(this::owner);
    }

    public void emitOwnerPulse(int pulseBit) {
        if (spawned.get()) {
            stateBuffer.emitPulse(pulseBit);
        }
    }

    public void setOwnerFlag(int mask, boolean active) {
        stateBuffer.setFlag(mask, active);
        var channel = ownerPose;
        if (channel != null && (mask & (HighFreqPoseChannel.SNEAKING | HighFreqPoseChannel.SPRINTING)) != 0) {
            channel.setClientState(mask, active);
        }
    }

    private void refreshOwnerPoseFlags(Player owner) {
        setOwnerFlag(OwnerStateChannel.FLAG_SNEAKING, owner.isSneaking());
        setOwnerFlag(OwnerStateChannel.FLAG_SPRINTING, owner.isSprinting());
        setOwnerFlag(OwnerStateChannel.FLAG_SWIMMING, owner.isSwimming());
        setOwnerFlag(OwnerStateChannel.FLAG_GLIDING, owner.isGliding());
        setOwnerFlag(OwnerStateChannel.FLAG_SLEEPING, owner.isSleeping());
        setOwnerFlag(OwnerStateChannel.FLAG_HAND_RAISED, owner.isHandRaised());
        setOwnerFlag(OwnerStateChannel.FLAG_RIDING, owner.isInsideVehicle());
    }

    public void refreshOwnerContext(Player owner, @Nullable Boolean alive) {
        var visibility = runtime.pluginConfig().visibility();
        var currentWorld = owner.getWorld();
        stateBuffer.setWorld(currentWorld);
        if (alive != null) stateBuffer.setAlive(alive);
        var scale = owner.getAttribute(Attribute.SCALE);
        stateBuffer.setScale(scale == null ? 1 : scale.getValue());
        stateBuffer.setHidden((visibility.hideWhenInvisible() && owner.isInvisible())
            || (visibility.hideWhenVanished() && isVanished(owner))
            || visibility.isGameModeHidden(owner.getGameMode())
            || !runtime.pluginConfig().settings().isWorldAllowed(currentWorld.getName()));
    }

    private void tickOnEventLoop() {
        OwnerStateChannel.OwnerState state = stateBuffer.acquireLatest();
        this.latestReaderState = state;
        int pulses = stateBuffer.drainPulses();
        if (!spawned.get() || state == null) {
            return;
        }
        poseDriver.stepTick(this, state, pulses, actionRunner);
    }

    public void runOnOwnerThread(Runnable task) {
        Player owner = owner();
        if (owner == null || Bukkit.getServer() == null || Bukkit.isOwnedByCurrentRegion(owner)) {
            task.run();
        } else if (runtime.plugin().isEnabled()) {
            runtime.scheduler().runForEntity(owner, task, null);
        }
    }

    @SuppressWarnings("deprecation") // SuperVanish/PremiumVanish standard Bukkit metadata interop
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

    public PacketItemFactory itemFactory() {
        return runtime.itemFactory();
    }

    public ActionTriggerConfig.GlobalSettings globalSettings() {
        return runtime.pluginConfig().triggers().global();
    }

    public MainConfig.VisualSettings visualSettings() {
        return runtime.pluginConfig().visual();
    }

    public @Nullable OwnerStateChannel.OwnerState latestOwnerState() {
        return latestReaderState;
    }

    public UUID worldId() {
        return poseDriver.worldId();
    }

    public double renderX() {
        return poseDriver.renderX();
    }

    public double renderY() {
        return poseDriver.renderY();
    }

    public double renderZ() {
        return poseDriver.renderZ();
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
        return poseDriver.world();
    }

    @Override
    public Vec3 physicsPosition() {
        return navigator.locomotion().physicsPosition();
    }

    @Override
    public Vec3 renderPosition() {
        return new Vec3(poseDriver.renderX(), poseDriver.renderY(), poseDriver.renderZ());
    }

    @Override
    public Rotation rotation() {
        return new Rotation(poseDriver.renderYaw(), poseDriver.renderPitch());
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
        return actionRunner.actionMachine();
    }

    @Override
    public void setNickname(@Nullable String nickname, boolean visible) {
        nametagRenderer.updateState(nickname, visible);
        if (eventLoop.isRunning() && !eventLoop.inEventLoop()) {
            eventLoop.execute(() -> nametagRenderer.apply(entityGroup, nickname, visible));
        } else {
            nametagRenderer.apply(entityGroup, nickname, visible);
        }
    }

    @Override
    public void setCustomEquipment(EquipmentSlot slot, @Nullable ItemStack item) {
        equipmentRenderer.setCustomEquipment(slot, item);
    }

    @Override
    public void clearCustomEquipment() {
        equipmentRenderer.clearCustomEquipment(this::owner);
    }

    @Override
    public boolean playAction(PetAction action) {
        return actionRunner.play(action, spawned.get());
    }

    @Override
    public boolean stopAction(String actionId) {
        return actionRunner.stop(actionId, spawned.get());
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
            poseDriver.teleportOnEventLoop(newWorld, position);
        });
    }

    @Override
    public void despawn() {
        if (!spawned.compareAndSet(true, false)) {
            return;
        }

        ScheduledTask task = this.metadataTask;
        if (task != null) {
            task.cancel();
            this.metadataTask = null;
        }

        AsyncSpatialEngine.sharedOrLocal(runtime.plugin()).disableHighFreq(runtime.plugin(), ownerUuid, ownerPose);
        ownerPose = null;

        runtime.interactionRouter().unregisterEntity(entityGroup.primary().entityId());
        if (entityGroup.hitbox() != null) {
            runtime.interactionRouter().unregisterEntity(entityGroup.hitbox().entityId());
        }

        Runnable cleanup = () -> {
            actionRunner.shutdown();
            entityGroup.destroyAll();
            eventLoop.decrementAssignedLoad();
        };
        ShardedEventLoop.TickHandle handle = this.tickHandle;
        this.tickHandle = null;
        if (handle != null) {
            handle.cancel(cleanup);
        } else {
            eventLoop.execute(cleanup);
        }

        if (PetDespawnEvent.getHandlerList().getRegisteredListeners().length > 0) {
            runOnOwnerThread(() -> Bukkit.getPluginManager().callEvent(new PetDespawnEvent(this)));
        }
    }
}
