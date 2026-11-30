package com.aether.pets.gui;

import com.aether.config.core.ConfigManager;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.view.ConfigSection;
import com.aether.gui.item.GuiItemSpec;
import com.aether.gui.item.GuiItems;
import com.aether.gui.menu.GuiSharedCache;
import com.aether.gui.menu.MenuIconSpec;
import com.aether.gui.menu.MenuParser;
import com.aether.gui.menu.MenuSpec;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.appearance.ItemSpecConverter;
import com.aether.pets.config.MainConfig;
import com.aether.pets.config.MessageService;
import com.aether.pets.pet.PetManagerImpl;
import com.aether.pets.runtime.AetherPetsRuntime;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.momirealms.sparrow.ui.item.Item;
import net.momirealms.sparrow.ui.item.guard.ItemGuards;
import net.momirealms.sparrow.ui.pane.NormalPane;
import net.momirealms.sparrow.ui.pane.Pane;
import net.momirealms.sparrow.ui.pane.Structure;
import net.momirealms.sparrow.ui.pane.page.Page;
import net.momirealms.sparrow.ui.state.KeyedSignal;
import net.momirealms.sparrow.ui.state.MutableKeyedSignal;
import net.momirealms.sparrow.ui.window.Window;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Sparrow-UI paginated pet selector menu powered by {@code aether-gui} and declarative
 * {@code menus/pets.yml}.
 *
 * <p>Sharing architecture:
 * <ul>
 *     <li>Globally shared across all viewers: parsed {@link MenuSpec}, immutable {@link Structure},
 *     strictly static border {@link Item}, and the 3 viewer-aware control {@link Item}s ({@code E},
 *     {@code R}, {@code N}) backed by {@link KeyedSignal} for zero-flicker per-player redraws.</li>
 *     <li>Strictly per-viewer: {@link Page} cursor, unlocked pet list, and outer {@link NormalPane}
 *     / {@link Window} instance.</li>
 * </ul>
 */
public final class PetMenuGui {

    private static final List<String> DEFAULT_LAYOUT = List.of(
        "#########",
        "#.......#",
        "#.......#",
        "#.......#",
        "#.......#",
        "<#R#E#N#>"
    );

    private static final GuiSharedCache SHARED_CACHE = new GuiSharedCache();
    private static final ConcurrentHashMap<UUID, AtomicLong> VIEWER_REVISIONS = new ConcurrentHashMap<>();
    private static final MutableKeyedSignal<UUID, Long> VIEWER_STATE =
        KeyedSignal.of(uuid -> VIEWER_REVISIONS.computeIfAbsent(uuid, ignored -> new AtomicLong()).get());

    private static volatile @Nullable CompiledSharedAssets cachedAssets;

    private final AetherPetsRuntime runtime;
    private final Player player;
    private final int initialPage;

    public PetMenuGui(AetherPetsRuntime runtime, Player player, int page) {
        this.runtime = runtime;
        this.player = player;
        this.initialPage = Math.max(0, page);
    }

    /**
     * Clears pre-compiled layout and shared item caches on plugin reload or shutdown.
     */
    public static void invalidateCache() {
        cachedAssets = null;
        SHARED_CACHE.clear();
    }

    /**
     * Releases per-player revision tracking on player disconnect.
     */
    public static void clearViewer(UUID uuid) {
        VIEWER_REVISIONS.remove(uuid);
        VIEWER_STATE.remove(uuid);
    }

    private static void markViewerDirty(UUID uuid) {
        VIEWER_REVISIONS.computeIfAbsent(uuid, ignored -> new AtomicLong()).incrementAndGet();
        VIEWER_STATE.dirty(uuid);
    }

