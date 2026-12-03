package com.aether.pets.packet;

import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.VirtualEntity;

import com.aether.packet.PacketDispatcher;

import com.aether.packet.EntityIdAllocator;

import com.aether.pets.api.math.Vec3;
import com.aether.pets.config.MainConfig;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemSwingAnimation;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.protocol.sound.Sound;
import com.github.retrooper.packetevents.protocol.sound.SoundCategory;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityStatus;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerHurtAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerParticle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSoundEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSwingAnimation;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Composite virtual entity group managing primary entity, mounted {@code TEXT_DISPLAY} nametag,
 * and {@code INTERACTION} hitbox, reusing per-entity packet scratch lists and dispatching through
 * atomic bundles and zero-copy shared fan-out.
 */
public final class VirtualEntityGroup {

    private static final ItemSwingAnimation DEFAULT_SWING_ANIMATION =
        new ItemSwingAnimation(ItemSwingAnimation.Type.WHACK, 6);

    private final EntityIdAllocator idAllocator;
    private final MetadataSchemaRegistry schema;
    private final PacketDispatcher dispatcher;

    private final VirtualEntity primary;
    private @Nullable VirtualEntity nametag;
    private @Nullable VirtualEntity hitbox;

    private final ConcurrentHashMap<UUID, User> viewerUsers = new ConcurrentHashMap<>();
    private final ArrayList<PacketWrapper<?>> spawnScratch = new ArrayList<>(12);
    private final ArrayList<PacketWrapper<?>> tickScratch = new ArrayList<>(8);

    private double lastKnownX;
    private double lastKnownY;
    private double lastKnownZ;

    public VirtualEntityGroup(
        EntityIdAllocator idAllocator,
        MetadataSchemaRegistry schema,
        PacketDispatcher dispatcher,
        EntityType primaryType
    ) {
        this(idAllocator, schema, dispatcher, primaryType, MainConfig.PerformanceSettings.DEFAULT);
    }

    public VirtualEntityGroup(
        EntityIdAllocator idAllocator,
        MetadataSchemaRegistry schema,
        PacketDispatcher dispatcher,
        EntityType primaryType,
        MainConfig.PerformanceSettings perf
    ) {
        this.idAllocator = idAllocator;
        this.schema = schema;
        this.dispatcher = dispatcher;
        this.primary = new VirtualEntity(
            idAllocator.nextEntityId(),
            UUID.randomUUID(),
            primaryType,
            schema,
            perf.moveEpsilonSq(),
            perf.rotationEpsilon(),
            perf.forceTeleportIntervalTicks()
        );
    }

    public VirtualEntity primary() {
        return primary;
    }

    public @Nullable VirtualEntity nametag() {
        return nametag;
    }

    public @Nullable VirtualEntity hitbox() {
        return hitbox;
    }

    public Set<UUID> viewerSnapshot() {
        return Set.copyOf(viewerUsers.keySet());
    }

    public Set<UUID> viewerKeysView() {
        return viewerUsers.keySet();
    }

    public void configureNametag(
        @Nullable Component text,
        float yOffset,
        float scale,
        MainConfig.NametagSettings style
    ) {
        if (text == null) {
            if (nametag != null) {
                destroyEntityForViewers(nametag.entityId());
                nametag = null;
                refreshPassengers();
            }
            return;
        }

        boolean newlyCreated = false;
        if (nametag == null) {
            nametag = new VirtualEntity(idAllocator.nextEntityId(), UUID.randomUUID(), EntityTypes.TEXT_DISPLAY, schema);
            newlyCreated = true;
        }

        nametag.metadata().setTextDisplayBillboard(style.billboard().ordinalByte());
        nametag.metadata().setTextDisplayStyle(
            style.lineWidth(),
            style.backgroundArgb(),
            style.textOpacity(),
            style.shadow(),
            style.seeThrough()
        );
        nametag.metadata().setTextDisplayText(text);
        nametag.metadata().setDisplayTranslation(0.0f, yOffset, 0.0f);
        nametag.metadata().setDisplayScale(scale, scale, scale);
        refreshPassengers();

        if (newlyCreated && !viewerUsers.isEmpty()) {
            spawnScratch.clear();
            nametag.appendSpawnPackets(lastKnownX, lastKnownY, lastKnownZ, 0.0f, 0.0f, spawnScratch);
            dispatcher.broadcastAtomicBundle(viewerUsers.values(), spawnScratch);
        }
    }

    public void configureHitbox(boolean enabled, float width, float height) {
        if (!enabled) {
            if (hitbox != null) {
                destroyEntityForViewers(hitbox.entityId());
                hitbox = null;
            }
            return;
        }

        boolean newlyCreated = false;
        if (hitbox == null) {
            hitbox = new VirtualEntity(
                idAllocator.nextEntityId(),
                UUID.randomUUID(),
                EntityTypes.INTERACTION,
                schema,
                primary.moveEpsilonSq(),
                360.0f,
                primary.forceTeleportInterval()
            );
            hitbox.resetPositionTracking(lastKnownX, lastKnownY, lastKnownZ, 0.0f, 0.0f);
            newlyCreated = true;
        }
        hitbox.metadata().setInteractionSize(width, height, true);

        if (newlyCreated && !viewerUsers.isEmpty()) {
            spawnScratch.clear();
            hitbox.appendSpawnPackets(lastKnownX, lastKnownY, lastKnownZ, 0.0f, 0.0f, spawnScratch);
            dispatcher.broadcastAtomicBundle(viewerUsers.values(), spawnScratch);
        }
    }

