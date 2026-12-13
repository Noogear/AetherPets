package com.aether.pets.runtime;

import com.aether.config.paper.MessageBundle;
import com.aether.hook.placeholder.AetherPlaceholders;
import com.aether.pets.api.action.PetAction;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.pet.PetManagerImpl;
import com.aether.text.placeholder.registry.CachePolicy;
import com.aether.text.placeholder.registry.CompiledExpansion;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Registers AetherPets PlaceholderAPI / internal placeholder expansions and maintains bounded
 * Caffeine caches for plain-text display names and status labels.
 */
final class PetPlaceholderRegistrar {

    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private final AetherPetsRuntime runtime;
    private final Cache<String, String> plainDisplayNameCache = Caffeine.newBuilder().maximumSize(512).build();
    private final Cache<String, String> plainStatusLabelCache = Caffeine.newBuilder().maximumSize(64).build();
    private @Nullable CompiledExpansion expansion;

    PetPlaceholderRegistrar(AetherPetsRuntime runtime) {
        this.runtime = runtime;
    }

    CompiledExpansion register() {
        PetManagerImpl petManager = runtime.petManagerImpl();
        CompiledExpansion compiled = AetherPlaceholders.register(
            runtime.plugin(),
            "aetherpets",
            runtime.pluginConfig().hooks().placeholderApiEnabled()
        );
        var cached = CachePolicy.player(3_000);
        compiled.module("", "core")
            .global("total_count", CachePolicy.none(), c -> String.valueOf(petManager.getDefinitionCount()))
            .global("active_count", CachePolicy.none(), c -> String.valueOf(petManager.getActivePetCount()))
            .player("pet", CachePolicy.none(), c -> selectedId(c.player()))
            .player("pet_id", CachePolicy.none(), c -> selectedId(c.player()))
            .player("selected_pet", CachePolicy.none(), c -> selectedId(c.player()))
            .player("pet_name", cached, c -> {
                if (c.player() == null) return "";
                UUID ownerId = c.player().getUniqueId();
                String petId = resolveSelectedPetId(ownerId);
                PetDefinition def = petId != null ? petManager.getDefinition(petId).orElse(null) : null;
                return def != null ? plainDisplayName(def.displayName()) : (petId != null ? petId : "");
            })
            .player("pet_display", CachePolicy.none(), c -> {
                if (c.player() == null) return "";
                UUID ownerId = c.player().getUniqueId();
                String petId = resolveSelectedPetId(ownerId);
                PetDefinition def = petId != null ? petManager.getDefinition(petId).orElse(null) : null;
                return def != null ? def.displayName() : (petId != null ? petId : "");
            })
            .player("nickname", cached, c -> {
                if (c.player() == null) return "";
                UUID ownerId = c.player().getUniqueId();
                UserPetData data = petManager.getUserData(ownerId).orElse(null);
                if (data != null && data.nickname() != null && !data.nickname().isBlank()) {
                    return data.nickname();
                }
                String petId = resolveSelectedPetId(ownerId, data);
                PetDefinition def = petId != null ? petManager.getDefinition(petId).orElse(null) : null;
                return def != null ? plainDisplayName(def.displayName()) : "";
            })
            .player("enabled", CachePolicy.none(), c -> {
                if (c.player() == null) return "";
                UUID ownerId = c.player().getUniqueId();
                UserPetData data = petManager.getUserData(ownerId).orElse(null);
                boolean enabled = data != null ? data.enabled() : runtime.pluginConfig().settings().defaultEnabled();
                return String.valueOf(enabled);
            })
            .player("enabled_status", CachePolicy.none(), c -> {
                if (c.player() == null) return "";
                UUID ownerId = c.player().getUniqueId();
                UserPetData data = petManager.getUserData(ownerId).orElse(null);
                boolean enabled = data != null ? data.enabled() : runtime.pluginConfig().settings().defaultEnabled();
                Player online = c.onlinePlayer();
                Locale locale = online != null ? online.locale() : null;
                return plainStatusLabel(locale, enabled);
            })
            .player("active", CachePolicy.none(), c -> {
                if (c.player() == null) return "";
                UUID ownerId = c.player().getUniqueId();
                ActivePet activePet = petManager.getActivePet(ownerId).orElse(null);
                return String.valueOf(activePet != null && activePet.isSpawned());
            })
            .player("nametag_visible", CachePolicy.none(), c -> {
                if (c.player() == null) return "";
                UUID ownerId = c.player().getUniqueId();
                UserPetData data = petManager.getUserData(ownerId).orElse(null);
                boolean vis = data != null ? data.nicknameVisible() : runtime.pluginConfig().settings().defaultNicknameVisible();
                return String.valueOf(vis);
            })
            .player("random", CachePolicy.none(), c -> {
                if (c.player() == null) return "";
                UUID ownerId = c.player().getUniqueId();
                UserPetData data = petManager.getUserData(ownerId).orElse(null);
                return String.valueOf(data != null && data.randomOnRespawn());
            })
            .player("unlocked_count", cached, c -> {
                if (c.player() == null) return "";
                Player online = c.onlinePlayer();
                return online != null ? String.valueOf(petManager.getUnlockedDefinitions(online).size()) : "0";
            })
            .player("current_action", CachePolicy.none(), c -> {
                if (c.player() == null) return "";
                UUID ownerId = c.player().getUniqueId();
                ActivePet activePet = petManager.getActivePet(ownerId).orElse(null);
                return activePet == null
                    ? ""
                    : activePet.actionMachine().getCurrentAction().map(PetAction::id).orElse("");
            })
            .pattern("has_pet_{id}", CachePolicy.none(), (c, args) -> {
                Player online = c.onlinePlayer();
                PetDefinition target = petManager.getDefinition(args.stringAt(0)).orElse(null);
                return String.valueOf(online != null && target != null
                    && runtime.permissionService().hasPermission(online, target.permission()));
            })
            .register();
        this.expansion = compiled;
        return compiled;
    }