    public void open() {
        CompiledSharedAssets assets = getOrCompileAssets(runtime);
        PetManagerImpl petManager = runtime.petManagerImpl();
        MessageService messages = runtime.messageService();
        MainConfig.GuiSettings guiCfg = runtime.pluginConfig().gui();

        List<PetDefinition> unlocked = petManager.getUnlockedDefinitions(player);
        List<Item> entries = new ArrayList<>(Math.max(1, unlocked.size()));
        if (unlocked.isEmpty()) {
            entries.add(Item.simple(renderButton(messages, guiCfg.noPets())));
        } else {
            for (PetDefinition def : unlocked) {
                entries.add(buildPetEntryItem(def, assets.throttleMs, runtime));
            }
        }

        // Page and outer NormalPane are strictly per-viewer (never shared across players).
        Page<Item> page = Page.of(entries, assets.pageSize);
        if (initialPage > 0) {
            int target = Math.min(initialPage, Math.max(0, page.count().get() - 1));
            if (target > 0) {
                page.advance(target);
            }
        }

        Item prevBtn = buildNavButton(page, -1, assets.prevSpec, assets.borderStack, assets.throttleMs, guiCfg.previousPage(), messages);
        Item nextBtn = buildNavButton(page, +1, assets.nextSpec, assets.borderStack, assets.throttleMs, guiCfg.nextPage(), messages);

        Pane.Builder<NormalPane, ?> pane = Pane.builder(assets.structure)
            .addIngredient('#', assets.borderItem)
            .addIngredient('.', page)
            .addIngredient('<', prevBtn)
            .addIngredient('>', nextBtn)
            .addIngredient('E', assets.enableBtn)
            .addIngredient('R', assets.randomBtn)
            .addIngredient('N', assets.nickBtn);

        Window.builder(pane.build())
            .setTitle(assets.title)
            .open(player);
    }

    private static Item buildPetEntryItem(PetDefinition def, long throttleMs, AetherPetsRuntime runtime) {
        return Item.builder()
            .setItemProvider(ctx -> {
                Player viewer = ctx.player();
                PetManagerImpl petManager = runtime.petManagerImpl();
                MessageService messages = runtime.messageService();
                MainConfig.GuiSettings guiCfg = runtime.pluginConfig().gui();
                UserPetData userData = petManager.getUserData(viewer.getUniqueId()).orElse(null);
                String selectedId = userData != null ? userData.selectedPetId() : "";
                boolean isSelected = def.id().equalsIgnoreCase(selectedId);

                ItemStack icon = ItemSpecConverter.toBukkit(def.displayItem(), viewer);
                ItemMeta meta = icon.getItemMeta();
                if (meta != null) {
                    String nameExpr = isSelected ? def.displayName() + guiCfg.selectedSuffix() : def.displayName();
                    meta.displayName(messages.deserialize(nameExpr));
                    meta.lore(messages.deserializeLines(isSelected ? guiCfg.selectedLore() : guiCfg.availableLore()));
                    icon.setItemMeta(meta);
                }
                return icon;
            })
            .dependsOn(VIEWER_STATE, ctx -> ctx.player().getUniqueId())
            .addClickGuard(ItemGuards.throttle(throttleMs))
            .addClickHandler(click -> {
                Player viewer = click.player();
                runtime.petManagerImpl().switchPet(viewer, def.id()).thenAccept(ok -> {
                    if (ok) {
                        runtime.scheduler().runForEntity(viewer, () -> {
                            runtime.messageService().send(viewer, "pet.switched", MessageService.unparsed("pet", def.id()));
                            markViewerDirty(viewer.getUniqueId());
                        }, null);
                    }
                });
            })
            .build();
    }

    private static Item buildNavButton(
        Page<Item> page,
        int delta,
        @Nullable GuiItemSpec iconSpec,
        ItemStack borderStack,
        long throttleMs,
        MainConfig.GuiButtonItem fallbackButton,
        MessageService messages
    ) {
        return Item.builder()
            .setItemProvider(ctx -> {
                int cur = page.page().get() + 1;
                int total = Math.max(1, page.count().get());
                boolean available = delta < 0 ? cur > 1 : cur < total;
                if (!available) {
                    return borderStack;
                }
                if (iconSpec != null) {
                    return GuiItems.fromSpec(
                        iconSpec, Material.ARROW, messages.deserialize(fallbackButton.name()),
                        messages.deserializeLines(fallbackButton.lore()), false, null,
                        Placeholder.unparsed("current", String.valueOf(cur)),
                        Placeholder.unparsed("total", String.valueOf(total))
                    );
                }
                return renderButton(messages, fallbackButton);
            })
            .dependsOn(page.page(), page.count())
            .addClickGuard(ItemGuards.throttle(throttleMs))
            .addClickHandler(click -> {
                int curIdx = page.page().get();
                int total = Math.max(1, page.count().get());
                if ((delta < 0 && curIdx > 0) || (delta > 0 && curIdx + 1 < total)) {
                    GuiItems.playClickSound(click.player(), iconSpec);
                    page.advance(delta);
                }
            })
            .build();
    }

