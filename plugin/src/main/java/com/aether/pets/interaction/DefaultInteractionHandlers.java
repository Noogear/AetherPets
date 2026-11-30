package com.aether.pets.interaction;

import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.action.script.ActionTriggerConfig;
import com.aether.pets.action.script.CompiledActionPool;
import com.aether.pets.api.action.PetAction;
import com.aether.pets.api.interaction.InteractionContext;
import com.aether.pets.api.interaction.InteractionType;
import com.aether.pets.api.interaction.PetInteractionHandler;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.pets.config.MainConfig;
import com.aether.pets.config.MessageService;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Built-in interaction handlers: sneak-right-click menu, right-click equipment dressing,
 * owner petting with cooldown, and non-owner shy dodge reaction.
 */
public final class DefaultInteractionHandlers {

    private DefaultInteractionHandlers() {
    }

    public static PetInteractionHandler ownerEquipHandler(AetherPetsRuntime runtime) {
        return new PetInteractionHandler() {
            @Override
            public int priority() {
                return 90;
            }

            @Override
            public boolean handle(InteractionContext ctx) {
                MainConfig.InteractionSettings settings = runtime.pluginConfig().interaction();
                InteractionType expectedType = settings.equipRequireSneak()
                    ? InteractionType.SHIFT_RIGHT_CLICK
                    : InteractionType.RIGHT_CLICK;
                if (!settings.equipEnabled() || !ctx.isOwner() || ctx.type() != expectedType) {
                    return false;
                }

                Player owner = ctx.actor();
                ActivePet pet = ctx.pet();
                ItemStack held = owner.getInventory().getItemInMainHand();
                if (held == null || held.getType() == Material.AIR) {
                    return false;
                }

                if (held.getType() == Material.SHEARS) {
                    if (!EntityCapabilities.supportsAnyEquipment(pet.appearance().entityType())) {
                        return false;
                    }
                    clearEquippedItems(runtime, owner, pet, settings.equipMode());
                    owner.playSound(owner.getLocation(), Sound.ENTITY_SHEEP_SHEAR, 0.7f, 1.2f);
                    runtime.messageService().send(owner, "pet-equip-cleared");
                    return true;
                }

                Optional<EquipmentSlot> slotOpt = EntityCapabilities.resolveTargetSlot(
                    pet.appearance().entityType(),
                    held.getType()
                );
                if (slotOpt.isEmpty()) {
                    return false;
                }

                EquipmentSlot slot = slotOpt.get();
                ItemStack equippedCopy = held.clone();
                equippedCopy.setAmount(1);

                UserPetData data = runtime.petManagerImpl().getOrCreateUserData(owner);
                String petId = pet.definition().id();
                String slotKey = slot.name();

                if (settings.equipMode() == MainConfig.EquipMode.PHYSICAL) {
                    // Refund previously stored physical item in the same slot for this pet before consuming new one
                    String oldEncoded = data.customEquipmentForPet(petId, slotKey);
                    if (oldEncoded != null) {
                        ItemStack oldItem = deserializeItem(oldEncoded);
                        if (oldItem != null && oldItem.getType() != Material.AIR) {
                            Map<Integer, ItemStack> leftover = owner.getInventory().addItem(oldItem);
                            leftover.values().forEach(drop -> owner.getWorld().dropItemNaturally(owner.getLocation(), drop));
                        }
                    }
                    if (held.getAmount() > 1) {
                        held.setAmount(held.getAmount() - 1);
                    } else {
                        owner.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
                    }
                }

                data.setCustomEquipmentForPet(petId, slotKey, serializeItem(equippedCopy));
                runtime.petManagerImpl().markUserDirty(owner.getUniqueId());
                pet.setCustomEquipment(slot, equippedCopy);

                owner.playSound(owner.getLocation(), Sound.ITEM_ARMOR_EQUIP_GENERIC, 0.75f, 1.15f);
                runtime.messageService().send(
                    owner,
                    "pet-equipped",
                    MessageService.unparsed("item", held.getType().name()),
                    MessageService.unparsed("slot", slotKey)
                );
                return true;
            }
        };
    }

