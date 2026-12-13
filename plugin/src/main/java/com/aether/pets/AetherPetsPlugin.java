package com.aether.pets;

import com.aether.item.CustomContentReloadBridge;
import com.aether.command.AetherCommands;
import com.aether.command.bridge.AetherCommandBridge;
import com.aether.command.spi.CommandMessages;
import com.aether.pets.api.AetherPetsAPI;
import com.aether.pets.listener.PluginEventBridge;
import com.aether.pets.command.AetherPetsCommand;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.kernel.AetherPlugin;
import com.aether.kernel.ModuleContext;
import com.aether.kernel.ModuleGraph;

/**
 * Slim bootstrap entry point delegating all runtime wiring, scheduling, reload coordination,
 * and API provisioning to {@link AetherPetsRuntime}.
 */
public final class AetherPetsPlugin extends AetherPlugin {

    private AetherPetsRuntime runtime;

    @Override
    protected void installModules(ModuleGraph graph) {
        graph.addModule("runtime", this::startRuntime);
        graph.addModule("commands", this::registerCommands, "runtime");
        graph.addModule("content", this::startContent, "commands");
    }

    private void startRuntime(ModuleContext ctx) {
        runtime = new AetherPetsRuntime(this, ctx.reloader());
        ctx.onClose(() -> runtime = null);
        ctx.onClose(runtime::disable);
        if (!runtime.enable()) throw new IllegalStateException("Pet runtime initialization failed");
        if (runtime.interactionRouter() != null) ctx.onClose(runtime.interactionRouter()::close);
        ctx.registerListener(new PluginEventBridge(runtime));
        ctx.onReload(runtime.asReloadable());
        ctx.registerDiagnostics("pets", runtime::diagnosticsSnapshot);
        runtime.viewerTracker().attach(this, com.aether.runtime.spatial.AsyncSpatialEngine.sharedOrLocal(this), 2.0, 200L);
    }

    private void registerCommands(ModuleContext ctx) {
        AetherCommands commands = AetherCommands.builder(this)
            .messages(AetherCommandBridge.messages(runtime.messageService(), java.util.Map.of(
                CommandMessages.KEY_NO_PERMISSION, "common.no-permission",
                CommandMessages.KEY_PLAYER_ONLY, "common.player-only"
            )))
            .permissions(runtime.permissionService()::hasPermission)
            .build();
        new AetherPetsCommand(runtime).registerInto(commands);
        commands.attachToLifecycle();
    }

    private void startContent(ModuleContext ctx) {
        ctx.registerService(AetherPetsAPI.Provider.class, runtime, org.bukkit.plugin.ServicePriority.Normal);
        runtime.restoreOnlinePlayers();
        ctx.onClose(CustomContentReloadBridge.attach(this, provider -> runtime.refreshCustomContent())::close);

        getLogger().info("AetherPets 已成功启用（Paper/Folia 26.3+，已加载 "
            + runtime.petManager().getDefinitions().size() + " 个宠物模板与 "
            + runtime.actionRegistry().getIds().size() + " 个动作，异步模拟线程: "
            + runtime.eventLoops().shardCount() + "）。");
    }
}