    private void refreshPassengers() {
        // Mount only the nametag on primary so the interaction hitbox stays aligned at the entity body base
        if (nametag != null) {
            primary.setPassengers(nametag.entityId());
        } else {
            primary.setPassengers();
        }
    }

    public void addViewer(
        UUID viewerUuid,
        User user,
        double x,
        double y,
        double z,
        float yaw,
        float pitch,
        @Nullable Consumer<Runnable> scheduleDelayedRemoval
    ) {
        if (user == null || viewerUsers.putIfAbsent(viewerUuid, user) != null) {
            return;
        }

        spawnScratch.clear();
        primary.appendSpawnPackets(x, y, z, yaw, pitch, spawnScratch);
        if (nametag != null) {
            nametag.appendSpawnPackets(x, y, z, 0.0f, 0.0f, spawnScratch);
        }
        if (hitbox != null) {
            hitbox.appendSpawnPackets(x, y, z, 0.0f, 0.0f, spawnScratch);
        }
        if (nametag != null) {
            refreshPassengers();
            primary.appendDirtyPackets(spawnScratch);
        }

        dispatcher.writeAtomicBundle(user, spawnScratch);

        PacketWrapper<?> removeInfo = primary.buildDelayedPlayerInfoRemove();
        if (removeInfo != null && scheduleDelayedRemoval != null) {
            scheduleDelayedRemoval.accept(() -> {
                User activeUser = viewerUsers.get(viewerUuid);
                if (activeUser != null) {
                    dispatcher.writeOrSend(activeUser, removeInfo);
                }
            });
        }
    }

    public void removeViewer(UUID viewerUuid) {
        User removed = viewerUsers.remove(viewerUuid);
        if (removed != null) {
            dispatcher.writeOrSend(removed, buildGroupDestroyPacket());
        }
    }

    public boolean hasPendingDirty() {
        return primary.hasPendingDirty()
            || (nametag != null && nametag.hasPendingDirty())
            || (hitbox != null && hitbox.hasPendingDirty());
    }

    public void syncPositionAndDirty(double x, double y, double z, float yaw, float pitch) {
        this.lastKnownX = x;
        this.lastKnownY = y;
        this.lastKnownZ = z;
        if (viewerUsers.isEmpty()) {
            primary.clearDirtyFlags();
            if (nametag != null) {
                nametag.clearDirtyFlags();
            }
            if (hitbox != null) {
                hitbox.clearDirtyFlags();
                hitbox.resetPositionTracking(x, y, z, 0.0f, 0.0f);
            }
            primary.resetPositionTracking(x, y, z, yaw, pitch);
            return;
        }

        tickScratch.clear();
        primary.appendMovePackets(x, y, z, yaw, pitch, tickScratch);
        primary.appendDirtyPackets(tickScratch);
        if (nametag != null) {
            nametag.appendDirtyPackets(tickScratch);
        }
        if (hitbox != null) {
            hitbox.appendMovePackets(x, y, z, 0.0f, 0.0f, tickScratch);
            hitbox.appendDirtyPackets(tickScratch);
        }
        if (!tickScratch.isEmpty()) {
            dispatcher.broadcastSharedBatch(viewerUsers.values(), tickScratch);
        }
    }

    public void teleportAll(double x, double y, double z, float yaw, float pitch) {
        this.lastKnownX = x;
        this.lastKnownY = y;
        this.lastKnownZ = z;
        primary.resetPositionTracking(x, y, z, yaw, pitch);
        if (hitbox != null) {
            hitbox.resetPositionTracking(x, y, z, 0.0f, 0.0f);
        }
        if (viewerUsers.isEmpty()) {
            return;
        }
        tickScratch.clear();
        tickScratch.add(new WrapperPlayServerEntityTeleport(
            primary.entityId(),
            new Vector3d(x, y, z),
            yaw,
            pitch,
            false
        ));
        tickScratch.add(new WrapperPlayServerEntityHeadLook(primary.entityId(), yaw));
        if (hitbox != null) {
            tickScratch.add(new WrapperPlayServerEntityTeleport(
                hitbox.entityId(),
                new Vector3d(x, y, z),
                0.0f,
                0.0f,
                false
            ));
        }
        dispatcher.broadcastAtomicBundle(viewerUsers.values(), tickScratch);
    }

    public void sendAnimation(WrapperPlayServerEntityAnimation.EntityAnimationType type) {
        if (!viewerUsers.isEmpty() && type != null) {
            PacketWrapper<?> packet = buildAnimationPacket(primary.entityId(), type, schema.serverVersion());
            dispatcher.broadcastSharedPacket(viewerUsers.values(), packet);
        }
    }

