package com.aether.pets.action;

import com.aether.pets.api.action.ActionContext;
import com.aether.item.GuiItemSpec;
import com.aether.pets.api.appearance.MetadataTrait;
import com.aether.hook.skin.SkinSource;
import com.aether.math.spatial.Vec3;
import com.aether.pets.api.navigation.TargetProvider;
import com.aether.pets.api.pet.ActivePet;
import com.aether.pets.appearance.EntityCapabilities;
import com.aether.packet.MetadataContainer;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.packet.PacketItemFactory;
import com.aether.pets.packet.VirtualEntityGroup;
import com.aether.pets.pet.ActivePetImpl;
import com.aether.packet.WorldSpatialGrid;
import com.aether.common.math.FastTrig;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleType;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.sound.Sounds;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

/**
 * Concrete {@link ActionContext} routing all action visuals, sounds, equipment overlays,
 * and spatial lookups purely through PacketEvents with O(1) precomputed capability bitmasks
 * and zero per-tick {@link Vec3} allocations on hot render paths.
 */
public final class ActionContextImpl implements ActionContext {

    private static final Cache<Sound, Optional<com.github.retrooper.packetevents.protocol.sound.Sound>> SOUND_CACHE =
        Caffeine.newBuilder().maximumSize(2048).build();

    private static final int INITIAL_EFFECT_CAPACITY = 8;
    private static final byte EFFECT_PARTICLE = 1;
    private static final byte EFFECT_SOUND = 2;
    private static final byte EFFECT_ANIMATION = 3;
    private static final byte EFFECT_STATUS = 4;

    private final ActivePet pet;
    private final @Nullable ActivePetImpl fastPet;
    private final VirtualEntityGroup entityGroup;
    private final EntityType entityType;
    private final int capabilityFlags;
    private final boolean armorStandRig;
    private final boolean emitWorldEffects;
    private final @Nullable WorldSpatialGrid spatialGrid;
    private final @Nullable PacketItemFactory itemFactory;
    private @Nullable PacketItemFactory fallbackItemFactory;

    private double frameOffsetX;
    private double frameOffsetY;
    private double frameOffsetZ;
    private float frameYawOffset;
    private float framePitchOffset;
    private int metadataOverlayDepth;

    // Pre-allocated deferred effect buffers so particles/sounds/animations flush AFTER movement & metadata
    private int effectCount;
    private byte[] effectKinds = new byte[INITIAL_EFFECT_CAPACITY];
    private Object[] effectPayloads = new Object[INITIAL_EFFECT_CAPACITY];
    private double[] effectOx = new double[INITIAL_EFFECT_CAPACITY];
    private double[] effectOy = new double[INITIAL_EFFECT_CAPACITY];
    private double[] effectOz = new double[INITIAL_EFFECT_CAPACITY];
    private int[] effectInts = new int[INITIAL_EFFECT_CAPACITY];
    private float[] effectFloatA = new float[INITIAL_EFFECT_CAPACITY];
    private float[] effectFloatB = new float[INITIAL_EFFECT_CAPACITY];

    public ActionContextImpl(
        ActivePet pet,
        VirtualEntityGroup entityGroup,
        boolean emitWorldEffects,
        @Nullable WorldSpatialGrid spatialGrid
    ) {
        this(pet, entityGroup, emitWorldEffects, spatialGrid, null);
    }

    public ActionContextImpl(
        ActivePet pet,
        VirtualEntityGroup entityGroup,
        boolean emitWorldEffects,
        @Nullable WorldSpatialGrid spatialGrid,
        @Nullable PacketItemFactory itemFactory
    ) {
        this.pet = pet;
        this.fastPet = pet instanceof ActivePetImpl impl ? impl : null;
        this.entityGroup = entityGroup;
        this.entityType = entityGroup.primary().entityType();
        this.capabilityFlags = EntityCapabilities.flags(entityType);
        this.armorStandRig = pet.appearance().supportsArmorStandRig();
        this.emitWorldEffects = emitWorldEffects;
        this.spatialGrid = spatialGrid;
        this.itemFactory = itemFactory;
    }

    public void beginFrame() {
        frameOffsetX = 0.0;
        frameOffsetY = 0.0;
        frameOffsetZ = 0.0;
        frameYawOffset = 0.0f;
        framePitchOffset = 0.0f;
    }

