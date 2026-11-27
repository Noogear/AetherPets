package com.aetherpets.action;

import com.aetherpets.api.action.ActionContext;
import com.aetherpets.api.appearance.ItemSpec;
import com.aetherpets.api.appearance.MetadataTrait;
import com.aetherpets.api.appearance.SkinSpec;
import com.aetherpets.api.math.Vec3;
import com.aetherpets.api.navigation.TargetProvider;
import com.aetherpets.api.pet.ActivePet;
import com.aetherpets.appearance.EntityCapabilities;
import com.aetherpets.appearance.ItemSpecConverter;
import com.aetherpets.packet.MetadataContainer;
import com.aetherpets.packet.VirtualEntityGroup;
import com.aetherpets.pet.ActivePetImpl;
import com.aetherpets.tracker.WorldSpatialGrid;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleType;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.sound.Sounds;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Concrete {@link ActionContext} routing all action visuals, sounds, equipment overlays,
 * and spatial lookups purely through PacketEvents with O(1) precomputed capability bitmasks
 * and zero per-tick {@link Vec3} allocations on hot render paths.
 */
public final class ActionContextImpl implements ActionContext {

    private static final ConcurrentHashMap<Sound, com.github.retrooper.packetevents.protocol.sound.Sound> SOUND_CACHE =
        new ConcurrentHashMap<>();

    private final ActivePet pet;
    private final @Nullable ActivePetImpl fastPet;
    private final VirtualEntityGroup entityGroup;
    private final EntityType entityType;
    private final int capabilityFlags;
    private final boolean armorStandRig;
    private final boolean emitWorldEffects;
    private final @Nullable WorldSpatialGrid spatialGrid;

    private double frameOffsetX;
    private double frameOffsetY;
    private double frameOffsetZ;
    private float frameYawOffset;
    private float framePitchOffset;

    public ActionContextImpl(
        ActivePet pet,
        VirtualEntityGroup entityGroup,
        boolean emitWorldEffects,
        @Nullable WorldSpatialGrid spatialGrid
    ) {
        this.pet = pet;
        this.fastPet = pet instanceof ActivePetImpl impl ? impl : null;
        this.entityGroup = entityGroup;
        this.entityType = entityGroup.primary().entityType();
        this.capabilityFlags = EntityCapabilities.flags(entityType);
        this.armorStandRig = pet.appearance().supportsArmorStandRig();
        this.emitWorldEffects = emitWorldEffects;
        this.spatialGrid = spatialGrid;
    }

    public void beginFrame() {
        frameOffsetX = 0.0;
        frameOffsetY = 0.0;
        frameOffsetZ = 0.0;
        frameYawOffset = 0.0f;
        framePitchOffset = 0.0f;
    }

    public double frameOffsetX() {
        return frameOffsetX;
    }

    public double frameOffsetY() {
        return frameOffsetY;
    }

    public double frameOffsetZ() {
        return frameOffsetZ;
    }

    public Vec3 frameOffset() {
        return new Vec3(frameOffsetX, frameOffsetY, frameOffsetZ);
    }

    public float frameYawOffset() {
        return frameYawOffset;
    }

    public float framePitchOffset() {
        return framePitchOffset;
    }

    @Override
    public ActivePet pet() {
        return pet;
    }

    @Override
    public void addRenderOffset(Vec3 offset) {
        frameOffsetX += offset.x();
        frameOffsetY += offset.y();
        frameOffsetZ += offset.z();
    }

    @Override
    public void addRenderOffset(double dx, double dy, double dz) {
        frameOffsetX += dx;
        frameOffsetY += dy;
        frameOffsetZ += dz;
    }

    @Override
    public void addRotationOffset(float yawDegrees, float pitchDegrees) {
        frameYawOffset += yawDegrees;
        framePitchOffset += pitchDegrees;
    }

