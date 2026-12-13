package com.aether.pets.command;

import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.paper.MessageBundle;
import com.aether.config.paper.PaperDiagnostics;
import com.aether.loop.ShardedEventLoopGroup;
import com.aether.packet.PacketInteractionRouter;
import com.aether.packet.SpatialViewerTracker;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.api.action.ActionRegistry;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.appearance.AppearanceRegistryImpl;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.pets.hook.PermissionService;
import com.aether.pets.pet.PetManagerImpl;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.runtime.scheduler.AetherScheduler;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Admin & diagnostics subcommand handler ({@code list}, {@code info}, {@code save},
 * {@code reload}, {@code debug/status}, and {@code action test}).
 */
final class PetAdminCommandHandler {

    private final AetherPetsRuntime runtime;
    private final PetManagerImpl petManager;
    private final ActionRegistry actionRegistry;
    private final PermissionService permissions;
    private final MessageBundle messages;
    private final SpatialViewerTracker viewerTracker;
    private final PacketInteractionRouter<ActivePet> interactionRouter;
    private final AetherScheduler scheduler;
    private final PetCommandSuggestions suggestions;

    PetAdminCommandHandler(AetherPetsRuntime runtime, PetCommandSuggestions suggestions) {
        this.runtime = runtime;
        this.petManager = runtime.petManagerImpl();
        this.actionRegistry = runtime.actionRegistry();
        this.permissions = runtime.permissionService();
        this.messages = runtime.messageService();
        this.viewerTracker = runtime.viewerTracker();
        this.interactionRouter = runtime.interactionRouter();
        this.scheduler = runtime.scheduler();
        this.suggestions = suggestions;
    }

    void listPets(CommandSender sender) {
        Collection<PetDefinition> pets = petManager.getDefinitions();
        messages.send(sender, "list.header", MessageBundle.unparsed("count", String.valueOf(pets.size())));
        for (PetDefinition def : pets) {
            messages.send(
                sender,
                "list.entry",
                MessageBundle.unparsed("id", def.id()),
                MessageBundle.unparsed("entity", def.appearanceSpec().entityTypeName()),
                MessageBundle.component("display", messages.deserialize(def.displayName()))
            );
        }
    }

    void showPetInfo(CommandSender sender, PetDefinition def) {
        Locale locale = senderLocale(sender);
        messages.send(sender, "info.header", MessageBundle.unparsed("id", def.id()));
        sendInfoLine(sender, messages.raw(locale, "info.label-entity"), def.appearanceSpec().entityTypeName());
        sendInfoLine(sender, messages.raw(locale, "info.label-type"), def.appearanceSpec().appearanceType());
        AppearanceRegistryImpl.resolveEntityTypeOptional(def.appearanceSpec().entityTypeName()).ifPresent(type -> {
            sendInfoLine(sender, messages.raw(locale, "info.label-archetype"), localizeArchetype(messages, locale, EntityCapabilities.archetype(type)));
            if (actionRegistry instanceof ActionRegistryImpl impl) {
                var profile = impl.describeForEntity(type);
                sendInfoLine(sender, messages.raw(locale, "info.label-special"), profile.specialActionId());
                if (!profile.exclusiveActions().isEmpty()) {
                    List<String> ids = profile.exclusiveActions().stream().map(ActionRegistryImpl.ActionMeta::id).toList();
                    sendInfoLine(sender, messages.raw(locale, "info.label-exclusive"), String.join(", ", ids));
                }
            }
        });
        sendInfoLine(sender, messages.raw(locale, "info.label-scale"), String.valueOf(def.scale()));
        sendInfoLine(sender, messages.raw(locale, "info.label-permission"), def.permission() != null ? def.permission() : "-");
        sendInfoLine(sender, messages.raw(locale, "info.label-interact"), localizeBool(locale, def.interactable()));
        sendInfoLine(sender, messages.raw(locale, "info.label-idle"), def.idleActions().isEmpty() ? "-" : String.join(", ", def.idleActions()));
        messages.send(sender, "info.footer");
    }

    void saveDirty(CommandSender sender) {
        messages.send(sender, "common.save-started");
        petManager.flushDirtyAsync().thenAccept(count ->
            messages.send(sender, "common.save-finished", MessageBundle.unparsed("count", String.valueOf(count)))
        );
    }

    void reloadPlugin(CommandSender sender) {
        runtime.reloadAllAsync().thenAccept(result -> {
            var msgRes = result.messagesResult();
            var cfgReport = result.configReport();
            Runnable feedback = () -> {
                if (sender instanceof Player) {
                    ConfigDiagnostics combined = new ConfigDiagnostics();
                    combined.addAll(msgRes.diagnostics());
                    combined.addAll(cfgReport.diagnostics());
                    if (!combined.isEmpty()) {
                        PaperDiagnostics.send(combined, sender, messages);
                    }
                }
                if (result.alreadyRunning() || !msgRes.success() || !cfgReport.success()) {
                    messages.send(sender, "common.reload-partial-failure");
                } else {
                    messages.send(sender, "common.reload-success",
                        MessageBundle.unparsed("count", String.valueOf(cfgReport.petCount())));
                }
            };
            if (sender instanceof Player player) {
                scheduler.runForEntity(player, feedback, null);
            } else {
                scheduler.runGlobal(feedback);
            }
        });
    }

