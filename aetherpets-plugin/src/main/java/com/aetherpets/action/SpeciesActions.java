package com.aetherpets.action;

import com.aetherpets.api.action.ActionCategory;
import com.aetherpets.api.action.ActionContext;
import com.aetherpets.api.action.ActionResult;
import com.aetherpets.api.action.PetAction;
import com.aetherpets.api.appearance.ItemSpec;
import com.aetherpets.api.appearance.MetadataTrait;
import com.aetherpets.appearance.EntityCapabilities;
import com.aetherpets.appearance.TraitLibrary;
import com.aetherpets.packet.MetadataSchemaRegistry;
import com.aetherpets.util.FastTrig;
import com.github.retrooper.packetevents.protocol.entity.armadillo.ArmadilloState;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.sniffer.SnifferState;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.sound.Sounds;
import org.bukkit.Material;

/**
 * Unified zero-allocation catalog of all 46 species-signature actions (covering original species
 * actions, LibsDisguises-inspired watcher choreographies, and 1.21.4 to latest 1.21.11+/26.x mobs).
 * All species-specific metadata writes are guarded by target entity type so manual playback on any
 * other entity degrades cleanly without sending invalid packet indices.
 */
public final class SpeciesActions {

    private static final ItemSpec BAMBOO_SNACK = ItemSpec.simple(Material.BAMBOO);
    private static final Particle<?> NOTE_PARTICLE = new Particle<>(ParticleTypes.NOTE);
    private static final Particle<?> HEART_PARTICLE = new Particle<>(ParticleTypes.HEART);
    private static final Particle<?> HAPPY_PARTICLE = new Particle<>(ParticleTypes.HAPPY_VILLAGER);
    private static final Particle<?> NECTAR_PARTICLE = new Particle<>(ParticleTypes.FALLING_NECTAR);
    private static final Particle<?> SPARK_PARTICLE = new Particle<>(ParticleTypes.ELECTRIC_SPARK);
    private static final Particle<?> SONIC_PARTICLE = new Particle<>(ParticleTypes.SONIC_BOOM);
    private static final Particle<?> SPLASH_PARTICLE = new Particle<>(ParticleTypes.SPLASH);
    private static final Particle<?> SNEEZE_PARTICLE = new Particle<>(ParticleTypes.SNEEZE);
    private static final Particle<?> BUBBLE_PARTICLE = new Particle<>(ParticleTypes.BUBBLE);
    private static final Particle<?> GUST_PARTICLE = new Particle<>(ParticleTypes.SMALL_GUST);
    private static final Particle<?> PORTAL_PARTICLE = new Particle<>(ParticleTypes.PORTAL);
    private static final Particle<?> WITCH_PARTICLE = new Particle<>(ParticleTypes.WITCH);
    private static final Particle<?> FLAME_PARTICLE = new Particle<>(ParticleTypes.SMALL_FLAME);
    private static final Particle<?> PALE_LEAF_PARTICLE = new Particle<>(ParticleTypes.PALE_OAK_LEAVES);
    private static final Particle<?> SNOWFLAKE_PARTICLE = new Particle<>(ParticleTypes.SNOWFLAKE);
    private static final Particle<?> SPIT_PARTICLE = new Particle<>(ParticleTypes.SPIT);
    private static final Particle<?> INK_PARTICLE = new Particle<>(ParticleTypes.SQUID_INK);
    private static final Particle<?> GLOW_INK_PARTICLE = new Particle<>(ParticleTypes.GLOW_SQUID_INK);
    private static final Particle<?> ENCHANT_PARTICLE = new Particle<>(ParticleTypes.ENCHANT);

    private static final KeyframeTrack.Frame3f[] CHEER_LEFT_ARM = {
        new KeyframeTrack.Frame3f(0, -10f, 0f, -10f),
        new KeyframeTrack.Frame3f(10, -145f, 0f, -20f),
        new KeyframeTrack.Frame3f(20, -120f, 0f, -35f),
        new KeyframeTrack.Frame3f(30, -145f, 0f, -20f),
        new KeyframeTrack.Frame3f(40, -10f, 0f, -10f)
    };

    private static final KeyframeTrack.Frame3f[] CHEER_RIGHT_ARM = {
        new KeyframeTrack.Frame3f(0, -15f, 0f, 10f),
        new KeyframeTrack.Frame3f(10, -145f, 0f, 20f),
        new KeyframeTrack.Frame3f(20, -120f, 0f, 35f),
        new KeyframeTrack.Frame3f(30, -145f, 0f, 20f),
        new KeyframeTrack.Frame3f(40, -15f, 0f, 10f)
    };

    private SpeciesActions() {
    }

