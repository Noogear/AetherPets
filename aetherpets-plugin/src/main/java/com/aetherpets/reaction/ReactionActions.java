package com.aetherpets.reaction;

import com.aetherpets.action.ActionRegistryImpl;
import com.aetherpets.action.SpeciesActions;
import com.aetherpets.action.TimelineAction;
import com.aetherpets.api.action.ActionCategory;
import com.aetherpets.api.action.ActionContext;
import com.aetherpets.api.action.PetAction;
import com.aetherpets.appearance.EntityCapabilities;
import com.aetherpets.appearance.TraitLibrary;
import com.aetherpets.packet.MetadataSchemaRegistry;
import com.aetherpets.util.FastTrig;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes;
import com.github.retrooper.packetevents.protocol.sound.Sounds;

/**
 * Semantic owner-reaction actions and species-polymorphic overrides driven by
 * {@link OwnerReactionController}, optimized with primitive render offsets and {@link FastTrig}.
 */
public final class ReactionActions {

    public static final String REACT_REST = "react_rest";
    public static final String REACT_SLEEP = "react_sleep";
    public static final String REACT_BOOST = "react_boost";
    public static final String REACT_ALARM = "react_alarm";
    public static final String REACT_STRIKE = "react_strike";
    public static final String REACT_BEG = "react_beg";
    public static final String REACT_NOD = "react_nod";
    public static final String REACT_SHAKE = "react_shake";
    public static final String REACT_HOP = "react_hop";

    private static final Particle<?> CLOUD_PARTICLE = new Particle<>(ParticleTypes.CLOUD);
    private static final Particle<?> HEART_PARTICLE = new Particle<>(ParticleTypes.HEART);
    private static final Particle<?> CRIT_PARTICLE = new Particle<>(ParticleTypes.CRIT);
    private static final Particle<?> NOTE_PARTICLE = new Particle<>(ParticleTypes.NOTE);

    private ReactionActions() {
    }