    private static CompiledSharedAssets getOrCompileAssets(AetherPetsRuntime runtime) {
        CompiledSharedAssets existing = cachedAssets;
        if (existing != null) {
            return existing;
        }
        synchronized (PetMenuGui.class) {
            if (cachedAssets != null) {
                return cachedAssets;
            }
            MenuSpec menuSpec = loadMenuSpec(runtime);
            MainConfig.GuiSettings guiCfg = runtime.pluginConfig().gui();
            MessageService messages = runtime.messageService();

            List<String> layoutRows = (menuSpec != null && !menuSpec.layout().isEmpty())
                ? menuSpec.layout()
                : DEFAULT_LAYOUT;
            Structure structure = SHARED_CACHE.structure(layoutRows);
            long throttleMs = menuSpec != null ? menuSpec.minClickDelayMs() : 120L;
            int pageSize = Math.max(1, countDots(layoutRows));

            GuiItemSpec borderSpec = iconDisplay(menuSpec, '#');
            ItemStack borderStack = borderSpec != null
                ? GuiItems.fromSpec(borderSpec, guiCfg.border().material(), Component.text(" "), List.of(), false, null)
                : renderButton(messages, guiCfg.border());
            Item borderItem = Item.simple(borderStack);

            GuiItemSpec enableSpec = iconDisplay(menuSpec, 'E');
            Item enableBtn = Item.builder()
                .setItemProvider(ctx -> {
                    Player viewer = ctx.player();
                    boolean enabled = runtime.petManagerImpl().getUserData(viewer.getUniqueId())
                        .map(UserPetData::enabled).orElse(true);
                    MainConfig.GuiSettings cfg = runtime.pluginConfig().gui();
                    return renderButton(runtime.messageService(), enabled ? cfg.toggleEnabled() : cfg.toggleDisabled());
                })
                .dependsOn(VIEWER_STATE, ctx -> ctx.player().getUniqueId())
                .addClickGuard(ItemGuards.throttle(throttleMs))
                .addClickHandler(click -> {
                    Player viewer = click.player();
                    GuiItems.playClickSound(viewer, enableSpec);
                    boolean current = runtime.petManagerImpl().getUserData(viewer.getUniqueId())
                        .map(UserPetData::enabled).orElse(true);
                    runtime.petManagerImpl().setEnabled(viewer, !current);
                    markViewerDirty(viewer.getUniqueId());
                })
                .build();

            GuiItemSpec randomSpec = iconDisplay(menuSpec, 'R');
            Item randomBtn = Item.builder()
                .setItemProvider(ctx -> {
                    Player viewer = ctx.player();
                    boolean random = runtime.petManagerImpl().getUserData(viewer.getUniqueId())
                        .map(UserPetData::randomOnRespawn).orElse(false);
                    MainConfig.GuiSettings cfg = runtime.pluginConfig().gui();
                    return renderButton(runtime.messageService(), random ? cfg.randomEnabled() : cfg.randomDisabled());
                })
                .dependsOn(VIEWER_STATE, ctx -> ctx.player().getUniqueId())
                .addClickGuard(ItemGuards.throttle(throttleMs))
                .addClickHandler(click -> {
                    Player viewer = click.player();
                    if (!runtime.permissionService().hasPermission(viewer, "aetherpets.random")) {
                        runtime.messageService().send(viewer, "common.no-permission");
                        return;
                    }
                    GuiItems.playClickSound(viewer, randomSpec);
                    boolean current = runtime.petManagerImpl().getUserData(viewer.getUniqueId())
                        .map(UserPetData::randomOnRespawn).orElse(false);
                    runtime.petManagerImpl().setRandomOnRespawn(viewer, !current);
                    markViewerDirty(viewer.getUniqueId());
                })
                .build();

            GuiItemSpec nickSpec = iconDisplay(menuSpec, 'N');
            Item nickBtn = Item.builder()
                .setItemProvider(ctx -> {
                    Player viewer = ctx.player();
                    MessageService msg = runtime.messageService();
                    UserPetData data = runtime.petManagerImpl().getUserData(viewer.getUniqueId()).orElse(null);
                    String nickname = data != null && data.nickname() != null && !data.nickname().isBlank()
                        ? data.nickname()
                        : msg.raw("status.none");
                    boolean nickVisible = data != null && data.nicknameVisible();
                    String statusExpr = msg.raw(nickVisible ? "status.shown" : "status.hidden");
                    return renderButton(
                        msg,
                        runtime.pluginConfig().gui().nicknameButton(),
                        MessageService.parsed("nickname", nickname),
                        MessageService.parsed("status", statusExpr)
                    );
                })
                .dependsOn(VIEWER_STATE, ctx -> ctx.player().getUniqueId())
                .addClickGuard(ItemGuards.throttle(throttleMs))
                .addClickHandler(click -> {
                    Player viewer = click.player();
                    GuiItems.playClickSound(viewer, nickSpec);
                    ClickType clickType = click.clickType();
                    if (clickType == ClickType.RIGHT || clickType == ClickType.SHIFT_RIGHT) {
                        boolean vis = runtime.petManagerImpl().getUserData(viewer.getUniqueId())
                            .map(UserPetData::nicknameVisible).orElse(false);
                        runtime.petManagerImpl().setNicknameVisible(viewer, !vis);
                        markViewerDirty(viewer.getUniqueId());
                    } else {
                        if (!runtime.permissionService().hasPermission(viewer, "aetherpets.rename")) {
                            runtime.messageService().send(viewer, "common.no-permission");
                            return;
                        }
                        runtime.beginRename(viewer);
                        click.window().close();
                        runtime.messageService().send(viewer, "pet.prompt-rename");
                    }
                })
                .build();

            Component title = menuSpec != null && !menuSpec.primaryTitle().isBlank()
                ? messages.deserialize(menuSpec.primaryTitle())
                : messages.deserialize(guiCfg.title());

            cachedAssets = new CompiledSharedAssets(
                structure, pageSize, throttleMs, title,
                borderStack, borderItem,
                iconDisplay(menuSpec, '<'), iconDisplay(menuSpec, '>'),
                enableBtn, randomBtn, nickBtn
            );
            return cachedAssets;
        }
    }

