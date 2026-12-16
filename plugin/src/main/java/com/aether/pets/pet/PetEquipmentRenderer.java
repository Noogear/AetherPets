package com.aether.pets.pet;

import com.aether.hook.skin.SkinSource;
import com.aether.item.GuiItemSpec;
import com.aether.loop.ShardedEventLoop;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketItemFactory;
import com.aether.pets.api.appearance.PetAppearance;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.appearance.DisplayAppearance;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.pets.appearance.PlayerAppearance;
import com.aether.pets.config.MainConfig;
import com.aether.pets.interaction.DefaultInteractionHandlers;
import com.aether.pets.packet.VirtualEntityGroup;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Handles virtual entity initial appearance/profile/hitbox setup, template and user equipment
 * application, runtime equipment mutations, and async player-skin refreshes.
 */
final class PetEquipmentRenderer {

    private static final Cache<String, DecodedEquipment> DECODED_EQUIPMENT_CACHE =
        Caffeine.newBuilder().maximumSize(1024).build();

    private record DecodedEquipment(
        ItemStack bukkitItem,
        com.github.retrooper.packetevents.protocol.item.ItemStack packetItem
    ) {
    }

    private final AetherPetsRuntime runtime;
    private final PetDefinition definition;
    private final PetAppearance appearance;
    private final VirtualEntityGroup entityGroup;
    private final ShardedEventLoop eventLoop;
    private final AtomicBoolean spawned;

    PetEquipmentRenderer(
        AetherPetsRuntime runtime,
        PetDefinition definition,
        PetAppearance appearance,
        VirtualEntityGroup entityGroup,
        ShardedEventLoop eventLoop,
        AtomicBoolean spawned
    ) {
        this.runtime = runtime;
        this.definition = definition;
        this.appearance = appearance;
        this.entityGroup = entityGroup;
        this.eventLoop = eventLoop;
        this.spawned = spawned;
    }

    void initializeVirtualEntity(
        Player owner,
        UserPetData userData,
        PetNametagRenderer nametagRenderer,
        double startX,
        double startY,
        double startZ
    ) {
        var primary = entityGroup.primary();
        if (appearance instanceof PlayerAppearance playerApp) {
            primary.setPlayerProfile(playerApp.buildUserProfile(primary.uuid(), owner, runtime.skinService()));
        }

        appearance.applyInitialState(primary.metadata(), owner);
        primary.setAttribute(Attributes.SCALE, appearance.scale());

        applyTemplateAndUserEquipment(owner, userData);

        primary.resetPositionTracking(startX, startY, startZ, 0.0f, 0.0f);
        nametagRenderer.updateState(userData.nickname(), userData.nicknameVisible());
        nametagRenderer.sampleOnOwnerThread(owner, true);
        nametagRenderer.apply(entityGroup, userData.nickname(), userData.nicknameVisible());

        MainConfig.HitboxMode mode = runtime.pluginConfig().interaction().hitboxMode();
        if (definition.interactable() && mode == MainConfig.HitboxMode.INTERACTION_ENTITY) {
            entityGroup.configureHitbox(true, definition.hitboxWidth(), definition.hitboxHeight());
        } else {
            entityGroup.configureHitbox(false, 0f, 0f);
        }
    }

    void resolveNamedSkinAsync() {
        if (appearance instanceof PlayerAppearance playerApp && playerApp.skin() instanceof SkinSource.Named named) {
            if (runtime.skinService().getCachedNamed(named.identifier()).isEmpty()) {
                runtime.skinService().resolveByNameAsync(named.identifier()).thenAccept(resolvedOpt ->
                    resolvedOpt.ifPresent(resolved -> eventLoop.execute(() -> {
                        if (spawned.get()) {
                            UserProfile nextProfile = PacketItemFactory.buildUserProfile(
                                entityGroup.primary().uuid(),
                                resolved
                            );
                            entityGroup.refreshPlayerProfile(nextProfile);
                        }
                    }))
                );
            }
        }
    }

