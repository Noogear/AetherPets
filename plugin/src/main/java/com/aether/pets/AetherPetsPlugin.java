package com.aether.pets;

import com.aether.pets.api.AetherPetsAPI;
import com.aether.pets.listener.PluginEventBridge;
import com.aether.pets.command.AetherPetsCommand;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.github.retrooper.packetevents.PacketEvents;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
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

        getLifecycleManager().registerEventHandler(
            LifecycleEvents.COMMANDS,
            event -> new AetherPetsCommand(runtime).register(event.registrar())
        );

        AetherPetsAPI.setProvider(runtime);
        runtime.restoreOnlinePlayers();

        getLogger().info("AetherPets 已成功启用（Paper/Folia 1.21.4+，已加载 "
            + runtime.petManager().getDefinitions().size() + " 个宠物模板与 "
            + runtime.actionRegistry().getIds().size() + " 个动作，异步模拟线程: "
            + runtime.eventLoops().workerCount() + "）。");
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