    private static @Nullable MenuSpec loadMenuSpec(AetherPetsRuntime runtime) {
        try {
            Path menuFile = runtime.plugin().getDataFolder().toPath().resolve("menus").resolve("pets.yml");
            if (Files.notExists(menuFile)) {
                Files.createDirectories(menuFile.getParent());
                try (InputStream in = runtime.plugin().getResource("menus/pets.yml")) {
                    if (in != null) {
                        Files.copy(in, menuFile);
                    }
                }
            }
            if (Files.exists(menuFile)) {
                ConfigManager cm = runtime.pluginConfig().configManager();
                ConfigDiagnostics diag = new ConfigDiagnostics();
                try (var reader = Files.newBufferedReader(menuFile, StandardCharsets.UTF_8)) {
                    ConfigSection root = cm.parseSection("menus/pets.yml", reader, diag);
                    return MenuParser.parse("pets", root);
                }
            }
        } catch (IOException | RuntimeException ignored) {
        }
        return null;
    }

    private static @Nullable GuiItemSpec iconDisplay(@Nullable MenuSpec spec, char symbol) {
        if (spec == null) return null;
        MenuIconSpec icon = spec.icon(symbol);
        return icon != null ? icon.display() : null;
    }

    private static int countDots(List<String> rows) {
        int count = 0;
        for (String row : rows) {
            for (int i = 0; i < row.length(); i++) {
                if (row.charAt(i) == '.') count++;
            }
        }
        return count;
    }

    private static ItemStack renderButton(MessageService messages, MainConfig.GuiButtonItem button, TagResolver... resolvers) {
        return GuiItems.button(
            button.material(),
            messages.deserialize(button.name(), resolvers),
            messages.deserializeLines(button.lore(), resolvers),
            false
        );
    }

    private record CompiledSharedAssets(
        Structure structure,
        int pageSize,
        long throttleMs,
        Component title,
        ItemStack borderStack,
        Item borderItem,
        @Nullable GuiItemSpec prevSpec,
        @Nullable GuiItemSpec nextSpec,
        Item enableBtn,
        Item randomBtn,
        Item nickBtn
    ) {
    }
}
