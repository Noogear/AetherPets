package com.aether.pets.action.script;

import com.aether.pets.api.action.ActionCategory;
import com.aether.pets.api.action.PetAction;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/**
 * Entity-specialized immutable execution plan with pre-filtered instructions and segments
 * ready for zero-branch playback inside {@link ScriptedPetAction}.
 */
public final class SpecializedActionPlan {

    private final String id;
    private final ActionCategory category;
    private final int priority;
    private final int durationTicks;
    private final boolean blockingMovement;
    private final boolean suppressesBobbing;
    private final boolean stopOnOwnerMove;
    private final ActionOp.KeyframeOp[] keyframes;
    private final ActionOp.PeriodicOp[] periodics;
    private final MotionSegment[] motionSegments;
    private final boolean needsLimbScratch;
    private final @Nullable Supplier<PetAction> nativeFactory;

    public SpecializedActionPlan(
        String id,
        ActionCategory category,
        int priority,
        int durationTicks,
        boolean blockingMovement,
        boolean suppressesBobbing,
        boolean stopOnOwnerMove,
        ActionOp.KeyframeOp[] keyframes,
        ActionOp.PeriodicOp[] periodics,
        MotionSegment[] motionSegments,
        boolean needsLimbScratch
    ) {
        this.id = id;
        this.category = category;
        this.priority = priority;
        this.durationTicks = durationTicks;
        this.blockingMovement = blockingMovement;
        this.suppressesBobbing = suppressesBobbing;
        this.stopOnOwnerMove = stopOnOwnerMove;
        this.keyframes = keyframes;
        this.periodics = periodics;
        this.motionSegments = motionSegments;
        this.needsLimbScratch = needsLimbScratch;
        this.nativeFactory = null;
    }

    private SpecializedActionPlan(Supplier<PetAction> nativeFactory) {
        this.id = "";
        this.category = ActionCategory.IDLE;
        this.priority = 0;
        this.durationTicks = 0;
        this.blockingMovement = false;
        this.suppressesBobbing = false;
        this.stopOnOwnerMove = false;
        this.keyframes = new ActionOp.KeyframeOp[0];
        this.periodics = new ActionOp.PeriodicOp[0];
        this.motionSegments = new MotionSegment[0];
        this.needsLimbScratch = false;
        this.nativeFactory = nativeFactory;
    }

    public static SpecializedActionPlan forNative(Supplier<PetAction> nativeFactory) {
        return new SpecializedActionPlan(nativeFactory);
    }

    public PetAction createInstance() {
        if (nativeFactory != null) {
            return nativeFactory.get();
        }
        return new ScriptedPetAction(this);
    }

    public String id() {
        return id;
    }

    public ActionCategory category() {
        return category;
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

    public ActionOp.KeyframeOp[] keyframes() {
        return keyframes;
    }

    public ActionOp.PeriodicOp[] periodics() {
        return periodics;
    }

    public MotionSegment[] motionSegments() {
        return motionSegments;
    }

    public boolean needsLimbScratch() {
        return needsLimbScratch;
    }
}
