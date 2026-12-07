package com.aether.pets.action;

import com.aether.pets.action.script.NamedTraitRegistry;
import com.aether.pets.api.action.ActionCategory;
import com.aether.pets.api.action.ActionContext;
import com.aether.pets.api.action.ActionResult;
import com.aether.pets.api.action.CombatAction;
import com.aether.pets.api.action.PetAction;
import com.aether.pets.api.math.Rotation;
import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.navigation.TargetPoint;
import com.aether.pets.api.navigation.TargetProvider;
import com.aether.pets.navigation.SpringLocomotion;
import com.aether.pets.pet.ActivePetImpl;
import com.aether.pets.runtime.OwnerStateChannel;
import com.aether.common.math.FastTrig;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes;
import com.github.retrooper.packetevents.protocol.sound.Sound;
import com.github.retrooper.packetevents.protocol.sound.Sounds;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Native parameterized factories for the two dynamic spatial/target-overriding actions
 * ({@code idle_curious_look} and {@code dash_strike}) whose timing and thresholds remain
 * configurable from YAML.
 */
public final class NativeActions {

    private NativeActions() {
    }

    public static Supplier<PetAction> curiousLookFactory(int durationTicks, double radius) {
        int dur = Math.max(10, durationTicks);
        double scanRadius = Math.max(1.5, radius);
        return () -> new IdleCuriousLookAction(dur, scanRadius);
    }

    public static Supplier<PetAction> dashStrikeFactory(
        int windupTicks,
        int strikeTicks,
        int recoverTicks,
        double lungeDistance,
        double lungeAhead,
        @org.jetbrains.annotations.Nullable Sound strikeSound,
        float soundVolume,
        @org.jetbrains.annotations.Nullable Particle<?> strikeParticle,
        int particleCount
    ) {
        int w = Math.max(1, windupTicks);
        int s = Math.max(2, strikeTicks);
        int r = Math.max(1, recoverTicks);
        double dist = Math.max(0.2, lungeDistance);
        double ahead = Math.max(1.0, lungeAhead);
        float vol = Math.max(0.0f, soundVolume);
        int count = Math.max(0, particleCount);
        return () -> new DashStrikeCombatAction(w, s, r, dist, ahead, strikeSound, vol, strikeParticle, count);
    }

    private static final class IdleCuriousLookAction implements PetAction {

        private final int durationTicks;
        private final double radius;
        private Vec3 cachedTargetPos;

        private IdleCuriousLookAction(int durationTicks, double radius) {
            this.durationTicks = durationTicks;
            this.radius = radius;
        }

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
            cachedTargetPos = ctx.findNearestPlayerPos(radius).orElse(null);
        }

        @Override
        public ActionResult tick(ActionContext ctx, int elapsedTicks) {
            if (elapsedTicks >= durationTicks || cachedTargetPos == null) {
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
            double blend = FastTrig.sin((elapsedTicks / (double) durationTicks) * Math.PI);
            ctx.addRotationOffset((float) (yawDiff * blend), (float) (pitchDiff * blend * 0.7));
            return ActionResult.RUNNING;
        }
    }

    private static final class DashStrikeCombatAction extends CombatAction {

        private final double lungeDistance;
        private final double targetAhead;
        private final @org.jetbrains.annotations.Nullable Sound strikeSound;
        private final float soundVolume;
        private final @org.jetbrains.annotations.Nullable Particle<?> strikeParticle;
        private final int particleCount;

        private DashStrikeCombatAction(
            int windupTicks,
            int strikeTicks,
            int recoverTicks,
            double lungeDistance,
            double targetAhead,
            @org.jetbrains.annotations.Nullable Sound strikeSound,
            float soundVolume,
            @org.jetbrains.annotations.Nullable Particle<?> strikeParticle,
            int particleCount
        ) {
            super("dash_strike", windupTicks, strikeTicks, recoverTicks);
            this.lungeDistance = lungeDistance;
            this.targetAhead = targetAhead;
            this.strikeSound = strikeSound;
            this.soundVolume = soundVolume;
            this.strikeParticle = strikeParticle;
            this.particleCount = particleCount;
        }

        @Override
        protected TargetProvider combatTargetProvider() {
            return pet -> {
                if (pet instanceof ActivePetImpl impl) {
                    OwnerStateChannel.OwnerState state = impl.latestOwnerState();
                    if (state != null && state.alive && state.world != null) {
                        double yawRad = Math.toRadians(state.yaw);
                        double pitchRad = Math.toRadians(state.pitch);
                        double xz = FastTrig.cos(pitchRad);
                        double dx = -xz * FastTrig.sin(yawRad);
                        double dy = -FastTrig.sin(pitchRad);
                        double dz = xz * FastTrig.cos(yawRad);
                        Vec3 ahead = new Vec3(
                            state.eyeX + dx * targetAhead,
                            state.eyeY + dy * (targetAhead * 0.5),
                            state.eyeZ + dz * targetAhead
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
                    eye.getX() + dir.getX() * targetAhead,
                    eye.getY() + dir.getY() * (targetAhead * 0.5),
                    eye.getZ() + dir.getZ() * targetAhead
                );
                return Optional.of(new TargetPoint(eye.getWorld(), ahead, eye.getYaw(), eye.getPitch(), false));
            };
        }

        @Override
        protected void onWindup(ActionContext ctx, int phaseTick, int totalPhaseTicks) {
            double pull = Math.min(1.0, phaseTick / Math.max(1.0, totalPhaseTicks));
            ctx.addRenderOffset(0.0, 0.18 * pull, -0.22 * pull);
            ctx.addRotationOffset(0.0f, (float) (-16.0 * pull));
        }

        @Override
        protected void onStrike(ActionContext ctx, int phaseTick, int totalPhaseTicks) {
            if (phaseTick == 2) {
                ctx.playEntityAnimation(ActionContext.EntityAnimation.SWING_MAIN_ARM);
                if (strikeSound != null && soundVolume > 0.0f) {
                    ctx.playPacketSound(strikeSound, soundVolume, 1.3f);
                }
                if (strikeParticle != null && particleCount > 0) {
                    ctx.spawnParticle(strikeParticle, 0.0, 0.25, 0.65, particleCount, 0.0f);
                }
            }
            double residual = Math.max(0.0, 1.0 - phaseTick / 3.0);
            double lunge = FastTrig.sin((phaseTick / (double) totalPhaseTicks) * Math.PI) * lungeDistance;
            ctx.addRenderOffset(0.0, 0.18 * residual, lunge - 0.22 * residual);
            ctx.addRotationOffset(0.0f, (float) (-16.0 * residual));
        }
    }
}
