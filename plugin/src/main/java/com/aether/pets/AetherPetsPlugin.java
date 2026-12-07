package com.aether.pets;

import com.aether.runtime.hub.AetherServiceHub;

import com.aether.item.CustomContentReloadBridge;
import com.aether.command.AetherCommands;
import com.aether.command.bridge.AetherCommandBridge;
import com.aether.command.spi.CommandMessages;
import com.aether.pets.api.AetherPetsAPI;
import com.aether.pets.listener.PluginEventBridge;
import com.aether.pets.command.AetherPetsCommand;
import com.aether.pets.runtime.AetherPetsRuntime;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Slim bootstrap entry point delegating all runtime wiring, scheduling, and API provisioning
 * to {@link AetherPetsRuntime}.
 */
public final class AetherPetsPlugin extends JavaPlugin {

    private AetherPetsRuntime runtime;
    private CustomContentReloadBridge.Handle customContent;

    @Override
    public void onEnable() {
        if (!AetherServiceHub.validateEnvironment(this)) {
            return;
        }
        this.runtime = new AetherPetsRuntime(this);
        if (!runtime.enable()) {
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        Bukkit.getPluginManager().registerEvents(new PluginEventBridge(runtime), this);
        runtime.viewerTracker().attach(this, com.aether.runtime.spatial.AsyncSpatialEngine.sharedOrLocal(this), 2.0, 200L);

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
        customContent = CustomContentReloadBridge.attach(this, provider -> runtime.refreshCustomContent());

        getLogger().info("AetherPets 已成功启用（Paper/Folia 26.3+，已加载 "
            + runtime.petManager().getDefinitions().size() + " 个宠物模板与 "
            + runtime.actionRegistry().getIds().size() + " 个动作，异步模拟线程: "
            + runtime.eventLoops().shardCount() + "）。");
    }

    @Override
    public void onDisable() {
        if (customContent != null) {
            customContent.close();
            customContent = null;
        }
        if (runtime != null) {
            if (runtime.interactionRouter() != null) {
                runtime.interactionRouter().close();
            }
            runtime.disable();
            runtime = null;
        }
        AetherPetsAPI.setProvider(null);
        AetherServiceHub.closePluginScope(this);
    }
}