    void refreshMirrorSkinAsync(Supplier<@Nullable Player> ownerSupplier) {
        if (!(appearance instanceof PlayerAppearance playerApp) || !(playerApp.skin() instanceof SkinSource.Mirror)) {
            return;
        }
        Player owner = ownerSupplier.get();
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
                        UserProfile nextProfile = PacketItemFactory.buildUserProfile(
                            entityGroup.primary().uuid(),
                            resolved
                        );
                        entityGroup.refreshPlayerProfile(nextProfile);
                    }
                })
            );
        });
    }

    void setCustomEquipment(EquipmentSlot slot, @Nullable ItemStack item) {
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

    void clearCustomEquipment(Supplier<@Nullable Player> ownerSupplier) {
        if (!spawned.get()) {
            return;
        }
        Player owner = ownerSupplier.get();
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
                    runtime.itemFactory().toPacket(displayApp.displayItem(), owner)
                );
                return;
            }
            primary.clearEquipment();
            for (Map.Entry<EquipmentSlot, GuiItemSpec> entry : appearance.equipment().entrySet()) {
                primary.setEquipment(entry.getKey(), runtime.itemFactory().toPacket(entry.getValue(), owner));
            }
        });
    }

    private void applyTemplateAndUserEquipment(Player owner, @Nullable UserPetData userData) {
        var primary = entityGroup.primary();
        Map<EquipmentSlot, com.github.retrooper.packetevents.protocol.item.ItemStack> customBySlot = null;
        com.github.retrooper.packetevents.protocol.item.ItemStack displayItemOverride = null;
        if (userData != null) {
            Map<String, String> scoped = userData.customEquipmentForPet(definition.id());
            if (!scoped.isEmpty()) {
                boolean displaySwap = EntityCapabilities.supportsItemDisplaySwap(appearance.entityType());
                for (Map.Entry<String, String> entry : scoped.entrySet()) {
                    DecodedEquipment decoded = decodeCustomEquipment(entry.getValue());
                    if (decoded == null) {
                        continue;
                    }
                    if (displaySwap) {
                        displayItemOverride = decoded.packetItem();
                        continue;
                    }
                    try {
                        EquipmentSlot slot = EquipmentSlot.valueOf(entry.getKey());
                        if (EntityCapabilities.resolveTargetSlot(appearance.entityType(), decoded.bukkitItem(), true)
                            .filter(slot::equals).isPresent()) {
                            if (customBySlot == null) {
                                customBySlot = new EnumMap<>(EquipmentSlot.class);
                            }
                            customBySlot.put(slot, decoded.packetItem());
                        }
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
        }

        for (Map.Entry<EquipmentSlot, GuiItemSpec> entry : appearance.equipment().entrySet()) {
            if (customBySlot != null && customBySlot.containsKey(entry.getKey())) {
                continue;
            }
            primary.setEquipment(entry.getKey(), runtime.itemFactory().toPacket(entry.getValue(), owner));
        }
        if (displayItemOverride != null) {
            primary.metadata().set(
                MetadataSchemaRegistry.ITEM_DISPLAY_ITEM,
                EntityDataTypes.ITEMSTACK,
                displayItemOverride
            );
        }
        if (customBySlot != null) {
            for (Map.Entry<EquipmentSlot, com.github.retrooper.packetevents.protocol.item.ItemStack> entry
                : customBySlot.entrySet()) {
                primary.setEquipment(entry.getKey(), entry.getValue());
            }
        }
    }

    private static @Nullable DecodedEquipment decodeCustomEquipment(@Nullable String base64) {
        if (base64 == null || base64.isBlank()) {
            return null;
        }
        DecodedEquipment cached = DECODED_EQUIPMENT_CACHE.getIfPresent(base64);
        if (cached != null) {
            return cached;
        }
        ItemStack item = DefaultInteractionHandlers.deserializeItem(base64);
        if (item == null || EntityCapabilities.isAir(item.getType())) {
            return null;
        }
        DecodedEquipment decoded = new DecodedEquipment(
            item,
            SpigotConversionUtil.fromBukkitItemStack(item)
        );
        DECODED_EQUIPMENT_CACHE.put(base64, decoded);
        return decoded;
    }
}
