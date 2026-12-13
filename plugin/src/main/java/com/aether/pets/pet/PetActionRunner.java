package com.aether.pets.pet;

import com.aether.loop.ShardedEventLoop;
import com.aether.pets.action.ActionContextImpl;
import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.action.ActionStateMachineImpl;
import com.aether.pets.action.script.ActionTriggerConfig;
import com.aether.pets.action.script.CompiledActionPool;
import com.aether.pets.api.action.PetAction;
import com.aether.pets.api.appearance.PetAppearance;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.packet.VirtualEntityGroup;
import com.aether.pets.reaction.OwnerReactionController;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.pets.runtime.OwnerStateChannel;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * Coordinates the pet's {@link ActionContextImpl}, {@link ActionStateMachineImpl},
 * {@link OwnerReactionController}, and revision-cached idle action pool on the EventLoop thread.
 */
final class PetActionRunner {

    private final AetherPetsRuntime runtime;
    private final PetDefinition definition;
    private final PetAppearance appearance;
    private final ShardedEventLoop eventLoop;
    private final ActionContextImpl actionContext;
    private final ActionStateMachineImpl actionMachine;
    private final OwnerReactionController reactionController;

    private int lastIdleAttemptTick;
    private CompiledActionPool.BoundPool boundIdlePool = CompiledActionPool.BoundPool.EMPTY;
    private long boundIdleTriggerRev = -1L;
    private long boundIdleRegistryRev = -1L;

    PetActionRunner(
        AetherPetsRuntime runtime,
        ActivePetImpl pet,
        PetDefinition definition,
        PetAppearance appearance,
        VirtualEntityGroup entityGroup,
        ShardedEventLoop eventLoop,
        Consumer<Runnable> ownerThreadRunner
    ) {
        this.runtime = runtime;
        this.definition = definition;
        this.appearance = appearance;
        this.eventLoop = eventLoop;
        this.actionContext = new ActionContextImpl(
            pet,
            entityGroup,
            true,
            runtime.viewerTracker().grid(),
            runtime.itemFactory()
        );
        this.actionMachine = new ActionStateMachineImpl(
            actionContext,
            true,
            ownerThreadRunner,
            eventLoop::execute,
            eventLoop::inEventLoop
        );
        this.reactionController = new OwnerReactionController(
            runtime.actionRegistry(),
            actionMachine,
            appearance.entityType()
        );
    }

    ActionContextImpl actionContext() {
        return actionContext;
    }

    ActionStateMachineImpl actionMachine() {
        return actionMachine;
    }

    void startDefaultAction() {
        if (definition.defaultAction() != null) {
            runtime.actionRegistry().createForEntity(definition.defaultAction(), appearance.entityType())
                .ifPresent(actionMachine::play);
        }
    }

    boolean isBlockingMovement() {
        return actionMachine.isBlockingMovement();
    }

    boolean isSuppressingBobbing() {
        return actionMachine.isSuppressingBobbing();
    }

    boolean hasAnyActiveAction() {
        return actionMachine.hasAnyActiveAction();
    }

    @Nullable PetAction currentActionDirect() {
        return actionMachine.currentActionDirect();
    }

    /**
     * Evaluates owner reactions, optional idle triggers, and advances the action state machine.
     *
     * @return whether an action was active immediately before {@link ActionStateMachineImpl#tick()}.
     */
    boolean tickReactionsAndActions(
        OwnerStateChannel.OwnerState state,
        int pulses,
        ActionTriggerConfig triggers,
        long tickCounter,
        int ownerStationaryTicks
    ) {
        reactionController.tick(state, pulses, triggers);

        ActionTriggerConfig.IdleSettings idleCfg = triggers.idle();
        boolean hasActiveAction = actionMachine.hasAnyActiveAction();
        if (!hasActiveAction
            && idleCfg.enabled()
            && ownerStationaryTicks >= idleCfg.delayTicks()
            && (tickCounter - lastIdleAttemptTick) >= idleCfg.attemptIntervalTicks()) {
            lastIdleAttemptTick = (int) tickCounter;
            if (idleCfg.chance() >= 1.0 || ThreadLocalRandom.current().nextDouble() < idleCfg.chance()) {
                ActionRegistryImpl actionReg = runtime.actionRegistryImpl();
                if (triggers.revision() != boundIdleTriggerRev || actionReg.revision() != boundIdleRegistryRev) {
                    CompiledActionPool sourcePool = !definition.idleActions().isEmpty()
                        ? CompiledActionPool.parse(definition.idleActions())
                        : idleCfg.defaultPool();
                    boundIdlePool = sourcePool.bind(actionReg, appearance.entityType());
                    boundIdleTriggerRev = triggers.revision();
                    boundIdleRegistryRev = actionReg.revision();
                }
                PetAction idleAction = boundIdlePool.createRandom();
                if (idleAction != null) {
                    actionMachine.play(idleAction);
                }
                hasActiveAction = actionMachine.hasAnyActiveAction();
            }
        }

        actionMachine.tick();
        return hasActiveAction;
    }

    boolean play(PetAction action, boolean spawned) {
        if (!spawned || action == null) {
            return false;
        }
        return actionMachine.play(action);
    }

    boolean stop(String actionId, boolean spawned) {
        if (!spawned || actionId == null) {
            return false;
        }
        boolean hasMatch = actionMachine.getCurrentAction()
            .map(a -> a.id().equalsIgnoreCase(actionId))
            .orElse(false);
        if (hasMatch && eventLoop.isRunning() && !eventLoop.inEventLoop()) {
            eventLoop.execute(() -> actionMachine.stop(actionId));
            return true;
        }
        return actionMachine.stop(actionId);
    }

    void shutdown() {
        actionMachine.shutdown();
    }
}
