package com.aether.pets.gui;

import com.aether.config.paper.MessageBundle;
import com.aether.gui.dialog.InteractionPromptService.TextPromptSpec;
import com.aether.gui.menu.ActionContext;
import com.aether.gui.menu.ActionResult;
import com.aether.gui.menu.ContextKey;
import com.aether.gui.menu.EntryData;
import com.aether.gui.menu.MenuDataSource;
import com.aether.gui.menu.MenuModule;
import com.aether.gui.menu.MenuRegistry;
import com.aether.gui.menu.MenuSession;
import com.aether.gui.menu.SparrowItems;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.pet.PetManagerImpl;
import com.aether.pets.runtime.AetherPetsRuntime;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;

/**
 * 100% pure declarative pet menu binder: zero hardcoded layout, zero symbol-bound widgets,
 * zero hardcoded UI strings. All layout, appearance variants, pagination, and click bindings
 * live in {@code menus/pets.yml} and {@code lang/*.yml}.
 */
public final class PetMenuGui {

    public static final ContextKey<String> PET_ID = ContextKey.of("pet_id", String.class);

    private static final SparrowItems.ViewerRevisionTracker VIEWER_TRACKER = new SparrowItems.ViewerRevisionTracker();

    private final AetherPetsRuntime runtime;
    private final Player player;
    private final int initialPage;

    public PetMenuGui(AetherPetsRuntime runtime, Player player, int page) {
        this.runtime = runtime;
        this.player = player;
        this.initialPage = Math.max(0, page);
    }

    public static void invalidateCache() {
        VIEWER_TRACKER.clearAll();
    }

    public static void clearViewer(UUID uuid) {
        VIEWER_TRACKER.clear(uuid);
    }

    public static void markViewerDirty(UUID uuid) {
        VIEWER_TRACKER.markDirty(uuid);
    }

    /**
     * Returns the {@link MenuModule} contributing all AetherPets declarative data sources and
     * typed {@code call:} actions.
     */
    public static MenuModule menuModule(AetherPetsRuntime runtime) {
        return registry -> registerMenuActions(runtime, registry);
    }

    /**
     * Registers all declarative data sources and typed {@code call:} actions on {@code registry}.
     */
    public static void registerMenuActions(AetherPetsRuntime runtime, MenuRegistry registry) {
        registry.registerDataSource("pets:unlocked", MenuDataSource.<PetDefinition>ofViewerSignal(
            VIEWER_TRACKER.signal(),
            (viewer, session) -> runtime.petManagerImpl().getUnlockedDefinitions(viewer),
            (viewer, session, def) -> {
                UserPetData data = runtime.petManagerImpl().getUserData(viewer.getUniqueId()).orElse(null);
                String selectedId = data != null ? data.selectedPetId() : "";
                boolean isSelected = def.id().equalsIgnoreCase(selectedId);
                return EntryData.builder(session)
                    .prototype(AetherPetsRuntime.ITEM_FACTORY.toBukkit(def.displayItem(), viewer))
                    .attr(PET_ID, def.id())
                    .remember(def)
                    .var("pet.id", def.id())
                    .parsedVar("pet.name", def.displayName())
                    .var("pet.selected", isSelected)
                    .build();
            }
        ));

        Function<ActionContext, ActionResult> switchPet = ctx -> {
            String petId = ctx.require(PET_ID);
            Player viewer = ctx.player();
            runtime.petManagerImpl().switchPet(viewer, petId).thenAccept(ok -> {
                if (ok) {
                    var defOpt = runtime.petManagerImpl().getDefinition(petId);
                    String rawDisplay = defOpt.map(PetDefinition::displayName).orElse(petId);
                    runtime.scheduler().runForEntity(viewer, () -> {
                        runtime.messageService().send(
                            viewer,
                            "pet.switched",
                            MessageBundle.unparsed("pet", petId),
                            MessageBundle.component("pet_name", runtime.messageService().deserialize(rawDisplay))
                        );
                        markViewerDirty(viewer.getUniqueId());
                        runtime.invalidatePlayerPlaceholders(viewer.getUniqueId());
                        if (ctx.window() != null && ctx.click() != null) {
                            com.aether.gui.window.SparrowWindows.playSuccessRipple(ctx.window(), new int[]{ctx.click().windowSlot()});
                        }
                    }, null);
                }
            });
            return ActionResult.OK;
        };

        Function<ActionContext, ActionResult> toggleEnabled = ctx -> {
            Player viewer = ctx.player();
            boolean current = runtime.petManagerImpl().getUserData(viewer.getUniqueId())
                .map(UserPetData::enabled).orElse(true);
            runtime.petManagerImpl().setEnabled(viewer, !current);
            markViewerDirty(viewer.getUniqueId());
            runtime.invalidatePlayerPlaceholders(viewer.getUniqueId());
            return ActionResult.OK;
        };

        Function<ActionContext, ActionResult> toggleRandom = ctx -> {
            Player viewer = ctx.player();
            if (!runtime.permissionService().hasPermission(viewer, "aetherpets.random")) {
                runtime.messageService().send(viewer, "common.no-permission");
                return ActionResult.FAIL;
            }
            boolean current = runtime.petManagerImpl().getUserData(viewer.getUniqueId())
                .map(UserPetData::randomOnRespawn).orElse(false);
            runtime.petManagerImpl().setRandomOnRespawn(viewer, !current);
            markViewerDirty(viewer.getUniqueId());
            runtime.invalidatePlayerPlaceholders(viewer.getUniqueId());
            return ActionResult.OK;
        };

        Function<ActionContext, ActionResult> renamePet = ctx -> {
            Player viewer = ctx.player();
            if (!runtime.permissionService().hasPermission(viewer, "aetherpets.rename")) {
                runtime.messageService().send(viewer, "common.no-permission");
                return ActionResult.FAIL;
            }
            openRenamePrompt(ctx.window(), runtime, viewer);
            return ActionResult.OK;
        };

        Function<ActionContext, ActionResult> toggleNickname = ctx -> {
            Player viewer = ctx.player();
            if (!runtime.permissionService().hasPermission(viewer, "aetherpets.nametag")) {
                runtime.messageService().send(viewer, "common.no-permission");
                return ActionResult.FAIL;
            }
            boolean vis = runtime.petManagerImpl().getUserData(viewer.getUniqueId())
                .map(UserPetData::nicknameVisible).orElse(false);
            runtime.petManagerImpl().setNicknameVisible(viewer, !vis);
            markViewerDirty(viewer.getUniqueId());
            runtime.invalidatePlayerPlaceholders(viewer.getUniqueId());
            return ActionResult.OK;
        };

        registry.registerAction("pet:switch", switchPet, PET_ID);
        registry.registerAction("pet:toggle_enabled", toggleEnabled);
        registry.registerAction("pet:toggle_random", toggleRandom);
        registry.registerAction("pet:rename", renamePet);
        registry.registerAction("pet:toggle_nickname", toggleNickname);
    }