    /**
     * Builds the version-appropriate entity animation packet: MC 26.3+ removed {@code SWING_MAIN_ARM},
     * {@code SWING_OFF_HAND}, and {@code HURT} IDs from {@link WrapperPlayServerEntityAnimation}
     * in favor of dedicated {@link WrapperPlayServerSwingAnimation} and {@link WrapperPlayServerHurtAnimation}.
     */
    public static PacketWrapper<?> buildAnimationPacket(
        int entityId,
        WrapperPlayServerEntityAnimation.EntityAnimationType type,
        ServerVersion serverVersion
    ) {
        if (type == WrapperPlayServerEntityAnimation.EntityAnimationType.HURT) {
            return new WrapperPlayServerHurtAnimation(entityId, 0.0f);
        }
        if (serverVersion != null && serverVersion.isNewerThanOrEquals(ServerVersion.V_26_3)) {
            if (type == WrapperPlayServerEntityAnimation.EntityAnimationType.SWING_MAIN_ARM) {
                return new WrapperPlayServerSwingAnimation(entityId, InteractionHand.MAIN_HAND, DEFAULT_SWING_ANIMATION);
            }
            if (type == WrapperPlayServerEntityAnimation.EntityAnimationType.SWING_OFF_HAND) {
                return new WrapperPlayServerSwingAnimation(entityId, InteractionHand.OFF_HAND, DEFAULT_SWING_ANIMATION);
            }
        }
        return new WrapperPlayServerEntityAnimation(entityId, type);
    }

    public void sendStatus(int status) {
        if (!viewerUsers.isEmpty()) {
            dispatcher.broadcastSharedPacket(viewerUsers.values(), new WrapperPlayServerEntityStatus(primary.entityId(), status));
        }
    }

    public void sendParticle(Particle<?> particle, Vec3 pos, int count, float spread) {
        sendParticle(particle, pos.x(), pos.y(), pos.z(), count, spread);
    }

    public void sendParticle(Particle<?> particle, double x, double y, double z, int count, float spread) {
        sendParticle(particle, x, y, z, count, spread, 0.02f);
    }

    public void sendParticle(Particle<?> particle, double x, double y, double z, int count, float spread, float speed) {
        if (!viewerUsers.isEmpty()) {
            dispatcher.broadcastSharedPacket(viewerUsers.values(), new WrapperPlayServerParticle(
                particle,
                false,
                new Vector3d(x, y, z),
                new Vector3f(spread, spread, spread),
                speed,
                count
            ));
        }
    }

    public void sendSound(Sound sound, Vec3 pos, float volume, float pitch) {
        sendSound(sound, pos.x(), pos.y(), pos.z(), volume, pitch);
    }

    public void sendSound(Sound sound, double x, double y, double z, float volume, float pitch) {
        sendSound(sound, SoundCategory.NEUTRAL, x, y, z, volume, pitch);
    }

    public void sendSound(Sound sound, SoundCategory category, double x, double y, double z, float volume, float pitch) {
        if (!viewerUsers.isEmpty() && sound != null) {
            dispatcher.broadcastSharedPacket(viewerUsers.values(), new WrapperPlayServerSoundEffect(
                sound,
                category != null ? category : SoundCategory.NEUTRAL,
                new Vector3d(x, y, z),
                volume,
                pitch
            ));
        }
    }

    public void refreshPlayerProfile(UserProfile profile) {
        if (!primary.entityType().equals(EntityTypes.PLAYER)) {
            return;
        }
        primary.setPlayerProfile(profile);
        if (viewerUsers.isEmpty()) {
            return;
        }
        List<Map.Entry<UUID, User>> snapshot = new ArrayList<>(viewerUsers.entrySet());
        destroyAll();
        for (int i = 0, size = snapshot.size(); i < size; i++) {
            Map.Entry<UUID, User> entry = snapshot.get(i);
            addViewer(entry.getKey(), entry.getValue(), lastKnownX, lastKnownY, lastKnownZ, 0.0f, 0.0f, null);
        }
    }

    public void destroyAll() {
        if (viewerUsers.isEmpty()) {
            return;
        }
        dispatcher.broadcastSharedPacket(viewerUsers.values(), buildGroupDestroyPacket());
        viewerUsers.clear();
    }

    private void destroyEntityForViewers(int entityId) {
        if (!viewerUsers.isEmpty()) {
            dispatcher.broadcastSharedPacket(viewerUsers.values(), new WrapperPlayServerDestroyEntities(entityId));
        }
    }

    private WrapperPlayServerDestroyEntities buildGroupDestroyPacket() {
        if (nametag != null && hitbox != null) {
            return new WrapperPlayServerDestroyEntities(primary.entityId(), nametag.entityId(), hitbox.entityId());
        } else if (nametag != null) {
            return new WrapperPlayServerDestroyEntities(primary.entityId(), nametag.entityId());
        } else if (hitbox != null) {
            return new WrapperPlayServerDestroyEntities(primary.entityId(), hitbox.entityId());
        }
        return new WrapperPlayServerDestroyEntities(primary.entityId());
    }
}
