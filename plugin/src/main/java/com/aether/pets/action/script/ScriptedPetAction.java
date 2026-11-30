package com.aether.pets.action.script;

import com.aether.pets.action.ActionContextImpl;
import com.aether.pets.api.action.ActionCategory;
import com.aether.pets.api.action.ActionContext;
import com.aether.pets.api.action.ActionResult;
import com.aether.pets.api.action.PetAction;

/**
 * Stateful per-playback cursor executing a shared immutable {@link SpecializedActionPlan}
 * with zero per-tick allocations.
 */
public final class ScriptedPetAction implements PetAction {

    private static final float[] EMPTY_LIMB_SCRATCH = new float[0];
    private static final double[] FALLBACK_RPN_STACK = new double[RpnExpression.SCRATCH_STACK_SIZE];

    private final SpecializedActionPlan plan;
    private final float[] limbScratch;
    private int keyframeCursor;

    public ScriptedPetAction(SpecializedActionPlan plan) {
        this.plan = plan;
        this.limbScratch = plan.needsLimbScratch() ? new float[3] : EMPTY_LIMB_SCRATCH;
    }

    @Override
    public String id() {
        return plan.id();
    }

    @Override
    public ActionCategory category() {
        return plan.category();
    }

    @Override
    public int priority() {
        return plan.priority();
    }

    @Override
    public boolean isBlockingMovement() {
        return plan.blockingMovement();
    }

    @Override
    public boolean suppressesBobbing() {
        return plan.suppressesBobbing();
    }

    @Override
    public void onStart(ActionContext ctx) {
        keyframeCursor = 0;
        triggerDueKeyframes(ctx, 0);
    }

    @Override
    public ActionResult tick(ActionContext ctx, int elapsedTicks) {
        if (plan.stopOnOwnerMove() && !ctx.pet().navigator().isOwnerStationary()) {
            return ActionResult.FINISHED;
        }
        triggerDueKeyframes(ctx, elapsedTicks);

        ActionOp.PeriodicOp[] periodics = plan.periodics();
        for (ActionOp.PeriodicOp periodic : periodics) {
            periodic.executeAt(ctx, elapsedTicks);
        }

        MotionSegment[] segments = plan.motionSegments();
        if (segments.length > 0) {
            double[] rpnStack = (ctx instanceof ActionContextImpl impl)
                ? impl.rpnStack()
                : FALLBACK_RPN_STACK;
            for (MotionSegment seg : segments) {
                seg.evaluate(ctx, elapsedTicks, rpnStack, limbScratch);
            }
        }

        int duration = plan.durationTicks();
        return duration > 0 && elapsedTicks >= duration
            ? ActionResult.FINISHED
            : ActionResult.RUNNING;
    }

    private void triggerDueKeyframes(ActionContext ctx, int tick) {
        ActionOp.KeyframeOp[] kfs = plan.keyframes();
        while (keyframeCursor < kfs.length && kfs[keyframeCursor].tick() <= tick) {
            kfs[keyframeCursor].op().execute(ctx);
            keyframeCursor++;
        }
    }
}
