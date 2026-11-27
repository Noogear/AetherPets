package com.aetherpets.action;

import com.aetherpets.api.action.ActionCategory;
import com.aetherpets.api.action.ActionContext;
import com.aetherpets.api.action.ActionResult;
import com.aetherpets.api.action.CombatAction;
import com.aetherpets.api.action.PetAction;
import com.aetherpets.api.appearance.ItemSpec;
import com.aetherpets.api.math.Rotation;
import com.aetherpets.api.math.Vec3;
import com.aetherpets.api.navigation.TargetPoint;
import com.aetherpets.api.navigation.TargetProvider;
import com.aetherpets.appearance.EntityCapabilities;
import com.aetherpets.navigation.SpringLocomotion;
import com.aetherpets.pet.ActivePetImpl;
import com.aetherpets.runtime.OwnerStateBuffer;
import com.aetherpets.util.FastTrig;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.sound.Sounds;
import org.bukkit.Material;

import java.util.Optional;

/**
 * Consolidated zero-allocation catalog of general-purpose virtual pet actions (idle, appearance,
 * emote, combat). Every action adapts cleanly across all {@link EntityCapabilities.Archetype} body
 * types and uses primitive render offsets + {@link FastTrig} on per-tick animation loops.
 */
public final class GeneralActions {

    private static final Particle<?> CLOUD_PARTICLE = new Particle<>(ParticleTypes.CLOUD);
    private static final Particle<?> HEART_PARTICLE = new Particle<>(ParticleTypes.HEART);
    private static final Particle<?> SPARK_PARTICLE = new Particle<>(ParticleTypes.END_ROD);
    private static final Particle<?> FIREWORK_PARTICLE = new Particle<>(ParticleTypes.FIREWORK);
    private static final Particle<?> SWEEP_PARTICLE = new Particle<>(ParticleTypes.SWEEP_ATTACK);
    private static final ItemSpec DEFAULT_SNACK = ItemSpec.simple(Material.SWEET_BERRIES);
    private static final Vec3 DEFAULT_DODGE = new Vec3(0.6, 0.25, 0.0);

    private GeneralActions() {
    }

    public static void registerAll(ActionRegistryImpl registry) {
        // Idle
        registry.registerMeta("idle_look_around", ActionCategory.IDLE, "左右张望扫视", GeneralActions::idleLookAround);
        registry.registerMeta("idle_orbit", ActionCategory.IDLE, "圆周轨道盘旋", GeneralActions::idleOrbit);
        registry.registerMeta("idle_figure_eight", ActionCategory.IDLE, "八字优雅巡游", GeneralActions::idleFigureEight);
        registry.registerMeta("idle_nap", ActionCategory.IDLE, "原地打盹小憩（按物种自适应睡姿）", GeneralActions::idleNap);
        registry.registerMeta("idle_curious_look", ActionCategory.IDLE, "好奇注视附近玩家", IdleCuriousLookAction::new);

        // Appearance
        registry.registerMeta("sit", ActionCategory.APPEARANCE, "原地坐下/静栖（按物种自适应坐姿）", GeneralActions::sit);
        registry.registerMeta("spin", ActionCategory.APPEARANCE, "360度旋转闪耀", GeneralActions::spin);
        registry.registerMeta("aura_halo", ActionCategory.APPEARANCE, "持续头顶星芒光环", GeneralActions::auraHalo);

        // Emote
        registry.registerMeta("petted", ActionCategory.EMOTE, "开心被抚摸跳跃回应", GeneralActions::petted);
        registry.registerMeta("celebrate", ActionCategory.EMOTE, "螺旋升空烟花庆祝", GeneralActions::celebrate);
        registry.registerMeta("shy_dodge", ActionCategory.EMOTE, "害羞侧向闪避", GeneralActions::shyDodge);
        registry.registerMeta("wave_hello", ActionCategory.EMOTE, "友好挥手/点头致意", GeneralActions::waveHello);
        registry.registerMeta("feed_happy", ActionCategory.EMOTE, "开心进食/奖赏互动", GeneralActions::feedHappy);

        // Combat
        registry.registerMeta("dash_strike", ActionCategory.COMBAT, "前冲斩击表演", DashStrikeCombatAction::new);
    }

    public static PetAction idleLookAround() {
        return TimelineAction.builder("idle_look_around", ActionCategory.IDLE, 60)
            .everyTick((ctx, tick) -> {
                double phase = (tick / 60.0) * (Math.PI * 2.0);
                ctx.addRotationOffset((float) (FastTrig.sin(phase) * 35.0), (float) (FastTrig.sin(phase * 2.0) * 10.0));
            })
            .build();
    }