    @Override
    public void setArmorStandLimb(Limb limb, float xDeg, float yDeg, float zDeg) {
        if (!armorStandRig) {
            return;
        }
        MetadataContainer meta = entityGroup.primary().metadata();
        meta.beginOverlay();
        try {
            switch (limb) {
                case HEAD -> meta.setArmorStandHeadRotation(xDeg, yDeg, zDeg);
                case BODY -> meta.setArmorStandBodyRotation(xDeg, yDeg, zDeg);
                case LEFT_ARM -> meta.setArmorStandLeftArmRotation(xDeg, yDeg, zDeg);
                case RIGHT_ARM -> meta.setArmorStandRightArmRotation(xDeg, yDeg, zDeg);
                case LEFT_LEG -> meta.setArmorStandLeftLegRotation(xDeg, yDeg, zDeg);
                case RIGHT_LEG -> meta.setArmorStandRightLegRotation(xDeg, yDeg, zDeg);
            }
        } finally {
            meta.endOverlay();
        }
    }

    @Override
    public void setPose(EntityPose pose) {
        MetadataContainer meta = entityGroup.primary().metadata();
        meta.beginOverlay();
        try {
            pet.appearance().applyPose(meta, pose);
        } finally {
            meta.endOverlay();
        }
    }

    @Override
    public void applyTraitOverlay(MetadataTrait trait) {
        MetadataContainer meta = entityGroup.primary().metadata();
        meta.beginOverlay();
        try {
            trait.apply(meta, entityType);
        } finally {
            meta.endOverlay();
        }
    }

    @Override
    public void clearTraitOverlays() {
        entityGroup.primary().metadata().clearOverlays();
    }

    @Override
    public void playEntityAnimation(EntityAnimation animation) {
        if ((capabilityFlags & EntityCapabilities.FLAG_LIVING) == 0) {
            return;
        }
        if ((animation == EntityAnimation.SWING_MAIN_ARM || animation == EntityAnimation.SWING_OFF_HAND)
            && (capabilityFlags & EntityCapabilities.FLAG_ARM_SWING) == 0) {
            return;
        }
        WrapperPlayServerEntityAnimation.EntityAnimationType peType = switch (animation) {
            case SWING_MAIN_ARM -> WrapperPlayServerEntityAnimation.EntityAnimationType.SWING_MAIN_ARM;
            case HURT -> WrapperPlayServerEntityAnimation.EntityAnimationType.HURT;
            case WAKE_UP -> WrapperPlayServerEntityAnimation.EntityAnimationType.WAKE_UP;
            case SWING_OFF_HAND -> WrapperPlayServerEntityAnimation.EntityAnimationType.SWING_OFF_HAND;
            case CRITICAL_HIT -> WrapperPlayServerEntityAnimation.EntityAnimationType.CRITICAL_HIT;
            case MAGIC_CRITICAL_HIT -> WrapperPlayServerEntityAnimation.EntityAnimationType.MAGIC_CRITICAL_HIT;
        };
        entityGroup.sendAnimation(peType);
    }

    @Override
    public void playEntityStatus(int status) {
        if ((capabilityFlags & EntityCapabilities.FLAG_LIVING) == 0) {
            return;
        }
        entityGroup.sendStatus(status);
    }

    @Override
    public void spawnParticle(ParticleType<?> particleType, Vec3 localOffset, int count, float spread) {
        spawnParticle(new Particle<>(particleType), localOffset.x(), localOffset.y(), localOffset.z(), count, spread);
    }

    @Override
    public void spawnParticle(Particle<?> particle, Vec3 localOffset, int count, float spread) {
        spawnParticle(particle, localOffset.x(), localOffset.y(), localOffset.z(), count, spread);
    }

    @Override
    public void spawnParticle(Particle<?> particle, double ox, double oy, double oz, int count, float spread) {
        if (fastPet != null) {
            entityGroup.sendParticle(particle, fastPet.renderX() + ox, fastPet.renderY() + oy, fastPet.renderZ() + oz, count, spread);
        } else {
            Vec3 pos = pet.renderPosition();
            entityGroup.sendParticle(particle, pos.x() + ox, pos.y() + oy, pos.z() + oz, count, spread);
        }
    }