    /**
     * Rotates the accumulated pet-local offsets (X=right, Y=up, Z=forward) into world coordinates
     * using the pet's base facing yaw.
     */
    public void resolveWorldOffset(float baseYawDegrees, double[] outXyz) {
        double rx = frameOffsetX;
        double ry = frameOffsetY;
        double fz = frameOffsetZ;
        if (rx == 0.0 && fz == 0.0) {
            outXyz[0] = 0.0;
            outXyz[1] = ry;
            outXyz[2] = 0.0;
            return;
        }
        double yawRad = Math.toRadians(baseYawDegrees);
        double cos = FastTrig.cos(yawRad);
        double sin = FastTrig.sin(yawRad);
        outXyz[0] = -rx * cos - fz * sin;
        outXyz[1] = ry;
        outXyz[2] = -rx * sin + fz * cos;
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

    public int pendingEffectCount() {
        return effectCount;
    }

    public boolean isHeadLimbOverridden() {
        return armorStandRig
            && entityGroup.primary().metadata().hasOverlayAt(MetadataSchemaRegistry.ARMOR_STAND_HEAD_ROT);
    }

    public void clearPendingEffects() {
        if (effectCount > 0) {
            Arrays.fill(effectPayloads, 0, effectCount, null);
            effectCount = 0;
        }
    }

    /**
     * Flushes queued particles, sounds, animations, and entity statuses at the resolved render
     * transform so packets are always emitted after position and metadata updates.
     */
    public void flushEffects(double renderX, double renderY, double renderZ, float facingYawDegrees) {
        int count = effectCount;
        if (count == 0) {
            return;
        }
        if (entityGroup.viewerKeysView().isEmpty()) {
            clearPendingEffects();
            return;
        }
        double yawRad = Math.toRadians(facingYawDegrees);
        double cos = FastTrig.cos(yawRad);
        double sin = FastTrig.sin(yawRad);

        try {
            var globalCfg = fastPet != null ? fastPet.globalSettings() : com.aether.pets.action.script.ActionTriggerConfig.GlobalSettings.DEFAULT;
            float particleSpeed = fastPet != null ? (float) fastPet.visualSettings().particleSpeed() : 0.02f;
            for (int i = 0; i < count; i++) {
                switch (effectKinds[i]) {
                    case EFFECT_PARTICLE -> {
                        if (!globalCfg.particleEnabled() || globalCfg.particleCountScale() <= 0.0f) {
                            continue;
                        }
                        double lx = effectOx[i];
                        double ly = effectOy[i];
                        double lz = effectOz[i];
                        double wx = renderX + (-lx * cos - lz * sin);
                        double wy = renderY + ly;
                        double wz = renderZ + (-lx * sin + lz * cos);
                        entityGroup.appendParticle((Particle<?>) effectPayloads[i], wx, wy, wz, effectInts[i], effectFloatA[i], particleSpeed);
                    }
                    case EFFECT_SOUND -> {
                        if (!globalCfg.soundEnabled() || globalCfg.soundVolumeScale() <= 0.0f) {
                            continue;
                        }
                        entityGroup.appendSound(
                            (com.github.retrooper.packetevents.protocol.sound.Sound) effectPayloads[i],
                            renderX,
                            renderY,
                            renderZ,
                            effectFloatA[i],
                            effectFloatB[i]
                        );
                    }
                    case EFFECT_ANIMATION -> entityGroup.appendAnimation(
                        (WrapperPlayServerEntityAnimation.EntityAnimationType) effectPayloads[i]
                    );
                    case EFFECT_STATUS -> entityGroup.appendStatus(effectInts[i]);
                    default -> {
                    }
                }
            }
        } finally {
            Arrays.fill(effectPayloads, 0, count, null);
            effectCount = 0;
        }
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
        boolean scoped = metadataOverlayDepth == 0;
        if (scoped) {
            meta.beginOverlay();
        }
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
            if (scoped) {
                meta.endOverlay();
            }
        }
    }

    @Override
    public void beginMetadataOverlay() {
        if (metadataOverlayDepth++ == 0) {
            entityGroup.primary().metadata().beginOverlay();
        }
    }

    @Override
    public void endMetadataOverlay() {
        if (metadataOverlayDepth > 0 && --metadataOverlayDepth == 0) {
            entityGroup.primary().metadata().endOverlay();
        }
    }

    @Override
    public void setPose(EntityPose pose) {
        MetadataContainer meta = entityGroup.primary().metadata();
        boolean scoped = metadataOverlayDepth == 0;
        if (scoped) {
            meta.beginOverlay();
        }
        try {
            pet.appearance().applyPose(meta, pose);
        } finally {
            if (scoped) {
                meta.endOverlay();
            }
        }
    }

    @Override
    public void applyTraitOverlay(MetadataTrait trait) {
        MetadataContainer meta = entityGroup.primary().metadata();
        boolean scoped = metadataOverlayDepth == 0;
        if (scoped) {
            meta.beginOverlay();
        }
        try {
            trait.apply(meta, entityType);
        } finally {
            if (scoped) {
                meta.endOverlay();
            }
        }
    }

    @Override
    public void clearTraitOverlays() {
        metadataOverlayDepth = 0;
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
        queueEffect(EFFECT_ANIMATION, peType, 0.0, 0.0, 0.0, 0, 0.0f, 0.0f);
    }

