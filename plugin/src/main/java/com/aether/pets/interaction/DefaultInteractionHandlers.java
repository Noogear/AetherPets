package com.aether.pets.interaction;

import com.aether.common.cooldown.CooldownManager;
import com.aether.item.InventorySerializer;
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
import com.aether.config.paper.MessageBundle;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.item.InventoryDrops;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import org.bukkit.Material;
import com.aether.config.paper.SoundSpec;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
                if (!runtime.permissionService().hasPermission(owner, "aetherpets.equip")) {
                    runtime.messageService().send(owner, "common.no-permission");
                    return true;
                }

                MainConfig.EquipFilterSettings filter = settings.equipFilter();
                if (held.getType() == filter.resolvedUnequipMaterial()) {
                    if (!EntityCapabilities.supportsAnyEquipment(pet.appearance().entityType())) {
                        runtime.messageService().send(owner, "pet.equip-unsupported");
                        return true;
                    }
                    clearEquippedItems(runtime, owner, pet, settings.equipMode());
                    playConfiguredSound(runtime, owner, settings.unequipSound());
                    runtime.messageService().send(owner, "pet.equip-cleared");
                    return true;
                }

                Optional<EquipmentSlot> slotOpt = EntityCapabilities.resolveTargetSlot(
                    pet.appearance().entityType(),
                    held,
                    filter.allowCustomHats()
                );
                if (slotOpt.isEmpty()) {
                    return false;
                }

                if (!isEquipItemAllowed(held, filter)) {
                    runtime.messageService().send(owner, "pet.equip-blocked");
                    return true;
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
                        if (!InventoryDrops.isEmpty(oldItem)) {
                            InventoryDrops.giveOrDropAtPlayer(owner, List.of(oldItem));
                        }
                    }
                    if (held.getAmount() > 1) {
                        held.setAmount(held.getAmount() - 1);
                    } else {
                        owner.getInventory().setItemInMainHand(ItemStack.empty());
                    }
                }

                data.setCustomEquipmentForPet(petId, slotKey, serializeItem(equippedCopy));
                runtime.petManagerImpl().markUserDirty(owner.getUniqueId());
                pet.setCustomEquipment(slot, equippedCopy);

                playConfiguredSound(runtime, owner, settings.equipSound());
                String localizedSlot = localizeSlot(runtime.messageService(), owner, slot);
                net.kyori.adventure.text.Component itemComponent = (held.hasItemMeta()
                    && held.getItemMeta().hasDisplayName()
                    && held.getItemMeta().displayName() != null)
                    ? held.getItemMeta().displayName()
                    : net.kyori.adventure.text.Component.translatable(held);
                runtime.messageService().send(
                    owner,
                    "pet.equipped",
                    MessageBundle.component("item", itemComponent),
                    MessageBundle.unparsed("slot", localizedSlot)
                );
                return true;
            }
        };
    }

    private static boolean isEquipItemAllowed(ItemStack item, MainConfig.EquipFilterSettings filter) {
        if (!filter.isItemAllowed(item)) {
            return false;
        }
        var meta = item.getItemMeta();
        if (meta == null) {
            return true;
        }
        if (filter.blockNamedItems() && meta.hasDisplayName()) {
            return false;
        }
        if (filter.blockEnchantedItems() && meta.hasEnchants()) {
            return false;
        }
        if (filter.blockCustomItems()) {
            if (meta.hasItemModel() || !meta.getPersistentDataContainer().getKeys().isEmpty()) {
                return false;
            }
            var cmd = meta.getCustomModelDataComponent();
            if (!cmd.getFloats().isEmpty() || !cmd.getFlags().isEmpty()
                || !cmd.getStrings().isEmpty() || !cmd.getColors().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static void playConfiguredSound(AetherPetsRuntime runtime, Player owner, SoundSpec spec) {
        if (spec == null || spec.isSilent()) {
            return;
        }
        var global = runtime.pluginConfig().triggers().global();
        if (!global.soundEnabled() || global.soundVolumeScale() <= 0.0f) {
            return;
        }
        SoundSpec scaled = SoundSpec.of(spec.key(), spec.source(), spec.volume() * global.soundVolumeScale(), spec.pitch());
        scaled.playAt(owner, owner.getLocation());
    }

    private static String localizeSlot(MessageBundle messages, Player owner, EquipmentSlot slot) {
        String key = "equipment.slot." + slot.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
        String localized = messages.raw(owner.locale(), key);
        return localized.isEmpty() ? slot.name() : localized;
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
                        if (!InventoryDrops.isEmpty(item)) {
                            InventoryDrops.giveOrDropAtPlayer(owner, List.of(item));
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
        byte[] bytes = InventorySerializer.serializeItem(item);
        return bytes != null ? Base64.getEncoder().encodeToString(bytes) : "";
    }

    public static ItemStack deserializeItem(String base64) {
        if (base64 == null || base64.isBlank()) {
            return null;
        }
        try {
            return InventorySerializer.deserializeItem(Base64.getDecoder().decode(base64));
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static PetInteractionHandler ownerFeedHandler(
        Supplier<ActionTriggerConfig> triggersSupplier,
        ActionRegistryImpl actionRegistry
    ) {
        CooldownManager cooldowns = new CooldownManager();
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
                if (InventoryDrops.isEmpty(held) || !settings.feedItems().contains(held.getType())) {
                    return false;
                }
                if (!cooldowns.tryAcquire(ctx.actor().getUniqueId(), "feed", settings.feedCooldownMs())) {
                    return true;
                }
                PetAction action = feedPoolCache.pickRandom(
                    triggers,
                    settings.feedPool(),
                    actionRegistry,
                    ctx.pet().appearance().entityType()
                );
                if (action != null && ctx.pet().playAction(action)) {
                    if (settings.feedConsumeItem() && ctx.actor().getGameMode() != org.bukkit.GameMode.CREATIVE) {
                        if (held.getAmount() > 1) {
                            held.setAmount(held.getAmount() - 1);
                        } else {
                            ctx.actor().getInventory().setItemInMainHand(ItemStack.empty());
                        }
                    }
                    return true;
                }
                return false;
            }
        };
    }

    public static PetInteractionHandler ownerLeftClickHandler(
        Supplier<ActionTriggerConfig> triggersSupplier,
        ActionRegistryImpl actionRegistry
    ) {
        CooldownManager cooldowns = new CooldownManager();
        EntityBoundPoolCache leftPoolCache = new EntityBoundPoolCache();
        EntityBoundPoolCache shiftLeftPoolCache = new EntityBoundPoolCache();
        return new PetInteractionHandler() {
            @Override
            public int priority() {
                return 180;
            }

            @Override
            public boolean handle(InteractionContext ctx) {
                if (!ctx.isOwner()) {
                    return false;
                }
                ActionTriggerConfig triggers = triggersSupplier.get();
                ActionTriggerConfig.InteractionTriggerSettings settings = triggers.interaction();
                boolean sneakingClick = ctx.type() == InteractionType.SHIFT_LEFT_CLICK;
                if (!sneakingClick && ctx.type() != InteractionType.LEFT_CLICK) {
                    return false;
                }
                if (sneakingClick && !settings.shiftLeftClickEnabled()) {
                    return false;
                }
                if (!sneakingClick && !settings.leftClickEnabled()) {
                    return false;
                }
                String key = sneakingClick ? "shift_left_click" : "left_click";
                long cd = sneakingClick ? settings.shiftLeftClickCooldownMs() : settings.leftClickCooldownMs();
                if (cd > 0L && !cooldowns.tryAcquire(ctx.actor().getUniqueId(), key, cd)) {
                    return true;
                }
                CompiledActionPool pool = sneakingClick ? settings.shiftLeftClickPool() : settings.leftClickPool();
                EntityBoundPoolCache cache = sneakingClick ? shiftLeftPoolCache : leftPoolCache;
                PetAction action = cache.pickRandom(
                    triggers,
                    pool,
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
        CooldownManager cooldowns = new CooldownManager();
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
                if (!cooldowns.tryAcquire(ctx.actor().getUniqueId(), "petting", settings.pettingCooldownMs())) {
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
        CooldownManager cooldowns = new CooldownManager();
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
                long cooldownMs = Math.max(0L, settings.nonOwnerCooldownMs());
                if (cooldownMs > 0L && !cooldowns.tryAcquire(ctx.actor().getUniqueId(), "shy", cooldownMs)) {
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
}
