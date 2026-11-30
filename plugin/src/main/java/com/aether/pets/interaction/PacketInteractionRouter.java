package com.aether.pets.interaction;

import com.aether.pets.api.event.PetInteractEvent;
import com.aether.pets.api.interaction.InteractionContext;
import com.aether.pets.api.interaction.InteractionType;
import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.pet.ActivePet;
import com.aether.runtime.scheduler.AetherScheduler;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

/**
 * Pure PacketEvents O(1) entity interaction router with per-(player, entity) debounce,
 * Netty-safe packet decoding, swing-pulse capture, and Folia region-safe dispatch.
 */
public final class PacketInteractionRouter extends PacketListenerAbstract {

    private final ConcurrentHashMap<Integer, ActivePet> entityLookup = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<DebounceKey, Long> debounceMap = new ConcurrentHashMap<>();
    private final InteractionRegistryImpl registry;
    private final AetherScheduler scheduler;
    private final AtomicLong debounceWindowMs;
    private volatile @Nullable BiConsumer<UUID, Integer> ownerPulseSink;

    public PacketInteractionRouter(
        InteractionRegistryImpl registry,
        AetherScheduler scheduler,
        long debounceWindowMs
    ) {
        super(PacketListenerPriority.NORMAL);
        this.registry = registry;
        this.scheduler = scheduler;
        this.debounceWindowMs = new AtomicLong(Math.max(0L, debounceWindowMs));
    }

    public void setOwnerPulseSink(@Nullable BiConsumer<UUID, Integer> sink) {
        this.ownerPulseSink = sink;
    }

    public void setDebounceWindowMs(long debounceWindowMs) {
        this.debounceWindowMs.set(Math.max(0L, debounceWindowMs));
    }

    public void registerEntity(int entityId, ActivePet pet) {
        entityLookup.put(entityId, pet);
    }

    public void unregisterEntity(int entityId) {
        entityLookup.remove(entityId);
    }

    public @Nullable ActivePet lookup(int entityId) {
        return entityLookup.get(entityId);
    }

    public int registeredEntityCount() {
        return entityLookup.size();
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() == PacketType.Play.Client.ANIMATION) {
            BiConsumer<UUID, Integer> sink = this.ownerPulseSink;
            if (sink != null && event.getUser() != null && event.getUser().getUUID() != null) {
                sink.accept(event.getUser().getUUID(), 1);
            }
            return;
        }
        if (event.getPacketType() != PacketType.Play.Client.INTERACT_ENTITY) {
            return;
        }

        WrapperPlayClientInteractEntity packet = new WrapperPlayClientInteractEntity(event);
        ActivePet pet = entityLookup.get(packet.getEntityId());
        if (pet == null) {
            return;
        }

        // Prevent virtual entity IDs from leaking into Paper's server entity handler
        event.setCancelled(true);

        Object playerObj = event.getPlayer();
        if (!(playerObj instanceof Player actor)) {
            return;
        }

        if (isDebounced(actor.getUniqueId(), packet.getEntityId(), System.currentTimeMillis())) {
            return;
        }

        // Capture raw packet primitives on Netty thread; resolve actor.isSneaking() only inside EntityScheduler
        WrapperPlayClientInteractEntity.InteractAction action = packet.getAction();
        InteractionHand hand = packet.getHand();
        Optional<Boolean> packetSneaking = packet.isSneaking();
        Vec3 hitOffset = packet.getTarget()
            .map(v -> new Vec3(v.getX(), v.getY(), v.getZ()))
            .orElse(null);

        scheduler.runForEntity(actor, () -> {
            boolean sneaking = packetSneaking.orElseGet(actor::isSneaking);
            InteractionType type = normalizeType(action, sneaking);
            dispatchOnEntityThread(new InteractionContext(actor, pet, type, hand, hitOffset));
        }, null);
    }

    public boolean isDebounced(UUID actorUuid, int entityId, long nowMs) {
        long window = debounceWindowMs.get();
        if (window <= 0L) {
            return false;
        }
        DebounceKey key = new DebounceKey(actorUuid, entityId);
        Long previous = debounceMap.get(key);
        if (previous != null && (nowMs - previous) < window) {
            return true;
        }
        debounceMap.put(key, nowMs);
        if (debounceMap.size() > 2048) {
            debounceMap.entrySet().removeIf(e -> (nowMs - e.getValue()) > window * 10L);
        }
        return false;
    }

    public static InteractionType normalizeType(
        WrapperPlayClientInteractEntity.InteractAction action,
        boolean sneaking
    ) {
        if (action == WrapperPlayClientInteractEntity.InteractAction.ATTACK) {
            return sneaking ? InteractionType.SHIFT_LEFT_CLICK : InteractionType.LEFT_CLICK;
        }
        return sneaking ? InteractionType.SHIFT_RIGHT_CLICK : InteractionType.RIGHT_CLICK;
    }

    private void dispatchOnEntityThread(InteractionContext context) {
        if (!context.pet().isSpawned()) {
            return;
        }
        PetInteractEvent event = new PetInteractEvent(context);
        Bukkit.getPluginManager().callEvent(event);
        if (!event.isCancelled()) {
            registry.dispatch(context);
        }
    }

    private record DebounceKey(UUID playerUuid, int entityId) {
    }
}
