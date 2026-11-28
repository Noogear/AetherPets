package com.aetherpets.gui;

import com.aetherpets.api.pet.PetDefinition;
import com.aetherpets.api.pet.UserPetData;
import com.aetherpets.appearance.ItemSpecConverter;
import com.aetherpets.config.MainConfig;
import com.aetherpets.config.MessageService;
import com.aetherpets.pet.PetManagerImpl;
import com.aetherpets.runtime.AetherPetsRuntime;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Native paginated pet selector menu whose title, items, and labels are configured via {@code config.yml -> gui}.
 */
public final class PetMenuGui implements InventoryHolder {

    private static final int PAGE_SIZE = 28;
    private static final int[] PET_SLOTS = {
        10, 11, 12, 13, 14, 15, 16,
        19, 20, 21, 22, 23, 24, 25,
        28, 29, 30, 31, 32, 33, 34,
        37, 38, 39, 40, 41, 42, 43
    };

    public static final int SLOT_PREV_PAGE = 45;
    public static final int SLOT_RANDOM_TOGGLE = 47;
    public static final int SLOT_ENABLE_TOGGLE = 49;
    public static final int SLOT_NICKNAME = 51;
    public static final int SLOT_NEXT_PAGE = 53;

    private final NamespacedKey petIdKey;
    private final Player player;
    private final PetManagerImpl petManager;
    private final MessageService messages;
    private final int page;
    private final Inventory inventory;
    private boolean hasNextPage;

    public PetMenuGui(AetherPetsRuntime runtime, Player player, int page) {
        this.petIdKey = new NamespacedKey(runtime.plugin(), "gui_pet_id");
        this.player = player;
        this.petManager = runtime.petManagerImpl();
        this.messages = runtime.messageService();
        this.page = Math.max(0, page);

        MainConfig.GuiSettings guiCfg = runtime.pluginConfig().gui();
        this.inventory = Bukkit.createInventory(this, 54, messages.deserialize(guiCfg.title()));
        render(guiCfg);
    }

    public int page() {
        return page;
    }

    public boolean hasNextPage() {
        return hasNextPage;
    }

    public NamespacedKey petIdKey() {
        return petIdKey;
    }

    public void open() {
        player.openInventory(inventory);
    }

    private void render(MainConfig.GuiSettings guiCfg) {
        ItemStack filler = renderButton(guiCfg.border());
        for (int i = 0; i < 54; i++) {
            inventory.setItem(i, filler);
        }

        List<PetDefinition> unlocked = petManager.getUnlockedDefinitions(player);
        UserPetData userData = petManager.getUserData(player.getUniqueId()).orElse(null);
        String selectedId = userData != null ? userData.selectedPetId() : "";
        boolean enabled = userData == null || userData.enabled();
        boolean random = userData != null && userData.randomOnRespawn();
        String nickname = userData != null && userData.nickname() != null && !userData.nickname().isBlank()
            ? userData.nickname()
            : messages.raw("status-none");
        boolean nickVisible = userData != null && userData.nicknameVisible();

        int start = page * PAGE_SIZE;
        for (int idx = 0; idx < PET_SLOTS.length; idx++) {
            int slot = PET_SLOTS[idx];
            int dataIdx = start + idx;
            if (dataIdx >= unlocked.size()) {
                inventory.setItem(slot, null);
                continue;
            }
            PetDefinition def = unlocked.get(dataIdx);
            ItemStack item = ItemSpecConverter.toBukkit(def.displayItem(), player);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                boolean isSelected = def.id().equalsIgnoreCase(selectedId);
                String nameExpr = isSelected ? def.displayName() + guiCfg.selectedSuffix() : def.displayName();
                meta.displayName(messages.deserialize(nameExpr));
                meta.lore(messages.deserializeLines(isSelected ? guiCfg.selectedLore() : guiCfg.availableLore()));
                meta.getPersistentDataContainer().set(petIdKey, PersistentDataType.STRING, def.id());
                item.setItemMeta(meta);
            }
            inventory.setItem(slot, item);
        }

        if (unlocked.isEmpty()) {
            inventory.setItem(22, renderButton(guiCfg.noPets()));
        }
        if (page > 0) {
            inventory.setItem(SLOT_PREV_PAGE, renderButton(guiCfg.previousPage()));
        }
        this.hasNextPage = start + PAGE_SIZE < unlocked.size();
        if (this.hasNextPage) {
            inventory.setItem(SLOT_NEXT_PAGE, renderButton(guiCfg.nextPage()));
        }

        inventory.setItem(SLOT_ENABLE_TOGGLE, renderButton(enabled ? guiCfg.toggleEnabled() : guiCfg.toggleDisabled()));
        inventory.setItem(SLOT_RANDOM_TOGGLE, renderButton(random ? guiCfg.randomEnabled() : guiCfg.randomDisabled()));

        String statusExpr = messages.raw(nickVisible ? "status-shown" : "status-hidden");
        inventory.setItem(SLOT_NICKNAME, renderButton(
            guiCfg.nicknameButton(),
            MessageService.parsed("nickname", nickname),
            MessageService.parsed("status", statusExpr)
        ));
    }

    private ItemStack renderButton(MainConfig.GuiButtonItem button, TagResolver... resolvers) {
        ItemStack stack = new ItemStack(button.material());
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(messages.deserialize(button.name(), resolvers));
            if (!button.lore().isEmpty()) {
                List<Component> lore = messages.deserializeLines(button.lore(), resolvers);
                meta.lore(lore);
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }
}
