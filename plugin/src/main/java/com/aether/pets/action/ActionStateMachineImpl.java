package com.aether.pets.action;

import com.aether.pets.api.action.*;
import com.aether.pets.api.event.PetActionEndEvent;
import com.aether.pets.api.event.PetActionStartEvent;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Priority-preempting state machine managing one active {@link PetAction} with clean metadata,
 * equipment, and target-provider rollback on completion, cancellation, or preemption.
 */
public final class ActionStateMachineImpl implements ActionStateMachine {

    private final ActionContextImpl context;
    private final boolean emitBukkitEvents;
    private final Consumer<Runnable> syncDispatcher;
    private final Consumer<Runnable> loopDispatcher;
    private final BooleanSupplier onLoopThread;

    private volatile @Nullable PetAction currentAction;
    private volatile boolean shutdown;
    private int elapsedTicks;

    public ActionStateMachineImpl(ActionContextImpl context, boolean emitBukkitEvents) {
        this(context, emitBukkitEvents, Runnable::run, Runnable::run, () -> false);
    }

    public ActionStateMachineImpl(
        ActionContextImpl context,
        boolean emitBukkitEvents,
        Consumer<Runnable> syncDispatcher,
        Consumer<Runnable> loopDispatcher,
        BooleanSupplier onLoopThread
    ) {
        this.context = context;
        this.emitBukkitEvents = emitBukkitEvents;
        this.syncDispatcher = syncDispatcher;
        this.loopDispatcher = loopDispatcher;
        this.onLoopThread = onLoopThread;
    }

    public ActionContextImpl context() {
        return context;
    }

    @Override
    public boolean play(PetAction action) {
        if (action == null) {
            return false;
        }
        PetAction active = this.currentAction;
        if (active != null && action.priority() < active.priority()) {
            return false;
        }

        if (emitBukkitEvents) {
            if (onLoopThread.getAsBoolean()) {
                if (PetActionStartEvent.getHandlerList().getRegisteredListeners().length > 0) {
                    // Marshal Bukkit start event to the owner's EntityScheduler only when listeners exist
                    syncDispatcher.accept(() -> {
                        PetActionStartEvent event = new PetActionStartEvent(context.pet(), action);
                        Bukkit.getPluginManager().callEvent(event);
                        if (!event.isCancelled()) {
                            loopDispatcher.accept(() -> startActionImmediate(action));
                        }
                    });
                    return true;
                }
            } else {
                PetActionStartEvent event = new PetActionStartEvent(context.pet(), action);
                Bukkit.getPluginManager().callEvent(event);
                if (event.isCancelled()) {
                    return false;
                }
                loopDispatcher.accept(() -> startActionImmediate(action));
                return true;
            }
        }

        if (!onLoopThread.getAsBoolean()) {
            loopDispatcher.accept(() -> startActionImmediate(action));
            return true;
        }

        startActionImmediate(action);
        return true;
    }

    private void startActionImmediate(PetAction action) {
        if (shutdown) {
            return;
        }
        PetAction active = this.currentAction;
        if (active != null && action.priority() < active.priority()) {
            return;
        }
        if (active != null) {
            stopCurrentInternal(StopReason.PREEMPTED);
        }
        currentAction = action;
        elapsedTicks = 0;
        action.onStart(context);
    }

    @Override
    public boolean stop(String actionId) {
        if (actionId == null) {
            return false;
        }
        PetAction active = currentAction;
        if (active == null || !active.id().equalsIgnoreCase(actionId)) {
            return false;
        }
        if (!onLoopThread.getAsBoolean()) {
            loopDispatcher.accept(() -> {
                if (currentAction != null && currentAction.id().equalsIgnoreCase(actionId)) {
                    stopCurrentInternal(StopReason.CANCELLED);
                }
            });
            return true;
        }
        stopCurrentInternal(StopReason.CANCELLED);
        return true;
    }

    @Override
    public void stopCategory(ActionCategory category) {
        if (category == null || currentAction == null || currentAction.category() != category) {
            return;
        }
        if (!onLoopThread.getAsBoolean()) {
            loopDispatcher.accept(() -> {
                if (currentAction != null && currentAction.category() == category) {
                    stopCurrentInternal(StopReason.CANCELLED);
                }
            });
            return;
        }
        stopCurrentInternal(StopReason.CANCELLED);
    }

    @Override
    public void stopCurrent() {
        if (currentAction == null) {
            return;
        }
        if (!onLoopThread.getAsBoolean()) {
            loopDispatcher.accept(() -> {
                if (currentAction != null) {
                    stopCurrentInternal(StopReason.CANCELLED);
                }
            });
            return;
        }
        stopCurrentInternal(StopReason.CANCELLED);
    }

    public void shutdown() {
        shutdown = true;
        if (currentAction != null) {
            stopCurrentInternal(StopReason.DESPAWNED);
        }
        context.clearPendingEffects();
    }

    @Override
    public Optional<PetAction> getCurrentAction() {
        return Optional.ofNullable(currentAction);
    }

    public boolean hasAnyActiveAction() {
        return currentAction != null;
    }

    public @Nullable PetAction currentActionDirect() {
        return currentAction;
    }

    public boolean isBlockingMovement() {
        PetAction active = currentAction;
        return active != null && active.isBlockingMovement();
    }

    public boolean isSuppressingBobbing() {
        PetAction active = currentAction;
        return active != null && active.suppressesBobbing();
    }

    public void tick() {
        context.beginFrame();
        PetAction active = currentAction;
        if (active == null) {
            return;
        }

        ActionResult result = active.tick(context, elapsedTicks++);
        if (result == ActionResult.FINISHED) {
            stopCurrentInternal(StopReason.COMPLETED);
        }
    }

    private void stopCurrentInternal(StopReason reason) {
        PetAction finished = currentAction;
        if (finished == null) {
            return;
        }
        currentAction = null;
        elapsedTicks = 0;
        finished.onStop(context, reason);
        context.clearTraitOverlays();
        context.clearEquipmentOverlays();
        context.restoreDefaultTargetProvider();
        if (reason != StopReason.COMPLETED) {
            context.clearPendingEffects();
        }
        context.beginFrame();

        if (emitBukkitEvents && PetActionEndEvent.getHandlerList().getRegisteredListeners().length > 0) {
            PetActionEndEvent event = new PetActionEndEvent(context.pet(), finished, reason);
            if (onLoopThread.getAsBoolean()) {
                syncDispatcher.accept(() -> Bukkit.getPluginManager().callEvent(event));
            } else {
                Bukkit.getPluginManager().callEvent(event);
            }
        }
    }
}
