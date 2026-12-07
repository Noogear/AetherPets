package com.aether.pets.command;

import com.aether.command.AetherCommands;
import com.aether.command.Reply;
import com.aether.command.annotation.Arg;
import com.aether.command.annotation.Command;
import com.aether.command.annotation.Perm;
import com.aether.command.annotation.Sub;
import com.aether.command.argument.ArgumentTypeAdapter;
import com.aether.command.argument.Suggest;
import com.aether.command.argument.SuggestionSource;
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
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * Declarative {@code aether-command} v2 command tree under {@code /aetherpets}
 * with cached permission checks, colored Tooltip suggestions, injection-safe clickable action
 * lists, and interactive paginated {@code /pets help}.
 */
@Command(name = "${cmd.primary}", aliases = {"${cmd.aliases}"}, desc = "${cmd.desc}", permission = "aetherpets.use", autoHelp = true)
public final class AetherPetsCommand {

    private final AetherPetsRuntime runtime;
    private final PetManagerImpl petManager;
    private final ActionRegistry actionRegistry;
    private final PermissionService permissions;
    private final MessageBundle messages;
    private final SpatialViewerTracker viewerTracker;
    private final PacketInteractionRouter<ActivePet> interactionRouter;
    private final AetherScheduler scheduler;
    private volatile SuggestionIndex suggestionIndex;

    private record SuggestionIndex(
            long catalogRevision,
            long actionRevision,
            Map<String, Suggest.Item> pets,
            Suggest.SuggestionIndex petItemsIndex,
            Suggest.SuggestionIndex entitiesIndex,
            Suggest.SuggestionIndex entityVariantsIndex,
            Suggest.SuggestionIndex petsAndEntitiesIndex,
            Suggest.SuggestionIndex petsAndVariantsIndex
    ) {
        List<Suggest.Item> petItems() {
            return petItemsIndex.items();
        }

        List<Suggest.Item> entities(String remaining) {
            return remaining.contains(":") ? entityVariantsIndex.items() : entitiesIndex.items();
        }

        List<Suggest.Item> entitiesAndPets(String remaining) {
            return remaining.contains(":") ? petsAndVariantsIndex.items() : petsAndEntitiesIndex.items();
        }
    }

    public AetherPetsCommand(AetherPetsRuntime runtime) {
        this.runtime = runtime;
        this.petManager = runtime.petManagerImpl();
        this.actionRegistry = runtime.actionRegistry();
        this.permissions = runtime.permissionService();
        this.messages = runtime.messageService();
        this.viewerTracker = runtime.viewerTracker();
        this.interactionRouter = runtime.interactionRouter();
        this.scheduler = runtime.scheduler();
    }

    public void registerInto(AetherCommands commands) {
        var cmdCfg = runtime.pluginConfig().commands();
        commands.property("cmd.primary", cmdCfg.primary())
            .listProperty("cmd.aliases", cmdCfg.aliases())
            .property("cmd.desc", cmdCfg.description());

        commands.types().registerSuggester("unlocked_pets", SuggestionSource.sync(ctx -> {
            Collection<PetDefinition> defs = (ctx.sender() instanceof Player p)
                ? petManager.getUnlockedDefinitions(p)
                : petManager.getDefinitions();
            SuggestionIndex index = suggestions();
            return defs.stream().map(definition -> index.pets().get(definition.id())).filter(Objects::nonNull).toList();
        }));
        commands.types().register(PetDefinition.class, ArgumentTypeAdapter.greedy(PetDefinition.class,
            petManager::getDefinition, SuggestionSource.sync(ctx -> suggestions().petItems()),
            (catalog, locale, raw) -> catalog.render(locale, "pet.not-found", com.aether.text.TagArgs.of("pet", raw))));
        commands.types().registerSuggester("entity_or_pet", (ctx, rem) ->
            java.util.concurrent.CompletableFuture.completedFuture(collectEntityAndPetSuggestions(rem)));
        commands.types().registerSuggester("supported_entities", (ctx, rem) ->
            java.util.concurrent.CompletableFuture.completedFuture(suggestions().entities(rem)));
        commands.types().registerSuggester("test_actions", (ctx, rem) ->
            java.util.concurrent.CompletableFuture.completedFuture(collectActionsForEntity(ctx.arg("entity"))));
        commands.types().registerSuggester("sender_actions", (ctx, rem) ->
            java.util.concurrent.CompletableFuture.completedFuture(collectActionsForSender(ctx.sender())));

        commands.register("core", this);
    }

    @Sub(value = "", desc = "command.desc.root")
    public void root(Player player) {
        new PetMenuGui(runtime, player, 0).open();
    }