    public static void registerAll(ActionRegistryImpl registry) {
        registry.registerMeta(REACT_REST, ActionCategory.REACTION, "响应主人潜行/骑乘：进入休息/坐下姿态", ReactionActions::restGeneric);
        registry.registerMeta(REACT_SLEEP, ActionCategory.REACTION, "响应主人入睡：同步小憩/躺卧/倒挂", ReactionActions::sleepGeneric);
        registry.registerMeta(REACT_BOOST, ActionCategory.REACTION, "响应主人疾跑/滑翔：流线加速/展翼滑行", ReactionActions::boostGeneric);
        registry.registerSpeciesAction(REACT_BOOST, EntityTypes.PLAYER, "boostPlayerElytra", ReactionActions::boostPlayerElytra);
        registry.registerSpeciesAction(REACT_BOOST, EntityTypes.MANNEQUIN, "boostPlayerElytra", ReactionActions::boostPlayerElytra);
        registry.registerSpeciesAction(REACT_BOOST, EntityTypes.BREEZE, "breeze_whirl", SpeciesActions::breezeWhirl);
        registry.registerSpeciesAction(REACT_BOOST, EntityTypes.PHANTOM, "phantom_swoop", SpeciesActions::phantomSwoop);
        registry.registerSpeciesAction(REACT_BOOST, EntityTypes.DOLPHIN, "dolphin_flip", SpeciesActions::dolphinFlip);
        registry.registerSpeciesAction(REACT_BOOST, EntityTypes.NAUTILUS, "nautilus_glide", SpeciesActions::nautilusGlide);
        registry.registerSpeciesAction(REACT_BOOST, EntityTypes.ZOMBIE_NAUTILUS, "nautilus_glide", SpeciesActions::nautilusGlide);

        registry.registerMeta(REACT_ALARM, ActionCategory.REACTION, "响应主人受伤：受惊警戒或触发物种防御本能", ReactionActions::alarmGeneric);
        registry.registerSpeciesAction(REACT_ALARM, EntityTypes.ARMADILLO, "armadillo_roll", SpeciesActions::armadilloRoll);
        registry.registerSpeciesAction(REACT_ALARM, EntityTypes.PUFFERFISH, "puffer_puff", SpeciesActions::pufferPuff);
        registry.registerSpeciesAction(REACT_ALARM, EntityTypes.CREEPER, "creeper_charge", SpeciesActions::creeperCharge);
        registry.registerSpeciesAction(REACT_ALARM, EntityTypes.ENDERMAN, "enderman_stare", SpeciesActions::endermanStare);
        registry.registerSpeciesAction(REACT_ALARM, EntityTypes.CREAKING, "creaking_twitch", SpeciesActions::creakingTwitch);
        registry.registerSpeciesAction(REACT_ALARM, EntityTypes.POLAR_BEAR, "polar_bear_stand", SpeciesActions::polarBearStand);
        registry.registerSpeciesAction(REACT_ALARM, EntityTypes.SQUID, "squid_ink", SpeciesActions::squidInk);
        registry.registerSpeciesAction(REACT_ALARM, EntityTypes.GLOW_SQUID, "squid_ink", SpeciesActions::squidInk);

        registry.registerMeta(REACT_STRIKE, ActionCategory.REACTION, "响应主人挥臂/攻击：协同挥击或物种绝技", ReactionActions::strikeGeneric);
        registry.registerSpeciesAction(REACT_STRIKE, EntityTypes.BREEZE, "breeze_whirl", SpeciesActions::breezeWhirl);
        registry.registerSpeciesAction(REACT_STRIKE, EntityTypes.VEX, "vex_charge", SpeciesActions::vexCharge);
        registry.registerSpeciesAction(REACT_STRIKE, EntityTypes.WARDEN, "warden_roar", SpeciesActions::wardenRoar);
        registry.registerSpeciesAction(REACT_STRIKE, EntityTypes.GOAT, "goat_ram", SpeciesActions::goatRam);
        registry.registerSpeciesAction(REACT_STRIKE, EntityTypes.RAVAGER, "ravager_roar", SpeciesActions::ravagerRoar);
        registry.registerSpeciesAction(REACT_STRIKE, EntityTypes.LLAMA, "llama_spit", SpeciesActions::llamaSpit);
        registry.registerSpeciesAction(REACT_STRIKE, EntityTypes.TRADER_LLAMA, "llama_spit", SpeciesActions::llamaSpit);
        registry.registerSpeciesAction(REACT_STRIKE, EntityTypes.SNOW_GOLEM, "snow_golem_toss", SpeciesActions::snowGolemToss);
        registry.registerSpeciesAction(REACT_STRIKE, EntityTypes.GUARDIAN, "guardian_beam", SpeciesActions::guardianBeam);
        registry.registerSpeciesAction(REACT_STRIKE, EntityTypes.ELDER_GUARDIAN, "guardian_beam", SpeciesActions::guardianBeam);

        registry.registerMeta(REACT_BEG, ActionCategory.REACTION, "响应主人进食：撒娇乞食回应", ReactionActions::begGeneric);
        registry.registerSpeciesAction(REACT_BEG, EntityTypes.WOLF, "wolf_beg", ReactionActions::begWolf);
        registry.registerSpeciesAction(REACT_BEG, EntityTypes.PANDA, "panda_play", SpeciesActions::pandaPlay);
        registry.registerSpeciesAction(REACT_BEG, EntityTypes.CAT, "cat_stretch", SpeciesActions::catStretch);
        registry.registerSpeciesAction(REACT_BEG, EntityTypes.HAPPY_GHAST, "happy_ghast_float", SpeciesActions::happyGhastFloat);
        registry.registerSpeciesAction(REACT_BEG, EntityTypes.PARROT, "parrot_party", SpeciesActions::parrotParty);

        registry.registerMeta(REACT_NOD, ActionCategory.REACTION, "响应主人点头：点头音符赞同或物种起舞", ReactionActions::nodGeneric);
        registry.registerSpeciesAction(REACT_NOD, EntityTypes.ALLAY, "allay_dance", SpeciesActions::allayDance);
        registry.registerSpeciesAction(REACT_NOD, EntityTypes.FROG, "frog_tongue", SpeciesActions::frogTongue);
        registry.registerSpeciesAction(REACT_NOD, EntityTypes.PARROT, "parrot_party", SpeciesActions::parrotParty);
        registry.registerSpeciesAction(REACT_NOD, EntityTypes.COPPER_GOLEM, "copper_golem_spin", SpeciesActions::copperGolemSpin);

        registry.registerMeta(REACT_SHAKE, ActionCategory.REACTION, "响应主人摇头：摇头叹气或物种摆头", ReactionActions::shakeGeneric);
        registry.registerSpeciesAction(REACT_SHAKE, EntityTypes.WOLF, "wolf_shake", SpeciesActions::wolfShake);
        registry.registerSpeciesAction(REACT_SHAKE, EntityTypes.SHULKER, "shulker_peek", SpeciesActions::shulkerPeek);
        registry.registerSpeciesAction(REACT_SHAKE, EntityTypes.STRIDER, "strider_shiver", SpeciesActions::striderShiver);

        registry.registerMeta(REACT_HOP, ActionCategory.REACTION, "响应主人跳跃：同步轻盈欢跳", ReactionActions::hopGeneric);
        registry.registerSpeciesAction(REACT_HOP, EntityTypes.RABBIT, "rabbit_binky", SpeciesActions::rabbitBinky);
        registry.registerSpeciesAction(REACT_HOP, EntityTypes.SLIME, "slime_bounce", SpeciesActions::slimeBounce);
        registry.registerSpeciesAction(REACT_HOP, EntityTypes.MAGMA_CUBE, "slime_bounce", SpeciesActions::slimeBounce);
        registry.registerSpeciesAction(REACT_HOP, EntityTypes.HORSE, "horse_rear", SpeciesActions::horseRear);
        registry.registerSpeciesAction(REACT_HOP, EntityTypes.DONKEY, "horse_rear", SpeciesActions::horseRear);
        registry.registerSpeciesAction(REACT_HOP, EntityTypes.MULE, "horse_rear", SpeciesActions::horseRear);
    }