    public static void clearEquippedItems(
        AetherPetsRuntime runtime,
        Player owner,
        ActivePet pet,
        MainConfig.EquipMode mode
    ) {
        UserPetData data = runtime.petManagerImpl().getUserData(owner.getUniqueId()).orElse(null);
        String targetPetId = pet != null ? pet.definition().id() : (data != null ? data.selectedPetId() : null);
        if (data != null && targetPetId != null) {
            Map<String, String> cleared = data.clearCustomEquipmentForPet(targetPetId);
            if (!cleared.isEmpty()) {
                if (mode == MainConfig.EquipMode.PHYSICAL) {
                    for (String encoded : cleared.values()) {
                        ItemStack item = deserializeItem(encoded);
                        if (item != null && item.getType() != Material.AIR) {
                            Map<Integer, ItemStack> leftover = owner.getInventory().addItem(item);
                            leftover.values().forEach(drop -> owner.getWorld().dropItemNaturally(owner.getLocation(), drop));
                        }
                    }
                }
                runtime.petManagerImpl().markUserDirty(owner.getUniqueId());
            }
        }
        if (pet != null) {
            pet.clearCustomEquipment();
        }
    }

    public static String serializeItem(ItemStack item) {
        return Base64.getEncoder().encodeToString(item.serializeAsBytes());
    }

