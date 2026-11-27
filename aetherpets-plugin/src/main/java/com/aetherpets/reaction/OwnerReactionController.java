package com.aetherpets.reaction;

import com.aetherpets.action.ActionRegistryImpl;
import com.aetherpets.action.ActionStateMachineImpl;
import com.aetherpets.api.action.ActionCategory;
import com.aetherpets.api.action.ActionRegistry;
import com.aetherpets.api.action.ActionStateMachine;
import com.aetherpets.api.action.PetAction;
import com.aetherpets.config.MainConfig;
import com.aetherpets.runtime.OwnerStateBuffer;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * Single-writer per-pet controller converting triple-buffered owner pose masks, net/event impulses,
 * and sliding-window head gestures into species-polymorphic {@link ActionCategory#REACTION} actions
 * with zero per-tick {@link Optional} allocations and early idle exits.
 */
public final class OwnerReactionController {

    private final ActionRegistry actionRegistry;
    private final @Nullable ActionRegistryImpl fastRegistry;
    private final ActionStateMachine actionMachine;
    private final @Nullable ActionStateMachineImpl fastMachine;
    private final EntityType entityType;
    private final OwnerGestureDetector gestureDetector = new OwnerGestureDetector();

    private boolean wasAirborne;
    private int impulseCooldown;
    private @Nullable String pendingSustainedId;
    private int sustainedHoldTicks;
    private @Nullable String activeSustainedId;

    public OwnerReactionController(
        ActionRegistry actionRegistry,
        ActionStateMachine actionMachine,
        EntityType entityType
    ) {
        this.actionRegistry = actionRegistry;
        this.fastRegistry = actionRegistry instanceof ActionRegistryImpl impl ? impl : null;
        this.actionMachine = actionMachine;
        this.fastMachine = actionMachine instanceof ActionStateMachineImpl impl ? impl : null;
        this.entityType = entityType;
    }

    public void tick(OwnerStateBuffer.OwnerState state, int pendingPulses, MainConfig.ReactionSettings cfg) {
        if (state == null || !state.alive || state.hidden) {
            stopSustainedIfActive();
            return;
        }
        if (!cfg.enabled()) {
            actionMachine.stopCategory(ActionCategory.REACTION);
            activeSustainedId = null;
            pendingSustainedId = null;
            sustainedHoldTicks = 0;
            return;
        }

        if (impulseCooldown > 0) {
            impulseCooldown--;
        }

        int flags = state.stateFlags;
        boolean airborne = (flags & OwnerStateBuffer.FLAG_AIRBORNE) != 0;
        int effectivePulses = pendingPulses;
        if (airborne && !wasAirborne) {
            effectivePulses |= OwnerStateBuffer.PULSE_JUMP;
        }
        wasAirborne = airborne;

        // Shortest fast path: owner has no active flags, impulses, gestures, or active reaction
        if (flags == 0
            && effectivePulses == 0
            && !cfg.gesturesEnabled()
            && activeSustainedId == null
            && pendingSustainedId == null
            && impulseCooldown == 0) {
            return;
        }

        OwnerGestureDetector.Gesture gesture = cfg.gesturesEnabled()
            ? gestureDetector.sample(state.yaw, state.pitch)
            : OwnerGestureDetector.Gesture.NONE;

        if ((effectivePulses != 0 || gesture != OwnerGestureDetector.Gesture.NONE)
            && impulseCooldown == 0
            && !isBusyAboveReaction()) {
            String impulseAction = resolveImpulseAction(effectivePulses, gesture, flags, cfg);
            if (impulseAction != null && triggerSemantic(impulseAction)) {
                activeSustainedId = null;
                sustainedHoldTicks = 0;
                impulseCooldown = cfg.cooldownTicks();
                return;
            }
        }

        String desiredSustained = flags != 0 ? resolveSustainedAction(flags) : null;
        if (desiredSustained == null) {
            pendingSustainedId = null;
            sustainedHoldTicks = 0;
            stopSustainedIfActive();
            return;
        }

        if (desiredSustained.equals(activeSustainedId)) {
            if (!actionMachine.hasActiveAction(ActionCategory.REACTION)) {
                triggerSemantic(desiredSustained);
            }
            return;
        }

        if (desiredSustained.equals(pendingSustainedId)) {
            sustainedHoldTicks++;
        } else {
            pendingSustainedId = desiredSustained;
            sustainedHoldTicks = 1;
        }

        if (sustainedHoldTicks >= cfg.sustainedHoldTicks() && impulseCooldown == 0 && !isBusyAboveReaction()) {
            if (triggerSemantic(desiredSustained)) {
                activeSustainedId = desiredSustained;
            }
        }
    }

    private @Nullable String resolveImpulseAction(
        int pulses,
        OwnerGestureDetector.Gesture gesture,
        int flags,
        MainConfig.ReactionSettings cfg
    ) {
        if ((pulses & OwnerStateBuffer.PULSE_HURT) != 0) {
            return ReactionActions.REACT_ALARM;
        }
        if ((pulses & OwnerStateBuffer.PULSE_CONSUME) != 0) {
            return ReactionActions.REACT_BEG;
        }
        if (cfg.combatMirrorEnabled() && (pulses & (OwnerStateBuffer.PULSE_ATTACK | OwnerStateBuffer.PULSE_SWING)) != 0) {
            return ReactionActions.REACT_STRIKE;
        }
        if (gesture == OwnerGestureDetector.Gesture.NOD) {
            return ReactionActions.REACT_NOD;
        }
        if (gesture == OwnerGestureDetector.Gesture.SHAKE) {
            return ReactionActions.REACT_SHAKE;
        }
        if ((pulses & OwnerStateBuffer.PULSE_JUMP) != 0 && (flags & OwnerStateBuffer.FLAG_SNEAKING) == 0) {
            return ReactionActions.REACT_HOP;
        }
        return null;
    }

    private @Nullable String resolveSustainedAction(int flags) {
        if ((flags & OwnerStateBuffer.FLAG_SLEEPING) != 0) {
            return ReactionActions.REACT_SLEEP;
        }
        if ((flags & (OwnerStateBuffer.FLAG_GLIDING | OwnerStateBuffer.FLAG_SPRINTING | OwnerStateBuffer.FLAG_SWIMMING)) != 0) {
            return ReactionActions.REACT_BOOST;
        }
        if ((flags & (OwnerStateBuffer.FLAG_SNEAKING | OwnerStateBuffer.FLAG_RIDING)) != 0) {
            return ReactionActions.REACT_REST;
        }
        return null;
    }

    private boolean isBusyAboveReaction() {
        if (fastMachine != null) {
            PetAction current = fastMachine.currentActionDirect();
            return current != null && current.category().defaultPriority() > ActionCategory.REACTION.defaultPriority();
        }
        Optional<PetAction> current = actionMachine.getCurrentAction();
        return current.isPresent() && current.get().category().defaultPriority() > ActionCategory.REACTION.defaultPriority();
    }

    private boolean triggerSemantic(String semanticId) {
        PetAction action = fastRegistry != null
            ? fastRegistry.createForEntityOrNull(semanticId, entityType)
            : actionRegistry.createForEntity(semanticId, entityType).orElse(null);
        return action != null && actionMachine.play(action);
    }

    private void stopSustainedIfActive() {
        if (activeSustainedId != null) {
            actionMachine.stop(activeSustainedId);
            activeSustainedId = null;
        }
    }
}
