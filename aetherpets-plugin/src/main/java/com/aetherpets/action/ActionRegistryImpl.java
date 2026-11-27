package com.aetherpets.action;

import com.aetherpets.api.action.ActionCategory;
import com.aetherpets.api.action.ActionRegistry;
import com.aetherpets.api.action.PetAction;
import com.aetherpets.appearance.EntityCapabilities;
import com.aetherpets.reaction.ReactionActions;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Default {@link ActionRegistry} with two-level {@link EntityType} -> action-ID dispatch maps
 * (zero per-lookup key allocation), structured action metadata, and per-entity action discovery.
 */
public final class ActionRegistryImpl implements ActionRegistry {

    public record ActionMeta(
        String id,
        ActionCategory category,
        Set<EntityType> dedicatedEntities,
        String description
    ) {
        public boolean isSpeciesSpecific() {
            return !dedicatedEntities.isEmpty();
        }
    }

    public record EntityActionProfile(
        EntityType entityType,
        EntityCapabilities.Archetype archetype,
        String specialActionId,
        List<ActionMeta> exclusiveActions,
        Map<String, String> reactionRoutes,
        List<ActionMeta> generalActions
    ) {
    }

    private record RegisteredEntry(
        ActionMeta meta,
        Supplier<PetAction> factory
    ) {
    }

    private record SpeciesOverride(
        String resolvedActionId,
        Supplier<PetAction> factory
    ) {
    }

    private final Map<String, RegisteredEntry> entries = new ConcurrentHashMap<>();
    private final Map<EntityType, Map<String, SpeciesOverride>> speciesOverrides = new ConcurrentHashMap<>();

    @Override
    public void register(String id, ActionCategory category, Supplier<PetAction> factory) {
        registerMeta(id, category, "", factory);
    }

    public void registerMeta(
        String id,
        ActionCategory category,
        String description,
        Supplier<PetAction> factory,
        EntityType... dedicatedEntities
    ) {
        String key = id.toLowerCase(Locale.ROOT);
        Set<EntityType> dedicated = dedicatedEntities.length == 0
            ? Set.of()
            : Set.of(dedicatedEntities);
        entries.put(key, new RegisteredEntry(new ActionMeta(key, category, dedicated, description), factory));
    }

    @Override
    public void registerSpeciesAction(String semanticId, EntityType entityType, Supplier<PetAction> factory) {
        registerSpeciesAction(semanticId, entityType, null, factory);
    }

    public void registerSpeciesAction(
        String semanticId,
        EntityType entityType,
        @Nullable String resolvedActionId,
        Supplier<PetAction> factory
    ) {
        if (semanticId == null || entityType == null || factory == null) {
            return;
        }
        String semanticKey = semanticId.toLowerCase(Locale.ROOT);
        String resolved = resolvedActionId != null ? resolvedActionId.toLowerCase(Locale.ROOT) : semanticKey;
        speciesOverrides
            .computeIfAbsent(entityType, ignored -> new ConcurrentHashMap<>())
            .put(semanticKey, new SpeciesOverride(resolved, factory));
    }

    @Override
    public Optional<PetAction> create(String id) {
        return Optional.ofNullable(createOrNull(id));
    }

    public @Nullable PetAction createOrNull(@Nullable String id) {
        if (id == null) {
            return null;
        }
        RegisteredEntry entry = entries.get(id.toLowerCase(Locale.ROOT));
        return entry != null ? entry.factory().get() : null;
    }

    @Override
    public Optional<PetAction> createForEntity(String id, EntityType entityType) {
        return Optional.ofNullable(createForEntityOrNull(id, entityType));
    }

    public @Nullable PetAction createForEntityOrNull(@Nullable String id, @Nullable EntityType entityType) {
        if (id == null) {
            return null;
        }
        String key = id.toLowerCase(Locale.ROOT);
        if (entityType != null) {
            Map<String, SpeciesOverride> byEntity = speciesOverrides.get(entityType);
            if (byEntity != null) {
                SpeciesOverride override = byEntity.get(key);
                if (override != null) {
                    return override.factory().get();
                }
            }
        }
        RegisteredEntry entry = entries.get(key);
        return entry != null ? entry.factory().get() : null;
    }

    @Override
    public Collection<String> getIds() {
        return List.copyOf(entries.keySet());
    }

    @Override
    public Collection<String> getIdsByCategory(ActionCategory category) {
        List<String> result = new ArrayList<>();
        for (RegisteredEntry entry : entries.values()) {
            if (entry.meta().category() == category) {
                result.add(entry.meta().id());
            }
        }
        return Collections.unmodifiableList(result);
    }

    public Set<EntityType> getEntityTypesWithSpeciesActions() {
        return Set.copyOf(speciesOverrides.keySet());
    }

    public EntityActionProfile describeForEntity(EntityType entityType) {
        EntityCapabilities.Archetype archetype = EntityCapabilities.archetype(entityType);
        Map<String, SpeciesOverride> byEntity = speciesOverrides.get(entityType);

        String specialId = "celebrate";
        if (byEntity != null) {
            SpeciesOverride sp = byEntity.get("special");
            if (sp != null) {
                specialId = sp.resolvedActionId();
            }
        }

        List<ActionMeta> exclusive = new ArrayList<>();
        List<ActionMeta> general = new ArrayList<>();
        Map<String, String> reactionRoutes = new TreeMap<>();

        for (RegisteredEntry entry : entries.values()) {
            ActionMeta meta = entry.meta();
            String id = meta.id();
            if (id.equals("special")) {
                continue;
            }
            if (meta.category() == ActionCategory.REACTION) {
                String routed = id;
                if (byEntity != null && byEntity.containsKey(id)) {
                    routed = byEntity.get(id).resolvedActionId();
                }
                reactionRoutes.put(id, routed);
            } else if (meta.isSpeciesSpecific()) {
                if (meta.dedicatedEntities().contains(entityType)) {
                    exclusive.add(meta);
                }
            } else {
                general.add(meta);
            }
        }

        exclusive.sort(Comparator.comparing(ActionMeta::id));
        general.sort(Comparator.comparing(ActionMeta::id));

        return new EntityActionProfile(
            entityType,
            archetype,
            specialId,
            Collections.unmodifiableList(exclusive),
            Collections.unmodifiableMap(reactionRoutes),
            Collections.unmodifiableList(general)
        );
    }

    public static void registerBuiltins(ActionRegistryImpl registry) {
        GeneralActions.registerAll(registry);
        SpeciesActions.registerAll(registry);
        ReactionActions.registerAll(registry);
    }
}