    public void open() {
        MenuSession session = MenuSession.builder()
            .contextTag("pets")
            .initialPage(initialPage)
            .viewerSignal(VIEWER_TRACKER.signal())
            .liveVars((viewer, vars) -> {
                MessageBundle messages = runtime.messageService();
                Locale locale = viewer.locale();
                PetManagerImpl petManager = runtime.petManagerImpl();
                UserPetData data = petManager.getUserData(viewer.getUniqueId()).orElse(null);

                boolean enabled = data == null || data.enabled();
                boolean random = data != null && data.randomOnRespawn();
                boolean nickVisible = data != null && data.nicknameVisible();
                String nickname = (data != null && data.nickname() != null && !data.nickname().isBlank())
                    ? net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().escapeTags(data.nickname())
                    : messages.raw(locale, "status.none");

                vars.var("pet.enabled", enabled)
                    .parsedVar("pet.enabled_status", messages.raw(locale, enabled ? "status.enabled" : "status.disabled"))
                    .var("pet.random", random)
                    .parsedVar("pet.random_status", messages.raw(locale, random ? "status.enabled" : "status.disabled"))
                    .parsedVar("pet.nickname", nickname)
                    .var("pet.nickname_visible", nickVisible)
                    .parsedVar("pet.nickname_status", messages.raw(locale, nickVisible ? "status.shown" : "status.hidden"));
            })
            .build();
        runtime.menuHost().open("pets", player, session);
    }

    private static void openRenamePrompt(@org.jetbrains.annotations.Nullable net.momirealms.sparrow.ui.window.Window parent, AetherPetsRuntime runtime, Player viewer) {
        MessageBundle messages = runtime.messageService();
        Locale locale = viewer.locale();
        String current = runtime.petManagerImpl().getUserData(viewer.getUniqueId())
            .map(UserPetData::nickname)
            .orElse("");
        runtime.menuHost().prompts().openText(parent, viewer, new TextPromptSpec(
            messages.render(locale, "ui.prompt.rename-title"),
            messages.render(locale, "pet.prompt-rename"),
            current != null ? current : "",
            messages.render(locale, "ui.prompt.submit"),
            messages.render(locale, "ui.prompt.cancel"),
            text -> {
                if (text.isEmpty()) {
                    messages.send(viewer, "pet.rename-cancelled");
                    return false;
                }
                if (!runtime.petManagerImpl().tryApplyNickname(viewer, text)) return false;
                markViewerDirty(viewer.getUniqueId());
                runtime.invalidatePlayerPlaceholders(viewer.getUniqueId());
                return true;
            }, () -> messages.send(viewer, "pet.rename-cancelled")));
    }
}
