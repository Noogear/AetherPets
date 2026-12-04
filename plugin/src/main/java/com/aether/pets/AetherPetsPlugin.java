package com.aether.pets;

import com.aether.command.AetherCommands;
import com.aether.command.bridge.AetherCommandBridge;
import com.aether.command.spi.CommandMessages;
import com.aether.pets.api.AetherPetsAPI;
import com.aether.pets.listener.PluginEventBridge;
import com.aether.pets.command.AetherPetsCommand;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.github.retrooper.packetevents.PacketEvents;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Slim bootstrap entry point delegating all runtime wiring, scheduling, and API provisioning
 * to {@link AetherPetsRuntime}.
 */
public final class AetherPetsPlugin extends JavaPlugin {

    private AetherPetsRuntime runtime;

    @Override
    public void onEnable() {
        this.runtime = new AetherPetsRuntime(this);
        if (!runtime.enable()) {
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        Bukkit.getPluginManager().registerEvents(new PluginEventBridge(runtime), this);
        PacketEvents.getAPI().getEventManager().registerListener(runtime.interactionRouter());

        AetherCommands commands = AetherCommands.builder(this)
            .messages(AetherCommandBridge.messages(runtime.messageService(), java.util.Map.of(
                CommandMessages.KEY_NO_PERMISSION, "common.no-permission",
                CommandMessages.KEY_PLAYER_ONLY, "common.player-only"
            )))
            .permissions(runtime.permissionService()::hasPermission)
            .build();
        new AetherPetsCommand(runtime).registerInto(commands);
        commands.attachToLifecycle();

        AetherPetsAPI.setProvider(runtime);
        runtime.restoreOnlinePlayers();

        getLogger().info("AetherPets 已成功启用（Paper/Folia 1.21.4+，已加载 "
            + runtime.petManager().getDefinitions().size() + " 个宠物模板与 "
            + runtime.actionRegistry().getIds().size() + " 个动作，异步模拟线程: "
            + runtime.eventLoops().shardCount() + "）。");
    }

    @Override
    public void onDisable() {
        if (runtime != null) {
            if (runtime.interactionRouter() != null) {
                PacketEvents.getAPI().getEventManager().unregisterListener(runtime.interactionRouter());
            }
            runtime.disable();
            runtime = null;
        }
        AetherPetsAPI.setProvider(null);
    }
}
