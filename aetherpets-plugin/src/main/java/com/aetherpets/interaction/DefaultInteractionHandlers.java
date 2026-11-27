package com.aetherpets.interaction;

import com.aetherpets.action.GeneralActions;
import com.aetherpets.api.interaction.InteractionContext;
import com.aetherpets.api.interaction.InteractionType;
import com.aetherpets.api.interaction.PetInteractionHandler;
import com.aetherpets.api.pet.ActivePet;
import com.aetherpets.api.pet.UserPetData;
import com.aetherpets.appearance.EntityCapabilities;
import com.aetherpets.config.MainConfig;
import com.aetherpets.config.MessageService;
import com.aetherpets.runtime.AetherPetsRuntime;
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
                return 150;
            }

            @Override
            public boolean handle(InteractionContext ctx) {
                MainConfig.InteractionSettings settings = runtime.pluginConfig().interaction();
                if (!settings.equipEnabled() || !ctx.isOwner() || ctx.type() != InteractionType.RIGHT_CLICK) {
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
                String slotKey = slot.name();

                if (settings.equipMode() == MainConfig.EquipMode.PHYSICAL) {
                    // Refund previously stored physical item in the same slot before consuming new one
                    String oldEncoded = data.customEquipment(slotKey);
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

                data.setCustomEquipment(slotKey, serializeItem(equippedCopy));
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
        if (data != null && !data.customEquipment().isEmpty()) {
            if (mode == MainConfig.EquipMode.PHYSICAL) {
                for (String encoded : data.customEquipment().values()) {
                    ItemStack item = deserializeItem(encoded);
                    if (item != null && item.getType() != Material.AIR) {
                        Map<Integer, ItemStack> leftover = owner.getInventory().addItem(item);
                        leftover.values().forEach(drop -> owner.getWorld().dropItemNaturally(owner.getLocation(), drop));
                    }
                }
            }
            data.clearCustomEquipment();
            runtime.petManagerImpl().markUserDirty(owner.getUniqueId());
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

    public static PetInteractionHandler ownerPettingHandler(Supplier<MainConfig.InteractionSettings> settingsSupplier) {
        ConcurrentHashMap<UUID, Long> lastPetTime = new ConcurrentHashMap<>();
        return new PetInteractionHandler() {
            @Override
            public int priority() {
                return 200;
            }

            @Override
            public boolean handle(InteractionContext ctx) {
                MainConfig.InteractionSettings settings = settingsSupplier.get();
                if (!settings.pettingEnabled() || !ctx.isOwner() || ctx.type() != InteractionType.RIGHT_CLICK) {
                    return false;
                }
                if (isOnCooldown(lastPetTime, ctx.actor().getUniqueId(), settings.pettingCooldownMs())) {
                    return true;
                }
                return ctx.pet().playAction(GeneralActions.petted());
            }
        };
    }

    public static PetInteractionHandler nonOwnerShyHandler(Supplier<MainConfig.InteractionSettings> settingsSupplier) {
        ConcurrentHashMap<UUID, Long> lastShyTime = new ConcurrentHashMap<>();
        return new PetInteractionHandler() {
            @Override
            public int priority() {
                return 250;
            }

            @Override
            public boolean handle(InteractionContext ctx) {
                if (ctx.isOwner() || (ctx.type() != InteractionType.RIGHT_CLICK && ctx.type() != InteractionType.SHIFT_RIGHT_CLICK)) {
                    return false;
                }
                long cooldownMs = Math.max(800L, settingsSupplier.get().pettingCooldownMs());
                if (isOnCooldown(lastShyTime, ctx.actor().getUniqueId(), cooldownMs)) {
                    return true;
                }
                return ctx.pet().playAction(GeneralActions.shyDodge());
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