    public static void registerAll(ActionRegistryImpl registry) {
        // Original 11 species actions
        registry.registerMeta("allay_dance", ActionCategory.EMOTE, "悦灵音符起舞", SpeciesActions::allayDance, EntityTypes.ALLAY);
        registry.registerMeta("armadillo_roll", ActionCategory.EMOTE, "犰狳缩壳翻滚", SpeciesActions::armadilloRoll, EntityTypes.ARMADILLO);
        registry.registerMeta("wolf_shake", ActionCategory.EMOTE, "小狼甩干水花", SpeciesActions::wolfShake, EntityTypes.WOLF);
        registry.registerMeta("cat_stretch", ActionCategory.EMOTE, "猫咪伸懒腰呼噜", SpeciesActions::catStretch, EntityTypes.CAT);
        registry.registerMeta("fox_pounce", ActionCategory.EMOTE, "狐狸歪头飞扑", SpeciesActions::foxPounce, EntityTypes.FOX);
        registry.registerMeta("warden_roar", ActionCategory.EMOTE, "监守者音波咆哮", SpeciesActions::wardenRoar, EntityTypes.WARDEN);
        registry.registerMeta("bee_pollinate", ActionCategory.EMOTE, "蜜蜂采蜜滴落花蜜", SpeciesActions::beePollinate, EntityTypes.BEE);
        registry.registerMeta("creeper_charge", ActionCategory.EMOTE, "苦力怕高压充能", SpeciesActions::creeperCharge, EntityTypes.CREEPER);
        registry.registerMeta("sniffer_sniff", ActionCategory.EMOTE, "嗅探兽伏地嗅探", SpeciesActions::snifferSniff, EntityTypes.SNIFFER);
        registry.registerMeta("armor_stand_cheer", ActionCategory.EMOTE, "盔甲架双臂欢呼", ArmorStandCheerAction::new, EntityTypes.ARMOR_STAND);
        registry.registerMeta("display_gyro", ActionCategory.EMOTE, "展示实体陀螺脉动", DisplayGyroAction::new,
            EntityTypes.ITEM_DISPLAY, EntityTypes.BLOCK_DISPLAY, EntityTypes.TEXT_DISPLAY);

        // 15 LibsDisguises-inspired species actions
        registry.registerMeta("panda_play", ActionCategory.EMOTE, "熊猫啃竹打喷嚏翻滚", SpeciesActions::pandaPlay, EntityTypes.PANDA);
        registry.registerMeta("axolotl_play_dead", ActionCategory.EMOTE, "美西螈装死吐泡泡", SpeciesActions::axolotlPlayDead, EntityTypes.AXOLOTL);
        registry.registerMeta("breeze_whirl", ActionCategory.EMOTE, "旋风人吸气旋风爆发", SpeciesActions::breezeWhirl, EntityTypes.BREEZE);
        registry.registerMeta("frog_tongue", ActionCategory.EMOTE, "青蛙鼓噪伸舌捕食", SpeciesActions::frogTongue, EntityTypes.FROG);
        registry.registerMeta("puffer_puff", ActionCategory.EMOTE, "河豚膨胀威慑", SpeciesActions::pufferPuff, EntityTypes.PUFFERFISH);
        registry.registerMeta("shulker_peek", ActionCategory.EMOTE, "潜影贝开壳窥视", SpeciesActions::shulkerPeek, EntityTypes.SHULKER);
        registry.registerMeta("enderman_stare", ActionCategory.EMOTE, "末影人注视尖啸震颤", SpeciesActions::endermanStare, EntityTypes.ENDERMAN);
        registry.registerMeta("iron_golem_flower", ActionCategory.EMOTE, "铁傀儡献出虞美人", SpeciesActions::ironGolemFlower, EntityTypes.IRON_GOLEM);
        registry.registerMeta("evoker_cast", ActionCategory.EMOTE, "唤魔者举手施法", SpeciesActions::evokerCast, EntityTypes.EVOKER, EntityTypes.ILLUSIONER);
        registry.registerMeta("blaze_flare", ActionCategory.EMOTE, "烈焰人燃火炫旋", SpeciesActions::blazeFlare, EntityTypes.BLAZE);
        registry.registerMeta("ghast_charge", ActionCategory.EMOTE, "恶魂蓄力张口警示", SpeciesActions::ghastCharge, EntityTypes.GHAST);
        registry.registerMeta("vex_charge", ActionCategory.EMOTE, "恼鬼亮剑俯冲", SpeciesActions::vexCharge, EntityTypes.VEX);
        registry.registerMeta("piglin_dance", ActionCategory.EMOTE, "猪灵狩猎胜利热舞", SpeciesActions::piglinDance, EntityTypes.PIGLIN);
        registry.registerMeta("camel_rest", ActionCategory.EMOTE, "骆驼跪地休憩", SpeciesActions::camelRest, EntityTypes.CAMEL, EntityTypes.CAMEL_HUSK);
        registry.registerMeta("goat_ram", ActionCategory.EMOTE, "山羊蓄力冲撞", SpeciesActions::goatRam, EntityTypes.GOAT);

        // 20 new 1.21.4..1.21.11+ & vanilla mob family actions
        registry.registerMeta("creaking_twitch", ActionCategory.EMOTE, "嘎枝激活抽搐落叶", SpeciesActions::creakingTwitch, EntityTypes.CREAKING);
        registry.registerMeta("happy_ghast_float", ActionCategory.EMOTE, "开心恶魂舒缓漂浮", SpeciesActions::happyGhastFloat, EntityTypes.HAPPY_GHAST);
        registry.registerMeta("copper_golem_spin", ActionCategory.EMOTE, "铜傀儡齿轮旋舞", SpeciesActions::copperGolemSpin, EntityTypes.COPPER_GOLEM);
        registry.registerMeta("nautilus_glide", ActionCategory.EMOTE, "鹦鹉螺螺旋滑翔", SpeciesActions::nautilusGlide, EntityTypes.NAUTILUS, EntityTypes.ZOMBIE_NAUTILUS);
        registry.registerMeta("bat_hang", ActionCategory.EMOTE, "蝙蝠倒挂栖息", SpeciesActions::batHang, EntityTypes.BAT);
        registry.registerMeta("parrot_party", ActionCategory.EMOTE, "鹦鹉派对摇头舞", SpeciesActions::parrotParty, EntityTypes.PARROT);
        registry.registerMeta("phantom_swoop", ActionCategory.EMOTE, "幻翼高空俯冲", SpeciesActions::phantomSwoop, EntityTypes.PHANTOM);
        registry.registerMeta("dolphin_flip", ActionCategory.EMOTE, "海豚跃水后空翻", SpeciesActions::dolphinFlip, EntityTypes.DOLPHIN);
        registry.registerMeta("slime_bounce", ActionCategory.EMOTE, "史莱姆连跳弹射", SpeciesActions::slimeBounce, EntityTypes.SLIME, EntityTypes.MAGMA_CUBE);
        registry.registerMeta("polar_bear_stand", ActionCategory.EMOTE, "北极熊人立威慑", SpeciesActions::polarBearStand, EntityTypes.POLAR_BEAR);
        registry.registerMeta("strider_shiver", ActionCategory.EMOTE, "炽足兽受寒发抖", SpeciesActions::striderShiver, EntityTypes.STRIDER);
        registry.registerMeta("llama_spit", ActionCategory.EMOTE, "羊驼昂首吐口水", SpeciesActions::llamaSpit, EntityTypes.LLAMA, EntityTypes.TRADER_LLAMA);
        registry.registerMeta("rabbit_binky", ActionCategory.EMOTE, "兔子高跃旋身Binky", SpeciesActions::rabbitBinky, EntityTypes.RABBIT);
        registry.registerMeta("squid_ink", ActionCategory.EMOTE, "鱿鱼喷墨敏捷后撤", SpeciesActions::squidInk, EntityTypes.SQUID, EntityTypes.GLOW_SQUID);
        registry.registerMeta("guardian_beam", ActionCategory.EMOTE, "守卫者射线充能", SpeciesActions::guardianBeam, EntityTypes.GUARDIAN, EntityTypes.ELDER_GUARDIAN);
        registry.registerMeta("ravager_roar", ActionCategory.EMOTE, "劫掠兽重装冲吼", SpeciesActions::ravagerRoar, EntityTypes.RAVAGER);
        registry.registerMeta("horse_rear", ActionCategory.EMOTE, "骏马扬蹄长嘶", SpeciesActions::horseRear,
            EntityTypes.HORSE, EntityTypes.DONKEY, EntityTypes.MULE, EntityTypes.SKELETON_HORSE, EntityTypes.ZOMBIE_HORSE);
        registry.registerMeta("snow_golem_toss", ActionCategory.EMOTE, "雪傀儡抛洒雪花", SpeciesActions::snowGolemToss, EntityTypes.SNOW_GOLEM);
        registry.registerMeta("sheep_graze", ActionCategory.EMOTE, "绵羊低头啃草", SpeciesActions::sheepGraze, EntityTypes.SHEEP);
        registry.registerMeta("dragon_flap", ActionCategory.EMOTE, "龙翼/凋灵振翅升腾", SpeciesActions::dragonFlap, EntityTypes.ENDER_DRAGON, EntityTypes.WITHER);

        // Semantic "special" routes across virtually all Minecraft entities
        registry.registerMeta("special", ActionCategory.EMOTE, "触发当前生物招牌专属动作", GeneralActions::celebrate);
        registry.registerSpeciesAction("special", EntityTypes.ALLAY, "allay_dance", SpeciesActions::allayDance);
        registry.registerSpeciesAction("special", EntityTypes.ARMADILLO, "armadillo_roll", SpeciesActions::armadilloRoll);
        registry.registerSpeciesAction("special", EntityTypes.WOLF, "wolf_shake", SpeciesActions::wolfShake);
        registry.registerSpeciesAction("special", EntityTypes.CAT, "cat_stretch", SpeciesActions::catStretch);
        registry.registerSpeciesAction("special", EntityTypes.FOX, "fox_pounce", SpeciesActions::foxPounce);
        registry.registerSpeciesAction("special", EntityTypes.WARDEN, "warden_roar", SpeciesActions::wardenRoar);
        registry.registerSpeciesAction("special", EntityTypes.BEE, "bee_pollinate", SpeciesActions::beePollinate);
        registry.registerSpeciesAction("special", EntityTypes.CREEPER, "creeper_charge", SpeciesActions::creeperCharge);
        registry.registerSpeciesAction("special", EntityTypes.SNIFFER, "sniffer_sniff", SpeciesActions::snifferSniff);
        registry.registerSpeciesAction("special", EntityTypes.ARMOR_STAND, "armor_stand_cheer", ArmorStandCheerAction::new);
        registry.registerSpeciesAction("special", EntityTypes.ITEM_DISPLAY, "display_gyro", DisplayGyroAction::new);
        registry.registerSpeciesAction("special", EntityTypes.BLOCK_DISPLAY, "display_gyro", DisplayGyroAction::new);
        registry.registerSpeciesAction("special", EntityTypes.TEXT_DISPLAY, "display_gyro", DisplayGyroAction::new);
        registry.registerSpeciesAction("special", EntityTypes.PLAYER, "wave_hello", GeneralActions::waveHello);
        registry.registerSpeciesAction("special", EntityTypes.MANNEQUIN, "wave_hello", GeneralActions::waveHello);
        registry.registerSpeciesAction("special", EntityTypes.PARCHED, "wave_hello", GeneralActions::waveHello);

        registry.registerSpeciesAction("special", EntityTypes.PANDA, "panda_play", SpeciesActions::pandaPlay);
        registry.registerSpeciesAction("special", EntityTypes.AXOLOTL, "axolotl_play_dead", SpeciesActions::axolotlPlayDead);
        registry.registerSpeciesAction("special", EntityTypes.BREEZE, "breeze_whirl", SpeciesActions::breezeWhirl);
        registry.registerSpeciesAction("special", EntityTypes.FROG, "frog_tongue", SpeciesActions::frogTongue);
        registry.registerSpeciesAction("special", EntityTypes.PUFFERFISH, "puffer_puff", SpeciesActions::pufferPuff);
        registry.registerSpeciesAction("special", EntityTypes.SHULKER, "shulker_peek", SpeciesActions::shulkerPeek);
        registry.registerSpeciesAction("special", EntityTypes.ENDERMAN, "enderman_stare", SpeciesActions::endermanStare);
        registry.registerSpeciesAction("special", EntityTypes.IRON_GOLEM, "iron_golem_flower", SpeciesActions::ironGolemFlower);
        registry.registerSpeciesAction("special", EntityTypes.EVOKER, "evoker_cast", SpeciesActions::evokerCast);
        registry.registerSpeciesAction("special", EntityTypes.ILLUSIONER, "evoker_cast", SpeciesActions::evokerCast);
        registry.registerSpeciesAction("special", EntityTypes.BLAZE, "blaze_flare", SpeciesActions::blazeFlare);
        registry.registerSpeciesAction("special", EntityTypes.GHAST, "ghast_charge", SpeciesActions::ghastCharge);
        registry.registerSpeciesAction("special", EntityTypes.VEX, "vex_charge", SpeciesActions::vexCharge);
        registry.registerSpeciesAction("special", EntityTypes.PIGLIN, "piglin_dance", SpeciesActions::piglinDance);
        registry.registerSpeciesAction("special", EntityTypes.CAMEL, "camel_rest", SpeciesActions::camelRest);
        registry.registerSpeciesAction("special", EntityTypes.CAMEL_HUSK, "camel_rest", SpeciesActions::camelRest);
        registry.registerSpeciesAction("special", EntityTypes.GOAT, "goat_ram", SpeciesActions::goatRam);

        registry.registerSpeciesAction("special", EntityTypes.CREAKING, "creaking_twitch", SpeciesActions::creakingTwitch);
        registry.registerSpeciesAction("special", EntityTypes.HAPPY_GHAST, "happy_ghast_float", SpeciesActions::happyGhastFloat);
        registry.registerSpeciesAction("special", EntityTypes.COPPER_GOLEM, "copper_golem_spin", SpeciesActions::copperGolemSpin);
        registry.registerSpeciesAction("special", EntityTypes.NAUTILUS, "nautilus_glide", SpeciesActions::nautilusGlide);
        registry.registerSpeciesAction("special", EntityTypes.ZOMBIE_NAUTILUS, "nautilus_glide", SpeciesActions::nautilusGlide);
        registry.registerSpeciesAction("special", EntityTypes.BAT, "bat_hang", SpeciesActions::batHang);
        registry.registerSpeciesAction("special", EntityTypes.PARROT, "parrot_party", SpeciesActions::parrotParty);
        registry.registerSpeciesAction("special", EntityTypes.PHANTOM, "phantom_swoop", SpeciesActions::phantomSwoop);
        registry.registerSpeciesAction("special", EntityTypes.DOLPHIN, "dolphin_flip", SpeciesActions::dolphinFlip);
        registry.registerSpeciesAction("special", EntityTypes.SLIME, "slime_bounce", SpeciesActions::slimeBounce);
        registry.registerSpeciesAction("special", EntityTypes.MAGMA_CUBE, "slime_bounce", SpeciesActions::slimeBounce);
        registry.registerSpeciesAction("special", EntityTypes.POLAR_BEAR, "polar_bear_stand", SpeciesActions::polarBearStand);
        registry.registerSpeciesAction("special", EntityTypes.STRIDER, "strider_shiver", SpeciesActions::striderShiver);
        registry.registerSpeciesAction("special", EntityTypes.LLAMA, "llama_spit", SpeciesActions::llamaSpit);
        registry.registerSpeciesAction("special", EntityTypes.TRADER_LLAMA, "llama_spit", SpeciesActions::llamaSpit);
        registry.registerSpeciesAction("special", EntityTypes.RABBIT, "rabbit_binky", SpeciesActions::rabbitBinky);
        registry.registerSpeciesAction("special", EntityTypes.SQUID, "squid_ink", SpeciesActions::squidInk);
        registry.registerSpeciesAction("special", EntityTypes.GLOW_SQUID, "squid_ink", SpeciesActions::squidInk);
        registry.registerSpeciesAction("special", EntityTypes.GUARDIAN, "guardian_beam", SpeciesActions::guardianBeam);
        registry.registerSpeciesAction("special", EntityTypes.ELDER_GUARDIAN, "guardian_beam", SpeciesActions::guardianBeam);
        registry.registerSpeciesAction("special", EntityTypes.RAVAGER, "ravager_roar", SpeciesActions::ravagerRoar);
        registry.registerSpeciesAction("special", EntityTypes.HORSE, "horse_rear", SpeciesActions::horseRear);
        registry.registerSpeciesAction("special", EntityTypes.DONKEY, "horse_rear", SpeciesActions::horseRear);
        registry.registerSpeciesAction("special", EntityTypes.MULE, "horse_rear", SpeciesActions::horseRear);
        registry.registerSpeciesAction("special", EntityTypes.SKELETON_HORSE, "horse_rear", SpeciesActions::horseRear);
        registry.registerSpeciesAction("special", EntityTypes.ZOMBIE_HORSE, "horse_rear", SpeciesActions::horseRear);
        registry.registerSpeciesAction("special", EntityTypes.SNOW_GOLEM, "snow_golem_toss", SpeciesActions::snowGolemToss);
        registry.registerSpeciesAction("special", EntityTypes.SHEEP, "sheep_graze", SpeciesActions::sheepGraze);
        registry.registerSpeciesAction("special", EntityTypes.ENDER_DRAGON, "dragon_flap", SpeciesActions::dragonFlap);
        registry.registerSpeciesAction("special", EntityTypes.WITHER, "dragon_flap", SpeciesActions::dragonFlap);
    }

