package com.aether.pets.command;

import com.aether.command.AetherCommands;
import com.aether.command.Reply;
import com.aether.command.annotation.Arg;
import com.aether.command.annotation.Command;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.Sub;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.runtime.AetherPetsRuntime;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/**
 * Declarative {@code aether-command} v2 command tree under {@code /aetherpets}, delegating
 * player actions to {@link PetPlayerCommandHandler}, admin/diagnostics commands to
 * {@link PetAdminCommandHandler}, and suggestions to {@link PetCommandSuggestions}.
 */
@Command(name = "${cmd.primary}", aliases = {"${cmd.aliases}"}, desc = "${cmd.desc}", permission = "aetherpets.use", autoHelp = true)
public final class AetherPetsCommand {

    private final AetherPetsRuntime runtime;
    private final PetCommandSuggestions suggestions;
    private final PetPlayerCommandHandler playerHandler;
    private final PetAdminCommandHandler adminHandler;

    public AetherPetsCommand(AetherPetsRuntime runtime) {
        this.runtime = runtime;
        this.suggestions = new PetCommandSuggestions(runtime);
        this.playerHandler = new PetPlayerCommandHandler(runtime, suggestions);
        this.adminHandler = new PetAdminCommandHandler(runtime, suggestions);
    }

    public void registerInto(AetherCommands commands) {
        var cmdCfg = runtime.pluginConfig().commands();
        commands.property("cmd.primary", cmdCfg.primary())
            .listProperty("cmd.aliases", cmdCfg.aliases())
            .property("cmd.desc", cmdCfg.description());
        suggestions.registerInto(commands);
        commands.register("core", this);
    }

    @Sub(value = "", desc = "command.desc.root")
    public void root(Player player) {
        playerHandler.openMenu(player);
    }

    @Sub(value = "menu", category = "pet", desc = "command.desc.menu")
    public void menu(Player player) {
        playerHandler.openMenu(player);
    }

    @Sub(value = "set <pet>", category = "pet", desc = "command.desc.set")
    public void set(Player player, @Arg(value = "pet", suggest = "unlocked_pets") PetDefinition def) {
        playerHandler.setPet(player, def);
    }

    @Sub(value = "toggle", category = "pet", desc = "command.desc.toggle")
    public Reply toggle(Player player) {
        return playerHandler.applyVisibility(player, null);
    }

    @Sub(value = "show", category = "pet", desc = "command.desc.show")
    public Reply show(Player player) {
        return playerHandler.applyVisibility(player, true);
    }

    @Sub(value = "hide", category = "pet", desc = "command.desc.hide")
    public Reply hide(Player player) {
        return playerHandler.applyVisibility(player, false);
    }

    @Sub(value = "rename <name...>", category = "pet", desc = "command.desc.rename")
    @Perm("aetherpets.rename")
    public void rename(Player player, @Arg(greedy = true) String name) {
        playerHandler.rename(player, name);
    }

    @Sub(value = "nametag on", category = "pet", desc = "command.desc.nametag-on")
    @Perm("aetherpets.nametag")
    public Reply nametagOn(Player player) {
        return playerHandler.applyNametag(player, true);
    }

    @Sub(value = "nametag off", category = "pet", desc = "command.desc.nametag-off")
    @Perm("aetherpets.nametag")
    public Reply nametagOff(Player player) {
        return playerHandler.applyNametag(player, false);
    }

    @Sub(value = "nametag toggle", category = "pet", desc = "command.desc.nametag-toggle")
    @Perm("aetherpets.nametag")
    public Reply nametagToggle(Player player) {
        return playerHandler.applyNametag(player, null);
    }

    @Sub(value = "random on", category = "pet", desc = "command.desc.random-on")
    @Perm("aetherpets.random")
    public Reply randomOn(Player player) {
        return playerHandler.applyRandom(player, true);
    }

    @Sub(value = "random off", category = "pet", desc = "command.desc.random-off")
    @Perm("aetherpets.random")
    public Reply randomOff(Player player) {
        return playerHandler.applyRandom(player, false);
    }

    @Sub(value = "random toggle", category = "pet", desc = "command.desc.random-toggle")
    @Perm("aetherpets.random")
    public Reply randomToggle(Player player) {
        return playerHandler.applyRandom(player, null);
    }

    @Sub(value = "action stop", category = "action", desc = "command.desc.action-stop")
    @Perm("aetherpets.action")
    public Reply actionStop(Player player) {
        return playerHandler.playPetAction(player, "stop");
    }

    @Sub(value = "action restore", category = "action", desc = "command.desc.action-restore")
    @Perm("aetherpets.action")
    public void actionRestore(Player player) {
        playerHandler.restorePersistedPet(player);
    }

    @Sub(value = "action list [target]", category = "action", desc = "command.desc.action-list")
    @Perm("aetherpets.action")
    public void actionList(CommandSender sender, @Arg(suggest = "entity_or_pet") @Nullable String target) {
        playerHandler.handleActionList(sender, target);
    }

    @Sub(value = "action test <entity> [action]", category = "admin", desc = "command.desc.action-test")
    @Perm("aetherpets.action.test")
    public void actionTest(
        Player player,
        @Arg(suggest = "supported_entities") String entity,
        @Arg(def = "special", suggest = "test_actions") String action
    ) {
        adminHandler.handleActionTest(player, entity, action);
    }

    @Sub(value = "action <id>", category = "action", desc = "command.desc.action-play")
    @Perm("aetherpets.action")
    public Reply actionPlay(Player player, @Arg(suggest = "sender_actions") String id) {
        return playerHandler.playPetAction(player, id);
    }

    @Sub(value = "equip clear", category = "pet", desc = "command.desc.equip-clear")
    @Perm("aetherpets.equip")
    public Reply equipClear(Player player) {
        return playerHandler.equipClear(player);
    }

    @Sub(value = "list", category = "admin", desc = "command.desc.list")
    @Perm("aetherpets.list")
    public void list(CommandSender sender) {
        adminHandler.listPets(sender);
    }

    @Sub(value = "info <pet>", category = "admin", desc = "command.desc.info")
    @Perm("aetherpets.info")
    public void info(CommandSender sender, @Arg("pet") PetDefinition def) {
        adminHandler.showPetInfo(sender, def);
    }

    @Sub(value = "save", category = "admin", desc = "command.desc.save")
    @Perm("aetherpets.save")
    public void save(CommandSender sender) {
        adminHandler.saveDirty(sender);
    }

    @Sub(value = "reload", category = "admin", desc = "command.desc.reload")
    @Perm("aetherpets.reload")
    public void reload(CommandSender sender) {
        adminHandler.reloadPlugin(sender);
    }

    @Sub(value = "debug|status", category = "admin", desc = "command.desc.debug")
    @Perm("aetherpets.debug")
    public void debug(CommandSender sender) {
        adminHandler.showDebugStatus(sender);
    }
}
