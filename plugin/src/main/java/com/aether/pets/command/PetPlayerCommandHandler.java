package com.aether.pets.command;

import com.aether.command.Reply;
import com.aether.config.paper.MessageBundle;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.api.action.ActionRegistry;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.pets.gui.PetMenuGui;
import com.aether.pets.hook.PermissionService;
import com.aether.pets.interaction.DefaultInteractionHandlers;
import com.aether.pets.pet.PetManagerImpl;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.runtime.scheduler.AetherScheduler;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * Player-facing subcommand handler for pet selection, visibility, renaming, equipment clearing,
 * and clickable action browsing/playback.
 */
final class PetPlayerCommandHandler {

    private final AetherPetsRuntime runtime;
    private final PetManagerImpl petManager;
    private final ActionRegistry actionRegistry;
    private final PermissionService permissions;
    private final MessageBundle messages;
    private final AetherScheduler scheduler;
    private final PetCommandSuggestions suggestions;

    PetPlayerCommandHandler(AetherPetsRuntime runtime, PetCommandSuggestions suggestions) {
        this.runtime = runtime;
        this.petManager = runtime.petManagerImpl();
        this.actionRegistry = runtime.actionRegistry();
        this.permissions = runtime.permissionService();
        this.messages = runtime.messageService();
        this.scheduler = runtime.scheduler();
        this.suggestions = suggestions;
    }

    void openMenu(Player player) {
        new PetMenuGui(runtime, player, 0).open();
    }

    void setPet(Player player, PetDefinition def) {
        if (!permissions.hasPermission(player, def.permission())) {
            messages.send(player, "pet.no-permission", MessageBundle.unparsed("pet", def.id()));
            return;
        }
        String worldName = player.getWorld().getName();
        if (!petManager.pluginConfig().settings().isWorldAllowed(worldName)) {
            messages.send(player, "pet.world-blacklisted", MessageBundle.unparsed("world", worldName));
            return;
        }
        petManager.switchPet(player, def.id()).thenAccept(ok -> {
            if (ok) {
                scheduler.runForEntity(player, () ->
                    messages.send(
                        player,
                        "pet.switched",
                        MessageBundle.unparsed("pet", def.id()),
                        MessageBundle.component("pet_name", messages.deserialize(def.displayName()))
                    ), null);
            }
        });
    }

    void rename(Player player, String name) {
        petManager.tryApplyNickname(player, name);
    }

    void restorePersistedPet(Player player) {
        petManager.restorePersistedPet(player).thenRun(() ->
            scheduler.runForEntity(player, () -> messages.send(player, "action.restored"), null)
        );
    }

    Reply equipClear(Player player) {
        ActivePet pet = petManager.getActivePet(player.getUniqueId()).orElse(null);
        DefaultInteractionHandlers.clearEquippedItems(
            runtime, player, pet, runtime.pluginConfig().interaction().equipMode()
        );
        return Reply.of("pet.equip-cleared");
    }

    Reply applyVisibility(Player player, @Nullable Boolean explicitState) {
        boolean current = petManager.getUserData(player.getUniqueId()).map(d -> d.enabled()).orElse(true);
        boolean next = explicitState != null ? explicitState : !current;
        petManager.setEnabled(player, next);
        return Reply.of(next ? "pet.enabled" : "pet.disabled");
    }

    Reply applyNametag(Player player, @Nullable Boolean explicitState) {
        boolean current = petManager.getUserData(player.getUniqueId()).map(d -> d.nicknameVisible()).orElse(false);
        boolean next = explicitState != null ? explicitState : !current;
        petManager.setNicknameVisible(player, next);
        return Reply.of(next ? "pet.nametag-shown" : "pet.nametag-hidden");
    }

    Reply applyRandom(Player player, @Nullable Boolean explicitState) {
        boolean current = petManager.getUserData(player.getUniqueId()).map(d -> d.randomOnRespawn()).orElse(false);
        boolean next = explicitState != null ? explicitState : !current;
        petManager.setRandomOnRespawn(player, next);
        return Reply.of(next ? "pet.random-enabled" : "pet.random-disabled");
    }

    Reply playPetAction(Player player, String actionId) {
        Optional<ActivePet> petOpt = petManager.getActivePet(player.getUniqueId());
        if (petOpt.isEmpty()) {
            return Reply.of("pet.no-active");
        }
        ActivePet pet = petOpt.get();
        if (actionId.equalsIgnoreCase("stop")) {
            pet.actionMachine().stopCurrent();
            return Reply.of("action.stopped");
        }
        var actionOpt = actionRegistry.createForEntity(actionId, pet.appearance().entityType());
        if (actionOpt.isEmpty()) {
            return Reply.of("action.not-found", "action", actionId);
        }
        boolean started = pet.playAction(actionOpt.get());
        return Reply.of(started ? "action.started" : "action.blocked", "action", actionId);
    }

