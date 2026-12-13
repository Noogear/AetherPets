package com.aether.pets.command;

import com.aether.command.AetherCommands;
import com.aether.command.argument.ArgumentTypeAdapter;
import com.aether.command.argument.Suggest;
import com.aether.command.argument.SuggestionSource;
import com.aether.config.paper.MessageBundle;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.api.action.ActionRegistry;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.appearance.AppearanceRegistryImpl;
import com.aether.pets.pet.PetManagerImpl;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.text.TagArgs;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Revision-cached Brigadier argument adapters, tooltips, and dynamic tab-completion providers
 * for {@link AetherPetsCommand}.
 */
final class PetCommandSuggestions {

    private final AetherPetsRuntime runtime;
    private final PetManagerImpl petManager;
    private final ActionRegistry actionRegistry;
    private final MessageBundle messages;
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

    PetCommandSuggestions(AetherPetsRuntime runtime) {
        this.runtime = runtime;
        this.petManager = runtime.petManagerImpl();
        this.actionRegistry = runtime.actionRegistry();
        this.messages = runtime.messageService();
    }

    void registerInto(AetherCommands commands) {
        commands.types().registerSuggester("unlocked_pets", SuggestionSource.sync(ctx -> {
            Collection<PetDefinition> defs = (ctx.sender() instanceof Player p)
                ? petManager.getUnlockedDefinitions(p)
                : petManager.getDefinitions();
            SuggestionIndex index = suggestions();
            return defs.stream().map(definition -> index.pets().get(definition.id())).filter(Objects::nonNull).toList();
        }));
        commands.types().register(PetDefinition.class, ArgumentTypeAdapter.greedy(
            PetDefinition.class,
            petManager::getDefinition,
            SuggestionSource.sync(ctx -> suggestions().petItems()),
            (catalog, locale, raw) -> catalog.render(locale, "pet.not-found", TagArgs.of("pet", raw))
        ));
        commands.types().registerSuggester("entity_or_pet", (ctx, rem) ->
            CompletableFuture.completedFuture(suggestions().entitiesAndPets(rem)));
        commands.types().registerSuggester("supported_entities", (ctx, rem) ->
            CompletableFuture.completedFuture(suggestions().entities(rem)));
        commands.types().registerSuggester("test_actions", (ctx, rem) ->
            CompletableFuture.completedFuture(collectActionsForEntity(ctx.arg("entity"))));
        commands.types().registerSuggester("sender_actions", (ctx, rem) ->
            CompletableFuture.completedFuture(collectActionsForSender(ctx.sender())));
    }

    @Nullable EntityType resolveEntityOrPet(@Nullable String rawTarget) {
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

    static boolean hasBabySuffix(@Nullable String rawTarget) {
        return rawTarget != null && rawTarget.toLowerCase(Locale.ROOT).endsWith(":baby");
    }

    static String stripBabySuffix(String rawTarget) {
        return hasBabySuffix(rawTarget) ? rawTarget.substring(0, rawTarget.length() - 5) : rawTarget;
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
}