    void setExportToPapi(boolean enabled) {
        if (expansion != null) {
            expansion.setExportToPapi(enabled);
        }
    }

    void invalidateAll() {
        plainDisplayNameCache.invalidateAll();
        plainStatusLabelCache.invalidateAll();
        if (expansion != null) {
            expansion.invalidateTag(null);
        }
    }

    void invalidatePlayer(@Nullable UUID playerId) {
        if (expansion != null && playerId != null) {
            expansion.invalidatePlayer(playerId, null);
        }
    }

    private String selectedId(@Nullable OfflinePlayer player) {
        return player == null ? "" : Objects.toString(resolveSelectedPetId(player.getUniqueId()), "");
    }

    private @Nullable String resolveSelectedPetId(UUID ownerId) {
        PetManagerImpl petManager = runtime.petManagerImpl();
        ActivePet activePet = petManager.getActivePet(ownerId).orElse(null);
        if (activePet != null) {
            return activePet.definition().id();
        }
        UserPetData data = petManager.getUserData(ownerId).orElse(null);
        return data != null ? data.selectedPetId() : runtime.pluginConfig().settings().defaultPet();
    }

    private @Nullable String resolveSelectedPetId(UUID ownerId, @Nullable UserPetData data) {
        ActivePet activePet = runtime.petManagerImpl().getActivePet(ownerId).orElse(null);
        if (activePet != null) {
            return activePet.definition().id();
        }
        return data != null ? data.selectedPetId() : runtime.pluginConfig().settings().defaultPet();
    }

    private String plainDisplayName(@Nullable String rawDisplayName) {
        if (rawDisplayName == null || rawDisplayName.isEmpty()) {
            return "";
        }
        MessageBundle messages = runtime.messageService();
        return plainDisplayNameCache.get(rawDisplayName, raw -> PLAIN.serialize(messages.deserialize(raw)));
    }

    private String plainStatusLabel(@Nullable Locale locale, boolean enabled) {
        String langKey = (locale != null ? locale.toLanguageTag() : "_") + (enabled ? "|1" : "|0");
        MessageBundle messages = runtime.messageService();
        return plainStatusLabelCache.get(
            langKey,
            k -> PLAIN.serialize(messages.deserialize(
                messages.raw(locale, enabled ? "status.enabled" : "status.disabled")
            ))
        );
    }
}
