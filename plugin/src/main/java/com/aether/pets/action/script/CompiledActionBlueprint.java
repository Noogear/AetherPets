package com.aether.pets.action.script;

import com.aether.pets.api.action.ActionCategory;
import com.aether.pets.api.action.PetAction;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Immutable load-time compiled action definition shared across all pets and worlds.
 * Calling {@link #specialize(EntityType)} once per {@link EntityType} strips inapplicable
 * ops and segments into a branch-free {@link SpecializedActionPlan}.
 */
public final class CompiledActionBlueprint {

    private final String id;
    private final ActionCategory category;
    private final String description;
    private final int priority;
    private final int durationTicks;
    private final boolean blockingMovement;
    private final boolean suppressesBobbing;
    private final boolean stopOnOwnerMove;
    private final Set<EntityType> dedicatedEntities;
    private final ActionOp.KeyframeOp[] keyframes;
    private final ActionOp.PeriodicOp[] periodics;
    private final MotionSegment[] motionSegments;
    private final @Nullable Supplier<PetAction> nativeFactory;

    public CompiledActionBlueprint(
        String id,
        ActionCategory category,
        String description,
        int priority,
        int durationTicks,
        boolean blockingMovement,
        boolean suppressesBobbing,
        boolean stopOnOwnerMove,
        Set<EntityType> dedicatedEntities,
        List<ActionOp.KeyframeOp> keyframes,
        List<ActionOp.PeriodicOp> periodics,
        List<MotionSegment> motionSegments,
        @Nullable Supplier<PetAction> nativeFactory
    ) {
        this.id = id;
        this.category = category;
        this.description = description;
        this.priority = priority;
        this.durationTicks = durationTicks;
        this.blockingMovement = blockingMovement;
        this.suppressesBobbing = suppressesBobbing;
        this.stopOnOwnerMove = stopOnOwnerMove;
        this.dedicatedEntities = dedicatedEntities == null ? Set.of() : Set.copyOf(dedicatedEntities);
        List<ActionOp.KeyframeOp> sortedKf = new ArrayList<>(keyframes);
        sortedKf.sort(Comparator.comparingInt(ActionOp.KeyframeOp::tick));
        this.keyframes = sortedKf.toArray(ActionOp.KeyframeOp[]::new);
        this.periodics = periodics.toArray(ActionOp.PeriodicOp[]::new);
        this.motionSegments = motionSegments.toArray(MotionSegment[]::new);
        this.nativeFactory = nativeFactory;
    }

    public String id() {
        return id;
    }

    public ActionCategory category() {
        return category;
    }

    public String description() {
        return description;
    }

    public int priority() {
        return priority;
    }

    public int durationTicks() {
        return durationTicks;
    }

    public boolean blockingMovement() {
        return blockingMovement;
    }

    public boolean suppressesBobbing() {
        return suppressesBobbing;
    }

    public boolean stopOnOwnerMove() {
        return stopOnOwnerMove;
    }

    public Set<EntityType> dedicatedEntities() {
        return dedicatedEntities;
    }

    public @Nullable Supplier<PetAction> nativeFactory() {
        return nativeFactory;
    }

    public ActionOp.KeyframeOp[] rawKeyframes() {
        return keyframes;
    }

    public ActionOp.PeriodicOp[] rawPeriodics() {
        return periodics;
    }

    public MotionSegment[] rawMotionSegments() {
        return motionSegments;
    }

    public SpecializedActionPlan specialize(@Nullable EntityType entityType) {
        if (nativeFactory != null) {
            return SpecializedActionPlan.forNative(nativeFactory);
        }
        List<ActionOp.KeyframeOp> filteredKf = new ArrayList<>(keyframes.length);
        for (ActionOp.KeyframeOp kf : keyframes) {
            if (kf.op().appliesTo(entityType)) {
                filteredKf.add(kf);
            }
        }
        List<ActionOp.PeriodicOp> filteredPeriodic = new ArrayList<>(periodics.length);
        for (ActionOp.PeriodicOp pop : periodics) {
            if (pop.op().appliesTo(entityType)) {
                filteredPeriodic.add(pop);
            }
        }
        boolean usesScratch = false;
        List<MotionSegment> filteredMotion = new ArrayList<>(motionSegments.length);
        for (MotionSegment seg : motionSegments) {
            if (seg.appliesTo(entityType)) {
                filteredMotion.add(seg);
                if (seg.kind() == MotionSegment.KIND_KEYFRAMES || seg.kind() == MotionSegment.KIND_LIMB_KEYFRAMES) {
                    usesScratch = true;
                }
            }
        }
        return new SpecializedActionPlan(
            id,
            category,
            priority,
            durationTicks,
            blockingMovement,
            suppressesBobbing,
            stopOnOwnerMove,
            filteredKf.toArray(ActionOp.KeyframeOp[]::new),
            filteredPeriodic.toArray(ActionOp.PeriodicOp[]::new),
            filteredMotion.toArray(MotionSegment[]::new),
            usesScratch
        );
    }
}