    private static void applyIfType(ActionContext ctx, MetadataTrait trait, EntityType... allowed) {
        EntityType actual = ctx.pet().appearance().entityType();
        for (EntityType type : allowed) {
            if (actual.equals(type)) {
                ctx.applyTraitOverlay(trait);
                return;
            }
        }
    }

    private static void statusIfType(ActionContext ctx, int status, EntityType... allowed) {
        EntityType actual = ctx.pet().appearance().entityType();
        for (EntityType type : allowed) {
            if (actual.equals(type)) {
                ctx.playEntityStatus(status);
                return;
            }
        }
    }

    public static PetAction allayDance() {
        MetadataTrait trait = TraitLibrary.customRaw(MetadataSchemaRegistry.ALLAY_DANCING, EntityDataTypes.BOOLEAN, true);
        return TimelineAction.builder("allay_dance", ActionCategory.EMOTE, 80)
            .at(0, ctx -> {
                applyIfType(ctx, trait, EntityTypes.ALLAY);
                ctx.playPacketSound(Sounds.ENTITY_ALLAY_AMBIENT_WITH_ITEM, 0.7f, 1.2f);
            })
            .everyTick((ctx, tick) -> {
                double sway = FastTrig.sin(tick * 0.35) * 0.2;
                ctx.addRenderOffset(sway, Math.abs(sway) * 0.5, 0.0);
                if (tick % 8 == 0) {
                    ctx.spawnParticle(NOTE_PARTICLE, 0.0, 0.5, 0.0, 1, 0.3f);
                }
            })
            .build();
    }

