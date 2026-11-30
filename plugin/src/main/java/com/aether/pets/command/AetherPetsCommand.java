package com.aether.pets.command;

import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.paper.PaperDiagnostics;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.api.action.ActionRegistry;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.appearance.AppearanceRegistryImpl;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.pets.config.MessageService;
import com.aether.pets.gui.PetMenuGui;
import com.aether.pets.interaction.DefaultInteractionHandlers;
import com.aether.pets.interaction.PacketInteractionRouter;
import com.aether.pets.hook.PermissionService;
import com.aether.pets.pet.PetManagerImpl;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.pets.runtime.PetEventLoopGroup;
import com.aether.runtime.scheduler.AetherScheduler;
import com.aether.pets.tracker.SpatialViewerTracker;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * Paper Brigadier command tree under {@code /aetherpets} (aliases: {@code /apets}, {@code /pets})
 * providing pet management, high-speed cached permission checks, per-entity action inspection,
 * and live ephemeral entity preview testing.
 */
public final class AetherPetsCommand {

    private final AetherPetsRuntime runtime;
    private final PetManagerImpl petManager;
    private final ActionRegistry actionRegistry;
    private final PermissionService permissions;
    private final MessageService messages;
    private final SpatialViewerTracker viewerTracker;
    private final PacketInteractionRouter interactionRouter;
    private final AetherScheduler scheduler;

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