    void handleActionList(CommandSender sender, @Nullable String targetArg) {
        EntityType targetType;
        if (targetArg == null || targetArg.isBlank()) {
            if (!(sender instanceof Player player)) {
                targetType = EntityTypes.ALLAY;
            } else {
                targetType = petManager.getActivePet(player.getUniqueId())
                    .map(p -> p.appearance().entityType())
                    .orElse(null);
                if (targetType == null) {
                    messages.send(sender, "pet.no-active");
                    return;
                }
            }
        } else {
            targetType = suggestions.resolveEntityOrPet(targetArg);
            if (targetType == null) {
                messages.send(sender, "action.test-unsupported", MessageBundle.unparsed("entity", targetArg));
                return;
            }
        }
        if (!(actionRegistry instanceof ActionRegistryImpl impl)) {
            return;
        }
        Locale locale = PetAdminCommandHandler.senderLocale(sender);
        ActionRegistryImpl.EntityActionProfile profile = impl.describeForEntity(targetType);
        String entityKey = targetType.getName().getKey();
        String primaryCmd = runtime.pluginConfig().commands().primary();

        messages.send(
            sender,
            "action.list-header",
            MessageBundle.unparsed("entity", entityKey),
            MessageBundle.unparsed("archetype", localizeArchetype(locale, profile.archetype()))
        );

        sendActionListLine(sender, messages.raw(locale, "action.list-label-special"),
            clickableAction(primaryCmd, profile.specialActionId(), messages.raw(locale, "action.list-tooltip-special"), NamedTextColor.GOLD));

        if (!profile.exclusiveActions().isEmpty()) {
            sendActionListLine(sender, messages.raw(locale, "action.list-label-exclusive"),
                formatMetaLinks(locale, primaryCmd, profile.exclusiveActions(), NamedTextColor.AQUA));
        }

        List<ActionRegistryImpl.ActionMeta> idle = new ArrayList<>();
        List<ActionRegistryImpl.ActionMeta> general = new ArrayList<>();
        for (var meta : profile.generalActions()) {
            switch (meta.category()) {
                case IDLE -> idle.add(meta);
                default -> general.add(meta);
            }
        }
        if (!idle.isEmpty()) {
            sendActionListLine(sender, messages.raw(locale, "action.list-label-idle"),
                formatMetaLinks(locale, primaryCmd, idle, NamedTextColor.GREEN));
        }
        if (!general.isEmpty()) {
            sendActionListLine(sender, messages.raw(locale, "action.list-label-general"),
                formatMetaLinks(locale, primaryCmd, general, NamedTextColor.WHITE));
        }

        String reactTooltipTpl = messages.raw(locale, "action.list-tooltip-reaction");
        String routeTooltipTpl = messages.raw(locale, "action.list-tooltip-route");
        TextComponent.Builder reactBuilder = Component.text();
        boolean first = true;
        for (Map.Entry<String, String> entry : profile.reactionRoutes().entrySet()) {
            if (!first) {
                reactBuilder.append(Component.text(", ", NamedTextColor.DARK_GRAY));
            }
            first = false;
            String key = entry.getKey();
            String mapped = entry.getValue();
            String tooltip = mapped.equals(key)
                ? reactTooltipTpl.replace("{action}", key)
                : routeTooltipTpl.replace("{target}", mapped);
            reactBuilder.append(clickableAction(primaryCmd, key, tooltip, NamedTextColor.LIGHT_PURPLE));
            if (!mapped.equals(key)) {
                reactBuilder.append(Component.text("(" + mapped + ")", NamedTextColor.DARK_GRAY));
            }
        }
        sendActionListLine(sender, messages.raw(locale, "action.list-label-reactions"), reactBuilder.build());
        messages.send(sender, "action.list-footer");
    }

    private void sendActionListLine(CommandSender sender, String label, Component itemsComponent) {
        messages.send(
            sender,
            "action.list-line",
            MessageBundle.parsed("label", label),
            MessageBundle.component("items", itemsComponent)
        );
    }

    private Component formatMetaLinks(
        @Nullable Locale locale,
        String primaryCmd,
        List<ActionRegistryImpl.ActionMeta> metas,
        TextColor color
    ) {
        String clickTpl = messages.raw(locale, "action.list-tooltip-click-play");
        TextComponent.Builder sb = Component.text();
        for (int i = 0; i < metas.size(); i++) {
            if (i > 0) {
                sb.append(Component.text(", ", NamedTextColor.DARK_GRAY));
            }
            var meta = metas.get(i);
            String desc = meta.description().isEmpty() ? clickTpl.replace("{action}", meta.id()) : meta.description();
            sb.append(clickableAction(primaryCmd, meta.id(), desc, color));
        }
        return sb.build();
    }

    private static Component clickableAction(String primaryCmd, String id, String tooltip, TextColor color) {
        return Component.text(id, color)
            .hoverEvent(HoverEvent.showText(Component.text(tooltip, NamedTextColor.GRAY)))
            .clickEvent(ClickEvent.runCommand("/" + primaryCmd + " action " + id));
    }

    private String localizeArchetype(@Nullable Locale locale, EntityCapabilities.Archetype archetype) {
        return PetAdminCommandHandler.localizeArchetype(messages, locale, archetype);
    }
}
