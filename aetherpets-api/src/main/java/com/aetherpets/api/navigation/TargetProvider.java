package com.aetherpets.api.navigation;

import com.aetherpets.api.pet.ActivePet;

import java.util.Optional;

/**
 * Resolves the target point for a pet (default: owner shoulder; extensible for combat or patrol targets).
 */
@FunctionalInterface
public interface TargetProvider {

    Optional<TargetPoint> resolveTarget(ActivePet pet);
}