    public void register(Commands commands) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("aetherpets")
            .requires(src -> permissions.hasPermission(src.getSender(), "aetherpets.use"))
            .executes(ctx -> openMenu(ctx.getSource().getSender()))
            .then(Commands.literal("menu")
                .executes(ctx -> openMenu(ctx.getSource().getSender())))
            .then(Commands.literal("set")
                .then(Commands.argument("pet", StringArgumentType.word())
                    .suggests((ctx, builder) -> {
                        String rem = builder.getRemainingLowerCase();
                        if (ctx.getSource().getSender() instanceof Player p) {
                            for (PetDefinition def : petManager.getUnlockedDefinitions(p)) {
                                if (def.id().startsWith(rem)) builder.suggest(def.id());
                            }
                        } else {
                            for (PetDefinition def : petManager.getDefinitions()) {
                                if (def.id().startsWith(rem)) builder.suggest(def.id());
                            }
                        }
                        return builder.buildFuture();
                    })
                    .executes(ctx -> handleSet(
                        ctx.getSource().getSender(),
                        StringArgumentType.getString(ctx, "pet")
                    ))))
            .then(Commands.literal("toggle")
                .executes(ctx -> handleToggle(ctx.getSource().getSender(), null)))
            .then(Commands.literal("show")
                .executes(ctx -> handleToggle(ctx.getSource().getSender(), true)))
            .then(Commands.literal("hide")
                .executes(ctx -> handleToggle(ctx.getSource().getSender(), false)))
            .then(Commands.literal("rename")
                .requires(src -> permissions.hasPermission(src.getSender(), "aetherpets.rename"))
                .then(Commands.argument("name", StringArgumentType.greedyString())
                    .executes(ctx -> handleRename(
                        ctx.getSource().getSender(),
                        StringArgumentType.getString(ctx, "name")
                    ))))
            .then(Commands.literal("nametag")
                .then(Commands.literal("on").executes(ctx -> handleNametag(ctx.getSource().getSender(), true)))
                .then(Commands.literal("off").executes(ctx -> handleNametag(ctx.getSource().getSender(), false)))
                .then(Commands.literal("toggle").executes(ctx -> handleNametag(ctx.getSource().getSender(), null))))
            .then(Commands.literal("random")
                .requires(src -> permissions.hasPermission(src.getSender(), "aetherpets.random"))
                .then(Commands.literal("on").executes(ctx -> handleRandom(ctx.getSource().getSender(), true)))
                .then(Commands.literal("off").executes(ctx -> handleRandom(ctx.getSource().getSender(), false)))
                .then(Commands.literal("toggle").executes(ctx -> handleRandom(ctx.getSource().getSender(), null))))
            .then(Commands.literal("action")
                .then(Commands.literal("stop")
                    .executes(ctx -> handleAction(ctx.getSource().getSender(), "stop")))
                .then(Commands.literal("restore")
                    .executes(ctx -> handleActionRestore(ctx.getSource().getSender())))
                .then(Commands.literal("list")
                    .executes(ctx -> handleActionList(ctx.getSource().getSender(), null))
                    .then(Commands.argument("target", StringArgumentType.word())
                        .suggests((ctx, builder) -> suggestEntityAndPetTargets(builder.getRemainingLowerCase(), builder))
                        .executes(ctx -> handleActionList(
                            ctx.getSource().getSender(),
                            StringArgumentType.getString(ctx, "target")
                        ))))
                .then(Commands.literal("test")
                    .requires(src -> permissions.hasPermission(src.getSender(), "aetherpets.action.test"))
                    .then(Commands.argument("entity", StringArgumentType.word())
                        .suggests((ctx, builder) -> suggestSupportedEntities(builder.getRemainingLowerCase(), builder))
                        .executes(ctx -> handleActionTest(
                            ctx.getSource().getSender(),
                            StringArgumentType.getString(ctx, "entity"),
                            "special"
                        ))
                        .then(Commands.argument("action", StringArgumentType.word())
                            .suggests((ctx, builder) -> suggestActionsForEntityArg(
                                StringArgumentType.getString(ctx, "entity"),
                                builder.getRemainingLowerCase(),
                                builder
                            ))
                            .executes(ctx -> handleActionTest(
                                ctx.getSource().getSender(),
                                StringArgumentType.getString(ctx, "entity"),
                                StringArgumentType.getString(ctx, "action")
                            )))))
                .then(Commands.argument("id", StringArgumentType.word())
                    .suggests((ctx, builder) -> suggestActionsForSender(ctx.getSource().getSender(), builder.getRemainingLowerCase(), builder))
                    .executes(ctx -> handleAction(
                        ctx.getSource().getSender(),
                        StringArgumentType.getString(ctx, "id")
                    ))))
            .then(Commands.literal("equip")
                .then(Commands.literal("clear")
                    .executes(ctx -> handleEquipClear(ctx.getSource().getSender()))))
            .then(Commands.literal("list")
                .requires(src -> permissions.hasPermission(src.getSender(), "aetherpets.list"))
                .executes(ctx -> handleList(ctx.getSource().getSender())))
            .then(Commands.literal("info")
                .requires(src -> permissions.hasPermission(src.getSender(), "aetherpets.info"))
                .then(Commands.argument("pet", StringArgumentType.word())
                    .suggests((ctx, builder) -> {
                        String rem = builder.getRemainingLowerCase();
                        for (PetDefinition def : petManager.getDefinitions()) {
                            if (def.id().startsWith(rem)) builder.suggest(def.id());
                        }
                        return builder.buildFuture();
                    })
                    .executes(ctx -> handleInfo(
                        ctx.getSource().getSender(),
                        StringArgumentType.getString(ctx, "pet")
                    ))))
            .then(Commands.literal("save")
                .requires(src -> permissions.hasPermission(src.getSender(), "aetherpets.save"))
                .executes(ctx -> handleSave(ctx.getSource().getSender())))
            .then(Commands.literal("reload")
                .requires(src -> permissions.hasPermission(src.getSender(), "aetherpets.reload"))
                .executes(ctx -> handleReload(ctx.getSource().getSender())))
            .then(Commands.literal("debug")
                .requires(src -> permissions.hasPermission(src.getSender(), "aetherpets.debug"))
                .executes(ctx -> handleDebug(ctx.getSource().getSender())))
            .then(Commands.literal("status")
                .requires(src -> permissions.hasPermission(src.getSender(), "aetherpets.debug"))
                .executes(ctx -> handleDebug(ctx.getSource().getSender())));