    public static PetAction armadilloRoll() {
        MetadataTrait rolling = TraitLibrary.custom("armadillo_rolling", w -> w.setArmadilloState(ArmadilloState.ROLLING.name()));
        MetadataTrait scared = TraitLibrary.custom("armadillo_scared", w -> w.setArmadilloState(ArmadilloState.SCARED.name()));
        MetadataTrait unrolling = TraitLibrary.custom("armadillo_unrolling", w -> w.setArmadilloState(ArmadilloState.UNROLLING.name()));
        return TimelineAction.builder("armadillo_roll", ActionCategory.EMOTE, 70)
            .at(0, ctx -> {
                applyIfType(ctx, rolling, EntityTypes.ARMADILLO);
                ctx.playPacketSound(Sounds.ENTITY_ARMADILLO_ROLL, 0.7f, 1.1f);
            })
            .at(15, ctx -> applyIfType(ctx, scared, EntityTypes.ARMADILLO))
            .at(55, ctx -> {
                applyIfType(ctx, unrolling, EntityTypes.ARMADILLO);
                ctx.playPacketSound(Sounds.ENTITY_ARMADILLO_UNROLL_START, 0.65f, 1.1f);
            })
            .everyTick((ctx, tick) -> {
                if (tick >= 15 && tick < 55) {
                    ctx.addRenderOffset(0.0, -0.15, 0.0);
                }
            })
            .build();
    }

    public static PetAction wolfShake() {
        return TimelineAction.builder("wolf_shake", ActionCategory.EMOTE, 28)
            .at(0, ctx -> {
                statusIfType(ctx, MetadataSchemaRegistry.STATUS_WOLF_SHAKE, EntityTypes.WOLF);
                ctx.playPacketSound(Sounds.ENTITY_WOLF_SHAKE, 0.8f, 1.15f);
            })
            .everyTick((ctx, tick) -> {
                ctx.addRotationOffset((float) (FastTrig.sin(tick * 0.9) * 20.0), 0.0f);
                if (tick % 4 == 0) {
                    ctx.spawnParticle(SPLASH_PARTICLE, 0.0, 0.25, 0.0, 3, 0.25f);
                }
            })
            .build();
    }

    public static PetAction catStretch() {
        MetadataTrait trait = TraitLibrary.custom("cat_stretch", w -> {
            w.setCustomRaw(MetadataSchemaRegistry.CAT_LYING, EntityDataTypes.BOOLEAN, true);
            w.setCustomRaw(MetadataSchemaRegistry.CAT_RELAXED, EntityDataTypes.BOOLEAN, true);
        });
        return TimelineAction.builder("cat_stretch", ActionCategory.EMOTE, 60)
            .at(0, ctx -> {
                applyIfType(ctx, trait, EntityTypes.CAT);
                ctx.playPacketSound(Sounds.ENTITY_CAT_PURR, 0.85f, 1.1f);
                ctx.spawnParticle(HEART_PARTICLE, 0.0, 0.3, 0.0, 2, 0.2f);
            })
            .everyTick((ctx, tick) -> ctx.addRenderOffset(0.0, -0.18, 0.0))
            .build();
    }

    public static PetAction foxPounce() {
        MetadataTrait interested = TraitLibrary.customRaw(MetadataSchemaRegistry.FOX_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.FOX_INTERESTED);
        MetadataTrait pouncing = TraitLibrary.customRaw(MetadataSchemaRegistry.FOX_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.FOX_POUNCING);
        return TimelineAction.builder("fox_pounce", ActionCategory.EMOTE, 36)
            .at(0, ctx -> applyIfType(ctx, interested, EntityTypes.FOX))
            .at(15, ctx -> applyIfType(ctx, pouncing, EntityTypes.FOX))
            .everyTick((ctx, tick) -> {
                if (tick < 15) {
                    ctx.addRenderOffset(0.0, -0.1, 0.0);
                } else {
                    double p = (tick - 15) / 21.0;
                    ctx.addRenderOffset(0.0, FastTrig.sin(p * Math.PI) * 0.7, 0.0);
                }
            })
            .build();
    }

    public static PetAction wardenRoar() {
        return TimelineAction.builder("warden_roar", ActionCategory.EMOTE, 45)
            .at(0, ctx -> {
                ctx.setPose(EntityPose.ROARING);
                statusIfType(ctx, MetadataSchemaRegistry.STATUS_WARDEN_SONIC, EntityTypes.WARDEN);
                ctx.playPacketSound(Sounds.ENTITY_WARDEN_ROAR, 0.6f, 1.35f);
            })
            .at(15, ctx -> ctx.spawnParticle(SONIC_PARTICLE, 0.0, 0.35, 0.0, 1, 0.0f))
            .build();
    }

    public static PetAction beePollinate() {
        MetadataTrait trait = TraitLibrary.customRaw(MetadataSchemaRegistry.BEE_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.BEE_HAS_NECTAR);
        return TimelineAction.builder("bee_pollinate", ActionCategory.EMOTE, 60)
            .at(0, ctx -> applyIfType(ctx, trait, EntityTypes.BEE))
            .everyTick((ctx, tick) -> {
                if (tick % 6 == 0) {
                    ctx.spawnParticle(NECTAR_PARTICLE, 0.0, 0.05, 0.0, 1, 0.15f);
                }
            })
            .build();
    }

    public static PetAction creeperCharge() {
        MetadataTrait trait = TraitLibrary.customRaw(MetadataSchemaRegistry.CREEPER_CHARGED, EntityDataTypes.BOOLEAN, true);
        return TimelineAction.builder("creeper_charge", ActionCategory.EMOTE, 60)
            .at(0, ctx -> applyIfType(ctx, trait, EntityTypes.CREEPER))
            .everyTick((ctx, tick) -> {
                if (tick % 5 == 0) {
                    ctx.spawnParticle(SPARK_PARTICLE, 0.0, 0.3, 0.0, 1, 0.2f);
                }
            })
            .build();
    }

    public static PetAction snifferSniff() {
        MetadataTrait trait = TraitLibrary.customRaw(MetadataSchemaRegistry.SNIFFER_STATE, EntityDataTypes.SNIFFER_STATE, SnifferState.SNIFFING);
        return TimelineAction.builder("sniffer_sniff", ActionCategory.EMOTE, 60)
            .at(0, ctx -> {
                ctx.setPose(EntityPose.SNIFFING);
                applyIfType(ctx, trait, EntityTypes.SNIFFER);
                ctx.playPacketSound(Sounds.ENTITY_SNIFFER_SNIFFING, 0.7f, 1.15f);
            })
            .build();
    }

    public static PetAction armorStandCheer() {
        return new ArmorStandCheerAction();
    }

    public static PetAction displayGyro() {
        return new DisplayGyroAction();
    }