    public static PetAction idleOrbit() {
        return TimelineAction.builder("idle_orbit", ActionCategory.IDLE, 80)
            .everyTick((ctx, tick) -> {
                double angle = (tick / 80.0) * (Math.PI * 2.0);
                ctx.addRenderOffset(FastTrig.cos(angle) * 0.65, FastTrig.sin(angle * 2.0) * 0.12, FastTrig.sin(angle) * 0.65);
                ctx.addRotationOffset((float) Math.toDegrees(angle), 0.0f);
            })
            .build();
    }

    public static PetAction idleFigureEight() {
        return TimelineAction.builder("idle_figure_eight", ActionCategory.IDLE, 100)
            .everyTick((ctx, tick) -> {
                double t = (tick / 100.0) * (Math.PI * 2.0);
                double x = FastTrig.sin(t) * 0.75;
                double y = FastTrig.sin(t * 2.0) * 0.14;
                double z = FastTrig.sin(t * 2.0) * 0.38;
                ctx.addRenderOffset(x, y, z);
                double vx = FastTrig.cos(t) * 0.75;
                double vz = FastTrig.cos(t * 2.0) * 0.76;
                ctx.addRotationOffset((float) -Math.toDegrees(Math.atan2(vx, vz)), 0.0f);
            })
            .build();
    }

    public static PetAction idleNap() {
        return TimelineAction.builder("idle_nap", ActionCategory.IDLE, 120)
            .stopWhen(ctx -> !ctx.pet().navigator().isOwnerStationary())
            .at(0, ctx -> ctx.setPose(EntityPose.SLEEPING))
            .everyTick((ctx, tick) -> {
                ctx.addRenderOffset(0.0, -0.22, 0.0);
                if (tick % 15 == 0) {
                    ctx.spawnParticle(CLOUD_PARTICLE, 0.0, 0.2, 0.0, 1, 0.05f);
                }
            })
            .build();
    }

    public static PetAction sit() {
        return TimelineAction.persistent("sit", ActionCategory.APPEARANCE)
            .at(0, ctx -> ctx.setPose(EntityPose.SITTING))
            .everyTick((ctx, tick) -> {
                ctx.addRenderOffset(0.0, -0.25, 0.0);
                if (tick % 12 == 0) {
                    ctx.spawnParticle(CLOUD_PARTICLE, 0.0, -0.1, 0.0, 1, 0.05f);
                }
            })
            .build();
    }

    public static PetAction spin() {
        return TimelineAction.builder("spin", ActionCategory.APPEARANCE, 60)
            .everyTick((ctx, tick) -> {
                ctx.addRotationOffset(tick * 18.0f, 0.0f);
                if (tick % 4 == 0) {
                    ctx.spawnParticle(SPARK_PARTICLE, 0.0, 0.1, 0.0, 1, 0.1f);
                }
            })
            .build();
    }

    public static PetAction auraHalo() {
        return TimelineAction.persistent("aura_halo", ActionCategory.APPEARANCE)
            .everyTick((ctx, tick) -> {
                if (tick % 3 == 0) {
                    double angle = tick * 0.25;
                    ctx.spawnParticle(SPARK_PARTICLE, FastTrig.cos(angle) * 0.45, 0.55, FastTrig.sin(angle) * 0.45, 1, 0.0f);
                }
            })
            .build();
    }

    public static PetAction petted() {
        return TimelineAction.builder("petted", ActionCategory.EMOTE, 20)
            .at(0, ctx -> {
                ctx.playPacketSound(Sounds.BLOCK_AMETHYST_BLOCK_CHIME, 0.7f, 1.35f);
                ctx.playEntityAnimation(ActionContext.EntityAnimation.SWING_MAIN_ARM);
                ctx.spawnParticle(HEART_PARTICLE, 0.0, 0.4, 0.0, 4, 0.25f);
                if (ctx.pet().appearance().supportsArmorStandRig()) {
                    ctx.setArmorStandLimb(ActionContext.Limb.RIGHT_ARM, -110f, 0f, 18f);
                }
            })
            .everyTick((ctx, tick) -> {
                double hop = Math.abs(FastTrig.sin((tick / 20.0) * (Math.PI * 2.0))) * 0.35;
                ctx.addRenderOffset(0.0, hop, 0.0);
            })
            .build();
    }

    public static PetAction celebrate() {
        return TimelineAction.builder("celebrate", ActionCategory.EMOTE, 50)
            .at(0, ctx -> {
                ctx.playPacketSound(Sounds.BLOCK_AMETHYST_BLOCK_CHIME, 0.85f, 1.2f);
                ctx.playEntityAnimation(ActionContext.EntityAnimation.SWING_MAIN_ARM);
            })
            .everyTick((ctx, tick) -> {
                double lift = FastTrig.sin((tick / 50.0) * Math.PI) * 0.65;
                ctx.addRenderOffset(0.0, lift, 0.0);
                ctx.addRotationOffset(tick * 14.4f, -15.0f);
                if (tick % 4 == 0) {
                    ctx.spawnParticle(FIREWORK_PARTICLE, 0.0, 0.25, 0.0, 2, 0.2f);
                }
            })
            .build();
    }

