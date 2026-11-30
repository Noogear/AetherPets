package com.aether.pets.navigation;

import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.navigation.FormationOffset;
import com.aether.pets.api.navigation.TargetPoint;
import com.aether.pets.api.pet.ActivePet;
import com.aether.common.math.FastTrig;
import org.jetbrains.annotations.Nullable;

/**
 * Places the pet smoothly behind and to the right (or configured side) of the owner's shoulder
 * relative to their facing yaw.
 */
public final class ShoulderOffsetFormation implements FormationOffset {

    private final Vec3 baseOffset;

    public ShoulderOffsetFormation(Vec3 baseOffset) {
        this.baseOffset = baseOffset;
    }

    @Override
    public Vec3 computeOffset(TargetPoint target, ActivePet pet) {
        Vec3 cfg = pet.definition().shoulderOffset();
        Vec3 local = cfg != null ? cfg : baseOffset;
        double yawRad = Math.toRadians(target.yaw());
        double cos = FastTrig.cos(yawRad);
        double sin = FastTrig.sin(yawRad);

        // Minecraft yaw: 0 = +Z, 90 = -X, 180 = -Z, -90 = +X
        // Local X = right-side offset, Local Z = forward offset (negative = behind)
        double worldX = -local.x() * cos - local.z() * sin;
        double worldZ = -local.x() * sin + local.z() * cos;
        return new Vec3(worldX, local.y() + pet.definition().heightOffset(), worldZ);
    }

    /**
     * Zero-allocation primitive shoulder offset projection into {@code outXyz}.
     */
    public void computeOffsetInto(float yaw, double heightOffset, @Nullable Vec3 cfgOffset, double[] outXyz) {
        Vec3 local = cfgOffset != null ? cfgOffset : baseOffset;
        double yawRad = Math.toRadians(yaw);
        double cos = FastTrig.cos(yawRad);
        double sin = FastTrig.sin(yawRad);
        outXyz[0] = -local.x() * cos - local.z() * sin;
        outXyz[1] = local.y() + heightOffset;
        outXyz[2] = -local.x() * sin + local.z() * cos;
    }
}
