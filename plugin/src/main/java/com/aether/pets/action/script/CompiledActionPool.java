package com.aether.pets.action.script;

import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.api.action.PetAction;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * Immutable weighted action selector supporting single IDs ({@code "petted"}), unweighted lists
 * ({@code ["petted", "celebrate"]}), and weighted lists ({@code ["petted:4", "celebrate:1"]}).
 * Binding once per entity type yields a zero-allocation {@link BoundPool}.
 */
public final class CompiledActionPool {

    public static final CompiledActionPool EMPTY = new CompiledActionPool(new String[0], new int[0], 0);

    private final String[] actionIds;
    private final int[] cumulativeWeights;
    private final int totalWeight;

    private CompiledActionPool(String[] actionIds, int[] cumulativeWeights, int totalWeight) {
        this.actionIds = actionIds;
        this.cumulativeWeights = cumulativeWeights;
        this.totalWeight = totalWeight;
    }

    public static CompiledActionPool single(String actionId) {
        if (actionId == null || actionId.isBlank()) {
            return EMPTY;
        }
        return new CompiledActionPool(
            new String[]{actionId.trim().toLowerCase(Locale.ROOT)},
            new int[]{1},
            1
        );
    }

    public static CompiledActionPool parse(List<String> specs) {
        if (specs == null || specs.isEmpty()) {
            return EMPTY;
        }
        List<String> ids = new ArrayList<>(specs.size());
        int[] weights = new int[specs.size()];
        int count = 0;
        int sum = 0;
        for (String raw : specs) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String trimmed = raw.trim();
            int colon = trimmed.lastIndexOf(':');
            String idPart = trimmed;
            int weight = 1;
            if (colon > 0 && colon + 1 < trimmed.length()) {
                String tail = trimmed.substring(colon + 1).trim();
                try {
                    weight = Math.max(1, Integer.parseInt(tail));
                    idPart = trimmed.substring(0, colon).trim();
                } catch (NumberFormatException ignored) {
                    // Treat the full token as an action id when suffix is not numeric
                }
            }
            if (!idPart.isEmpty()) {
                ids.add(idPart.toLowerCase(Locale.ROOT));
                sum += weight;
                weights[count++] = sum;
            }
        }
        if (count == 0) {
            return EMPTY;
        }
        return new CompiledActionPool(
            ids.toArray(String[]::new),
            Arrays.copyOf(weights, count),
            sum
        );
    }

    public boolean isEmpty() {
        return actionIds.length == 0;
    }

    public int size() {
        return actionIds.length;
    }

    public String primaryId() {
        return actionIds.length > 0 ? actionIds[0] : "";
    }

    public String[] actionIds() {
        return actionIds;
    }

    public String pickId() {
        if (actionIds.length == 0) {
            return "";
        }
        if (actionIds.length == 1) {
            return actionIds[0];
        }
        int roll = ThreadLocalRandom.current().nextInt(totalWeight);
        for (int i = 0; i < cumulativeWeights.length; i++) {
            if (roll < cumulativeWeights[i]) {
                return actionIds[i];
            }
        }
        return actionIds[actionIds.length - 1];
    }

    /**
     * Resolves all entries once for a concrete entity type into direct zero-lookup factories.
     */
    @SuppressWarnings("unchecked")
    public BoundPool bind(ActionRegistryImpl registry, @Nullable EntityType entityType) {
        if (actionIds.length == 0 || registry == null) {
            return BoundPool.EMPTY;
        }
        List<Supplier<PetAction>> boundSuppliers = new ArrayList<>(actionIds.length);
        int[] weights = new int[actionIds.length];
        int maxPriority = Integer.MIN_VALUE;
        int count = 0;
        int sum = 0;
        int prevCum = 0;
        for (int i = 0; i < actionIds.length; i++) {
            int itemWeight = cumulativeWeights[i] - prevCum;
            prevCum = cumulativeWeights[i];
            Supplier<PetAction> factory = registry.resolveFactoryForEntity(actionIds[i], entityType);
            if (factory != null) {
                boundSuppliers.add(factory);
                maxPriority = Math.max(maxPriority, registry.resolveMaxPriorityForEntity(actionIds[i], entityType));
                sum += itemWeight;
                weights[count++] = sum;
            }
        }
        if (count == 0) {
            return BoundPool.EMPTY;
        }
        return new BoundPool(
            boundSuppliers.toArray(Supplier[]::new),
            Arrays.copyOf(weights, count),
            sum,
            maxPriority
        );
    }

    public static final class BoundPool {

        public static final BoundPool EMPTY = new BoundPool(new Supplier[0], new int[0], 0, Integer.MIN_VALUE);

        private final Supplier<PetAction>[] factories;
        private final int[] cumulativeWeights;
        private final int totalWeight;
        private final int maxPriority;

        private BoundPool(Supplier<PetAction>[] factories, int[] cumulativeWeights, int totalWeight, int maxPriority) {
            this.factories = factories;
            this.cumulativeWeights = cumulativeWeights;
            this.totalWeight = totalWeight;
            this.maxPriority = maxPriority;
        }

        public boolean isEmpty() {
            return factories.length == 0;
        }

        public int maxPriority() {
            return maxPriority;
        }

        public @Nullable PetAction createRandom() {
            int len = factories.length;
            if (len == 0) {
                return null;
            }
            if (len == 1) {
                return factories[0].get();
            }
            int roll = ThreadLocalRandom.current().nextInt(totalWeight);
            for (int i = 0; i < len; i++) {
                if (roll < cumulativeWeights[i]) {
                    return factories[i].get();
                }
            }
            return factories[len - 1].get();
        }
    }
}
