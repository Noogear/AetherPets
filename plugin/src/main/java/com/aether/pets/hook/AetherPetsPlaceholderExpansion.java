package com.aether.pets.hook;

import com.aether.config.paper.MessageBundle;
import com.aether.pets.api.action.PetAction;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.runtime.AetherPetsRuntime;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * PlaceholderAPI expansion for AetherPets ({@code %aetherpets_*%}).
 */
public final class AetherPetsPlaceholderExpansion extends PlaceholderExpansion {

    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private final AetherPetsRuntime runtime;

    public AetherPetsPlaceholderExpansion(AetherPetsRuntime runtime) {
        this.runtime = runtime;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "aetherpets";
    }

    @Override
    public @NotNull String getAuthor() {
        return "AetherPets";
    }

    @Override
    public @NotNull String getVersion() {
        return runtime.plugin().getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onRequest(@Nullable OfflinePlayer offlinePlayer, @NotNull String params) {
        String key = params.toLowerCase(Locale.ROOT);
        if ("total_count".equals(key)) {
            return String.valueOf(runtime.petManagerImpl().getDefinitions().size());
        }
        if ("active_count".equals(key)) {
            return String.valueOf(runtime.petManagerImpl().getActivePets().size());
        }
        if (offlinePlayer == null) {
            return "";
        }

        Player online = offlinePlayer.getPlayer();
        Locale locale = online != null ? online.locale() : null;
        MessageBundle messages = runtime.messageService();
        UserPetData data = runtime.petManagerImpl().getUserData(offlinePlayer.getUniqueId()).orElse(null);
        ActivePet activePet = runtime.petManagerImpl().getActivePet(offlinePlayer.getUniqueId()).orElse(null);

        String petId = activePet != null
            ? activePet.definition().id()
            : (data != null ? data.selectedPetId() : runtime.pluginConfig().settings().defaultPet());
        PetDefinition def = runtime.petManagerImpl().getDefinition(petId).orElse(null);

        if ("pet".equals(key) || "pet_id".equals(key) || "selected_pet".equals(key)) {
            return petId != null ? petId : "";
        }
        if ("pet_name".equals(key)) {
            if (def == null) {
                return petId != null ? petId : "";
            }
            return PLAIN.serialize(messages.deserialize(def.displayName()));
        }
        if ("pet_display".equals(key)) {
            return def != null ? def.displayName() : (petId != null ? petId : "");
        }
        if ("nickname".equals(key)) {
            if (data != null && data.nickname() != null && !data.nickname().isBlank()) {
                return data.nickname();
            }
            return def != null ? PLAIN.serialize(messages.deserialize(def.displayName())) : "";
        }
        if ("enabled".equals(key)) {
            boolean enabled = data != null ? data.enabled() : runtime.pluginConfig().settings().defaultEnabled();
            return String.valueOf(enabled);
        }
        if ("enabled_status".equals(key)) {
            boolean enabled = data != null ? data.enabled() : runtime.pluginConfig().settings().defaultEnabled();
            return PLAIN.serialize(messages.deserialize(messages.raw(locale, enabled ? "status.enabled" : "status.disabled")));
        }
        if ("active".equals(key)) {
            return String.valueOf(activePet != null && activePet.isSpawned());
        }
        if ("nametag_visible".equals(key)) {
            boolean vis = data != null ? data.nicknameVisible() : runtime.pluginConfig().settings().defaultNicknameVisible();
            return String.valueOf(vis);
        }
        if ("random".equals(key)) {
            return String.valueOf(data != null && data.randomOnRespawn());
        }
        if ("unlocked_count".equals(key)) {
            return online != null ? String.valueOf(runtime.petManagerImpl().getUnlockedDefinitions(online).size()) : "0";
        }
        if ("current_action".equals(key)) {
            if (activePet == null) {
                return "";
            }
            return activePet.actionMachine().getCurrentAction().map(PetAction::id).orElse("");
        }
        if (key.startsWith("has_pet_")) {
            if (online == null) {
                return "false";
            }
            String targetPetId = key.substring("has_pet_".length());
            PetDefinition target = runtime.petManagerImpl().getDefinition(targetPetId).orElse(null);
            if (target == null) {
                return "false";
            }
            return String.valueOf(runtime.permissionService().hasPermission(online, target.permission()));
        }
        return null;
    }
}
