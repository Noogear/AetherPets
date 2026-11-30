package com.aether.pets.api.interaction;

import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.pet.ActivePet;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

public record InteractionContext(
    Player actor,
    ActivePet pet,
    InteractionType type,
    InteractionHand hand,
    @Nullable Vec3 hitOffset
) {
    public boolean isOwner() {
        return actor.getUniqueId().equals(pet.ownerUuid());
    }
}