        commands.register(
            root.build(),
            "AetherPets 主命令与管理指令",
            List.of("pet", "pets", "ap", "apets")
        );
    }

    private java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestSupportedEntities(
        String rem,
        com.mojang.brigadier.suggestion.SuggestionsBuilder builder
    ) {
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
        for (String name : names) {
            if (name.startsWith(rem)) {
                builder.suggest(name);
            }
            if (rem.endsWith(":")) {
                String base = rem.substring(0, rem.length() - 1);
                if (name.equalsIgnoreCase(base)) {
                    builder.suggest(name + ":baby");
                }
            } else if ((name + ":baby").startsWith(rem) && rem.contains(":")) {
                builder.suggest(name + ":baby");
            }
        }
        return builder.buildFuture();
    }

    private java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestEntityAndPetTargets(
        String rem,
        com.mojang.brigadier.suggestion.SuggestionsBuilder builder
    ) {
        for (PetDefinition def : petManager.getDefinitions()) {
            if (def.id().startsWith(rem)) {
                builder.suggest(def.id());
            }
        }
        return suggestSupportedEntities(rem, builder);
    }

    private java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestActionsForEntityArg(
        String rawEntity,
        String rem,
        com.mojang.brigadier.suggestion.SuggestionsBuilder builder
    ) {
        if ("all".startsWith(rem)) builder.suggest("all");
        if ("special".startsWith(rem)) builder.suggest("special");

        EntityType entityType = resolveEntityOrPet(rawEntity);
        if (entityType != null && actionRegistry instanceof ActionRegistryImpl impl) {
            var profile = impl.describeForEntity(entityType);
            for (var meta : profile.exclusiveActions()) {
                if (meta.id().startsWith(rem)) builder.suggest(meta.id());
            }
            for (var meta : profile.generalActions()) {
                if (meta.id().startsWith(rem)) builder.suggest(meta.id());
            }
            for (String react : profile.reactionRoutes().keySet()) {
                if (react.startsWith(rem)) builder.suggest(react);
            }
            return builder.buildFuture();
        }
        for (String id : actionRegistry.getIds()) {
            if (id.startsWith(rem)) builder.suggest(id);
        }
        return builder.buildFuture();
    }

    private java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestActionsForSender(
        CommandSender sender,
        String rem,
        com.mojang.brigadier.suggestion.SuggestionsBuilder builder
    ) {
        if ("stop".startsWith(rem)) builder.suggest("stop");
        if ("list".startsWith(rem)) builder.suggest("list");
        if ("restore".startsWith(rem)) builder.suggest("restore");
        if ("special".startsWith(rem)) builder.suggest("special");

        if (sender instanceof Player player && actionRegistry instanceof ActionRegistryImpl impl) {
            Optional<ActivePet> petOpt = petManager.getActivePet(player.getUniqueId());
            if (petOpt.isPresent()) {
                var profile = impl.describeForEntity(petOpt.get().appearance().entityType());
                for (var meta : profile.exclusiveActions()) {
                    if (meta.id().startsWith(rem)) builder.suggest(meta.id());
                }
                for (var meta : profile.generalActions()) {
                    if (meta.id().startsWith(rem)) builder.suggest(meta.id());
                }
                for (String react : profile.reactionRoutes().keySet()) {
                    if (react.startsWith(rem)) builder.suggest(react);
                }
                return builder.buildFuture();
            }
        }
        for (String id : actionRegistry.getIds()) {
            if (id.startsWith(rem)) builder.suggest(id);
        }
        return builder.buildFuture();
    }

    private @Nullable EntityType resolveEntityOrPet(@Nullable String rawTarget) {
        if (rawTarget == null || rawTarget.isBlank()) {
            return null;
        }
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

    private int openMenu(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "common.player-only");
            return Command.SINGLE_SUCCESS;
        }
        new PetMenuGui(runtime, player, 0).open();
        return Command.SINGLE_SUCCESS;
    }

    private int handleSet(CommandSender sender, String petId) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "common.player-only");
            return Command.SINGLE_SUCCESS;
        }
        Optional<PetDefinition> defOpt = petManager.getDefinition(petId);
        if (defOpt.isEmpty()) {
            messages.send(sender, "pet.not-found", MessageService.unparsed("pet", petId));
            return Command.SINGLE_SUCCESS;
        }
        PetDefinition def = defOpt.get();
        if (!permissions.hasPermission(player, def.permission())) {
            messages.send(sender, "pet.no-permission", MessageService.unparsed("pet", def.id()));
            return Command.SINGLE_SUCCESS;
        }
        String worldName = player.getWorld().getName();
        if (petManager.pluginConfig().settings().normalizedBlacklist().contains(worldName.toLowerCase(Locale.ROOT))) {
            messages.send(sender, "pet.world-blacklisted", MessageService.unparsed("world", worldName));
            return Command.SINGLE_SUCCESS;
        }
        petManager.switchPet(player, def.id()).thenAccept(ok -> {
            if (ok) {
                scheduler.runForEntity(player, () ->
                    messages.send(player, "pet.switched", MessageService.unparsed("pet", def.id())), null);
            }
        });
        return Command.SINGLE_SUCCESS;
    }

    private int handleToggle(CommandSender sender, Boolean explicitState) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "common.player-only");
            return Command.SINGLE_SUCCESS;
        }
        boolean current = petManager.getUserData(player.getUniqueId()).map(d -> d.enabled()).orElse(true);
        boolean next = explicitState != null ? explicitState : !current;
        petManager.setEnabled(player, next);
        messages.send(player, next ? "pet.enabled" : "pet.disabled");
        return Command.SINGLE_SUCCESS;
    }

    private int handleRename(CommandSender sender, String nickname) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "common.player-only");
            return Command.SINGLE_SUCCESS;
        }
        int maxLen = petManager.pluginConfig().settings().maxNicknameLength();
        if (nickname.length() > maxLen) {
            messages.send(sender, "pet.rename-too-long", MessageService.unparsed("max", String.valueOf(maxLen)));
            return Command.SINGLE_SUCCESS;
        }
        petManager.setNickname(player, nickname);
        messages.send(player, "pet.renamed", MessageService.unparsed("nickname", nickname));
        return Command.SINGLE_SUCCESS;
    }

    private int handleNametag(CommandSender sender, Boolean explicitState) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "common.player-only");
            return Command.SINGLE_SUCCESS;
        }
        boolean current = petManager.getUserData(player.getUniqueId()).map(d -> d.nicknameVisible()).orElse(false);
        boolean next = explicitState != null ? explicitState : !current;
        petManager.setNicknameVisible(player, next);
        messages.send(player, next ? "pet.nametag-shown" : "pet.nametag-hidden");
        return Command.SINGLE_SUCCESS;
    }

    private int handleRandom(CommandSender sender, Boolean explicitState) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "common.player-only");
            return Command.SINGLE_SUCCESS;
        }
        boolean current = petManager.getUserData(player.getUniqueId()).map(d -> d.randomOnRespawn()).orElse(false);
        boolean next = explicitState != null ? explicitState : !current;
        petManager.setRandomOnRespawn(player, next);
        messages.send(player, next ? "pet.random-enabled" : "pet.random-disabled");
        return Command.SINGLE_SUCCESS;
    }

    private int handleAction(CommandSender sender, String actionId) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "common.player-only");
            return Command.SINGLE_SUCCESS;
        }
        Optional<ActivePet> petOpt = petManager.getActivePet(player.getUniqueId());
        if (petOpt.isEmpty()) {
            messages.send(sender, "pet.no-active");
            return Command.SINGLE_SUCCESS;
        }
        ActivePet pet = petOpt.get();
        if (actionId.equalsIgnoreCase("stop")) {
            pet.actionMachine().stopCurrent();
            messages.send(sender, "action.stopped");
            return Command.SINGLE_SUCCESS;
        }
        var actionOpt = actionRegistry.createForEntity(actionId, pet.appearance().entityType());
        if (actionOpt.isEmpty()) {
            messages.send(sender, "action.not-found", MessageService.unparsed("action", actionId));
            return Command.SINGLE_SUCCESS;
        }
        boolean started = pet.playAction(actionOpt.get());
        messages.send(player, started ? "action.started" : "action.blocked", MessageService.unparsed("action", actionId));
        return Command.SINGLE_SUCCESS;
    }

    private int handleActionList(CommandSender sender, @Nullable String targetArg) {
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
                    return Command.SINGLE_SUCCESS;
                }
            }
        } else {
            targetType = resolveEntityOrPet(targetArg);
            if (targetType == null) {
                messages.send(sender, "action.test-unsupported", MessageService.unparsed("entity", targetArg));
                return Command.SINGLE_SUCCESS;
            }
        }

        if (!(actionRegistry instanceof ActionRegistryImpl impl)) {
            return Command.SINGLE_SUCCESS;
        }

        ActionRegistryImpl.EntityActionProfile profile = impl.describeForEntity(targetType);
        String entityKey = targetType.getName().getKey();

        messages.send(
            sender,
            "action-list-header",
            MessageService.unparsed("entity", entityKey),
            MessageService.unparsed("archetype", profile.archetype().name())
        );

        String specialLink = clickableAction(profile.specialActionId(), "招牌专属动作 (special)", "<gold>");
        sendActionListLine(sender, "招牌入口 (<yellow>special</yellow>)", specialLink);

        if (!profile.exclusiveActions().isEmpty()) {
            sendActionListLine(sender, "物种专属动作", formatMetaLinks(profile.exclusiveActions(), "<aqua>"));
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
            sendActionListLine(sender, "通用待机动作", formatMetaLinks(idle, "<green>"));
        }
        if (!general.isEmpty()) {
            sendActionListLine(sender, "通用互动/外观/战斗", formatMetaLinks(general, "<white>"));
        }

        StringBuilder reactSb = new StringBuilder();
        boolean first = true;
        for (Map.Entry<String, String> entry : profile.reactionRoutes().entrySet()) {
            if (!first) {
                reactSb.append("<dark_gray>, </dark_gray>");
            }
            first = false;
            String key = entry.getKey();
            String mapped = entry.getValue();
            String tooltip = mapped.equals(key) ? "点击试播联动动作 " + key : "多态路由至 -> " + mapped;
            reactSb.append("<hover:show_text:'<gray>").append(tooltip).append("</gray>'>")
                .append("<click:run_command:'/apets action ").append(key).append("'>")
                .append("<light_purple>").append(key).append("</light_purple>")
                .append("</click></hover>");
            if (!mapped.equals(key)) {
                reactSb.append("<dark_gray>(").append(mapped).append(")</dark_gray>");
            }
        }
        sendActionListLine(sender, "主人姿态联动", reactSb.toString());
        messages.send(sender, "action.list-footer");
        return Command.SINGLE_SUCCESS;
    }

    private void sendActionListLine(CommandSender sender, String label, String miniMessageItems) {
        messages.send(
            sender,
            "action-list-line",
            MessageService.parsed("label", label),
            MessageService.parsed("items", miniMessageItems)
        );
    }

    private static String formatMetaLinks(List<ActionRegistryImpl.ActionMeta> metas, String colorTag) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < metas.size(); i++) {
            if (i > 0) {
                sb.append("<dark_gray>, </dark_gray>");
            }
            var meta = metas.get(i);
            String desc = meta.description().isEmpty() ? "点击试播动作 " + meta.id() : meta.description();
            sb.append(clickableAction(meta.id(), desc, colorTag));
        }
        return sb.toString();
    }

    private static String clickableAction(String id, String tooltip, String colorTag) {
        return "<hover:show_text:'<gray>" + tooltip + "</gray>'><click:run_command:'/apets action "
            + id + "'>" + colorTag + id + "</click></hover>";
    }

    private int handleActionTest(CommandSender sender, String entityArg, String actionOrAll) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "common.player-only");
            return Command.SINGLE_SUCCESS;
        }
        boolean baby = hasBabySuffix(entityArg);
        EntityType entityType = resolveEntityOrPet(entityArg);
        if (entityType == null || !runtime.schemaRegistry().isEntitySupported(entityType)) {
            messages.send(sender, "action.test-unsupported", MessageService.unparsed("entity", entityArg));
            return Command.SINGLE_SUCCESS;
        }
        boolean showcaseAll = actionOrAll.equalsIgnoreCase("all");
        if (!showcaseAll && actionRegistry.createForEntity(actionOrAll, entityType).isEmpty()) {
            messages.send(sender, "action.not-found", MessageService.unparsed("action", actionOrAll));
            return Command.SINGLE_SUCCESS;
        }

        petManager.spawnPreviewPet(player, entityType, baby, actionOrAll).thenAccept(ok -> {
            if (!ok) {
                return;
            }
            scheduler.runForEntity(player, () -> {
                String key = entityType.getName().getKey() + (baby ? ":baby" : "");
                if (showcaseAll && actionRegistry instanceof ActionRegistryImpl impl) {
                    var profile = impl.describeForEntity(entityType);
                    int count = profile.exclusiveActions().size() + 9;
                    messages.send(
                        player,
                        "action-test-showcase",
                        MessageService.unparsed("entity", key),
                        MessageService.unparsed("count", String.valueOf(count))
                    );
                } else {
                    messages.send(
                        player,
                        "action-test-started",
                        MessageService.unparsed("entity", key),
                        MessageService.unparsed("action", actionOrAll)
                    );
                }
            }, null);
        });
        return Command.SINGLE_SUCCESS;
    }

    private int handleActionRestore(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "common.player-only");
            return Command.SINGLE_SUCCESS;
        }
        petManager.restorePersistedPet(player).thenRun(() ->
            scheduler.runForEntity(player, () -> messages.send(player, "action.restored"), null)
        );
        return Command.SINGLE_SUCCESS;
    }

    private int handleEquipClear(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "common.player-only");
            return Command.SINGLE_SUCCESS;
        }
        ActivePet pet = petManager.getActivePet(player.getUniqueId()).orElse(null);
        DefaultInteractionHandlers.clearEquippedItems(
            runtime,
            player,
            pet,
            runtime.pluginConfig().interaction().equipMode()
        );
        messages.send(player, "pet.equip-cleared");
        return Command.SINGLE_SUCCESS;
    }

    private int handleList(CommandSender sender) {
        Collection<PetDefinition> pets = petManager.getDefinitions();
        messages.send(sender, "list.header", MessageService.unparsed("count", String.valueOf(pets.size())));
        for (PetDefinition def : pets) {
            messages.send(
                sender,
                "list-entry",
                MessageService.unparsed("id", def.id()),
                MessageService.unparsed("entity", def.appearanceSpec().entityTypeName()),
                MessageService.component("display", messages.deserialize(def.displayName()))
            );
        }
        return Command.SINGLE_SUCCESS;
    }

    private int handleInfo(CommandSender sender, String petId) {
        Optional<PetDefinition> defOpt = petManager.getDefinition(petId);
        if (defOpt.isEmpty()) {
            messages.send(sender, "pet.not-found", MessageService.unparsed("pet", petId));
            return Command.SINGLE_SUCCESS;
        }
        PetDefinition def = defOpt.get();
        messages.send(sender, "info.header", MessageService.unparsed("id", def.id()));
        sendInfoLine(sender, "实体类型 (entity)", def.appearanceSpec().entityTypeName());
        sendInfoLine(sender, "外观引擎 (type)", def.appearanceSpec().appearanceType());
        AppearanceRegistryImpl.resolveEntityTypeOptional(def.appearanceSpec().entityTypeName()).ifPresent(type -> {
            sendInfoLine(sender, "体态原型 (archetype)", EntityCapabilities.archetype(type).name());
            if (actionRegistry instanceof ActionRegistryImpl impl) {
                var profile = impl.describeForEntity(type);
                sendInfoLine(sender, "招牌动作 (special)", profile.specialActionId());
                if (!profile.exclusiveActions().isEmpty()) {
                    List<String> ids = profile.exclusiveActions().stream().map(ActionRegistryImpl.ActionMeta::id).toList();
                    sendInfoLine(sender, "物种专属动作", String.join(", ", ids));
                }
            }
        });
        sendInfoLine(sender, "缩放倍率 (scale)", String.valueOf(def.scale()));
        sendInfoLine(sender, "权限节点 (permission)", def.permission() != null ? def.permission() : "-");
        sendInfoLine(sender, "允许交互 (interact)", String.valueOf(def.interactable()));
        sendInfoLine(sender, "待机动作 (idle)", def.idleActions().isEmpty() ? "-" : String.join(", ", def.idleActions()));
        messages.send(sender, "info.footer");
        return Command.SINGLE_SUCCESS;
    }

    private void sendInfoLine(CommandSender sender, String key, String value) {
        messages.send(
            sender,
            "info-line",
            MessageService.unparsed("key", key),
            MessageService.unparsed("value", value)
        );
    }

    private int handleSave(CommandSender sender) {
        messages.send(sender, "common.save-started");
        petManager.flushDirtyAsync().thenAccept(count ->
            messages.send(sender, "common.save-finished", MessageService.unparsed("count", String.valueOf(count)))
        );
        return Command.SINGLE_SUCCESS;
    }

    private int handleReload(CommandSender sender) {
        runtime.reloadAllAsync().thenAccept(result -> {
            var msgRes = result.messagesResult();
            var cfgReport = result.configReport();
            Runnable feedback = () -> {
                if (sender instanceof Player) {
                    ConfigDiagnostics combined = new ConfigDiagnostics();
                    combined.addAll(msgRes.diagnostics());
                    combined.addAll(cfgReport.diagnostics());
                    if (!combined.isEmpty()) {
                        PaperDiagnostics.send(combined, sender);
                    }
                }
                if (!msgRes.success() || !cfgReport.success()) {
                    messages.send(sender, "common.reload-partial-failure");
                } else {
                    messages.send(sender, "common.reload-success",
                        MessageService.unparsed("count", String.valueOf(cfgReport.petCount())));
                }
            };
            if (sender instanceof Player player) {
                scheduler.runForEntity(player, feedback, null);
            } else {
                scheduler.runGlobal(feedback);
            }
        });
        return Command.SINGLE_SUCCESS;
    }

    private int handleDebug(CommandSender sender) {
        PetEventLoopGroup loops = runtime.eventLoops();
        messages.send(sender, "debug.header");
        messages.send(
            sender,
            "debug-summary",
            MessageService.unparsed("active_pets", String.valueOf(petManager.getActivePets().size())),
            MessageService.unparsed("tracked_players", String.valueOf(viewerTracker.grid().trackedPlayerCount())),
            MessageService.unparsed("routed_entities", String.valueOf(interactionRouter.registeredEntityCount())),
            MessageService.unparsed("topology_version", String.valueOf(viewerTracker.grid().topologyVersion()))
        );
        sendInfoLine(sender, "权限后端 (permission)", permissions.backendDescription());
        messages.send(
            sender,
            "debug-runtime",
            MessageService.unparsed("workers", String.valueOf(loops.workerCount())),
            MessageService.unparsed("pending", String.valueOf(loops.totalPendingCommands())),
            MessageService.unparsed("tick_us", String.valueOf(loops.maxLastTickDurationNanos() / 1_000L))
        );
        for (PetEventLoopGroup.ShardStats shard : loops.shardStats()) {
            messages.send(
                sender,
                "debug-shard",
                MessageService.unparsed("index", String.valueOf(shard.index())),
                MessageService.unparsed("name", shard.name()),
                MessageService.unparsed("pets", String.valueOf(shard.activePets())),
                MessageService.unparsed("pending", String.valueOf(shard.pendingCommands())),
                MessageService.unparsed("tick_us", String.valueOf(shard.lastTickMicros())),
                MessageService.unparsed("flushed", String.valueOf(shard.lastFlushedUsers()))
            );
        }
        if (sender instanceof Player player) {
            petManager.getActivePet(player.getUniqueId()).ifPresent(pet -> {
                String actionName = pet.actionMachine().getCurrentAction()
                    .map(a -> a.id())
                    .orElse(messages.raw("status.none"));
                messages.send(
                    sender,
                    "debug-pet-detail",
                    MessageService.unparsed("pet", pet.definition().id()),
                    MessageService.unparsed("entity", pet.appearance().entityType().getName().toString()),
                    MessageService.unparsed("x", String.format("%.2f", pet.renderPosition().x())),
                    MessageService.unparsed("y", String.format("%.2f", pet.renderPosition().y())),
                    MessageService.unparsed("z", String.format("%.2f", pet.renderPosition().z())),
                    MessageService.unparsed("viewers", String.valueOf(pet.viewers().size())),
                    MessageService.parsed("action", actionName)
                );
            });
        }
        messages.send(sender, "debug.footer");
        return Command.SINGLE_SUCCESS;
    }
}