    public static PetAction restGeneric() {
        return TimelineAction.builder(REACT_REST, ActionCategory.REACTION, 400)
            .at(0, ctx -> ctx.setPose(EntityPose.SITTING))
            .everyTick((ctx, tick) -> {
                ctx.addRenderOffset(0.0, -0.22, 0.0);
                if (EntityCapabilities.supportsCrouchPose(ctx.pet().appearance().entityType())) {
                    ctx.addRotationOffset(0.0f, 8.0f);
                }
            })
            .build();
    }

    public static PetAction sleepGeneric() {
        return TimelineAction.builder(REACT_SLEEP, ActionCategory.REACTION, 400)
            .at(0, ctx -> ctx.setPose(EntityPose.SLEEPING))
            .everyTick((ctx, tick) -> {
                ctx.addRenderOffset(0.0, -0.26 + FastTrig.sin(tick * 0.1) * 0.04, 0.0);
                ctx.addRotationOffset(0.0f, 14.0f);
                if (tick % 20 == 0) {
                    ctx.spawnParticle(CLOUD_PARTICLE, 0.0, 0.25, 0.0, 1, 0.06f);
                }
            })
            .build();
    }

    public static PetAction boostGeneric() {
        return TimelineAction.builder(REACT_BOOST, ActionCategory.REACTION, 400)
            .everyTick((ctx, tick) -> {
                ctx.addRotationOffset(0.0f, -15.0f);
                if (tick % 5 == 0) {
                    ctx.spawnParticle(CLOUD_PARTICLE, 0.0, 0.15, 0.0, 1, 0.08f);
                }
            })
            .build();
    }

    public static PetAction boostPlayerElytra() {
        return TimelineAction.builder(REACT_BOOST, ActionCategory.REACTION, 400)
            .at(0, ctx -> ctx.applyTraitOverlay(TraitLibrary.customRaw(
                MetadataSchemaRegistry.ENTITY_FLAGS,
                EntityDataTypes.BYTE,
                MetadataSchemaRegistry.FLAG_ELYTRA
            )))
            .everyTick((ctx, tick) -> {
                ctx.addRotationOffset(0.0f, -20.0f);
                if (tick % 4 == 0) {
                    ctx.spawnParticle(CLOUD_PARTICLE, 0.0, 0.1, 0.0, 2, 0.1f);
                }
            })
            .build();
    }

