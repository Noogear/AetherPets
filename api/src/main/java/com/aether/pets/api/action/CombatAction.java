package com.aether.pets.api.action;

import com.aether.pets.api.navigation.TargetProvider;

/**
 * Template base class for future combat behaviors (windup -> strike -> recover),
 * ensuring clean target lock/restore lifecycle and movement takeover.
 */
public abstract class CombatAction implements PetAction {

    private final String id;
    private final int windupTicks;
    private final int strikeTicks;
    private final int recoverTicks;

    protected CombatAction(String id, int windupTicks, int strikeTicks, int recoverTicks) {
        this.id = id;
        this.windupTicks = Math.max(1, windupTicks);
        this.strikeTicks = Math.max(1, strikeTicks);
        this.recoverTicks = Math.max(1, recoverTicks);
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public ActionCategory category() {
        return ActionCategory.COMBAT;
    }

    @Override
    public boolean isBlockingMovement() {
        return true;
    }

    protected abstract TargetProvider combatTargetProvider();

    protected void onWindup(ActionContext ctx, int phaseTick, int totalPhaseTicks) {
    }

    protected void onStrike(ActionContext ctx, int phaseTick, int totalPhaseTicks) {
    }

    protected void onRecover(ActionContext ctx, int phaseTick, int totalPhaseTicks) {
    }

    @Override
    public void onStart(ActionContext ctx) {
        ctx.overrideTargetProvider(combatTargetProvider());
    }

    @Override
    public ActionResult tick(ActionContext ctx, int elapsedTicks) {
        if (elapsedTicks < windupTicks) {
            onWindup(ctx, elapsedTicks, windupTicks);
            return ActionResult.RUNNING;
        }
        int strikeStart = windupTicks;
        int recoverStart = strikeStart + strikeTicks;
        if (elapsedTicks < recoverStart) {
            onStrike(ctx, elapsedTicks - strikeStart, strikeTicks);
            return ActionResult.RUNNING;
        }
        int totalTicks = recoverStart + recoverTicks;
        if (elapsedTicks < totalTicks) {
            onRecover(ctx, elapsedTicks - recoverStart, recoverTicks);
            return ActionResult.RUNNING;
        }
        return ActionResult.FINISHED;
    }

    @Override
    public void onStop(ActionContext ctx, StopReason reason) {
        ctx.restoreDefaultTargetProvider();
    }
}
