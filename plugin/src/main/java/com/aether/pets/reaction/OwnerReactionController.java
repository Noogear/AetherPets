package com.aether.pets.reaction;

import com.aether.pets.action.ActionRegistryImpl;
import com.aether.pets.action.ActionStateMachineImpl;
import com.aether.pets.action.script.ActionTriggerConfig;
import com.aether.pets.action.script.ActionTriggerConfig.ImpulseRule;
import com.aether.pets.action.script.ActionTriggerConfig.ReactionTriggerSettings;
import com.aether.pets.action.script.ActionTriggerConfig.SustainedRule;
import com.aether.pets.action.script.CompiledActionPool;
import com.aether.pets.api.action.ActionCategory;
import com.aether.pets.api.action.ActionRegistry;
import com.aether.pets.api.action.ActionStateMachine;
import com.aether.pets.api.action.PetAction;
import com.aether.pets.runtime.OwnerStateBuffer;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * Single-writer per-pet controller converting triple-buffered owner pose masks, net/event impulses,
 * and sliding-window head gestures into species-polymorphic {@link ActionCategory#REACTION} actions
 * using load-time compiled bitmasks and pre-bound action pools (zero runtime lookups).
 */
public final class OwnerReactionController {

    private static final int SLOT_NONE = -1;
    private static final int SLOT_SLEEP = 0;
    private static final int SLOT_GLIDE = 1;
    private static final int SLOT_SWIM = 2;
    private static final int SLOT_SPRINT = 3;
    private static final int SLOT_SNEAK = 4;
    private static final int SLOT_RIDE = 5;

    private final ActionRegistry actionRegistry;
    private final @Nullable ActionRegistryImpl fastRegistry;
    private final ActionStateMachine actionMachine;
    private final @Nullable ActionStateMachineImpl fastMachine;
    private final EntityType entityType;
    private final OwnerGestureDetector gestureDetector = new OwnerGestureDetector();

    private boolean wasAirborne;
    private int impulseCooldown;
    private int pendingSustainedSlot = SLOT_NONE;
    private int sustainedHoldTicks;
    private int activeSustainedSlot = SLOT_NONE;
    private @Nullable String activeSustainedActionId;

    private long boundTriggerRevision = -1L;
    private long boundRegistryRevision = -1L;
    private CompiledActionPool.BoundPool boundSleep = CompiledActionPool.BoundPool.EMPTY;
    private CompiledActionPool.BoundPool boundGlide = CompiledActionPool.BoundPool.EMPTY;
    private CompiledActionPool.BoundPool boundSwim = CompiledActionPool.BoundPool.EMPTY;
    private CompiledActionPool.BoundPool boundSprint = CompiledActionPool.BoundPool.EMPTY;
    private CompiledActionPool.BoundPool boundSneak = CompiledActionPool.BoundPool.EMPTY;
    private CompiledActionPool.BoundPool boundRide = CompiledActionPool.BoundPool.EMPTY;
    private CompiledActionPool.BoundPool boundHurt = CompiledActionPool.BoundPool.EMPTY;
    private CompiledActionPool.BoundPool boundAttack = CompiledActionPool.BoundPool.EMPTY;
    private CompiledActionPool.BoundPool boundConsume = CompiledActionPool.BoundPool.EMPTY;
    private CompiledActionPool.BoundPool boundJump = CompiledActionPool.BoundPool.EMPTY;
    private CompiledActionPool.BoundPool boundNod = CompiledActionPool.BoundPool.EMPTY;
    private CompiledActionPool.BoundPool boundShake = CompiledActionPool.BoundPool.EMPTY;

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

    public void tick(OwnerStateBuffer.OwnerState state, int pendingPulses, ActionTriggerConfig cfg) {
        if (state == null || !state.alive || state.hidden) {
            stopSustainedIfActive();
            return;
        }
        ReactionTriggerSettings r = cfg != null ? cfg.reactions() : ReactionTriggerSettings.defaults();
        if (!r.enabled()) {
            actionMachine.stopCategory(ActionCategory.REACTION);
            activeSustainedSlot = SLOT_NONE;
            activeSustainedActionId = null;
            pendingSustainedSlot = SLOT_NONE;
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

        int maskedFlags = flags & r.enabledSustainedStateMask();
        int impMask = r.enabledImpulseMask();

        // Shortest fast path: owner has no enabled active pose, impulses, gestures, or active reaction
        if (maskedFlags == 0
            && effectivePulses == 0
            && impMask == 0
            && activeSustainedSlot == SLOT_NONE
            && pendingSustainedSlot == SLOT_NONE
            && impulseCooldown == 0) {
            return;
        }

        long trigRev = cfg != null ? cfg.revision() : 0L;
        long regRev = fastRegistry != null ? fastRegistry.revision() : 0L;
        if (trigRev != boundTriggerRevision || regRev != boundRegistryRevision) {
            rebindPools(r, trigRev, regRev);
        }

        boolean detectNod = (impMask & ReactionTriggerSettings.IMP_NOD) != 0;
        boolean detectShake = (impMask & ReactionTriggerSettings.IMP_SHAKE) != 0;
        OwnerGestureDetector.Gesture gesture = (detectNod || detectShake)
            ? gestureDetector.sample(
                state.yaw,
                state.pitch,
                detectNod,
                r.nodMinDeltaDeg(),
                r.nodWindowTicks(),
                r.nodCooldownTicks(),
                detectShake,
                r.shakeMinDeltaDeg(),
                r.shakeWindowTicks(),
                r.shakeCooldownTicks()
            )
            : OwnerGestureDetector.Gesture.NONE;

        if ((effectivePulses != 0 || gesture != OwnerGestureDetector.Gesture.NONE)
            && impulseCooldown == 0
            && !isBusyAboveReaction()) {
            if (tryDispatchImpulse(effectivePulses, gesture, flags, impMask, r)) {
                activeSustainedSlot = SLOT_NONE;
                activeSustainedActionId = null;
                pendingSustainedSlot = SLOT_NONE;
                sustainedHoldTicks = 0;
                return;
            }
        }

        if (maskedFlags == 0) {
            pendingSustainedSlot = SLOT_NONE;
            sustainedHoldTicks = 0;
            stopSustainedIfActive();
            return;
        }

        int desiredSlot = resolveSustainedSlot(maskedFlags);
        if (desiredSlot == SLOT_NONE) {
            pendingSustainedSlot = SLOT_NONE;
            sustainedHoldTicks = 0;
            stopSustainedIfActive();
            return;
        }

        if (desiredSlot == activeSustainedSlot) {
            if (!actionMachine.hasActiveAction(ActionCategory.REACTION)) {
                playSustainedSlot(desiredSlot, r);
            }
            return;
        }

        if (desiredSlot == pendingSustainedSlot) {
            sustainedHoldTicks++;
        } else {
            pendingSustainedSlot = desiredSlot;
            sustainedHoldTicks = 1;
        }

        if (sustainedHoldTicks >= holdTicksForSlot(desiredSlot, r)
            && impulseCooldown == 0
            && !isBusyAboveReaction()) {
            if (playSustainedSlot(desiredSlot, r)) {
                activeSustainedSlot = desiredSlot;
            }
        }
    }

    private void rebindPools(ReactionTriggerSettings r, long trigRev, long regRev) {
        if (fastRegistry != null) {
            boundSleep = r.sleep().pool().bind(fastRegistry, entityType);
            boundGlide = r.glide().pool().bind(fastRegistry, entityType);
            boundSwim = r.swim().pool().bind(fastRegistry, entityType);
            boundSprint = r.sprint().pool().bind(fastRegistry, entityType);
            boundSneak = r.sneak().pool().bind(fastRegistry, entityType);
            boundRide = r.ride().pool().bind(fastRegistry, entityType);
            boundHurt = r.hurt().pool().bind(fastRegistry, entityType);
            boundAttack = r.attack().pool().bind(fastRegistry, entityType);
            boundConsume = r.consume().pool().bind(fastRegistry, entityType);
            boundJump = r.jump().pool().bind(fastRegistry, entityType);
            boundNod = r.nod().pool().bind(fastRegistry, entityType);
            boundShake = r.shake().pool().bind(fastRegistry, entityType);
        }
        boundTriggerRevision = trigRev;
        boundRegistryRevision = regRev;
    }

    private boolean tryDispatchImpulse(
        int pulses,
        OwnerGestureDetector.Gesture gesture,
        int flags,
        int impMask,
        ReactionTriggerSettings r
    ) {
        if ((pulses & OwnerStateBuffer.PULSE_HURT) != 0 && (impMask & ReactionTriggerSettings.IMP_HURT) != 0) {
            return playImpulseRule(r.hurt(), boundHurt);
        }
        if ((pulses & OwnerStateBuffer.PULSE_CONSUME) != 0 && (impMask & ReactionTriggerSettings.IMP_CONSUME) != 0) {
            return playImpulseRule(r.consume(), boundConsume);
        }
        if ((pulses & OwnerStateBuffer.PULSE_ATTACK) != 0 && (impMask & ReactionTriggerSettings.IMP_ATTACK) != 0) {
            return playImpulseRule(r.attack(), boundAttack);
        }
        if (gesture == OwnerGestureDetector.Gesture.NOD && (impMask & ReactionTriggerSettings.IMP_NOD) != 0) {
            return playImpulseRule(r.nod(), boundNod);
        }
        if (gesture == OwnerGestureDetector.Gesture.SHAKE && (impMask & ReactionTriggerSettings.IMP_SHAKE) != 0) {
            return playImpulseRule(r.shake(), boundShake);
        }
        if ((pulses & OwnerStateBuffer.PULSE_JUMP) != 0
            && (impMask & ReactionTriggerSettings.IMP_JUMP) != 0
            && (!r.jumpIgnoreWhileSneaking() || (flags & OwnerStateBuffer.FLAG_SNEAKING) == 0)) {
            return playImpulseRule(r.jump(), boundJump);
        }
        return false;
    }

    private boolean playImpulseRule(ImpulseRule rule, CompiledActionPool.BoundPool boundPool) {
        PetAction action = fastRegistry != null
            ? boundPool.createRandom()
            : actionRegistry.createForEntity(rule.pool().pickId(), entityType).orElse(null);
        if (action != null && actionMachine.play(action)) {
            impulseCooldown = rule.cooldownTicks();
            return true;
        }
        return false;
    }

    private int resolveSustainedSlot(int maskedFlags) {
        if ((maskedFlags & OwnerStateBuffer.FLAG_SLEEPING) != 0) {
            return SLOT_SLEEP;
        }
        if ((maskedFlags & OwnerStateBuffer.FLAG_GLIDING) != 0) {
            return SLOT_GLIDE;
        }
        if ((maskedFlags & OwnerStateBuffer.FLAG_SWIMMING) != 0) {
            return SLOT_SWIM;
        }
        if ((maskedFlags & OwnerStateBuffer.FLAG_SPRINTING) != 0) {
            return SLOT_SPRINT;
        }
        if ((maskedFlags & OwnerStateBuffer.FLAG_SNEAKING) != 0) {
            return SLOT_SNEAK;
        }
        if ((maskedFlags & OwnerStateBuffer.FLAG_RIDING) != 0) {
            return SLOT_RIDE;
        }
        return SLOT_NONE;
    }

    private int holdTicksForSlot(int slot, ReactionTriggerSettings r) {
        return switch (slot) {
            case SLOT_SLEEP -> r.sleep().holdTicks();
            case SLOT_GLIDE -> r.glide().holdTicks();
            case SLOT_SWIM -> r.swim().holdTicks();
            case SLOT_SPRINT -> r.sprint().holdTicks();
            case SLOT_SNEAK -> r.sneak().holdTicks();
            case SLOT_RIDE -> r.ride().holdTicks();
            default -> 12;
        };
    }

    private boolean playSustainedSlot(int slot, ReactionTriggerSettings r) {
        CompiledActionPool.BoundPool pool = switch (slot) {
            case SLOT_SLEEP -> boundSleep;
            case SLOT_GLIDE -> boundGlide;
            case SLOT_SWIM -> boundSwim;
            case SLOT_SPRINT -> boundSprint;
            case SLOT_SNEAK -> boundSneak;
            case SLOT_RIDE -> boundRide;
            default -> CompiledActionPool.BoundPool.EMPTY;
        };
        PetAction action;
        if (fastRegistry != null) {
            action = pool.createRandom();
        } else {
            SustainedRule rule = switch (slot) {
                case SLOT_SLEEP -> r.sleep();
                case SLOT_GLIDE -> r.glide();
                case SLOT_SWIM -> r.swim();
                case SLOT_SPRINT -> r.sprint();
                case SLOT_SNEAK -> r.sneak();
                case SLOT_RIDE -> r.ride();
                default -> null;
            };
            action = rule == null ? null : actionRegistry.createForEntity(rule.pool().pickId(), entityType).orElse(null);
        }
        if (action != null && actionMachine.play(action)) {
            activeSustainedActionId = action.id();
            return true;
        }
        return false;
    }

    private boolean isBusyAboveReaction() {
        if (fastMachine != null) {
            PetAction current = fastMachine.currentActionDirect();
            return current != null && current.category().defaultPriority() > ActionCategory.REACTION.defaultPriority();
        }
        Optional<PetAction> current = actionMachine.getCurrentAction();
        return current.isPresent() && current.get().category().defaultPriority() > ActionCategory.REACTION.defaultPriority();
    }

    private void stopSustainedIfActive() {
        if (activeSustainedSlot != SLOT_NONE) {
            if (activeSustainedActionId != null) {
                actionMachine.stop(activeSustainedActionId);
                activeSustainedActionId = null;
            }
            activeSustainedSlot = SLOT_NONE;
        }
    }
}
