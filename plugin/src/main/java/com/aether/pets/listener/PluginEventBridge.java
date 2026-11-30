package com.aether.pets.listener;

import com.aether.pets.config.MessageService;
import com.aether.pets.pet.PetManagerImpl;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.pets.runtime.OwnerStateBuffer;
import com.aether.runtime.scheduler.AetherScheduler;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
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
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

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
        runtime.viewerTracker().refreshPlayerUser(player, player.getLocation());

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
        runtime.clearRename(uuid);
        com.aether.pets.gui.PetMenuGui.clearViewer(uuid);
        runtime.skinService().invalidateMirror(uuid);
        if (runtime.permissionService() != null) {
            runtime.permissionService().invalidate(uuid);
        }
        runtime.viewerTracker().untrackPlayer(uuid);
        runtime.petManagerImpl().unloadUser(uuid);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        runtime.petManagerImpl().despawnPet(event.getEntity().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        PetManagerImpl petManager = runtime.petManagerImpl();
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
        runtime.viewerTracker().refreshPlayerUser(player, player.getLocation());

        PetManagerImpl petManager = runtime.petManagerImpl();
        String worldName = player.getWorld().getName().toLowerCase(Locale.ROOT);
        if (runtime.pluginConfig().settings().normalizedBlacklist().contains(worldName)) {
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

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        Location to = event.getTo();
        runtime.viewerTracker().trackPlayer(event.getPlayer(), to);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (from.getBlockX() == to.getBlockX()
            && from.getBlockY() == to.getBlockY()
            && from.getBlockZ() == to.getBlockZ()) {
            return;
        }
        runtime.viewerTracker().trackPlayer(event.getPlayer(), to);
    }

    // -------------------------------------------------------------------------
    // Owner Impulse Signals (Lock-free Bitmask Emission)
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player victim) {
            double minDamage = runtime.pluginConfig().triggers().reactions().hurtMinDamage();
            double dmg = event.getFinalDamage();
            if (minDamage <= 0.0 ? dmg > 0.0 : dmg >= minDamage) {
                runtime.petManagerImpl().emitOwnerPulse(victim.getUniqueId(), OwnerStateBuffer.PULSE_HURT);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityAttack(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player attacker) {
            runtime.petManagerImpl().emitOwnerPulse(attacker.getUniqueId(), OwnerStateBuffer.PULSE_ATTACK);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSwingInteract(PlayerInteractEvent event) {
        Action action = event.getAction();
        if ((action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK)
            && runtime.pluginConfig().triggers().reactions().attackIncludeSwing()) {
            runtime.petManagerImpl().emitOwnerPulse(event.getPlayer().getUniqueId(), OwnerStateBuffer.PULSE_ATTACK);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onItemConsume(PlayerItemConsumeEvent event) {
        runtime.petManagerImpl().emitOwnerPulse(event.getPlayer().getUniqueId(), OwnerStateBuffer.PULSE_CONSUME);
    }

    // -------------------------------------------------------------------------
    // GUI & Chat Nickname Input
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        if (!runtime.consumeRename(player.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(event.message()).trim();
        runtime.scheduler().runForEntity(player, () -> {
            MessageService messages = runtime.messageService();
            if (text.equalsIgnoreCase("cancel")) {
                messages.send(player, "pet.rename-cancelled");
                return;
            }
            int maxLen = runtime.pluginConfig().settings().maxNicknameLength();
            if (text.length() > maxLen) {
                messages.send(player, "pet.rename-too-long", MessageService.unparsed("max", String.valueOf(maxLen)));
                return;
            }
            runtime.petManagerImpl().setNickname(player, text);
            messages.send(player, "pet.renamed", MessageService.unparsed("nickname", text));
        }, null);
    }
}