    public static PetAction shyDodge() {
        return shyDodge(DEFAULT_DODGE);
    }

    public static PetAction shyDodge(Vec3 escapeDirection) {
        Vec3 dir = escapeDirection != null ? escapeDirection : DEFAULT_DODGE;
        double dx = dir.x();
        double dy = dir.y();
        double dz = dir.z();
        return TimelineAction.builder("shy_dodge", ActionCategory.EMOTE, 24)
            .at(0, ctx -> ctx.spawnParticle(CLOUD_PARTICLE, 0.0, 0.2, 0.0, 3, 0.15f))
            .everyTick((ctx, tick) -> {
                double curve = FastTrig.sin((tick / 24.0) * Math.PI);
                ctx.addRenderOffset(dx * curve, dy * curve, dz * curve);
                ctx.addRotationOffset((float) (curve * 40.0), -10.0f);
            })
            .build();
    }

    public static PetAction waveHello() {
        return TimelineAction.builder("wave_hello", ActionCategory.EMOTE, 24)
            .at(0, ctx -> {
                EntityType type = ctx.pet().appearance().entityType();
                if (ctx.pet().appearance().supportsArmorStandRig()) {
                    ctx.setArmorStandLimb(ActionContext.Limb.RIGHT_ARM, -140f, 0f, 25f);
                } else if (EntityCapabilities.supportsArmSwing(type)) {
                    ctx.playEntityAnimation(ActionContext.EntityAnimation.SWING_MAIN_ARM);
                } else if (EntityCapabilities.supportsDisplayTransform(type)) {
                    float s = (float) ctx.pet().appearance().scale() * 1.12f;
                    ctx.setDisplayTransform(s, s, s, 0.0f, 0.18f, 0.0f, 0.98f, 4);
                }
                ctx.playPacketSound(Sounds.BLOCK_NOTE_BLOCK_CHIME, 0.6f, 1.4f);
            })
            .at(10, ctx -> {
                if (ctx.pet().appearance().supportsArmorStandRig()) {
                    ctx.setArmorStandLimb(ActionContext.Limb.RIGHT_ARM, -110f, 0f, 40f);
                } else {
                    ctx.playEntityAnimation(ActionContext.EntityAnimation.SWING_MAIN_ARM);
                }
            })
            .everyTick((ctx, tick) -> {
                double nod = FastTrig.sin((tick / 24.0) * (Math.PI * 4.0)) * 18.0;
                ctx.addRenderOffset(0.0, Math.abs(nod) * 0.008, 0.0);
                ctx.addRotationOffset(0.0f, (float) nod);
            })
            .build();
    }

    public static PetAction feedHappy() {
        return feedHappy(DEFAULT_SNACK);
    }

    public static PetAction feedHappy(ItemSpec snack) {
        ItemSpec effectiveSnack = snack != null ? snack : DEFAULT_SNACK;
        return TimelineAction.builder("feed_happy", ActionCategory.EMOTE, 36)
            .at(0, ctx -> {
                EntityType type = ctx.pet().appearance().entityType();
                if (EntityCapabilities.supportsHandItem(type)) {
                    ctx.setEquipmentOverlay(EquipmentSlot.MAIN_HAND, effectiveSnack);
                }
                if (EntityCapabilities.isLiving(type)) {
                    ctx.playPacketSound(Sounds.ENTITY_GENERIC_EAT, 0.8f, 1.25f);
                } else {
                    ctx.playPacketSound(Sounds.BLOCK_AMETHYST_BLOCK_CHIME, 0.7f, 1.4f);
                }
            })
            .at(12, ctx -> {
                if (EntityCapabilities.isLiving(ctx.pet().appearance().entityType())) {
                    ctx.playPacketSound(Sounds.ENTITY_GENERIC_EAT, 0.7f, 1.3f);
                }
                ctx.playEntityAnimation(ActionContext.EntityAnimation.SWING_MAIN_ARM);
            })
            .at(24, ctx -> {
                if (EntityCapabilities.isLiving(ctx.pet().appearance().entityType())) {
                    ctx.playPacketSound(Sounds.ENTITY_GENERIC_EAT, 0.7f, 1.3f);
                }
                ctx.playEntityAnimation(ActionContext.EntityAnimation.SWING_MAIN_ARM);
            })
            .at(30, ctx -> ctx.spawnParticle(HEART_PARTICLE, 0.0, 0.45, 0.0, 4, 0.25f))
            .everyTick((ctx, tick) -> {
                if (EntityCapabilities.isLiving(ctx.pet().appearance().entityType())) {
                    ctx.addRotationOffset(0.0f, (float) (FastTrig.sin(tick * 0.8) * 14.0));
                } else {
                    ctx.addRenderOffset(0.0, Math.abs(FastTrig.sin(tick * 0.4)) * 0.16, 0.0);
                }
            })
            .build();
    }