    public static PetAction pandaPlay() {
        MetadataTrait sitting = TraitLibrary.customRaw(MetadataSchemaRegistry.PANDA_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.PANDA_SITTING);
        MetadataTrait rolling = TraitLibrary.customRaw(MetadataSchemaRegistry.PANDA_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.PANDA_ROLLING);
        MetadataTrait onBack = TraitLibrary.customRaw(MetadataSchemaRegistry.PANDA_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.PANDA_ON_BACK);
        return TimelineAction.builder("panda_play", ActionCategory.EMOTE, 50)
            .at(0, ctx -> {
                applyIfType(ctx, sitting, EntityTypes.PANDA);
                if (EntityCapabilities.supportsHandItem(ctx.pet().appearance().entityType())) {
                    ctx.setEquipmentOverlay(EquipmentSlot.MAIN_HAND, BAMBOO_SNACK);
                }
                ctx.playPacketSound(Sounds.ENTITY_PANDA_EAT, 0.7f, 1.0f);
            })
            .at(22, ctx -> {
                ctx.playPacketSound(Sounds.ENTITY_PANDA_PRE_SNEEZE, 0.7f, 1.1f);
                applyIfType(ctx, rolling, EntityTypes.PANDA);
            })
            .at(34, ctx -> {
                ctx.playPacketSound(Sounds.ENTITY_PANDA_SNEEZE, 0.8f, 1.0f);
                ctx.spawnParticle(SNEEZE_PARTICLE, 0.0, 0.5, 0.2, 6, 0.2f);
                applyIfType(ctx, onBack, EntityTypes.PANDA);
            })
            .everyTick((ctx, tick) -> {
                if (tick >= 22 && tick < 34) {
                    ctx.addRotationOffset(0.0f, (tick - 22) * 30.0f);
                } else {
                    ctx.addRenderOffset(0.0, -0.15, 0.0);
                }
            })
            .build();
    }

    public static PetAction axolotlPlayDead() {
        MetadataTrait trait = TraitLibrary.customRaw(MetadataSchemaRegistry.AXOLOTL_PLAYING_DEAD, EntityDataTypes.BOOLEAN, true);
        return TimelineAction.builder("axolotl_play_dead", ActionCategory.EMOTE, 45)
            .at(0, ctx -> {
                applyIfType(ctx, trait, EntityTypes.AXOLOTL);
                ctx.playPacketSound(Sounds.ENTITY_AXOLOTL_IDLE_WATER, 0.65f, 1.2f);
                ctx.spawnParticle(BUBBLE_PARTICLE, 0.0, 0.2, 0.0, 6, 0.25f);
            })
            .at(35, ctx -> ctx.spawnParticle(HEART_PARTICLE, 0.0, 0.4, 0.0, 2, 0.15f))
            .everyTick((ctx, tick) -> ctx.addRenderOffset(0.0, -0.18, 0.0))
            .build();
    }

    public static PetAction breezeWhirl() {
        return TimelineAction.builder("breeze_whirl", ActionCategory.EMOTE, 40)
            .at(0, ctx -> {
                ctx.setPose(EntityPose.INHALING);
                ctx.playPacketSound(Sounds.ENTITY_BREEZE_INHALE, 0.7f, 1.1f);
            })
            .at(16, ctx -> {
                ctx.setPose(EntityPose.SHOOTING);
                ctx.playPacketSound(Sounds.ENTITY_BREEZE_WIND_BURST, 0.7f, 1.2f);
                ctx.spawnParticle(GUST_PARTICLE, 0.0, 0.4, 0.0, 5, 0.3f);
            })
            .everyTick((ctx, tick) -> {
                double angle = tick * 0.45;
                ctx.addRotationOffset(tick * 24.0f, 0.0f);
                ctx.addRenderOffset(FastTrig.cos(angle) * 0.22, 0.15, FastTrig.sin(angle) * 0.22);
            })
            .build();
    }

    public static PetAction frogTongue() {
        return TimelineAction.builder("frog_tongue", ActionCategory.EMOTE, 34)
            .at(0, ctx -> {
                ctx.setPose(EntityPose.CROAKING);
                ctx.playPacketSound(Sounds.ENTITY_FROG_AMBIENT, 0.7f, 1.1f);
            })
            .at(14, ctx -> {
                ctx.setPose(EntityPose.USING_TONGUE);
                ctx.playPacketSound(Sounds.ENTITY_FROG_TONGUE, 0.75f, 1.0f);
                ctx.spawnParticle(SPLASH_PARTICLE, 0.0, 0.2, 0.25, 2, 0.1f);
            })
            .everyTick((ctx, tick) -> {
                if (tick >= 14 && tick <= 24) {
                    ctx.addRenderOffset(0.0, 0.08, 0.2);
                }
            })
            .build();
    }

    public static PetAction pufferPuff() {
        MetadataTrait puff1 = TraitLibrary.customRaw(MetadataSchemaRegistry.PUFFERFISH_STATE, EntityDataTypes.INT, 1);
        MetadataTrait puff2 = TraitLibrary.customRaw(MetadataSchemaRegistry.PUFFERFISH_STATE, EntityDataTypes.INT, 2);
        return TimelineAction.builder("puffer_puff", ActionCategory.EMOTE, 55)
            .at(0, ctx -> {
                applyIfType(ctx, puff1, EntityTypes.PUFFERFISH);
                ctx.playPacketSound(Sounds.ENTITY_PUFFER_FISH_BLOW_UP, 0.75f, 1.1f);
            })
            .at(12, ctx -> applyIfType(ctx, puff2, EntityTypes.PUFFERFISH))
            .at(42, ctx -> {
                applyIfType(ctx, puff1, EntityTypes.PUFFERFISH);
                ctx.playPacketSound(Sounds.ENTITY_PUFFER_FISH_BLOW_OUT, 0.65f, 1.0f);
            })
            .everyTick((ctx, tick) -> {
                double rise = FastTrig.sin((tick / 55.0) * Math.PI) * 0.22;
                ctx.addRenderOffset(0.0, rise, 0.0);
            })
            .build();
    }

    public static PetAction shulkerPeek() {
        MetadataTrait open = TraitLibrary.customRaw(MetadataSchemaRegistry.SHULKER_PEEK, EntityDataTypes.BYTE, (byte) 55);
        MetadataTrait closed = TraitLibrary.customRaw(MetadataSchemaRegistry.SHULKER_PEEK, EntityDataTypes.BYTE, (byte) 0);
        return TimelineAction.builder("shulker_peek", ActionCategory.EMOTE, 44)
            .at(0, ctx -> {
                applyIfType(ctx, open, EntityTypes.SHULKER);
                ctx.playPacketSound(Sounds.ENTITY_SHULKER_OPEN, 0.7f, 1.2f);
            })
            .at(32, ctx -> {
                applyIfType(ctx, closed, EntityTypes.SHULKER);
                ctx.playPacketSound(Sounds.ENTITY_SHULKER_CLOSE, 0.7f, 1.2f);
            })
            .everyTick((ctx, tick) -> ctx.addRotationOffset((float) (FastTrig.sin(tick * 0.22) * 35.0), 0.0f))
            .build();
    }

    public static PetAction endermanStare() {
        MetadataTrait trait = TraitLibrary.custom("enderman_stare", w -> {
            w.setCustomRaw(MetadataSchemaRegistry.ENDERMAN_SCREAMING, EntityDataTypes.BOOLEAN, true);
            w.setCustomRaw(MetadataSchemaRegistry.ENDERMAN_STARED_AT, EntityDataTypes.BOOLEAN, true);
        });
        return TimelineAction.builder("enderman_stare", ActionCategory.EMOTE, 36)
            .at(0, ctx -> {
                applyIfType(ctx, trait, EntityTypes.ENDERMAN);
                ctx.playPacketSound(Sounds.ENTITY_ENDERMAN_STARE, 0.55f, 1.35f);
                ctx.spawnParticle(PORTAL_PARTICLE, 0.0, 0.5, 0.0, 10, 0.35f);
            })
            .everyTick((ctx, tick) -> {
                double jitter = ((tick & 1) == 0 ? 1 : -1) * 0.05;
                ctx.addRenderOffset(jitter, 0.0, -jitter);
            })
            .build();
    }

    public static PetAction ironGolemFlower() {
        return TimelineAction.builder("iron_golem_flower", ActionCategory.EMOTE, 48)
            .at(0, ctx -> {
                statusIfType(ctx, MetadataSchemaRegistry.STATUS_IRON_GOLEM_OFFER_FLOWER, EntityTypes.IRON_GOLEM);
                ctx.playPacketSound(Sounds.ENTITY_IRON_GOLEM_ATTACK, 0.45f, 1.4f);
                ctx.spawnParticle(HEART_PARTICLE, 0.0, 0.6, 0.0, 3, 0.2f);
            })
            .everyTick((ctx, tick) -> ctx.addRotationOffset(0.0f, -8.0f))
            .build();
    }