    @Override
    public void playSound(Sound sound, float volume, float pitch) {
        if (!emitWorldEffects || sound == null) {
            return;
        }
        com.github.retrooper.packetevents.protocol.sound.Sound peSound = SOUND_CACHE.computeIfAbsent(sound, s -> {
            NamespacedKey key = Registry.SOUNDS.getKey(s);
            return key != null ? Sounds.getByName(key.asString()) : null;
        });
        playPacketSound(peSound, volume, pitch);
    }

    @Override
    public void playPacketSound(com.github.retrooper.packetevents.protocol.sound.Sound sound, float volume, float pitch) {
        if (!emitWorldEffects || sound == null
            || !entityGroup.primary().metadata().schema().isSoundSupported(sound)) {
            return;
        }
        if (fastPet != null) {
            entityGroup.sendSound(sound, fastPet.renderX(), fastPet.renderY(), fastPet.renderZ(), volume, pitch);
        } else {
            Vec3 pos = pet.renderPosition();
            entityGroup.sendSound(sound, pos.x(), pos.y(), pos.z(), volume, pitch);
        }
    }

    @Override
    public void setDisplayTransform(
        float scaleX, float scaleY, float scaleZ,
        float rotX, float rotY, float rotZ, float rotW,
        int interpolationDuration
    ) {
        if ((capabilityFlags & EntityCapabilities.FLAG_DISPLAY_TRANSFORM) == 0) {
            return;
        }
        MetadataContainer meta = entityGroup.primary().metadata();
        meta.beginOverlay();
        try {
            meta.setDisplayInterpolationDuration(interpolationDuration);
            meta.setDisplayScale(scaleX, scaleY, scaleZ);
            meta.setDisplayLeftRotation(rotX, rotY, rotZ, rotW);
        } finally {
            meta.endOverlay();
        }
    }

    @Override
    public void setEquipmentOverlay(EquipmentSlot slot, ItemSpec item) {
        if ((capabilityFlags & EntityCapabilities.FLAG_LIVING) == 0) {
            return;
        }
        if ((slot == EquipmentSlot.MAIN_HAND || slot == EquipmentSlot.OFF_HAND)
            && (capabilityFlags & EntityCapabilities.FLAG_HAND_ITEM) == 0) {
            return;
        }
        var mirrorSource = (item != null && item.skullSkin() instanceof SkinSpec.Mirror) ? pet.owner() : null;
        entityGroup.primary().setEquipmentOverlay(slot, ItemSpecConverter.toPacketEvents(item, mirrorSource));
    }

    @Override
    public void clearEquipmentOverlays() {
        entityGroup.primary().clearEquipmentOverlays();
    }

    @Override
    public Optional<Vec3> findNearestPlayerPos(double radius) {
        if (spatialGrid == null) {
            return Optional.empty();
        }
        UUID worldId = null;
        if (fastPet != null) {
            worldId = fastPet.worldId();
            return worldId != null
                ? spatialGrid.findNearestPlayerPos(worldId, pet.ownerUuid(), fastPet.renderX(), fastPet.renderY(), fastPet.renderZ(), radius)
                : Optional.empty();
        }
        World world = pet.world();
        if (world != null) {
            worldId = world.getUID();
        }
        if (worldId == null) {
            return Optional.empty();
        }
        Vec3 pos = pet.renderPosition();
        return spatialGrid.findNearestPlayerPos(worldId, pet.ownerUuid(), pos.x(), pos.y(), pos.z(), radius);
    }

    @Override
    public void overrideTargetProvider(TargetProvider provider) {
        pet.navigator().setTargetProvider(provider);
    }

    @Override
    public void restoreDefaultTargetProvider() {
        pet.navigator().resetToDefaultTarget();
    }
}
