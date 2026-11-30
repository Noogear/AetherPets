package com.aether.pets.api.pet;

import com.aether.pets.api.action.ActionStateMachine;
import com.aether.pets.api.action.PetAction;
import com.aether.pets.api.appearance.PetAppearance;
import com.aether.pets.api.math.Rotation;
import com.aether.pets.api.math.Vec3;
import com.aether.pets.api.navigation.PetNavigator;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.UUID;

/**
 * Runtime handle for a currently spawned floating virtual pet.
 */
public interface ActivePet {

    UUID ownerUuid();

    @Nullable Player owner();

    PetDefinition definition();

    PetAppearance appearance();

    World world();

    Vec3 physicsPosition();

    Vec3 renderPosition();

    Rotation rotation();

    boolean isSpawned();

    int primaryEntityId();

    @Nullable Integer hitboxEntityId();

    Set<UUID> viewers();

    PetNavigator navigator();

    ActionStateMachine actionMachine();

    void setNickname(@Nullable String nickname, boolean visible);

    void setCustomEquipment(EquipmentSlot slot, @Nullable ItemStack item);

    void clearCustomEquipment();

    boolean playAction(PetAction action);

    boolean stopAction(String actionId);

    void teleport(World world, Vec3 position);

    void despawn();
}