    public static PetAction evokerCast() {
        MetadataTrait trait = TraitLibrary.customRaw(MetadataSchemaRegistry.SPELLCASTER_SPELL, EntityDataTypes.BYTE, (byte) 1);
        return TimelineAction.builder("evoker_cast", ActionCategory.EMOTE, 44)
            .at(0, ctx -> {
                applyIfType(ctx, trait, EntityTypes.EVOKER, EntityTypes.ILLUSIONER);
                ctx.playPacketSound(Sounds.ENTITY_EVOKER_PREPARE_ATTACK, 0.65f, 1.2f);
            })
            .everyTick((ctx, tick) -> {
                double rise = FastTrig.sin((tick / 44.0) * Math.PI) * 0.3;
                ctx.addRenderOffset(0.0, rise, 0.0);
                if (tick % 4 == 0) {
                    ctx.spawnParticle(WITCH_PARTICLE, 0.0, 0.45, 0.0, 4, 0.3f);
                }
            })
            .build();
    }

    public static PetAction blazeFlare() {
        MetadataTrait trait = TraitLibrary.customRaw(MetadataSchemaRegistry.BLAZE_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.BLAZE_ON_FIRE);
        return TimelineAction.builder("blaze_flare", ActionCategory.EMOTE, 36)
            .at(0, ctx -> {
                applyIfType(ctx, trait, EntityTypes.BLAZE);
                ctx.playPacketSound(Sounds.ENTITY_BLAZE_BURN, 0.65f, 1.15f);
            })
            .everyTick((ctx, tick) -> {
                ctx.addRotationOffset(tick * 20.0f, 0.0f);
                if (tick % 3 == 0) {
                    ctx.spawnParticle(FLAME_PARTICLE, 0.0, 0.35, 0.0, 3, 0.28f);
                }
            })
            .build();
    }

    public static PetAction ghastCharge() {
        MetadataTrait trait = TraitLibrary.customRaw(MetadataSchemaRegistry.GHAST_CHARGING, EntityDataTypes.BOOLEAN, true);
        return TimelineAction.builder("ghast_charge", ActionCategory.EMOTE, 36)
            .at(0, ctx -> {
                applyIfType(ctx, trait, EntityTypes.GHAST);
                ctx.playPacketSound(Sounds.ENTITY_GHAST_WARN, 0.55f, 1.3f);
            })
            .everyTick((ctx, tick) -> ctx.addRotationOffset(0.0f, -15.0f))
            .build();
    }

    public static PetAction vexCharge() {
        MetadataTrait trait = TraitLibrary.customRaw(MetadataSchemaRegistry.VEX_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.VEX_CHARGING);
        return TimelineAction.builder("vex_charge", ActionCategory.EMOTE, 32)
            .at(0, ctx -> {
                applyIfType(ctx, trait, EntityTypes.VEX);
                ctx.playPacketSound(Sounds.ENTITY_VEX_CHARGE, 0.7f, 1.15f);
                ctx.playEntityAnimation(ActionContext.EntityAnimation.SWING_MAIN_ARM);
            })
            .everyTick((ctx, tick) -> {
                double lunge = FastTrig.sin((tick / 32.0) * Math.PI) * 0.45;
                ctx.addRenderOffset(0.0, 0.1, lunge);
            })
            .build();
    }

    public static PetAction piglinDance() {
        MetadataTrait trait = TraitLibrary.customRaw(MetadataSchemaRegistry.PIGLIN_DANCING, EntityDataTypes.BOOLEAN, true);
        return TimelineAction.builder("piglin_dance", ActionCategory.EMOTE, 50)
            .at(0, ctx -> {
                applyIfType(ctx, trait, EntityTypes.PIGLIN);
                ctx.playPacketSound(Sounds.ENTITY_PIGLIN_CELEBRATE, 0.7f, 1.2f);
            })
            .everyTick((ctx, tick) -> {
                ctx.addRenderOffset(FastTrig.sin(tick * 0.5) * 0.15, Math.abs(FastTrig.sin(tick * 0.4)) * 0.18, 0.0);
                if (tick % 8 == 0) {
                    ctx.spawnParticle(NOTE_PARTICLE, 0.0, 0.7, 0.0, 1, 0.1f);
                }
            })
            .build();
    }

    public static PetAction camelRest() {
        return TimelineAction.builder("camel_rest", ActionCategory.EMOTE, 48)
            .at(0, ctx -> {
                ctx.setPose(EntityPose.SITTING);
                ctx.playPacketSound(Sounds.ENTITY_CAMEL_SIT, 0.7f, 1.1f);
            })
            .at(44, ctx -> ctx.playPacketSound(Sounds.ENTITY_CAMEL_STAND, 0.65f, 1.1f))
            .everyTick((ctx, tick) -> ctx.addRenderOffset(0.0, -0.22, 0.0))
            .build();
    }

    public static PetAction goatRam() {
        return TimelineAction.builder("goat_ram", ActionCategory.EMOTE, 34)
            .at(0, ctx -> {
                ctx.setPose(EntityPose.LONG_JUMPING);
                ctx.playPacketSound(Sounds.ENTITY_GOAT_PREPARE_RAM, 0.7f, 1.15f);
            })
            .everyTick((ctx, tick) -> {
                if (tick < 16) {
                    ctx.addRenderOffset(0.0, 0.0, -0.15);
                    ctx.addRotationOffset(0.0f, 12.0f);
                } else {
                    double rush = FastTrig.sin(((tick - 16) / 18.0) * Math.PI) * 0.75;
                    ctx.addRenderOffset(0.0, 0.15, rush);
                }
            })
            .build();
    }

    public static PetAction creakingTwitch() {
        MetadataTrait trait = TraitLibrary.customRaw(MetadataSchemaRegistry.CREAKING_IS_ACTIVE, EntityDataTypes.BOOLEAN, true);
        return TimelineAction.builder("creaking_twitch", ActionCategory.EMOTE, 40)
            .at(0, ctx -> {
                applyIfType(ctx, trait, EntityTypes.CREAKING);
                ctx.playPacketSound(Sounds.ENTITY_CREAKING_ACTIVATE, 0.65f, 1.2f);
                ctx.spawnParticle(PALE_LEAF_PARTICLE, 0.0, 0.45, 0.0, 5, 0.3f);
            })
            .everyTick((ctx, tick) -> {
                if (tick % 6 < 2) {
                    ctx.addRotationOffset(tick % 12 < 6 ? 18.0f : -18.0f, 6.0f);
                }
            })
            .build();
    }

    public static PetAction happyGhastFloat() {
        return TimelineAction.builder("happy_ghast_float", ActionCategory.EMOTE, 50)
            .at(0, ctx -> {
                ctx.playPacketSound(Sounds.ENTITY_HAPPY_GHAST_AMBIENT, 0.65f, 1.1f);
                ctx.spawnParticle(HEART_PARTICLE, 0.0, 0.6, 0.0, 3, 0.25f);
            })
            .everyTick((ctx, tick) -> {
                double p = (tick / 50.0) * (Math.PI * 2.0);
                ctx.addRenderOffset(FastTrig.sin(p) * 0.16, FastTrig.sin(p * 2.0) * 0.24, 0.0);
                ctx.addRotationOffset((float) (FastTrig.sin(p) * 14.0), -6.0f);
            })
            .build();
    }

    public static PetAction copperGolemSpin() {
        return TimelineAction.builder("copper_golem_spin", ActionCategory.EMOTE, 36)
            .at(0, ctx -> {
                ctx.playPacketSound(Sounds.ENTITY_COPPER_GOLEM_SPIN, 0.7f, 1.15f);
                ctx.playEntityAnimation(ActionContext.EntityAnimation.SWING_MAIN_ARM);
            })
            .everyTick((ctx, tick) -> {
                ctx.addRotationOffset(tick * 25.0f, 0.0f);
                if (tick % 6 == 0) {
                    ctx.spawnParticle(SPARK_PARTICLE, 0.0, 0.4, 0.0, 2, 0.2f);
                }
            })
            .build();
    }

