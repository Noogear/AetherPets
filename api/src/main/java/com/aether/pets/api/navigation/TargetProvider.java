package com.aether.pets.api.navigation;

import com.aether.pets.api.pet.ActivePet;

import java.util.Optional;

/**
 * Resolves the target point for a pet (default: owner shoulder; extensible for combat or patrol targets).
 */
@FunctionalInterface
public interface TargetProvider {

    Optional<TargetPoint> resolveTarget(ActivePet pet);
}