    public static PetAction alarmGeneric() {
        return TimelineAction.builder(REACT_ALARM, ActionCategory.REACTION, 24)
            .priority(25)
            .at(0, ctx -> {
                ctx.spawnParticle(CRIT_PARTICLE, 0.0, 0.4, 0.0, 5, 0.25f);
                if (ctx.pet().appearance().supportsArmorStandRig()) {
                    ctx.setArmorStandLimb(ActionContext.Limb.LEFT_ARM, -135f, 0f, -25f);
                    ctx.setArmorStandLimb(ActionContext.Limb.RIGHT_ARM, -135f, 0f, 25f);
                }
            })
            .everyTick((ctx, tick) -> {
                double jitter = ((tick & 1) == 0 ? 1 : -1) * 0.08;
                double hop = FastTrig.sin((tick / 24.0) * Math.PI) * 0.28;
                ctx.addRenderOffset(jitter, hop, jitter);
            })
            .build();
    }

    public static PetAction strikeGeneric() {
        return TimelineAction.builder(REACT_STRIKE, ActionCategory.REACTION, 16)
            .at(0, ctx -> {
                ctx.playEntityAnimation(ActionContext.EntityAnimation.SWING_MAIN_ARM);
                ctx.spawnParticle(CRIT_PARTICLE, 0.0, 0.3, 0.2, 2, 0.12f);
                if (ctx.pet().appearance().supportsArmorStandRig()) {
                    ctx.setArmorStandLimb(ActionContext.Limb.RIGHT_ARM, -110f, 0f, 15f);
                }
            })
            .everyTick((ctx, tick) -> {
                double pulse = FastTrig.sin((tick / 16.0) * Math.PI) * 0.35;
                ctx.addRenderOffset(0.0, 0.08, pulse);
            })
            .build();
    }

    public static PetAction begGeneric() {
        return TimelineAction.builder(REACT_BEG, ActionCategory.REACTION, 30)
            .at(0, ctx -> {
                ctx.spawnParticle(HEART_PARTICLE, 0.0, 0.5, 0.0, 3, 0.22f);
                ctx.playPacketSound(Sounds.BLOCK_NOTE_BLOCK_CHIME, 0.55f, 1.35f);
            })
            .everyTick((ctx, tick) -> {
                double bob = Math.abs(FastTrig.sin(tick * 0.45)) * 0.22;
                ctx.addRenderOffset(0.0, bob, 0.0);
                ctx.addRotationOffset(0.0f, -12.0f);
            })
            .build();
    }

    public static PetAction begWolf() {
        return TimelineAction.builder(REACT_BEG, ActionCategory.REACTION, 36)
            .at(0, ctx -> {
                ctx.applyTraitOverlay(TraitLibrary.customRaw(MetadataSchemaRegistry.WOLF_BEGGING, EntityDataTypes.BOOLEAN, true));
                ctx.spawnParticle(HEART_PARTICLE, 0.0, 0.5, 0.0, 3, 0.2f);
            })
            .everyTick((ctx, tick) -> ctx.addRenderOffset(0.0, Math.abs(FastTrig.sin(tick * 0.4)) * 0.16, 0.0))
            .build();
    }

    public static PetAction nodGeneric() {
        return TimelineAction.builder(REACT_NOD, ActionCategory.REACTION, 20)
            .at(0, ctx -> {
                ctx.spawnParticle(NOTE_PARTICLE, 0.0, 0.65, 0.0, 1, 0.05f);
                ctx.playPacketSound(Sounds.BLOCK_NOTE_BLOCK_CHIME, 0.5f, 1.5f);
            })
            .everyTick((ctx, tick) -> ctx.addRotationOffset(0.0f, (float) (FastTrig.sin(tick * 0.65) * 28.0)))
            .build();
    }

    public static PetAction shakeGeneric() {
        return TimelineAction.builder(REACT_SHAKE, ActionCategory.REACTION, 20)
            .at(0, ctx -> ctx.spawnParticle(CLOUD_PARTICLE, 0.0, 0.4, 0.0, 2, 0.15f))
            .everyTick((ctx, tick) -> ctx.addRotationOffset((float) (FastTrig.sin(tick * 0.7) * 32.0), 0.0f))
            .build();
    }

    public static PetAction hopGeneric() {
        return TimelineAction.builder(REACT_HOP, ActionCategory.REACTION, 14)
            .everyTick((ctx, tick) -> {
                double arc = FastTrig.sin((tick / 14.0) * Math.PI) * 0.38;
                ctx.addRenderOffset(0.0, arc, 0.0);
            })
            .build();
    }
}
