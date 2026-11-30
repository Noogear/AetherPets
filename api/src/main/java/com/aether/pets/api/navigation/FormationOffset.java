package com.aether.pets.api.navigation;

import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.pet.ActivePet;

/**
 * Computes the desired hovering offset relative to a resolved {@link TargetPoint}.
 */
@FunctionalInterface
public interface FormationOffset {

    Vec3 computeOffset(TargetPoint target, ActivePet pet);
}