    @Override
    public void playEntityStatus(int status) {
        if ((capabilityFlags & EntityCapabilities.FLAG_LIVING) == 0) {
            return;
        }
        queueEffect(EFFECT_STATUS, null, 0.0, 0.0, 0.0, status, 0.0f, 0.0f);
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
        if (particle == null) {
            return;
        }
        queueEffect(EFFECT_PARTICLE, particle, ox, oy, oz, count, spread, 0.0f);
    }

    @Override
    public void playSound(Sound sound, float volume, float pitch) {
        if (!emitWorldEffects || sound == null) {
            return;
        }
        Optional<com.github.retrooper.packetevents.protocol.sound.Sound> resolved = SOUND_CACHE.get(sound, s -> {
            NamespacedKey key = RegistryAccess.registryAccess().getRegistry(RegistryKey.SOUND_EVENT).getKey(s);
            return Optional.ofNullable(key != null ? Sounds.getByName(key.asString()) : null);
        });
        playPacketSound(resolved != null ? resolved.orElse(null) : null, volume, pitch);
    }

    @Override
    public void playPacketSound(com.github.retrooper.packetevents.protocol.sound.Sound sound, float volume, float pitch) {
        if (!emitWorldEffects || sound == null
            || !entityGroup.primary().metadata().schema().isSoundSupported(sound)) {
            return;
        }
        queueEffect(EFFECT_SOUND, sound, 0.0, 0.0, 0.0, 0, volume, pitch);
    }

    private void queueEffect(
        byte kind,
        @Nullable Object payload,
        double ox,
        double oy,
        double oz,
        int intVal,
        float floatA,
        float floatB
    ) {
        if (effectCount >= effectKinds.length) {
            int nextCap = effectKinds.length * 2;
            effectKinds = Arrays.copyOf(effectKinds, nextCap);
            effectPayloads = Arrays.copyOf(effectPayloads, nextCap);
            effectOx = Arrays.copyOf(effectOx, nextCap);
            effectOy = Arrays.copyOf(effectOy, nextCap);
            effectOz = Arrays.copyOf(effectOz, nextCap);
            effectInts = Arrays.copyOf(effectInts, nextCap);
            effectFloatA = Arrays.copyOf(effectFloatA, nextCap);
            effectFloatB = Arrays.copyOf(effectFloatB, nextCap);
        }
        int idx = effectCount++;
        effectKinds[idx] = kind;
        effectPayloads[idx] = payload;
        effectOx[idx] = ox;
        effectOy[idx] = oy;
        effectOz[idx] = oz;
        effectInts[idx] = intVal;
        effectFloatA[idx] = floatA;
        effectFloatB[idx] = floatB;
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
        boolean scoped = metadataOverlayDepth == 0;
        if (scoped) {
            meta.beginOverlay();
        }
        try {
            meta.setDisplayInterpolation(0, interpolationDuration, 0);
            meta.setDisplayScale(scaleX, scaleY, scaleZ);
            meta.setDisplayLeftRotation(rotX, rotY, rotZ, rotW);
        } finally {
            if (scoped) {
                meta.endOverlay();
            }
        }
    }

    @Override
    public void setEquipmentOverlay(EquipmentSlot slot, GuiItemSpec item) {
        if ((capabilityFlags & EntityCapabilities.FLAG_LIVING) == 0) {
            return;
        }
        if ((slot == EquipmentSlot.MAIN_HAND || slot == EquipmentSlot.OFF_HAND)
            && (capabilityFlags & EntityCapabilities.FLAG_HAND_ITEM) == 0) {
            return;
        }
        var mirrorSource = (item != null && SkinSource.parse(item.head()) instanceof SkinSource.Mirror) ? pet.owner() : null;
        entityGroup.primary().setEquipmentOverlay(slot, resolveItemFactory().toPacket(item, mirrorSource));
    }

    private PacketItemFactory resolveItemFactory() {
        if (itemFactory != null) {
            return itemFactory;
        }
        if (fastPet != null) {
            return fastPet.itemFactory();
        }
        PacketItemFactory local = fallbackItemFactory;
        if (local == null) {
            local = new PacketItemFactory();
            fallbackItemFactory = local;
        }
        return local;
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
                ? spatialGrid.findNearestPlayerPos(worldId, pet.ownerUuid(), fastPet.renderX(), fastPet.renderY(), fastPet.renderZ(), radius).map(p -> new Vec3(p.x(), p.y(), p.z()))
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
        return spatialGrid.findNearestPlayerPos(worldId, pet.ownerUuid(), pos.x(), pos.y(), pos.z(), radius).map(p -> new Vec3(p.x(), p.y(), p.z()));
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