    void showDebugStatus(CommandSender sender) {
        ShardedEventLoopGroup loops = runtime.eventLoops();
        messages.send(sender, "debug.header");
        messages.send(
            sender,
            "debug.summary",
            MessageBundle.unparsed("active_pets", String.valueOf(petManager.getActivePetCount())),
            MessageBundle.unparsed("tracked_players", String.valueOf(viewerTracker.grid().trackedPlayerCount())),
            MessageBundle.unparsed("routed_entities", String.valueOf(interactionRouter.registeredEntityCount())),
            MessageBundle.unparsed("topology_version", String.valueOf(viewerTracker.grid().topologyVersion()))
        );
        Locale locale = senderLocale(sender);
        sendInfoLine(sender, messages.raw(locale, "debug.label-permission"), permissions.backendDescription(messages, locale));
        messages.send(
            sender,
            "debug.runtime",
            MessageBundle.unparsed("workers", String.valueOf(loops.shardCount())),
            MessageBundle.unparsed("pending", String.valueOf(loops.totalPendingCommands())),
            MessageBundle.unparsed("tick_us", String.valueOf(loops.maxLastTickDurationNanos() / 1_000L))
        );
        for (ShardedEventLoopGroup.ShardStats shard : loops.shardStats()) {
            messages.send(
                sender,
                "debug.shard",
                MessageBundle.unparsed("index", String.valueOf(shard.index())),
                MessageBundle.unparsed("name", shard.name()),
                MessageBundle.unparsed("pets", String.valueOf(shard.activeCount())),
                MessageBundle.unparsed("pending", String.valueOf(shard.pendingCommands())),
                MessageBundle.unparsed("tick_us", String.valueOf(shard.lastTickMicros())),
                MessageBundle.unparsed("flushed", String.valueOf(shard.lastFlushedCount()))
            );
        }
        if (sender instanceof Player player) {
            petManager.getActivePet(player.getUniqueId()).ifPresent(pet -> {
                String actionName = pet.actionMachine().getCurrentAction()
                    .map(a -> a.id())
                    .orElse(messages.raw(locale, "status.none"));
                messages.send(
                    sender,
                    "debug.pet-detail",
                    MessageBundle.unparsed("pet", pet.definition().id()),
                    MessageBundle.unparsed("entity", pet.appearance().entityType().getName().toString()),
                    MessageBundle.unparsed("x", String.format("%.2f", pet.renderPosition().x())),
                    MessageBundle.unparsed("y", String.format("%.2f", pet.renderPosition().y())),
                    MessageBundle.unparsed("z", String.format("%.2f", pet.renderPosition().z())),
                    MessageBundle.unparsed("viewers", String.valueOf(pet.viewers().size())),
                    MessageBundle.parsed("action", actionName)
                );
            });
        }
        messages.send(sender, "debug.footer");
    }

    void handleActionTest(Player player, String entityArg, String actionOrAll) {
        boolean baby = PetCommandSuggestions.hasBabySuffix(entityArg);
        EntityType entityType = suggestions.resolveEntityOrPet(entityArg);
        if (entityType == null || !runtime.schemaRegistry().isEntitySupported(entityType)) {
            messages.send(player, "action.test-unsupported", MessageBundle.unparsed("entity", entityArg));
            return;
        }
        boolean showcaseAll = actionOrAll.equalsIgnoreCase("all");
        if (!showcaseAll && actionRegistry.createForEntity(actionOrAll, entityType).isEmpty()) {
            messages.send(player, "action.not-found", MessageBundle.unparsed("action", actionOrAll));
            return;
        }
        petManager.spawnPreviewPet(player, entityType, baby, actionOrAll).thenAccept(ok -> {
            if (!ok) return;
            scheduler.runForEntity(player, () -> {
                String key = entityType.getName().getKey() + (baby ? ":baby" : "");
                if (showcaseAll && actionRegistry instanceof ActionRegistryImpl impl) {
                    var profile = impl.describeForEntity(entityType);
                    int count = profile.exclusiveActions().size() + 9;
                    messages.send(player, "action.test-showcase",
                        MessageBundle.unparsed("entity", key),
                        MessageBundle.unparsed("count", String.valueOf(count)));
                } else {
                    messages.send(player, "action.test-started",
                        MessageBundle.unparsed("entity", key),
                        MessageBundle.unparsed("action", actionOrAll),
                        MessageBundle.unparsed("command", runtime.pluginConfig().commands().primary()));
                }
            }, null);
        });
    }

    private void sendInfoLine(CommandSender sender, String key, String value) {
        messages.send(sender, "info.line",
            MessageBundle.unparsed("key", key),
            MessageBundle.unparsed("value", value));
    }

    static @Nullable Locale senderLocale(CommandSender sender) {
        return sender instanceof Player p ? p.locale() : null;
    }

    static String localizeArchetype(MessageBundle messages, @Nullable Locale locale, EntityCapabilities.Archetype archetype) {
        String key = "archetype." + archetype.name().toLowerCase(Locale.ROOT).replace('_', '-');
        if (messages.hasKey(locale, key)) {
            String raw = messages.raw(key);
            if (!raw.isEmpty()) return raw;
        }
        return archetype.name();
    }

    private String localizeBool(@Nullable Locale locale, boolean val) {
        String key = val ? "status.enabled" : "status.disabled";
        String raw = messages.raw(locale, key);
        if (!raw.isEmpty()) {
            return PlainTextComponentSerializer.plainText().serialize(messages.deserialize(raw));
        }
        return String.valueOf(val);
    }
}
