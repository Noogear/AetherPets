package com.aetherpets.gui;

import com.aether.config.core.ConfigManager;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.view.ConfigSection;
import com.aether.gui.item.GuiItemSpec;
import com.aether.gui.item.GuiItems;
import com.aether.gui.menu.MenuIconSpec;
import com.aether.gui.menu.MenuParser;
import com.aether.gui.menu.MenuSpec;
import com.aetherpets.api.pet.PetDefinition;
import com.aetherpets.api.pet.UserPetData;
import com.aetherpets.appearance.ItemSpecConverter;
import com.aetherpets.config.MainConfig;
import com.aetherpets.config.MessageService;
import com.aetherpets.pet.PetManagerImpl;
import com.aetherpets.runtime.AetherPetsRuntime;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.momirealms.sparrow.ui.item.Item;
import net.momirealms.sparrow.ui.item.guard.ItemGuards;
import net.momirealms.sparrow.ui.pane.NormalPane;
import net.momirealms.sparrow.ui.pane.Pane;
import net.momirealms.sparrow.ui.pane.page.Page;
import net.momirealms.sparrow.ui.window.Window;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Sparrow-UI paginated pet selector menu powered by {@code aether-gui} and declarative
 * {@code menus/pets.yml} layout configuration.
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

    private final AetherPetsRuntime runtime;
    private final Player player;
    private final int initialPage;

    public PetMenuGui(AetherPetsRuntime runtime, Player player, int page) {
        this.runtime = runtime;
        this.player = player;
        this.initialPage = Math.max(0, page);
    }

    public void open() {
        PetManagerImpl petManager = runtime.petManagerImpl();
        MessageService messages = runtime.messageService();
        MainConfig.GuiSettings guiCfg = runtime.pluginConfig().gui();
        MenuSpec menuSpec = loadMenuSpec(runtime);

        List<String> layoutRows = (menuSpec != null && !menuSpec.layout().isEmpty())
            ? menuSpec.layout()
            : DEFAULT_LAYOUT;
        long throttleMs = menuSpec != null ? menuSpec.minClickDelayMs() : 120L;
        int pageSize = Math.max(1, countDots(layoutRows));

        List<PetDefinition> unlocked = petManager.getUnlockedDefinitions(player);
        UserPetData userData = petManager.getUserData(player.getUniqueId()).orElse(null);
        String selectedId = userData != null ? userData.selectedPetId() : "";
        boolean enabled = userData == null || userData.enabled();
        boolean random = userData != null && userData.randomOnRespawn();
        String nickname = userData != null && userData.nickname() != null && !userData.nickname().isBlank()
            ? userData.nickname()
            : messages.raw("status-none");
        boolean nickVisible = userData != null && userData.nicknameVisible();

        List<Item> entries = new ArrayList<>(Math.max(1, unlocked.size()));
        if (unlocked.isEmpty()) {
            entries.add(Item.simple(renderButton(messages, guiCfg.noPets())));
        } else {
            for (PetDefinition def : unlocked) {
                boolean isSelected = def.id().equalsIgnoreCase(selectedId);
                ItemStack icon = ItemSpecConverter.toBukkit(def.displayItem(), player);
                ItemMeta meta = icon.getItemMeta();
                if (meta != null) {
                    String nameExpr = isSelected ? def.displayName() + guiCfg.selectedSuffix() : def.displayName();
                    meta.displayName(messages.deserialize(nameExpr));
                    meta.lore(messages.deserializeLines(isSelected ? guiCfg.selectedLore() : guiCfg.availableLore()));
                    icon.setItemMeta(meta);
                }
                entries.add(Item.builder()
                    .setItemProviderConstant(icon)
                    .addClickGuard(ItemGuards.throttle(throttleMs))
                    .addClickHandler(click -> {
                        petManager.switchPet(player, def.id()).thenAccept(ok -> {
                            if (ok) {
                                runtime.scheduler().runForEntity(player, () -> {
                                    messages.send(player, "pet-switched", MessageService.unparsed("pet", def.id()));
                                    new PetMenuGui(runtime, player, initialPage).open();
                                }, null);
                            }
                        });
                    })
                    .build());
            }
        }

        Page<Item> page = Page.of(entries, pageSize);
        if (initialPage > 0) {
            int maxPage = Math.max(0, page.count().get() - 1);
            int target = Math.min(initialPage, maxPage);
            if (target > 0) page.advance(target);
        }

        GuiItemSpec borderSpec = iconDisplay(menuSpec, '#');
        ItemStack borderStack = borderSpec != null
            ? GuiItems.fromSpec(borderSpec, guiCfg.border().material(), Component.text(" "), List.of(), false, null)
            : renderButton(messages, guiCfg.border());
        Item borderItem = Item.simple(borderStack);

        GuiItemSpec prevSpec = iconDisplay(menuSpec, '<');
        Item prevBtn = Item.builder()
            .setItemProvider(ctx -> {
                int cur = page.page().get() + 1;
                int total = Math.max(1, page.count().get());
                if (cur <= 1) {
                    return borderStack;
                }
                if (prevSpec != null) {
                    return GuiItems.fromSpec(
                        prevSpec, Material.ARROW, messages.deserialize(guiCfg.previousPage().name()),
                        messages.deserializeLines(guiCfg.previousPage().lore()), false, null,
                        Placeholder.unparsed("current", String.valueOf(cur)),
                        Placeholder.unparsed("total", String.valueOf(total))
                    );
                }
                return renderButton(messages, guiCfg.previousPage());
            })
            .dependsOn(page.page(), page.count())
            .addClickGuard(ItemGuards.throttle(throttleMs))
            .addClickHandler(click -> {
                if (page.page().get() > 0) {
                    GuiItems.playClickSound(click.player(), prevSpec);
                    page.advance(-1);
                }
            })
            .build();

        GuiItemSpec nextSpec = iconDisplay(menuSpec, '>');
        Item nextBtn = Item.builder()
            .setItemProvider(ctx -> {
                int cur = page.page().get() + 1;
                int total = Math.max(1, page.count().get());
                if (cur >= total) {
                    return borderStack;
                }
                if (nextSpec != null) {
                    return GuiItems.fromSpec(
                        nextSpec, Material.ARROW, messages.deserialize(guiCfg.nextPage().name()),
                        messages.deserializeLines(guiCfg.nextPage().lore()), false, null,
                        Placeholder.unparsed("current", String.valueOf(cur)),
                        Placeholder.unparsed("total", String.valueOf(total))
                    );
                }
                return renderButton(messages, guiCfg.nextPage());
            })
            .dependsOn(page.page(), page.count())
            .addClickGuard(ItemGuards.throttle(throttleMs))
            .addClickHandler(click -> {
                int cur = page.page().get();
                int total = Math.max(1, page.count().get());
                if (cur + 1 < total) {
                    GuiItems.playClickSound(click.player(), nextSpec);
                    page.advance(1);
                }
            })
            .build();

        GuiItemSpec enableSpec = iconDisplay(menuSpec, 'E');
        Item enableBtn = Item.builder()
            .setItemProviderConstant(renderButton(messages, enabled ? guiCfg.toggleEnabled() : guiCfg.toggleDisabled()))
            .addClickGuard(ItemGuards.throttle(throttleMs))
            .addClickHandler(click -> {
                GuiItems.playClickSound(click.player(), enableSpec);
                boolean current = petManager.getUserData(player.getUniqueId()).map(UserPetData::enabled).orElse(true);
                petManager.setEnabled(player, !current);
                new PetMenuGui(runtime, player, page.page().get()).open();
            })
            .build();

        GuiItemSpec randomSpec = iconDisplay(menuSpec, 'R');
        Item randomBtn = Item.builder()
            .setItemProviderConstant(renderButton(messages, random ? guiCfg.randomEnabled() : guiCfg.randomDisabled()))
            .addClickGuard(ItemGuards.throttle(throttleMs))
            .addClickHandler(click -> {
                if (!runtime.permissionService().hasPermission(player, "aetherpets.random")) {
                    messages.send(player, "no-permission");
                    return;
                }
                GuiItems.playClickSound(click.player(), randomSpec);
                boolean current = petManager.getUserData(player.getUniqueId()).map(UserPetData::randomOnRespawn).orElse(false);
                petManager.setRandomOnRespawn(player, !current);
                new PetMenuGui(runtime, player, page.page().get()).open();
            })
            .build();

        GuiItemSpec nickSpec = iconDisplay(menuSpec, 'N');
        String statusExpr = messages.raw(nickVisible ? "status-shown" : "status-hidden");
        Item nickBtn = Item.builder()
            .setItemProviderConstant(renderButton(
                messages,
                guiCfg.nicknameButton(),
                MessageService.parsed("nickname", nickname),
                MessageService.parsed("status", statusExpr)
            ))
            .addClickGuard(ItemGuards.throttle(throttleMs))
            .addClickHandler(click -> {
                GuiItems.playClickSound(click.player(), nickSpec);
                ClickType clickType = click.clickType();
                if (clickType == ClickType.RIGHT || clickType == ClickType.SHIFT_RIGHT) {
                    boolean vis = petManager.getUserData(player.getUniqueId()).map(UserPetData::nicknameVisible).orElse(false);
                    petManager.setNicknameVisible(player, !vis);
                    new PetMenuGui(runtime, player, page.page().get()).open();
                } else {
                    if (!runtime.permissionService().hasPermission(player, "aetherpets.rename")) {
                        messages.send(player, "no-permission");
                        return;
                    }
                    runtime.beginRename(player);
                    click.window().close();
                    messages.send(player, "prompt-rename");
                }
            })
            .build();

        Pane.Builder<NormalPane, ?> pane = Pane.builder(layoutRows.toArray(String[]::new))
            .addIngredient('#', borderItem)
            .addIngredient('.', page)
            .addIngredient('<', prevBtn)
            .addIngredient('>', nextBtn)
            .addIngredient('E', enableBtn)
            .addIngredient('R', randomBtn)
            .addIngredient('N', nickBtn);

        Component title = menuSpec != null && !menuSpec.primaryTitle().isBlank()
            ? messages.deserialize(menuSpec.primaryTitle())
            : messages.deserialize(guiCfg.title());

        Window.builder(pane.build())
            .setTitle(title)
            .open(player);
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
                try (var reader = Files.newBufferedReader(menuFile, java.nio.charset.StandardCharsets.UTF_8)) {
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
}
