package com.aetherpets.api.navigation;

import com.aetherpets.api.math.Vec3;
import com.aetherpets.api.pet.ActivePet;

/**
 * Computes the desired hovering offset relative to a resolved {@link TargetPoint}.
 */
@FunctionalInterface
public interface FormationOffset {

    Vec3 computeOffset(TargetPoint target, ActivePet pet);
}