    public static PetAction nautilusGlide() {
        return TimelineAction.builder("nautilus_glide", ActionCategory.EMOTE, 44)
            .at(0, ctx -> {
                ctx.playPacketSound(Sounds.ENTITY_NAUTILUS_AMBIENT, 0.65f, 1.15f);
                ctx.spawnParticle(BUBBLE_PARTICLE, 0.0, 0.25, 0.0, 5, 0.25f);
            })
            .everyTick((ctx, tick) -> {
                double p = (tick / 44.0) * (Math.PI * 2.0);
                ctx.addRenderOffset(FastTrig.cos(p) * 0.25, FastTrig.sin(p) * 0.18, FastTrig.sin(p) * 0.25);
                ctx.addRotationOffset((float) Math.toDegrees(p), (float) (FastTrig.cos(p) * 15.0));
            })
            .build();
    }

    public static PetAction batHang() {
        MetadataTrait trait = TraitLibrary.customRaw(MetadataSchemaRegistry.BAT_FLAGS, EntityDataTypes.BYTE, MetadataSchemaRegistry.BAT_RESTING);
        return TimelineAction.builder("bat_hang", ActionCategory.EMOTE, 50)
            .at(0, ctx -> {
                applyIfType(ctx, trait, EntityTypes.BAT);
                ctx.playPacketSound(Sounds.ENTITY_BAT_AMBIENT, 0.6f, 1.25f);
            })
            .everyTick((ctx, tick) -> ctx.addRenderOffset(0.0, 0.22, 0.0))
            .build();
    }

    public static PetAction parrotParty() {
        return TimelineAction.builder("parrot_party", ActionCategory.EMOTE, 60)
            .at(0, ctx -> ctx.playPacketSound(Sounds.ENTITY_PARROT_AMBIENT, 0.7f, 1.3f))
            .everyTick((ctx, tick) -> {
                ctx.addRenderOffset(FastTrig.sin(tick * 0.45) * 0.14, Math.abs(FastTrig.sin(tick * 0.55)) * 0.22, 0.0);
                ctx.addRotationOffset((float) (FastTrig.sin(tick * 0.5) * 28.0), (float) (FastTrig.cos(tick * 0.6) * 14.0));
                if (tick % 8 == 0) {
                    ctx.spawnParticle(NOTE_PARTICLE, 0.0, 0.5, 0.0, 1, 0.25f);
                }
            })
            .build();
    }

    public static PetAction phantomSwoop() {
        return TimelineAction.builder("phantom_swoop", ActionCategory.EMOTE, 36)
            .at(0, ctx -> ctx.playPacketSound(Sounds.ENTITY_PHANTOM_SWOOP, 0.65f, 1.2f))
            .everyTick((ctx, tick) -> {
                double p = (tick / 36.0) * (Math.PI * 2.0);
                ctx.addRenderOffset(0.0, FastTrig.cos(p) * 0.28, FastTrig.sin(p) * 0.45);
                ctx.addRotationOffset(0.0f, (float) (FastTrig.sin(p) * 28.0));
            })
            .build();
    }

    public static PetAction dolphinFlip() {
        return TimelineAction.builder("dolphin_flip", ActionCategory.EMOTE, 34)
            .at(0, ctx -> {
                ctx.playPacketSound(Sounds.ENTITY_DOLPHIN_PLAY, 0.7f, 1.2f);
                ctx.spawnParticle(SPLASH_PARTICLE, 0.0, 0.25, 0.0, 6, 0.25f);
            })
            .everyTick((ctx, tick) -> {
                double p = tick / 34.0;
                ctx.addRenderOffset(0.0, FastTrig.sin(p * Math.PI) * 0.65, 0.0);
                ctx.addRotationOffset(0.0f, (float) (p * 360.0));
            })
            .build();
    }

    public static PetAction slimeBounce() {
        return TimelineAction.builder("slime_bounce", ActionCategory.EMOTE, 36)
            .at(0, ctx -> ctx.playPacketSound(Sounds.ENTITY_SLIME_JUMP, 0.7f, 1.25f))
            .at(18, ctx -> {
                ctx.playPacketSound(Sounds.ENTITY_SLIME_SQUISH, 0.65f, 1.2f);
                ctx.spawnParticle(BUBBLE_PARTICLE, 0.0, 0.1, 0.0, 4, 0.2f);
            })
            .everyTick((ctx, tick) -> {
                double arc = Math.abs(FastTrig.sin((tick / 18.0) * Math.PI)) * 0.48;
                ctx.addRenderOffset(0.0, arc, 0.0);
            })
            .build();
    }

    public static PetAction polarBearStand() {
        MetadataTrait trait = TraitLibrary.customRaw(MetadataSchemaRegistry.POLAR_BEAR_STANDING, EntityDataTypes.BOOLEAN, true);
        return TimelineAction.builder("polar_bear_stand", ActionCategory.EMOTE, 40)
            .at(0, ctx -> {
                applyIfType(ctx, trait, EntityTypes.POLAR_BEAR);
                ctx.playPacketSound(Sounds.ENTITY_POLAR_BEAR_WARNING, 0.6f, 1.2f);
            })
            .everyTick((ctx, tick) -> ctx.addRenderOffset(0.0, 0.14, 0.0))
            .build();
    }

    public static PetAction striderShiver() {
        MetadataTrait trait = TraitLibrary.customRaw(MetadataSchemaRegistry.STRIDER_SHAKING, EntityDataTypes.BOOLEAN, true);
        return TimelineAction.builder("strider_shiver", ActionCategory.EMOTE, 40)
            .at(0, ctx -> {
                applyIfType(ctx, trait, EntityTypes.STRIDER);
                ctx.playPacketSound(Sounds.ENTITY_STRIDER_AMBIENT, 0.7f, 1.15f);
            })
            .everyTick((ctx, tick) -> {
                double jitter = ((tick & 1) == 0 ? 1 : -1) * 0.05;
                ctx.addRenderOffset(jitter, 0.0, 0.0);
            })
            .build();
    }

    public static PetAction llamaSpit() {
        return TimelineAction.builder("llama_spit", ActionCategory.EMOTE, 26)
            .at(0, ctx -> {
                ctx.playPacketSound(Sounds.ENTITY_LLAMA_SPIT, 0.7f, 1.15f);
                ctx.spawnParticle(SPIT_PARTICLE, 0.0, 0.45, 0.35, 4, 0.12f);
            })
            .everyTick((ctx, tick) -> {
                if (tick < 12) {
                    ctx.addRotationOffset(0.0f, -18.0f);
                }
            })
            .build();
    }

    public static PetAction rabbitBinky() {
        return TimelineAction.builder("rabbit_binky", ActionCategory.EMOTE, 28)
            .at(0, ctx -> ctx.playPacketSound(Sounds.ENTITY_RABBIT_JUMP, 0.75f, 1.25f))
            .everyTick((ctx, tick) -> {
                double arc = Math.abs(FastTrig.sin((tick / 14.0) * Math.PI)) * 0.55;
                ctx.addRenderOffset(0.0, arc, 0.0);
                ctx.addRotationOffset(tick * 12.8f, 0.0f);
            })
            .build();
    }

    public static PetAction squidInk() {
        return TimelineAction.builder("squid_ink", ActionCategory.EMOTE, 36)
            .at(0, ctx -> {
                statusIfType(ctx, MetadataSchemaRegistry.STATUS_SQUID_INK, EntityTypes.SQUID, EntityTypes.GLOW_SQUID);
                boolean glow = ctx.pet().appearance().entityType().equals(EntityTypes.GLOW_SQUID);
                ctx.playPacketSound(glow ? Sounds.ENTITY_GLOW_SQUID_SQUIRT : Sounds.ENTITY_SQUID_SQUIRT, 0.65f, 1.2f);
                ctx.spawnParticle(glow ? GLOW_INK_PARTICLE : INK_PARTICLE, 0.0, 0.25, 0.0, 8, 0.25f);
            })
            .everyTick((ctx, tick) -> {
                double boost = FastTrig.sin((tick / 36.0) * Math.PI) * 0.38;
                ctx.addRenderOffset(0.0, boost, -boost * 0.5);
            })
            .build();
    }

