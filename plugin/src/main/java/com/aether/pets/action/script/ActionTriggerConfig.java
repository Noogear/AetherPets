package com.aether.pets.action.script;

import com.aether.pets.runtime.OwnerStateBuffer;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import org.bukkit.Material;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.Map;

/**
 * Immutable load-time compiled action trigger configuration driving idle sampling, right-click
 * interactions, owner reactions (sustained/impulse/gesture), and polymorphic species routing
 * with precomputed bitmasks and zero runtime config parsing.
 */
public record ActionTriggerConfig(
    long revision,
    GlobalSettings global,
    IdleSettings idle,
    InteractionTriggerSettings interaction,
    ReactionTriggerSettings reactions,
    Map<String, Map<EntityType, CompiledActionPool>> speciesRoutes
) {

    public static final ActionTriggerConfig DEFAULT = createDefault();

    public record GlobalSettings(
        boolean soundEnabled,
        float soundVolumeScale,
        boolean particleEnabled,
        float particleCountScale
    ) {
        public static final GlobalSettings DEFAULT = new GlobalSettings(true, 1.0f, true, 1.0f);
    }

    public record IdleSettings(
        boolean enabled,
        int delayTicks,
        int attemptIntervalTicks,
        double chance,
        CompiledActionPool defaultPool
    ) {
        public static final IdleSettings DEFAULT = new IdleSettings(
            true,
            100,
            120,
            1.0,
            CompiledActionPool.parse(java.util.List.of(
                "idle_look_around:3",
                "idle_curious_look:2",
                "idle_orbit:2",
                "idle_figure_eight:1",
                "idle_nap:2"
            ))
        );
    }

    public record InteractionTriggerSettings(
        boolean pettingEnabled,
        long pettingCooldownMs,
        CompiledActionPool pettedPool,
        boolean nonOwnerEnabled,
        long nonOwnerCooldownMs,
        CompiledActionPool nonOwnerPool,
        boolean feedEnabled,
        long feedCooldownMs,
        EnumSet<Material> feedItems,
        CompiledActionPool feedPool,
        boolean feedConsumeItem,
        boolean leftClickEnabled,
        long leftClickCooldownMs,
        CompiledActionPool leftClickPool,
        boolean shiftLeftClickEnabled,
        long shiftLeftClickCooldownMs,
        CompiledActionPool shiftLeftClickPool
    ) {
        public static final InteractionTriggerSettings DEFAULT = new InteractionTriggerSettings(
            true,
            1200L,
            CompiledActionPool.single("petted"),
            true,
            800L,
            CompiledActionPool.single("shy_dodge"),
            true,
            1000L,
            defaultFeedItems(),
            CompiledActionPool.single("feed_happy"),
            false,
            false,
            1000L,
            CompiledActionPool.single("wave_hello"),
            false,
            1000L,
            CompiledActionPool.single("celebrate")
        );

        public InteractionTriggerSettings(
            boolean pettingEnabled,
            long pettingCooldownMs,
            CompiledActionPool pettedPool,
            boolean nonOwnerEnabled,
            long nonOwnerCooldownMs,
            CompiledActionPool nonOwnerPool,
            boolean feedEnabled,
            long feedCooldownMs,
            EnumSet<Material> feedItems,
            CompiledActionPool feedPool
        ) {
            this(
                pettingEnabled, pettingCooldownMs, pettedPool,
                nonOwnerEnabled, nonOwnerCooldownMs, nonOwnerPool,
                feedEnabled, feedCooldownMs, feedItems, feedPool,
                false, false, 1000L, CompiledActionPool.single("wave_hello"),
                false, 1000L, CompiledActionPool.single("celebrate")
            );
        }

        public static EnumSet<Material> defaultFeedItems() {
            return EnumSet.of(
                Material.SWEET_BERRIES,
                Material.GLOW_BERRIES,
                Material.COOKIE,
                Material.APPLE,
                Material.GOLDEN_APPLE,
                Material.GOLDEN_CARROT,
                Material.CARROT,
                Material.MELON_SLICE,
                Material.COOKED_BEEF,
                Material.COOKED_COD,
                Material.COOKED_SALMON,
                Material.BONE,
                Material.WHEAT,
                Material.SUGAR,
                Material.CAKE
            );
        }
    }

    public record SustainedRule(
        boolean enabled,
        int holdTicks,
        CompiledActionPool pool,
        int cooldownTicks,
        @Nullable Integer priority
    ) {
        public SustainedRule(boolean enabled, int holdTicks, CompiledActionPool pool) {
            this(enabled, holdTicks, pool, 0, null);
        }

        public static SustainedRule of(boolean enabled, int holdTicks, String actionId) {
            return new SustainedRule(enabled, Math.max(1, holdTicks), CompiledActionPool.single(actionId), 0, null);
        }
    }

    public record ImpulseRule(
        boolean enabled,
        int cooldownTicks,
        CompiledActionPool pool,
        @Nullable Integer priority
    ) {
        public ImpulseRule(boolean enabled, int cooldownTicks, CompiledActionPool pool) {
            this(enabled, cooldownTicks, pool, null);
        }

        public static ImpulseRule of(boolean enabled, int cooldownTicks, String actionId) {
            return new ImpulseRule(enabled, Math.max(1, cooldownTicks), CompiledActionPool.single(actionId), null);
        }
    }

    public static final class ReactionTriggerSettings {

        public static final int IMP_HURT = 1;
        public static final int IMP_ATTACK = 1 << 1;
        public static final int IMP_CONSUME = 1 << 2;
        public static final int IMP_JUMP = 1 << 3;
        public static final int IMP_NOD = 1 << 4;
        public static final int IMP_SHAKE = 1 << 5;

        private final boolean enabled;
        private final int enabledSustainedStateMask;
        private final int enabledImpulseMask;

        private final SustainedRule sleep;
        private final SustainedRule glide;
        private final SustainedRule swim;
        private final SustainedRule sprint;
        private final SustainedRule sneak;
        private final SustainedRule ride;

        private final ImpulseRule hurt;
        private final double hurtMinDamage;
        private final ImpulseRule attack;
        private final boolean attackIncludeSwing;
        private final ImpulseRule consume;
        private final ImpulseRule jump;
        private final boolean jumpIgnoreWhileSneaking;
        private final ImpulseRule nod;
        private final float nodMinDeltaDeg;
        private final int nodWindowTicks;
        private final int nodCooldownTicks;
        private final ImpulseRule shake;
        private final float shakeMinDeltaDeg;
        private final int shakeWindowTicks;
        private final int shakeCooldownTicks;

        public ReactionTriggerSettings(
            boolean enabled,
            SustainedRule sleep,
            SustainedRule glide,
            SustainedRule swim,
            SustainedRule sprint,
            SustainedRule sneak,
            SustainedRule ride,
            ImpulseRule hurt,
            double hurtMinDamage,
            ImpulseRule attack,
            boolean attackIncludeSwing,
            ImpulseRule consume,
            ImpulseRule jump,
            boolean jumpIgnoreWhileSneaking,
            ImpulseRule nod,
            float nodMinDeltaDeg,
            int nodWindowTicks,
            int nodCooldownTicks,
            ImpulseRule shake,
            float shakeMinDeltaDeg,
            int shakeWindowTicks,
            int shakeCooldownTicks
        ) {
            this.enabled = enabled;
            this.sleep = sleep;
            this.glide = glide;
            this.swim = swim;
            this.sprint = sprint;
            this.sneak = sneak;
            this.ride = ride;
            this.hurt = hurt;
            this.hurtMinDamage = Math.max(0.0, hurtMinDamage);
            this.attack = attack;
            this.attackIncludeSwing = attackIncludeSwing;
            this.consume = consume;
            this.jump = jump;
            this.jumpIgnoreWhileSneaking = jumpIgnoreWhileSneaking;
            this.nod = nod;
            this.nodMinDeltaDeg = Math.max(3.0f, nodMinDeltaDeg);
            this.nodWindowTicks = Math.max(4, nodWindowTicks);
            this.nodCooldownTicks = Math.max(10, nodCooldownTicks);
            this.shake = shake;
            this.shakeMinDeltaDeg = Math.max(5.0f, shakeMinDeltaDeg);
            this.shakeWindowTicks = Math.max(4, shakeWindowTicks);
            this.shakeCooldownTicks = Math.max(10, shakeCooldownTicks);

            int sMask = 0;
            if (sleep.enabled()) sMask |= OwnerStateBuffer.FLAG_SLEEPING;
            if (glide.enabled()) sMask |= OwnerStateBuffer.FLAG_GLIDING;
            if (swim.enabled()) sMask |= OwnerStateBuffer.FLAG_SWIMMING;
            if (sprint.enabled()) sMask |= OwnerStateBuffer.FLAG_SPRINTING;
            if (sneak.enabled()) sMask |= OwnerStateBuffer.FLAG_SNEAKING;
            if (ride.enabled()) sMask |= OwnerStateBuffer.FLAG_RIDING;
            this.enabledSustainedStateMask = sMask;

            int iMask = 0;
            if (hurt.enabled()) iMask |= IMP_HURT;
            if (attack.enabled()) iMask |= IMP_ATTACK;
            if (consume.enabled()) iMask |= IMP_CONSUME;
            if (jump.enabled()) iMask |= IMP_JUMP;
            if (nod.enabled()) iMask |= IMP_NOD;
            if (shake.enabled()) iMask |= IMP_SHAKE;
            this.enabledImpulseMask = iMask;
        }

        public static ReactionTriggerSettings defaults() {
            return new ReactionTriggerSettings(
                true,
                SustainedRule.of(true, 4, "react_sleep"),
                SustainedRule.of(true, 8, "react_boost"),
                SustainedRule.of(true, 10, "react_boost"),
                SustainedRule.of(true, 14, "react_sprint"),
                SustainedRule.of(true, 12, "react_rest"),
                SustainedRule.of(true, 12, "react_rest"),
                ImpulseRule.of(true, 30, "react_alarm"),
                0.5,
                ImpulseRule.of(true, 30, "react_strike"),
                false,
                ImpulseRule.of(true, 30, "react_beg"),
                ImpulseRule.of(true, 30, "react_hop"),
                true,
                ImpulseRule.of(true, 30, "react_nod"),
                10.0f,
                18,
                50,
                ImpulseRule.of(true, 30, "react_shake"),
                18.0f,
                18,
                50
            );
        }

        public boolean enabled() { return enabled; }
        public int enabledSustainedStateMask() { return enabledSustainedStateMask; }
        public int enabledImpulseMask() { return enabledImpulseMask; }
        public boolean gesturesEnabled() { return (enabledImpulseMask & (IMP_NOD | IMP_SHAKE)) != 0; }

        public SustainedRule sleep() { return sleep; }
        public SustainedRule glide() { return glide; }
        public SustainedRule swim() { return swim; }
        public SustainedRule sprint() { return sprint; }
        public SustainedRule sneak() { return sneak; }
        public SustainedRule ride() { return ride; }

        public ImpulseRule hurt() { return hurt; }
        public double hurtMinDamage() { return hurtMinDamage; }
        public ImpulseRule attack() { return attack; }
        public boolean attackIncludeSwing() { return attackIncludeSwing; }
        public ImpulseRule consume() { return consume; }
        public ImpulseRule jump() { return jump; }
        public boolean jumpIgnoreWhileSneaking() { return jumpIgnoreWhileSneaking; }
        public ImpulseRule nod() { return nod; }
        public float nodMinDeltaDeg() { return nodMinDeltaDeg; }
        public int nodWindowTicks() { return nodWindowTicks; }
        public int nodCooldownTicks() { return nodCooldownTicks; }
        public ImpulseRule shake() { return shake; }
        public float shakeMinDeltaDeg() { return shakeMinDeltaDeg; }
        public int shakeWindowTicks() { return shakeWindowTicks; }
        public int shakeCooldownTicks() { return shakeCooldownTicks; }
    }

    private static ActionTriggerConfig createDefault() {
        return new ActionTriggerConfig(
            1L,
            GlobalSettings.DEFAULT,
            IdleSettings.DEFAULT,
            InteractionTriggerSettings.DEFAULT,
            ReactionTriggerSettings.defaults(),
            Map.of()
        );
    }
}
