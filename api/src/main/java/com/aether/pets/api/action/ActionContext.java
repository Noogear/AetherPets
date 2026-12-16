package com.aether.pets.api.action;

import com.aether.item.GuiItemSpec;
import com.aether.pets.api.appearance.MetadataTrait;
import com.aether.math.spatial.Vec3;
import com.aether.pets.api.navigation.TargetProvider;
import com.aether.pets.api.pet.ActivePet;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleType;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import org.bukkit.Sound;

import java.util.Optional;

/**
 * Safe execution context handed to {@link PetAction} implementations. Actions manipulate
 * render offsets, poses, animations, particles, sounds, equipment overlays, and target overrides
 * without touching raw packets.
 */
public interface ActionContext {

    ActivePet pet();

    void addRenderOffset(Vec3 offset);

    default void addRenderOffset(double dx, double dy, double dz) {
        addRenderOffset(new Vec3(dx, dy, dz));
    }

    void addRotationOffset(float yawDegrees, float pitchDegrees);

    void setArmorStandLimb(Limb limb, float xDeg, float yDeg, float zDeg);

    /** Opens an outer metadata overlay scope so multiple limb/pose writes batch under one overlay. */
    default void beginMetadataOverlay() {
    }

    /** Closes the outer metadata overlay scope opened by {@link #beginMetadataOverlay()}. */
    default void endMetadataOverlay() {
    }

    void setPose(EntityPose pose);

    void applyTraitOverlay(MetadataTrait trait);

    void clearTraitOverlays();

    void playEntityAnimation(EntityAnimation animation);

    void playEntityStatus(int status);

    void spawnParticle(ParticleType<?> particleType, Vec3 localOffset, int count, float spread);

    default void spawnParticle(Particle<?> particle, Vec3 localOffset, int count, float spread) {
        spawnParticle(particle.getType(), localOffset, count, spread);
    }

    default void spawnParticle(Particle<?> particle, double ox, double oy, double oz, int count, float spread) {
        spawnParticle(particle, new Vec3(ox, oy, oz), count, spread);
    }

    void playSound(Sound sound, float volume, float pitch);

    default void playPacketSound(com.github.retrooper.packetevents.protocol.sound.Sound sound, float volume, float pitch) {
    }

    default void setDisplayTransform(
        float scaleX, float scaleY, float scaleZ,
        float rotX, float rotY, float rotZ, float rotW,
        int interpolationDuration
    ) {
    }

    default void setEquipmentOverlay(EquipmentSlot slot, GuiItemSpec item) {
    }

    default void clearEquipmentOverlays() {
    }

    default Optional<Vec3> findNearestPlayerPos(double radius) {
        return Optional.empty();
    }

    void overrideTargetProvider(TargetProvider provider);

    void restoreDefaultTargetProvider();

    enum Limb {
        HEAD,
        BODY,
        LEFT_ARM,
        RIGHT_ARM,
        LEFT_LEG,
        RIGHT_LEG
    }

    enum EntityAnimation {
        SWING_MAIN_ARM,
        HURT,
        WAKE_UP,
        SWING_OFF_HAND,
        CRITICAL_HIT,
        MAGIC_CRITICAL_HIT
    }
}