    public static PetAction curiousLook() {
        return new IdleCuriousLookAction();
    }

    public static PetAction dashStrike() {
        return new DashStrikeCombatAction();
    }

    private static final class IdleCuriousLookAction implements PetAction {

        private static final int DURATION_TICKS = 60;
        private Vec3 cachedTargetPos;

        @Override
        public String id() {
            return "idle_curious_look";
        }

        @Override
        public ActionCategory category() {
            return ActionCategory.IDLE;
        }

        @Override
        public void onStart(ActionContext ctx) {
            cachedTargetPos = ctx.findNearestPlayerPos(6.0).orElse(null);
        }

        @Override
        public ActionResult tick(ActionContext ctx, int elapsedTicks) {
            if (elapsedTicks >= DURATION_TICKS || cachedTargetPos == null) {
                return ActionResult.FINISHED;
            }
            double px;
            double py;
            double pz;
            if (ctx.pet() instanceof ActivePetImpl impl) {
                px = impl.renderX();
                py = impl.renderY();
                pz = impl.renderZ();
            } else {
                Vec3 petPos = ctx.pet().renderPosition();
                px = petPos.x();
                py = petPos.y();
                pz = petPos.z();
            }
            float targetYaw = SpringLocomotion.computeYawTo(px, pz, cachedTargetPos.x(), cachedTargetPos.z());
            float targetPitch = SpringLocomotion.computePitchTo(
                px, py, pz, cachedTargetPos.x(), cachedTargetPos.y(), cachedTargetPos.z()
            );
            float yawDiff = Rotation.angleDifference(ctx.pet().rotation().yaw(), targetYaw);
            float pitchDiff = targetPitch - ctx.pet().rotation().pitch();
            double blend = FastTrig.sin((elapsedTicks / (double) DURATION_TICKS) * Math.PI);
            ctx.addRotationOffset((float) (yawDiff * blend), (float) (pitchDiff * blend * 0.7));
            return ActionResult.RUNNING;
        }
    }

    private static final class DashStrikeCombatAction extends CombatAction {

        private DashStrikeCombatAction() {
            super("dash_strike", 6, 10, 10);
        }

        @Override
        protected TargetProvider combatTargetProvider() {
            return pet -> {
                if (pet instanceof ActivePetImpl impl) {
                    OwnerStateBuffer.OwnerState state = impl.latestOwnerState();
                    if (state != null && state.alive && state.world != null) {
                        double yawRad = Math.toRadians(state.yaw);
                        double pitchRad = Math.toRadians(state.pitch);
                        double xz = FastTrig.cos(pitchRad);
                        double dx = -xz * FastTrig.sin(yawRad);
                        double dy = -FastTrig.sin(pitchRad);
                        double dz = xz * FastTrig.cos(yawRad);
                        Vec3 ahead = new Vec3(
                            state.eyeX + dx * 3.0,
                            state.eyeY + dy * 1.5,
                            state.eyeZ + dz * 3.0
                        );
                        return Optional.of(new TargetPoint(state.world, ahead, state.yaw, state.pitch, false));
                    }
                }
                var owner = pet.owner();
                if (owner == null || !owner.isOnline()) {
                    return Optional.empty();
                }
                var eye = owner.getEyeLocation();
                var dir = eye.getDirection().normalize();
                Vec3 ahead = new Vec3(
                    eye.getX() + dir.getX() * 3.0,
                    eye.getY() + dir.getY() * 1.5,
                    eye.getZ() + dir.getZ() * 3.0
                );
                return Optional.of(new TargetPoint(eye.getWorld(), ahead, eye.getYaw(), eye.getPitch(), false));
            };
        }

        @Override
        protected void onWindup(ActionContext ctx, int phaseTick, int totalPhaseTicks) {
            ctx.addRenderOffset(0.0, 0.2, 0.0);
            ctx.addRotationOffset(0.0f, -20.0f);
        }

        @Override
        protected void onStrike(ActionContext ctx, int phaseTick, int totalPhaseTicks) {
            if (phaseTick == 0) {
                ctx.playEntityAnimation(ActionContext.EntityAnimation.SWING_MAIN_ARM);
                ctx.playPacketSound(Sounds.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 1.3f);
                ctx.spawnParticle(SWEEP_PARTICLE, 0.0, 0.2, 0.0, 1, 0.0f);
            }
            double lunge = FastTrig.sin((phaseTick / (double) totalPhaseTicks) * Math.PI) * 0.85;
            ctx.addRenderOffset(0.0, 0.0, lunge);
        }
    }
}