    public static ItemStack deserializeItem(String base64) {
        if (base64 == null || base64.isBlank()) {
            return null;
        }
        try {
            byte[] raw = Base64.getDecoder().decode(base64);
            return ItemStack.deserializeBytes(raw);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static PetInteractionHandler ownerFeedHandler(
        Supplier<ActionTriggerConfig> triggersSupplier,
        ActionRegistryImpl actionRegistry
    ) {
        ConcurrentHashMap<UUID, Long> lastFeedTime = new ConcurrentHashMap<>();
        EntityBoundPoolCache feedPoolCache = new EntityBoundPoolCache();
        return new PetInteractionHandler() {
            @Override
            public int priority() {
                return 140;
            }

            @Override
            public boolean handle(InteractionContext ctx) {
                ActionTriggerConfig triggers = triggersSupplier.get();
                ActionTriggerConfig.InteractionTriggerSettings settings = triggers.interaction();
                if (!settings.feedEnabled() || !ctx.isOwner() || ctx.type() != InteractionType.RIGHT_CLICK) {
                    return false;
                }
                ItemStack held = ctx.actor().getInventory().getItemInMainHand();
                if (held == null || held.getAmount() <= 0 || !settings.feedItems().contains(held.getType())) {
                    return false;
                }
                if (isOnCooldown(lastFeedTime, ctx.actor().getUniqueId(), settings.feedCooldownMs())) {
                    return true;
                }
                PetAction action = feedPoolCache.pickRandom(
                    triggers,
                    settings.feedPool(),
                    actionRegistry,
                    ctx.pet().appearance().entityType()
                );
                return action != null && ctx.pet().playAction(action);
            }
        };
    }

    public static PetInteractionHandler ownerPettingHandler(
        Supplier<ActionTriggerConfig> triggersSupplier,
        ActionRegistryImpl actionRegistry
    ) {
        ConcurrentHashMap<UUID, Long> lastPetTime = new ConcurrentHashMap<>();
        EntityBoundPoolCache pettingPoolCache = new EntityBoundPoolCache();
        return new PetInteractionHandler() {
            @Override
            public int priority() {
                return 200;
            }

            @Override
            public boolean handle(InteractionContext ctx) {
                ActionTriggerConfig triggers = triggersSupplier.get();
                ActionTriggerConfig.InteractionTriggerSettings settings = triggers.interaction();
                if (!settings.pettingEnabled() || !ctx.isOwner() || ctx.type() != InteractionType.RIGHT_CLICK) {
                    return false;
                }
                if (isOnCooldown(lastPetTime, ctx.actor().getUniqueId(), settings.pettingCooldownMs())) {
                    return true;
                }
                PetAction action = pettingPoolCache.pickRandom(
                    triggers,
                    settings.pettedPool(),
                    actionRegistry,
                    ctx.pet().appearance().entityType()
                );
                return action != null && ctx.pet().playAction(action);
            }
        };
    }

    public static PetInteractionHandler nonOwnerShyHandler(
        Supplier<ActionTriggerConfig> triggersSupplier,
        ActionRegistryImpl actionRegistry
    ) {
        ConcurrentHashMap<UUID, Long> lastShyTime = new ConcurrentHashMap<>();
        EntityBoundPoolCache shyPoolCache = new EntityBoundPoolCache();
        return new PetInteractionHandler() {
            @Override
            public int priority() {
                return 250;
            }

            @Override
            public boolean handle(InteractionContext ctx) {
                ActionTriggerConfig triggers = triggersSupplier.get();
                ActionTriggerConfig.InteractionTriggerSettings settings = triggers.interaction();
                if (!settings.nonOwnerEnabled()
                    || ctx.isOwner()
                    || (ctx.type() != InteractionType.RIGHT_CLICK && ctx.type() != InteractionType.SHIFT_RIGHT_CLICK)) {
                    return false;
                }
                long cooldownMs = Math.max(200L, settings.nonOwnerCooldownMs());
                if (isOnCooldown(lastShyTime, ctx.actor().getUniqueId(), cooldownMs)) {
                    return true;
                }
                PetAction action = shyPoolCache.pickRandom(
                    triggers,
                    settings.nonOwnerPool(),
                    actionRegistry,
                    ctx.pet().appearance().entityType()
                );
                return action != null && ctx.pet().playAction(action);
            }
        };
    }

    public static PetInteractionHandler ownerSneakMenuHandler(
        Supplier<MainConfig.InteractionSettings> settingsSupplier,
        Consumer<Player> openMenuAction
    ) {
        return new PetInteractionHandler() {
            @Override
            public int priority() {
                return 100;
            }

            @Override
            public boolean handle(InteractionContext ctx) {
                if (!settingsSupplier.get().sneakRightClickMenu()
                    || !ctx.isOwner()
                    || ctx.type() != InteractionType.SHIFT_RIGHT_CLICK) {
                    return false;
                }
                openMenuAction.accept(ctx.actor());
                return true;
            }
        };
    }

    private static final class EntityBoundPoolCache {

        private volatile long cachedTriggerRev = -1L;
        private volatile long cachedRegistryRev = -1L;
        private final ConcurrentHashMap<com.github.retrooper.packetevents.protocol.entity.type.EntityType, CompiledActionPool.BoundPool> byType =
            new ConcurrentHashMap<>();

        @org.jetbrains.annotations.Nullable PetAction pickRandom(
            ActionTriggerConfig triggers,
            CompiledActionPool sourcePool,
            ActionRegistryImpl registry,
            com.github.retrooper.packetevents.protocol.entity.type.EntityType entityType
        ) {
            long trigRev = triggers.revision();
            long regRev = registry.revision();
            if (trigRev != cachedTriggerRev || regRev != cachedRegistryRev) {
                byType.clear();
                cachedTriggerRev = trigRev;
                cachedRegistryRev = regRev;
            }
            CompiledActionPool.BoundPool bound = byType.computeIfAbsent(
                entityType,
                et -> sourcePool.bind(registry, et)
            );
            return bound.createRandom();
        }
    }

    private static boolean isOnCooldown(ConcurrentHashMap<UUID, Long> map, UUID uuid, long cooldownMs) {
        if (cooldownMs <= 0L) {
            return false;
        }
        long now = System.currentTimeMillis();
        Long prev = map.get(uuid);
        if (prev != null && (now - prev) < cooldownMs) {
            return true;
        }
        map.put(uuid, now);
        if (map.size() > 1024) {
            map.entrySet().removeIf(e -> (now - e.getValue()) > cooldownMs * 4L);
        }
        return false;
    }
}