    public static PetAction guardianBeam() {
        return TimelineAction.builder("guardian_beam", ActionCategory.EMOTE, 40)
            .at(0, ctx -> ctx.playPacketSound(Sounds.ENTITY_GUARDIAN_ATTACK, 0.55f, 1.25f))
            .everyTick((ctx, tick) -> {
                ctx.addRotationOffset(0.0f, (float) (FastTrig.sin(tick * 0.25) * 10.0));
                if (tick % 4 == 0) {
                    ctx.spawnParticle(BUBBLE_PARTICLE, 0.0, 0.35, 0.35, 2, 0.15f);
                }
            })
            .build();
    }

    public static PetAction ravagerRoar() {
        return TimelineAction.builder("ravager_roar", ActionCategory.EMOTE, 36)
            .at(0, ctx -> {
                statusIfType(ctx, MetadataSchemaRegistry.STATUS_RAVAGER_ATTACK, EntityTypes.RAVAGER);
                ctx.playPacketSound(Sounds.ENTITY_RAVAGER_ROAR, 0.55f, 1.3f);
                ctx.spawnParticle(GUST_PARTICLE, 0.0, 0.4, 0.3, 4, 0.25f);
            })
            .everyTick((ctx, tick) -> {
                double lunge = FastTrig.sin((tick / 36.0) * Math.PI) * 0.42;
                ctx.addRenderOffset(0.0, 0.1, lunge);
            })
            .build();
    }

    public static PetAction horseRear() {
        return TimelineAction.builder("horse_rear", ActionCategory.EMOTE, 32)
            .at(0, ctx -> ctx.playPacketSound(Sounds.ENTITY_HORSE_ANGRY, 0.6f, 1.2f))
            .everyTick((ctx, tick) -> {
                double arc = FastTrig.sin((tick / 32.0) * Math.PI);
                ctx.addRenderOffset(0.0, arc * 0.35, 0.0);
                ctx.addRotationOffset(0.0f, (float) (-arc * 32.0));
            })
            .build();
    }

    public static PetAction snowGolemToss() {
        return TimelineAction.builder("snow_golem_toss", ActionCategory.EMOTE, 26)
            .at(0, ctx -> {
                ctx.playEntityAnimation(ActionContext.EntityAnimation.SWING_MAIN_ARM);
                ctx.playPacketSound(Sounds.ENTITY_SNOW_GOLEM_SHOOT, 0.7f, 1.15f);
                ctx.spawnParticle(SNOWFLAKE_PARTICLE, 0.0, 0.55, 0.3, 6, 0.25f);
            })
            .everyTick((ctx, tick) -> {
                if (tick < 12) {
                    ctx.addRotationOffset((float) (FastTrig.sin(tick * 0.4) * 18.0), 0.0f);
                }
            })
            .build();
    }

    public static PetAction sheepGraze() {
        return TimelineAction.builder("sheep_graze", ActionCategory.EMOTE, 40)
            .at(0, ctx -> {
                statusIfType(ctx, MetadataSchemaRegistry.STATUS_SHEEP_EAT, EntityTypes.SHEEP);
                ctx.playPacketSound(Sounds.ENTITY_SHEEP_AMBIENT, 0.65f, 1.15f);
            })
            .everyTick((ctx, tick) -> ctx.addRotationOffset(0.0f, 22.0f))
            .build();
    }

    public static PetAction dragonFlap() {
        return TimelineAction.builder("dragon_flap", ActionCategory.EMOTE, 48)
            .at(0, ctx -> {
                ctx.playPacketSound(Sounds.ENTITY_ENDER_DRAGON_FLAP, 0.45f, 1.3f);
                ctx.spawnParticle(ENCHANT_PARTICLE, 0.0, 0.4, 0.0, 8, 0.35f);
            })
            .everyTick((ctx, tick) -> {
                double rise = FastTrig.sin((tick / 48.0) * Math.PI) * 0.45;
                ctx.addRenderOffset(0.0, rise, 0.0);
            })
            .build();
    }

    /**
     * ArmorStand-exclusive keyframed arm-wave cheer animation with zero per-tick allocations.
     */
    public static final class ArmorStandCheerAction implements PetAction {

        public static final String ID = "armor_stand_cheer";
        private static final int DURATION_TICKS = 40;
        private final float[] eulerScratch = new float[3];

        @Override
        public String id() {
            return ID;
        }

        @Override
        public ActionCategory category() {
            return ActionCategory.EMOTE;
        }

        @Override
        public void onStart(ActionContext ctx) {
            ctx.spawnParticle(HAPPY_PARTICLE, 0.0, 0.5, 0.0, 3, 0.25f);
        }

        @Override
        public ActionResult tick(ActionContext ctx, int elapsedTicks) {
            if (elapsedTicks >= DURATION_TICKS) {
                return ActionResult.FINISHED;
            }
            if (ctx.pet().appearance().supportsArmorStandRig() && (elapsedTicks & 1) == 0) {
                KeyframeTrack.sampleEuler(CHEER_LEFT_ARM, elapsedTicks, eulerScratch);
                ctx.setArmorStandLimb(ActionContext.Limb.LEFT_ARM, eulerScratch[0], eulerScratch[1], eulerScratch[2]);
                KeyframeTrack.sampleEuler(CHEER_RIGHT_ARM, elapsedTicks, eulerScratch);
                ctx.setArmorStandLimb(ActionContext.Limb.RIGHT_ARM, eulerScratch[0], eulerScratch[1], eulerScratch[2]);
            }
            double hop = Math.abs(FastTrig.sin((elapsedTicks / (double) DURATION_TICKS) * (Math.PI * 2.0))) * 0.22;
            ctx.addRenderOffset(0.0, hop, 0.0);
            return ActionResult.RUNNING;
        }
    }

    /**
     * Display-entity gyroscopic rotation and breathing scale pulse decimated to once every 4 ticks
     * to leverage client-side Display interpolation.
     */
    public static final class DisplayGyroAction implements PetAction {

        public static final String ID = "display_gyro";
        private static final int DURATION_TICKS = 80;
        private static final int INTERP_STEP_TICKS = 4;
        private int metadataPushCount;

        @Override
        public String id() {
            return ID;
        }

        @Override
        public ActionCategory category() {
            return ActionCategory.EMOTE;
        }

        public int metadataPushCount() {
            return metadataPushCount;
        }

        @Override
        public ActionResult tick(ActionContext ctx, int elapsedTicks) {
            if (elapsedTicks >= DURATION_TICKS) {
                return ActionResult.FINISHED;
            }
            if ((elapsedTicks & 3) == 0) {
                if (EntityCapabilities.supportsDisplayTransform(ctx.pet().appearance().entityType())) {
                    metadataPushCount++;
                    double angle = (elapsedTicks / (double) DURATION_TICKS) * (Math.PI * 2.0);
                    float half = (float) (angle * 0.5);
                    float baseScale = (float) ctx.pet().appearance().scale();
                    float pulse = baseScale * (1.0f + 0.18f * (float) FastTrig.sin(angle * 2.0));
                    ctx.setDisplayTransform(
                        pulse, pulse, pulse,
                        0.0f, (float) FastTrig.sin(half), 0.0f, (float) FastTrig.cos(half),
                        INTERP_STEP_TICKS
                    );
                } else {
                    ctx.addRotationOffset(elapsedTicks * 18.0f, 0.0f);
                }
            }
            return ActionResult.RUNNING;
        }
    }
}
