package com.aether.pets.action.script;

import com.aether.pets.api.action.ActionContext;
import com.aether.gui.item.GuiItemSpec;
import com.aether.pets.api.appearance.MetadataTrait;
import com.aether.pets.appearance.EntityCapabilities;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.sound.Sound;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/**
 * Immutable load-time compiled effect/state instruction with pre-baked sound scaling,
 * particle count scaling, and entity specialization guards so runtime execution runs branch-free.
 */
public final class ActionOp {

    public static final byte OP_SOUND = 1;
    public static final byte OP_PARTICLE = 2;
    public static final byte OP_POSE = 3;
    public static final byte OP_TRAIT = 4;
    public static final byte OP_STATUS = 5;
    public static final byte OP_ANIM = 6;
    public static final byte OP_EQUIP = 7;
    public static final byte OP_LIMB = 8;
    public static final byte OP_DISPLAY = 9;

    public record KeyframeOp(int tick, ActionOp op) {
    }

    public record PeriodicOp(
        int intervalTicks,
        int fromTick,
        int toTick,
        int phaseOffset,
        double orbitRadius,
        double orbitSpeed,
        ActionOp op
    ) {
        public void executeAt(ActionContext ctx, int tick) {
            if (tick < fromTick || (toTick > 0 && tick >= toTick)) {
                return;
            }
            if (((tick - phaseOffset) % intervalTicks) != 0) {
                return;
            }
            if (orbitRadius > 0.0 && op.kind == OP_PARTICLE) {
                double angle = tick * orbitSpeed;
                double rx = op.ox + com.aether.common.math.FastTrig.cos(angle) * orbitRadius;
                double rz = op.oz + com.aether.common.math.FastTrig.sin(angle) * orbitRadius;
                ctx.spawnParticle(op.particle, rx, op.oy, rz, op.count, op.f1);
                return;
            }
            op.execute(ctx);
        }
    }

    private final byte kind;
    private final @Nullable Sound sound;
    private final @Nullable Particle<?> particle;
    private final @Nullable EntityPose pose;
    private final @Nullable MetadataTrait trait;
    private final @Nullable ActionContext.EntityAnimation animation;
    private final @Nullable ActionContext.Limb limb;
    private final @Nullable EquipmentSlot equipSlot;
    private final @Nullable GuiItemSpec equipItem;
    private final @Nullable Set<EntityType> allowedEntities;
    private final double ox;
    private final double oy;
    private final double oz;
    private final int count;
    private final float f1;
    private final float f2;
    private final float f3;
    private final float f4;
    private final float f5;
    private final float f6;
    private final float f7;
    private final int i1;

    private ActionOp(
        byte kind,
        @Nullable Sound sound,
        @Nullable Particle<?> particle,
        @Nullable EntityPose pose,
        @Nullable MetadataTrait trait,
        @Nullable ActionContext.EntityAnimation animation,
        @Nullable ActionContext.Limb limb,
        @Nullable EquipmentSlot equipSlot,
        @Nullable GuiItemSpec equipItem,
        @Nullable Set<EntityType> allowedEntities,
        double ox,
        double oy,
        double oz,
        int count,
        float f1,
        float f2,
        float f3,
        float f4,
        float f5,
        float f6,
        float f7,
        int i1
    ) {
        this.kind = kind;
        this.sound = sound;
        this.particle = particle;
        this.pose = pose;
        this.trait = trait;
        this.animation = animation;
        this.limb = limb;
        this.equipSlot = equipSlot;
        this.equipItem = equipItem;
        this.allowedEntities = allowedEntities;
        this.ox = ox;
        this.oy = oy;
        this.oz = oz;
        this.count = count;
        this.f1 = f1;
        this.f2 = f2;
        this.f3 = f3;
        this.f4 = f4;
        this.f5 = f5;
        this.f6 = f6;
        this.f7 = f7;
        this.i1 = i1;
    }

    public static ActionOp sound(Sound sound, float volume, float pitch) {
        return new ActionOp(OP_SOUND, sound, null, null, null, null, null, null, null, null,
            0, 0, 0, 0, volume, pitch, 0, 0, 0, 0, 0, 0);
    }

