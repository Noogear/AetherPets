package com.aether.pets;

import com.aether.command.AetherCommands;
import com.aether.command.bridge.AetherCommandBridge;
import com.aether.command.spi.CommandMessages;
import com.aether.item.CustomContentReloadBridge;
import com.aether.kernel.AetherPlugin;
import com.aether.kernel.ComponentContext;
import com.aether.kernel.ComponentLifecycle;
import com.aether.pets.api.AetherPetsAPI;
import com.aether.pets.command.AetherPetsCommand;
import com.aether.pets.listener.PluginEventBridge;
import com.aether.pets.runtime.AetherPetsRuntime;
import org.bukkit.plugin.ServicePriority;

import java.util.List;
import java.util.Map;

/**
 * Slim bootstrap entry point delegating all runtime wiring, scheduling, reload coordination,
 * and API provisioning to {@link AetherPetsRuntime}.
 */
public final class AetherPetsPlugin extends AetherPlugin {

    private AetherPetsRuntime runtime;

    @Override
    protected List<Object> components() {
        return List.of(
                new RuntimeComponent(),
                new CommandsComponent(),
                new ContentComponent()
        );
    }

    private final class RuntimeComponent implements ComponentLifecycle.Loadable {
        @Override
        public void load(ComponentContext ctx) {
            runtime = new AetherPetsRuntime(AetherPetsPlugin.this, ctx.reloader());
            ctx.onClose(() -> runtime = null);
            ctx.onClose(runtime::disable);
            if (!runtime.enable()) throw new IllegalStateException("Pet runtime initialization failed");
            if (runtime.interactionRouter() != null) ctx.onClose(runtime.interactionRouter()::close);
            ctx.registerListener(new PluginEventBridge(runtime));
            ctx.onReload(runtime.asReloadable());
            ctx.registerDiagnostics("pets", runtime::diagnosticsSnapshot);
            runtime.viewerTracker().attach(AetherPetsPlugin.this,
                    com.aether.runtime.spatial.AsyncSpatialEngine.sharedOrLocal(AetherPetsPlugin.this), 2.0, 200L);
        }
    }

    private final class CommandsComponent implements ComponentLifecycle.Enableable {
        @Override
        public void enable(ComponentContext ctx) {
            AetherCommands commands = AetherCommands.builder(AetherPetsPlugin.this)
                    .messages(AetherCommandBridge.messages(runtime.messageService(), Map.of(
                            CommandMessages.KEY_NO_PERMISSION, "common.no-permission",
                            CommandMessages.KEY_PLAYER_ONLY, "common.player-only"
                    )))
                    .permissions(runtime.permissionService()::hasPermission)
                    .build();
            new AetherPetsCommand(runtime).registerInto(commands);
            commands.attachToLifecycle();
        }
    }

    private final class ContentComponent implements ComponentLifecycle.PostEnableable {
        @Override
        public void postEnable(ComponentContext ctx) {
            ctx.register(AetherPetsAPI.Provider.class, runtime, ServicePriority.Normal);
            ctx.exportToBukkit(AetherPetsAPI.Provider.class, runtime, ServicePriority.Normal);
            runtime.restoreOnlinePlayers();
            ctx.onClose(CustomContentReloadBridge.attach(AetherPetsPlugin.this, provider -> runtime.refreshCustomContent())::close);

            getLogger().info("AetherPets 已成功启用（Paper/Folia 26.3+，已加载 "
                    + runtime.petManager().getDefinitions().size() + " 个宠物模板与 "
                    + runtime.actionRegistry().getIds().size() + " 个动作，异步模拟线程: "
                    + runtime.eventLoops().shardCount() + "）。");
        }
    }
}
