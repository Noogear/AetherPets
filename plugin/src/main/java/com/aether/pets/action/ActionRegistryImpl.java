package com.aether.pets.action;

import com.aether.config.core.ResourceProvider;
import com.aether.pets.action.script.ActionCatalogLoader;
import com.aether.pets.action.script.ActionTriggerConfig;
import com.aether.pets.action.script.CompiledActionBlueprint;
import com.aether.pets.action.script.CompiledActionPool;
import com.aether.pets.action.script.SpecializedActionPlan;
import com.aether.pets.api.action.ActionCategory;
import com.aether.pets.api.action.ActionRegistry;
import com.aether.pets.api.action.PetAction;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.pets.config.PluginConfig;
import com.aether.packet.MetadataSchemaRegistry;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Lock-free {@link ActionRegistry} backed by AOT-compiled {@link CompiledActionBlueprint}s,
 * per-{@link EntityType} {@link SpecializedActionPlan} caches, and weighted species route pools
 * with atomic hot-reload support.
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
        @Nullable CompiledActionBlueprint blueprint,
        @Nullable Supplier<PetAction> externalFactory
    ) {
    }

    private record CompiledSnapshot(
        Map<String, RegisteredEntry> entries,
        Map<EntityType, Map<String, CompiledActionPool>> externalAndYamlRoutes,
        Map<String, Map<EntityType, CompiledActionPool>> routesBySemantic,
        Set<EntityType> speciesEntitySet
    ) {
    }

    private final Map<String, Supplier<PetAction>> externalApis = new ConcurrentHashMap<>();
    private final Map<String, ActionMeta> externalMetas = new ConcurrentHashMap<>();
    private final Map<EntityType, Map<String, CompiledActionPool>> externalRoutes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<EntityType, ConcurrentHashMap<String, SpecializedActionPlan>> planCache =
        new ConcurrentHashMap<>();
    private final AtomicLong revision = new AtomicLong(1L);

    private volatile CompiledSnapshot snapshot = new CompiledSnapshot(Map.of(), Map.of(), Map.of(), Set.of());

    /**
     * Convenience loader for unit tests initializing the built-in YAML action scripts from classpath.
     */
    public static ActionRegistryImpl loadClasspathDefaults(MetadataSchemaRegistry schema) {
        ResourceProvider cp = path -> ActionRegistryImpl.class.getClassLoader().getResourceAsStream(path);
        var loaded = ActionCatalogLoader.loadClasspathOnly(PluginConfig.createConfigManager(), cp, schema);
        ActionRegistryImpl registry = new ActionRegistryImpl();
        registry.applyCompiledCatalog(loaded.blueprints(), loaded.triggers());
        return registry;
    }

    /**
     * Atomically replaces all YAML-compiled action blueprints, routes, and specialization caches
     * after startup or {@code /apets reload}.
     */
    public void applyCompiledCatalog(
        Map<String, CompiledActionBlueprint> blueprints,
        ActionTriggerConfig triggers
    ) {
        Map<String, RegisteredEntry> nextEntries = new ConcurrentHashMap<>(blueprints.size() + externalApis.size());
        for (Map.Entry<String, CompiledActionBlueprint> e : blueprints.entrySet()) {
            CompiledActionBlueprint bp = e.getValue();
            ActionMeta meta = new ActionMeta(bp.id(), bp.category(), bp.dedicatedEntities(), bp.description());
            nextEntries.put(e.getKey(), new RegisteredEntry(meta, bp, null));
        }
        for (Map.Entry<String, Supplier<PetAction>> e : externalApis.entrySet()) {
            String key = e.getKey();
            nextEntries.putIfAbsent(key, new RegisteredEntry(externalMetas.get(key), null, e.getValue()));
        }

        Map<String, Map<EntityType, CompiledActionPool>> bySemantic = new LinkedHashMap<>();
        if (triggers != null && triggers.speciesRoutes() != null) {
            triggers.speciesRoutes().forEach((sem, map) -> bySemantic.put(sem, new HashMap<>(map)));
        }
        for (Map.Entry<EntityType, Map<String, CompiledActionPool>> ext : externalRoutes.entrySet()) {
            EntityType et = ext.getKey();
            for (Map.Entry<String, CompiledActionPool> rule : ext.getValue().entrySet()) {
                bySemantic.computeIfAbsent(rule.getKey(), ignored -> new HashMap<>()).put(et, rule.getValue());
            }
        }

        Map<EntityType, Map<String, CompiledActionPool>> byEntity = new HashMap<>();
        for (Map.Entry<String, Map<EntityType, CompiledActionPool>> e : bySemantic.entrySet()) {
            String semantic = e.getKey();
            for (Map.Entry<EntityType, CompiledActionPool> ent : e.getValue().entrySet()) {
                byEntity.computeIfAbsent(ent.getKey(), ignored -> new HashMap<>()).put(semantic, ent.getValue());
            }
        }

        Set<EntityType> routedEntities = new HashSet<>(byEntity.keySet());
        for (RegisteredEntry entry : nextEntries.values()) {
            routedEntities.addAll(entry.meta().dedicatedEntities());
        }

        this.planCache.clear();
        this.snapshot = new CompiledSnapshot(
            Collections.unmodifiableMap(nextEntries),
            Collections.unmodifiableMap(byEntity),
            Collections.unmodifiableMap(bySemantic),
            Collections.unmodifiableSet(routedEntities)
        );
        this.revision.incrementAndGet();
    }

    public long revision() {
        return revision.get();
    }

    @Override
    public void register(String id, ActionCategory category, Supplier<PetAction> factory) {
        if (id == null || category == null || factory == null) {
            return;
        }
        String key = id.toLowerCase(Locale.ROOT);
        externalApis.put(key, factory);
        externalMetas.put(key, new ActionMeta(key, category, Set.of(), ""));
        Map<String, RegisteredEntry> updated = new ConcurrentHashMap<>(snapshot.entries());
        updated.put(key, new RegisteredEntry(externalMetas.get(key), null, factory));
        this.snapshot = new CompiledSnapshot(
            Collections.unmodifiableMap(updated),
            snapshot.externalAndYamlRoutes(),
            snapshot.routesBySemantic(),
            snapshot.speciesEntitySet()
        );
        this.revision.incrementAndGet();
    }

    @Override
    public void registerSpeciesAction(String semanticId, EntityType entityType, Supplier<PetAction> factory) {
        if (semanticId == null || entityType == null || factory == null) {
            return;
        }
        String semKey = semanticId.toLowerCase(Locale.ROOT);
        String customId = "__ext:" + semKey + ":" + entityType.getName().getKey();
        externalApis.put(customId, factory);
        externalMetas.put(customId, new ActionMeta(customId, ActionCategory.REACTION, Set.of(entityType), ""));
        externalRoutes.computeIfAbsent(entityType, ignored -> new ConcurrentHashMap<>())
            .put(semKey, CompiledActionPool.single(customId));

        Map<String, RegisteredEntry> updatedEntries = new ConcurrentHashMap<>(snapshot.entries());
        updatedEntries.put(customId, new RegisteredEntry(externalMetas.get(customId), null, factory));

        Map<EntityType, Map<String, CompiledActionPool>> byEntity = new HashMap<>(snapshot.externalAndYamlRoutes());
        byEntity.computeIfAbsent(entityType, ignored -> new HashMap<>(byEntity.getOrDefault(entityType, Map.of())))
            .put(semKey, CompiledActionPool.single(customId));

        Map<String, Map<EntityType, CompiledActionPool>> bySemantic = new HashMap<>(snapshot.routesBySemantic());
        Map<EntityType, CompiledActionPool> semMap = new HashMap<>(bySemantic.getOrDefault(semKey, Map.of()));
        semMap.put(entityType, CompiledActionPool.single(customId));
        bySemantic.put(semKey, Collections.unmodifiableMap(semMap));

        Set<EntityType> entitySet = new HashSet<>(snapshot.speciesEntitySet());
        entitySet.add(entityType);

        this.snapshot = new CompiledSnapshot(
            Collections.unmodifiableMap(updatedEntries),
            Collections.unmodifiableMap(byEntity),
            Collections.unmodifiableMap(bySemantic),
            Collections.unmodifiableSet(entitySet)
        );
        this.revision.incrementAndGet();
    }

    @Override
    public Optional<PetAction> create(String id) {
        return Optional.ofNullable(createOrNull(id));
    }

    public @Nullable PetAction createOrNull(@Nullable String id) {
        return createForEntityOrNull(id, null);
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
        CompiledSnapshot snap = this.snapshot;
        if (entityType != null) {
            Map<String, CompiledActionPool> routes = snap.externalAndYamlRoutes().get(entityType);
            if (routes != null) {
                CompiledActionPool pool = routes.get(key);
                if (pool != null && !pool.isEmpty()) {
                    String picked = pool.pickId();
                    PetAction routed = createDirectFromEntry(snap, picked, entityType);
                    if (routed != null) {
                        return routed;
                    }
                }
            }
        }
        return createDirectFromEntry(snap, key, entityType);
    }

    /**
     * Resolves the highest priority among actions referenced by {@code id} for {@code entityType}.
     */
    public int resolveMaxPriorityForEntity(@Nullable String id, @Nullable EntityType entityType) {
        if (id == null || id.isBlank()) {
            return ActionCategory.EMOTE.defaultPriority();
        }
        String key = id.toLowerCase(Locale.ROOT);
        CompiledSnapshot snap = this.snapshot;
        if (entityType != null) {
            Map<String, CompiledActionPool> routes = snap.externalAndYamlRoutes().get(entityType);
            if (routes != null) {
                CompiledActionPool pool = routes.get(key);
                if (pool != null && !pool.isEmpty()) {
                    int max = Integer.MIN_VALUE;
                    for (String targetId : pool.actionIds()) {
                        max = Math.max(max, entryPriority(snap.entries().get(targetId)));
                    }
                    if (max != Integer.MIN_VALUE) {
                        return max;
                    }
                }
            }
        }
        RegisteredEntry entry = snap.entries().get(key);
        return entry != null ? entryPriority(entry) : ActionCategory.EMOTE.defaultPriority();
    }

    private static int entryPriority(@Nullable RegisteredEntry entry) {
        if (entry == null) {
            return Integer.MIN_VALUE;
        }
        if (entry.blueprint() != null) {
            return entry.blueprint().priority();
        }
        return entry.meta().category().defaultPriority();
    }

    /**
     * Resolves a single zero-lookup factory for binding action pools at load/spawn/reload time.
     */
    public @Nullable Supplier<PetAction> resolveFactoryForEntity(@Nullable String id, @Nullable EntityType entityType) {
        if (id == null || id.isBlank()) {
            return null;
        }
        String key = id.toLowerCase(Locale.ROOT);
        CompiledSnapshot snap = this.snapshot;
        if (entityType != null) {
            Map<String, CompiledActionPool> routes = snap.externalAndYamlRoutes().get(entityType);
            if (routes != null) {
                CompiledActionPool pool = routes.get(key);
                if (pool != null && !pool.isEmpty()) {
                    return resolveSingleEntryFactory(snap, pool, entityType);
                }
            }
        }
        RegisteredEntry entry = snap.entries().get(key);
        if (entry == null) {
            return null;
        }
        if (entry.externalFactory() != null) {
            return entry.externalFactory();
        }
        SpecializedActionPlan plan = specializeCached(entry.blueprint(), entityType);
        return plan::createInstance;
    }

    private @Nullable Supplier<PetAction> resolveSingleEntryFactory(
        CompiledSnapshot snap,
        CompiledActionPool pool,
        EntityType entityType
    ) {
        String[] ids = pool.actionIds();
        if (ids.length == 1) {
            RegisteredEntry entry = snap.entries().get(ids[0]);
            if (entry == null) {
                return null;
            }
            if (entry.externalFactory() != null) {
                return entry.externalFactory();
            }
            return specializeCached(entry.blueprint(), entityType)::createInstance;
        }
        CompiledActionPool.BoundPool bound = pool.bind(this, entityType);
        return bound.isEmpty() ? null : bound::createRandom;
    }

    private @Nullable PetAction createDirectFromEntry(
        CompiledSnapshot snap,
        String actionKey,
        @Nullable EntityType entityType
    ) {
        RegisteredEntry entry = snap.entries().get(actionKey);
        if (entry == null) {
            return null;
        }
        if (entry.externalFactory() != null) {
            return entry.externalFactory().get();
        }
        return specializeCached(entry.blueprint(), entityType).createInstance();
    }

    private SpecializedActionPlan specializeCached(
        CompiledActionBlueprint blueprint,
        @Nullable EntityType entityType
    ) {
        EntityType cacheKey = entityType != null ? entityType : EntityTypes.PIG;
        ConcurrentHashMap<String, SpecializedActionPlan> byAction = planCache.computeIfAbsent(
            cacheKey,
            ignored -> new ConcurrentHashMap<>()
        );
        return byAction.computeIfAbsent(blueprint.id(), ignored -> blueprint.specialize(entityType));
    }

    @Override
    public Collection<String> getIds() {
        List<String> visible = new ArrayList<>();
        for (RegisteredEntry entry : snapshot.entries().values()) {
            if (!entry.meta().id().startsWith("__ext:")) {
                visible.add(entry.meta().id());
            }
        }
        return Collections.unmodifiableList(visible);
    }

    @Override
    public Collection<String> getIdsByCategory(ActionCategory category) {
        List<String> result = new ArrayList<>();
        for (RegisteredEntry entry : snapshot.entries().values()) {
            if (!entry.meta().id().startsWith("__ext:") && entry.meta().category() == category) {
                result.add(entry.meta().id());
            }
        }
        return Collections.unmodifiableList(result);
    }

    public Set<EntityType> getEntityTypesWithSpeciesActions() {
        return snapshot.speciesEntitySet();
    }

    public EntityActionProfile describeForEntity(EntityType entityType) {
        CompiledSnapshot snap = this.snapshot;
        EntityCapabilities.Archetype archetype = EntityCapabilities.archetype(entityType);
        Map<String, CompiledActionPool> byEntity = snap.externalAndYamlRoutes().get(entityType);

        String specialId = "celebrate";
        if (byEntity != null) {
            CompiledActionPool sp = byEntity.get("special");
            if (sp != null && !sp.isEmpty()) {
                specialId = sp.primaryId();
            }
        }

        List<ActionMeta> exclusive = new ArrayList<>();
        List<ActionMeta> general = new ArrayList<>();
        Map<String, String> reactionRoutes = new TreeMap<>();

        for (RegisteredEntry entry : snap.entries().values()) {
            ActionMeta meta = entry.meta();
            String id = meta.id();
            if ("special".equals(id) || id.startsWith("__ext:")) {
                continue;
            }
            if (meta.category() == ActionCategory.REACTION) {
                String routed = id;
                if (byEntity != null && byEntity.containsKey(id) && !byEntity.get(id).isEmpty()) {
                    routed = byEntity.get(id).primaryId();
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
}