    public static ActionOp particle(Particle<?> particle, double ox, double oy, double oz, int count, float spread) {
        return new ActionOp(OP_PARTICLE, null, particle, null, null, null, null, null, null, null,
            ox, oy, oz, count, spread, 0, 0, 0, 0, 0, 0, 0);
    }

    public static ActionOp pose(EntityPose pose) {
        return new ActionOp(OP_POSE, null, null, pose, null, null, null, null, null, null,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    public static ActionOp trait(MetadataTrait trait, @Nullable Set<EntityType> allowedEntities) {
        return new ActionOp(OP_TRAIT, null, null, null, trait, null, null, null, null, allowedEntities,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    public static ActionOp status(int statusId, @Nullable Set<EntityType> allowedEntities) {
        return new ActionOp(OP_STATUS, null, null, null, null, null, null, null, null, allowedEntities,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, statusId);
    }

    public static ActionOp animation(ActionContext.EntityAnimation animation) {
        return new ActionOp(OP_ANIM, null, null, null, null, animation, null, null, null, null,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    public static ActionOp equipment(EquipmentSlot slot, GuiItemSpec item) {
        return new ActionOp(OP_EQUIP, null, null, null, null, null, null, slot, item, null,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    public static ActionOp limb(ActionContext.Limb limb, float xDeg, float yDeg, float zDeg) {
        return new ActionOp(OP_LIMB, null, null, null, null, null, limb, null, null, null,
            0, 0, 0, 0, xDeg, yDeg, zDeg, 0, 0, 0, 0, 0);
    }

    public static ActionOp displayTransform(
        float sx, float sy, float sz,
        float rx, float ry, float rz, float rw,
        int interpTicks
    ) {
        return new ActionOp(OP_DISPLAY, null, null, null, null, null, null, null, null, null,
            0, 0, 0, 0, sx, sy, sz, rx, ry, rz, rw, interpTicks);
    }

    public byte kind() {
        return kind;
    }

    public @Nullable Sound sound() {
        return sound;
    }

    public @Nullable Particle<?> particle() {
        return particle;
    }

    /**
     * Load/specialization-time filter eliminating inapplicable instructions before runtime ticks.
     */
    public boolean appliesTo(EntityType type) {
        if (type == null) {
            return true;
        }
        return switch (kind) {
            case OP_TRAIT -> allowedEntities == null || allowedEntities.contains(type);
            case OP_STATUS -> EntityCapabilities.isLiving(type)
                && (allowedEntities == null || allowedEntities.contains(type));
            case OP_LIMB -> type.equals(EntityTypes.ARMOR_STAND);
            case OP_DISPLAY -> EntityCapabilities.supportsDisplayTransform(type);
            case OP_ANIM -> EntityCapabilities.isLiving(type)
                && ((animation != ActionContext.EntityAnimation.SWING_MAIN_ARM
                && animation != ActionContext.EntityAnimation.SWING_OFF_HAND)
                || EntityCapabilities.supportsArmSwing(type));
            case OP_EQUIP -> EntityCapabilities.isLiving(type)
                && ((equipSlot != EquipmentSlot.MAIN_HAND && equipSlot != EquipmentSlot.OFF_HAND)
                || EntityCapabilities.supportsHandItem(type));
            default -> true;
        };
    }

    public void execute(ActionContext ctx) {
        switch (kind) {
            case OP_SOUND -> ctx.playPacketSound(sound, f1, f2);
            case OP_PARTICLE -> ctx.spawnParticle(particle, ox, oy, oz, count, f1);
            case OP_POSE -> ctx.setPose(pose);
            case OP_TRAIT -> ctx.applyTraitOverlay(trait);
            case OP_STATUS -> ctx.playEntityStatus(i1);
            case OP_ANIM -> ctx.playEntityAnimation(animation);
            case OP_EQUIP -> ctx.setEquipmentOverlay(equipSlot, equipItem);
            case OP_LIMB -> ctx.setArmorStandLimb(limb, f1, f2, f3);
            case OP_DISPLAY -> ctx.setDisplayTransform(f1, f2, f3, f4, f5, f6, f7, i1);
            default -> {
            }
        }
    }
}
