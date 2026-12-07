package com.aether.pets.listener;

import com.aether.config.paper.MessageBundle;
import com.aether.pets.pet.PetManagerImpl;
import com.aether.pets.pet.ActivePetImpl;
import io.papermc.paper.event.player.PlayerStopUsingItemEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.event.player.PlayerToggleSprintEvent;
import org.bukkit.event.player.PlayerBedEnterEvent;
import org.bukkit.event.player.PlayerBedLeaveEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.EntityToggleSwimEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.pets.runtime.OwnerStateChannel;
import com.aether.runtime.scheduler.AetherScheduler;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.Locale;
import java.util.UUID;

/**
 * Single consolidated Bukkit event bridge routing player lifecycle, spatial tracking,
 * owner action impulses, and GUI/chat interactions through {@link AetherPetsRuntime}.
 */
public final class PluginEventBridge implements Listener {

    private final AetherPetsRuntime runtime;

    public PluginEventBridge(AetherPetsRuntime runtime) {
        this.runtime = runtime;
    }

    // -------------------------------------------------------------------------
    // Player Lifecycle & Spatial Tracking
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        runtime.skinService().refreshIfChanged(player);

        PetManagerImpl petManager = runtime.petManagerImpl();
        AetherScheduler scheduler = runtime.scheduler();
        petManager.loadUser(player).thenAccept(data -> {
            if (!data.enabled()) {
                return;
            }
            scheduler.runForEntityLater(player, () -> {
                if (player.isOnline()) {
                    petManager.spawnPet(player, data.selectedPetId());
                }
            }, null, 2L);
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        com.aether.pets.gui.PetMenuGui.clearViewer(uuid);
        runtime.skinService().invalidatePlayer(uuid);
        if (runtime.permissionService() != null) {
            runtime.permissionService().invalidate(uuid);
        }
        runtime.viewerTracker().untrackPlayer(uuid);
        runtime.petManagerImpl().unloadUser(uuid);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        var pet = active(event.getEntity());
        if (pet != null) pet.refreshOwnerContext(event.getEntity(), false);
        if (runtime.pluginConfig().settings().despawnOnDeath()) {
            runtime.petManagerImpl().despawnPet(event.getEntity().getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        var pet = active(player);
        if (pet != null) pet.refreshOwnerContext(player, true);
        PetManagerImpl petManager = runtime.petManagerImpl();
        if (runtime.skinService().refreshIfChanged(player)) {
            petManager.refreshLiveSkin(player.getUniqueId());
        }
        petManager.getUserData(player.getUniqueId()).ifPresent(data -> {
            if (!data.enabled()) {
                return;
            }
            String targetPet = data.randomOnRespawn()
                ? petManager.pickRandomPetId(player, data.selectedPetId())
                : data.selectedPetId();
            if (!targetPet.equals(data.selectedPetId())) {
                data.setSelectedPetId(targetPet);
                petManager.markUserDirty(player.getUniqueId());
            }
            runtime.scheduler().runForEntityLater(player, () -> {
                if (player.isOnline() && !player.isDead()) {
                    petManager.spawnPet(player, targetPet);
                }
            }, null, 5L);
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        var pet = active(player);
        if (pet != null) pet.refreshOwnerContext(player, null);

        PetManagerImpl petManager = runtime.petManagerImpl();
        if (runtime.skinService().refreshIfChanged(player)) {
            petManager.refreshLiveSkin(player.getUniqueId());
        }
        String worldName = player.getWorld().getName();
        if (!runtime.pluginConfig().settings().isWorldAllowed(worldName)) {
            petManager.despawnPet(player.getUniqueId());
            return;
        }
        petManager.getUserData(player.getUniqueId()).ifPresent(data -> {
            if (data.enabled() && petManager.getActivePet(player.getUniqueId()).isEmpty()) {
                runtime.scheduler().runForEntityLater(
                    player,
                    () -> petManager.spawnPet(player, data.selectedPetId()),
                    null,
                    2L
                );
            }
        });
    }

    private ActivePetImpl active(Player player) {
        return runtime.petManagerImpl().getActivePet(player.getUniqueId()).orElse(null) instanceof ActivePetImpl pet ? pet : null;
    }

    private void flag(org.bukkit.entity.Entity entity, int flag, boolean value) {
        if (entity instanceof Player player) {
            var pet = active(player);
            if (pet != null) pet.setOwnerFlag(flag, value);
        }
    }

    private void refreshContext(Player player) {
        var pet = active(player);
        if (pet != null) runtime.scheduler().runForEntityLater(player, () -> pet.refreshOwnerContext(player, null), null, 1L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSneak(PlayerToggleSneakEvent event) {
        flag(event.getPlayer(), OwnerStateChannel.FLAG_SNEAKING, event.isSneaking());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSprint(PlayerToggleSprintEvent event) {
        flag(event.getPlayer(), OwnerStateChannel.FLAG_SPRINTING, event.isSprinting());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwim(EntityToggleSwimEvent event) {
        flag(event.getEntity(), OwnerStateChannel.FLAG_SWIMMING, event.isSwimming());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent event) {
        flag(event.getEntity(), OwnerStateChannel.FLAG_GLIDING, event.isGliding());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBedEnter(PlayerBedEnterEvent event) {
        flag(event.getPlayer(), OwnerStateChannel.FLAG_SLEEPING, true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBedLeave(PlayerBedLeaveEvent event) {
        flag(event.getPlayer(), OwnerStateChannel.FLAG_SLEEPING, false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMount(EntityMountEvent event) {
        flag(event.getEntity(), OwnerStateChannel.FLAG_RIDING, true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDismount(EntityDismountEvent event) {
        flag(event.getEntity(), OwnerStateChannel.FLAG_RIDING, false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameMode(PlayerGameModeChangeEvent event) {
        refreshContext(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEffect(EntityPotionEffectEvent event) {
        if (event.getModifiedType().equals(org.bukkit.potion.PotionEffectType.INVISIBILITY)
                && event.getEntity() instanceof Player player) refreshContext(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onStopUsing(PlayerStopUsingItemEvent event) {
        flag(event.getPlayer(), OwnerStateChannel.FLAG_HAND_RAISED, false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHeldItem(PlayerItemHeldEvent event) {
        flag(event.getPlayer(), OwnerStateChannel.FLAG_HAND_RAISED, false);
    }

    // -------------------------------------------------------------------------
    // Owner Impulse Signals (Lock-free Bitmask Emission)
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player victim) {
            runtime.petManagerImpl().markInCombat(victim.getUniqueId());
            double minDamage = runtime.pluginConfig().triggers().reactions().hurtMinDamage();
            double dmg = event.getFinalDamage();
            if (minDamage <= 0.0 ? dmg > 0.0 : dmg >= minDamage) {
                runtime.petManagerImpl().emitOwnerPulse(victim.getUniqueId(), OwnerStateChannel.PULSE_HURT);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityAttack(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player attacker) {
            runtime.petManagerImpl().markInCombat(attacker.getUniqueId());
            runtime.petManagerImpl().emitOwnerPulse(attacker.getUniqueId(), OwnerStateChannel.PULSE_ATTACK);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSwingInteract(PlayerInteractEvent event) {
        Action action = event.getAction();
        if ((action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK)
                && event.useItemInHand() != org.bukkit.event.Event.Result.DENY && active(event.getPlayer()) != null) {
            Player player = event.getPlayer();
            runtime.scheduler().runForEntityLater(player,
                    () -> flag(player, OwnerStateChannel.FLAG_HAND_RAISED, player.isHandRaised()), null, 1L);
        }
        if ((action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK)
            && runtime.pluginConfig().triggers().reactions().attackIncludeSwing()) {
            runtime.petManagerImpl().emitOwnerPulse(event.getPlayer().getUniqueId(), OwnerStateChannel.PULSE_ATTACK);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onItemConsume(PlayerItemConsumeEvent event) {
        flag(event.getPlayer(), OwnerStateChannel.FLAG_HAND_RAISED, false);
        runtime.petManagerImpl().emitOwnerPulse(event.getPlayer().getUniqueId(), OwnerStateChannel.PULSE_CONSUME);
    }
}
