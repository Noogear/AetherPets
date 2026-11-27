package com.aetherpets.api.navigation;

import com.aetherpets.api.math.Vec3;

/**
 * Runtime navigation controller for a spawned pet.
 */
public interface PetNavigator {

    TargetProvider getTargetProvider();

    void setTargetProvider(TargetProvider provider);

    void resetToDefaultTarget();

    Vec3 getCurrentVelocity();

    boolean isStuck();

    boolean isOwnerStationary();

    int getOwnerStationaryTicks();
}