    @Sub(value = "menu", category = "pet", desc = "command.desc.menu")
    public void menu(Player player) {
        new PetMenuGui(runtime, player, 0).open();
    }

    @Sub(value = "set <pet>", category = "pet", desc = "command.desc.set")
    public void set(Player player, @Arg(value = "pet", suggest = "unlocked_pets") PetDefinition def) {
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

    @Sub(value = "toggle", category = "pet", desc = "command.desc.toggle")
    public Reply toggle(Player player) {
        return applyVisibility(player, null);
    }

    @Sub(value = "show", category = "pet", desc = "command.desc.show")
    public Reply show(Player player) {
        return applyVisibility(player, true);
    }

    @Sub(value = "hide", category = "pet", desc = "command.desc.hide")
    public Reply hide(Player player) {
        return applyVisibility(player, false);
    }

    @Sub(value = "rename <name...>", category = "pet", desc = "command.desc.rename")
    @Perm("aetherpets.rename")
    public void rename(Player player, @Arg(greedy = true) String name) {
        petManager.tryApplyNickname(player, name);
    }

    @Sub(value = "nametag on", category = "pet", desc = "command.desc.nametag-on")
    @Perm("aetherpets.nametag")
    public Reply nametagOn(Player player) { return applyNametag(player, true); }

    @Sub(value = "nametag off", category = "pet", desc = "command.desc.nametag-off")
    @Perm("aetherpets.nametag")
    public Reply nametagOff(Player player) { return applyNametag(player, false); }

    @Sub(value = "nametag toggle", category = "pet", desc = "command.desc.nametag-toggle")
    @Perm("aetherpets.nametag")
    public Reply nametagToggle(Player player) { return applyNametag(player, null); }

    @Sub(value = "random on", category = "pet", desc = "command.desc.random-on")
    @Perm("aetherpets.random")
    public Reply randomOn(Player player) { return applyRandom(player, true); }

    @Sub(value = "random off", category = "pet", desc = "command.desc.random-off")
    @Perm("aetherpets.random")
    public Reply randomOff(Player player) { return applyRandom(player, false); }

    @Sub(value = "random toggle", category = "pet", desc = "command.desc.random-toggle")
    @Perm("aetherpets.random")
    public Reply randomToggle(Player player) { return applyRandom(player, null); }

    @Sub(value = "action stop", category = "action", desc = "command.desc.action-stop")
    @Perm("aetherpets.action")
    public Reply actionStop(Player player) {
        return playPetAction(player, "stop");
    }

    @Sub(value = "action restore", category = "action", desc = "command.desc.action-restore")
    @Perm("aetherpets.action")
    public void actionRestore(Player player) {
        petManager.restorePersistedPet(player).thenRun(() ->
            scheduler.runForEntity(player, () -> messages.send(player, "action.restored"), null)
        );
    }

    @Sub(value = "action list [target]", category = "action", desc = "command.desc.action-list")
    @Perm("aetherpets.action")
    public void actionList(CommandSender sender, @Arg(suggest = "entity_or_pet") @Nullable String target) {
        handleActionList(sender, target);
    }

    @Sub(value = "action test <entity> [action]", category = "admin", desc = "command.desc.action-test")
    @Perm("aetherpets.action.test")
    public void actionTest(
        Player player,
        @Arg(suggest = "supported_entities") String entity,
        @Arg(def = "special", suggest = "test_actions") String action
    ) {
        handleActionTest(player, entity, action);
    }

    @Sub(value = "action <id>", category = "action", desc = "command.desc.action-play")
    @Perm("aetherpets.action")
    public Reply actionPlay(Player player, @Arg(suggest = "sender_actions") String id) {
        return playPetAction(player, id);
    }

    @Sub(value = "equip clear", category = "pet", desc = "command.desc.equip-clear")
    @Perm("aetherpets.equip")
    public Reply equipClear(Player player) {
        ActivePet pet = petManager.getActivePet(player.getUniqueId()).orElse(null);
        DefaultInteractionHandlers.clearEquippedItems(
            runtime, player, pet, runtime.pluginConfig().interaction().equipMode()
        );
        return Reply.of("pet.equip-cleared");
    }

    @Sub(value = "list", category = "admin", desc = "command.desc.list")
    @Perm("aetherpets.list")
    public void list(CommandSender sender) {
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

    @Sub(value = "info <pet>", category = "admin", desc = "command.desc.info")
    @Perm("aetherpets.info")
    public void info(CommandSender sender, @Arg("pet") PetDefinition def) {
        Locale locale = senderLocale(sender);
        messages.send(sender, "info.header", MessageBundle.unparsed("id", def.id()));
        sendInfoLine(sender, messages.raw(locale, "info.label-entity"), def.appearanceSpec().entityTypeName());
        sendInfoLine(sender, messages.raw(locale, "info.label-type"), def.appearanceSpec().appearanceType());
        AppearanceRegistryImpl.resolveEntityTypeOptional(def.appearanceSpec().entityTypeName()).ifPresent(type -> {
            sendInfoLine(sender, messages.raw(locale, "info.label-archetype"), localizeArchetype(locale, EntityCapabilities.archetype(type)));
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

    @Sub(value = "save", category = "admin", desc = "command.desc.save")
    @Perm("aetherpets.save")
    public void save(CommandSender sender) {
        messages.send(sender, "common.save-started");
        petManager.flushDirtyAsync().thenAccept(count ->
            messages.send(sender, "common.save-finished", MessageBundle.unparsed("count", String.valueOf(count)))
        );
    }

    @Sub(value = "reload", category = "admin", desc = "command.desc.reload")
    @Perm("aetherpets.reload")
    public void reload(CommandSender sender) {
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
                if (!msgRes.success() || !cfgReport.success()) {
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

    @Sub(value = "debug|status", category = "admin", desc = "command.desc.debug")
    @Perm("aetherpets.debug")
    public void debug(CommandSender sender) {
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

    private Reply applyVisibility(Player player, @Nullable Boolean explicitState) {
        boolean current = petManager.getUserData(player.getUniqueId()).map(d -> d.enabled()).orElse(true);
        boolean next = explicitState != null ? explicitState : !current;
        petManager.setEnabled(player, next);
        return Reply.of(next ? "pet.enabled" : "pet.disabled");
    }

    private Reply applyNametag(Player player, @Nullable Boolean explicitState) {
        boolean current = petManager.getUserData(player.getUniqueId()).map(d -> d.nicknameVisible()).orElse(false);
        boolean next = explicitState != null ? explicitState : !current;
        petManager.setNicknameVisible(player, next);
        return Reply.of(next ? "pet.nametag-shown" : "pet.nametag-hidden");
    }

    private Reply applyRandom(Player player, @Nullable Boolean explicitState) {
        boolean current = petManager.getUserData(player.getUniqueId()).map(d -> d.randomOnRespawn()).orElse(false);
        boolean next = explicitState != null ? explicitState : !current;
        petManager.setRandomOnRespawn(player, next);
        return Reply.of(next ? "pet.random-enabled" : "pet.random-disabled");
    }

    private Reply playPetAction(Player player, String actionId) {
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

    private void handleActionList(CommandSender sender, @Nullable String targetArg) {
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
            targetType = resolveEntityOrPet(targetArg);
            if (targetType == null) {
                messages.send(sender, "action.test-unsupported", MessageBundle.unparsed("entity", targetArg));
                return;
            }
        }
        if (!(actionRegistry instanceof ActionRegistryImpl impl)) {
            return;
        }
        Locale locale = senderLocale(sender);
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

    private void handleActionTest(Player player, String entityArg, String actionOrAll) {
        boolean baby = hasBabySuffix(entityArg);
        EntityType entityType = resolveEntityOrPet(entityArg);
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

    private SuggestionIndex suggestions() {
        long catalogRevision = runtime.pluginConfig().catalogRevision();
        long actionRevision = actionRegistry instanceof ActionRegistryImpl impl ? impl.revision() : 0;
        SuggestionIndex cached = suggestionIndex;
        if (cached != null && cached.catalogRevision() == catalogRevision && cached.actionRevision() == actionRevision) {
            return cached;
        }
        Map<String, Suggest.Item> pets = new LinkedHashMap<>();
        for (PetDefinition definition : petManager.getDefinitions()) {
            pets.put(definition.id(), Suggest.item(definition.id(), messages.deserialize(definition.displayName())));
        }
        TreeSet<String> names = new TreeSet<>();
        for (EntityType type : runtime.eyeHeightRegistry().registeredEntities()) {
            if (runtime.schemaRegistry().isEntitySupported(type)) {
                names.add(type.getName().getKey());
            }
        }
        if (actionRegistry instanceof ActionRegistryImpl impl) {
            for (EntityType type : impl.getEntityTypesWithSpeciesActions()) {
                if (runtime.schemaRegistry().isEntitySupported(type)) {
                    names.add(type.getName().getKey());
                }
            }
        }
        List<Suggest.Item> petList = List.copyOf(pets.values());
        List<Suggest.Item> entities = names.stream().map(Suggest::item).toList();
        List<Suggest.Item> variants = new ArrayList<>(2 * entities.size());
        for (Suggest.Item item : entities) {
            variants.add(item);
            variants.add(Suggest.item(item.value() + ":baby"));
        }
        List<Suggest.Item> petsAndEntities = new ArrayList<>(petList.size() + entities.size());
        petsAndEntities.addAll(petList);
        petsAndEntities.addAll(entities);
        List<Suggest.Item> petsAndVariants = new ArrayList<>(petList.size() + variants.size());
        petsAndVariants.addAll(petList);
        petsAndVariants.addAll(variants);
        var index = new SuggestionIndex(
                catalogRevision,
                actionRevision,
                Map.copyOf(pets),
                Suggest.SuggestionIndex.ofItems(petList),
                Suggest.SuggestionIndex.ofItems(entities),
                Suggest.SuggestionIndex.ofItems(variants),
                Suggest.SuggestionIndex.ofItems(petsAndEntities),
                Suggest.SuggestionIndex.ofItems(petsAndVariants)
        );
        suggestionIndex = index;
        return index;
    }

    private List<Suggest.Item> collectEntityAndPetSuggestions(String remaining) {
        return suggestions().entitiesAndPets(remaining);
    }

    private List<Suggest.Item> collectActionsForEntity(@Nullable String rawEntity) {
        List<Suggest.Item> out = new ArrayList<>();
        out.add(Suggest.item("all"));
        out.add(Suggest.item("special"));
        EntityType entityType = resolveEntityOrPet(rawEntity);
        if (entityType != null && actionRegistry instanceof ActionRegistryImpl impl) {
            var profile = impl.describeForEntity(entityType);
            for (var meta : profile.exclusiveActions()) out.add(Suggest.mm(meta.id(), meta.description()));
            for (var meta : profile.generalActions()) out.add(Suggest.mm(meta.id(), meta.description()));
            for (String react : profile.reactionRoutes().keySet()) out.add(Suggest.item(react));
            return out;
        }
        for (String id : actionRegistry.getIds()) out.add(Suggest.item(id));
        return out;
    }

    private List<Suggest.Item> collectActionsForSender(CommandSender sender) {
        List<Suggest.Item> out = new ArrayList<>();
        out.add(Suggest.item("stop"));
        out.add(Suggest.item("list"));
        out.add(Suggest.item("restore"));
        out.add(Suggest.item("special"));
        if (sender instanceof Player player && actionRegistry instanceof ActionRegistryImpl impl) {
            Optional<ActivePet> petOpt = petManager.getActivePet(player.getUniqueId());
            if (petOpt.isPresent()) {
                var profile = impl.describeForEntity(petOpt.get().appearance().entityType());
                for (var meta : profile.exclusiveActions()) out.add(Suggest.mm(meta.id(), meta.description()));
                for (var meta : profile.generalActions()) out.add(Suggest.mm(meta.id(), meta.description()));
                for (String react : profile.reactionRoutes().keySet()) out.add(Suggest.item(react));
                return out;
            }
        }
        for (String id : actionRegistry.getIds()) out.add(Suggest.item(id));
        return out;
    }

    private @Nullable EntityType resolveEntityOrPet(@Nullable String rawTarget) {
        if (rawTarget == null || rawTarget.isBlank()) return null;
        String normalized = stripBabySuffix(rawTarget);
        Optional<PetDefinition> defOpt = petManager.getDefinition(normalized);
        if (defOpt.isPresent()) {
            return AppearanceRegistryImpl.resolveEntityTypeOptional(defOpt.get().appearanceSpec().entityTypeName()).orElse(null);
        }
        return AppearanceRegistryImpl.resolveEntityTypeOptional(normalized).orElse(null);
    }

    private static boolean hasBabySuffix(@Nullable String rawTarget) {
        return rawTarget != null && rawTarget.toLowerCase(Locale.ROOT).endsWith(":baby");
    }

    private static String stripBabySuffix(String rawTarget) {
        return hasBabySuffix(rawTarget) ? rawTarget.substring(0, rawTarget.length() - 5) : rawTarget;
    }

    private void sendInfoLine(CommandSender sender, String key, String value) {
        messages.send(sender, "info.line",
            MessageBundle.unparsed("key", key),
            MessageBundle.unparsed("value", value));
    }

    private static @Nullable Locale senderLocale(CommandSender sender) {
        return sender instanceof Player p ? p.locale() : null;
    }

    private String localizeArchetype(@Nullable Locale locale, EntityCapabilities.Archetype archetype) {
        String key = "archetype." + archetype.name().toLowerCase(Locale.ROOT).replace('_', '-');
        if (messages.hasKey(locale, key)) {
            String raw = messages.raw(locale, key);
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
