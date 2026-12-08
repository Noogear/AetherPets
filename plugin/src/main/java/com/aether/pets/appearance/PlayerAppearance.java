package com.aether.pets.appearance;

import com.aether.packet.MetadataContainer;

import com.aether.item.GuiItemSpec;
import com.aether.hook.skin.SkinSource;
import com.aether.pets.api.appearance.*;
import com.aether.hook.skin.SkinService.ResolvedSkin;
import com.aether.hook.skin.SkinService;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.player.TextureProperty;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * Virtual {@code PLAYER} appearance supporting static textures, async named/URL lookups,
 * and live {@code mirror} of the owner's skin via {@link SkinService}.
 */
public final class PlayerAppearance implements PetAppearance {

    private static final byte ALL_SKIN_LAYERS = 0x7F;

    private final double scale;
    private final @Nullable SkinSource skin;
    private final List<MetadataTrait> traits;
    private final Map<EquipmentSlot, GuiItemSpec> equipment;

    public PlayerAppearance(
        double scale,
        @Nullable SkinSource skin,
        List<MetadataTrait> traits,
        Map<EquipmentSlot, GuiItemSpec> equipment
    ) {
        this.scale = scale;
        this.skin = skin;
        this.traits = List.copyOf(traits);
        EnumMap<EquipmentSlot, GuiItemSpec> copy = new EnumMap<>(EquipmentSlot.class);
        if (equipment != null) {
            copy.putAll(equipment);
        }
        this.equipment = Collections.unmodifiableMap(copy);
    }

    public @Nullable SkinSource skin() {
        return skin;
    }

    @Override
    public String typeId() {
        return "player";
    }

    @Override
    public EntityType entityType() {
        return EntityTypes.PLAYER;
    }

    @Override
    public double scale() {
        return scale;
    }

    @Override
    public double eyeHeight() {
        return 1.62;
    }

    @Override
    public boolean supportsArmorStandRig() {
        return false;
    }

    @Override
    public List<MetadataTrait> traits() {
        return traits;
    }

    @Override
    public Map<EquipmentSlot, GuiItemSpec> equipment() {
        return equipment;
    }

    @Override
    public void applyInitialState(MetadataContainer writer, Player owner) {
        writer.setSilent(true);
        writer.setNoGravity(true);
        writer.setPlayerSkinParts(ALL_SKIN_LAYERS);
        for (MetadataTrait trait : traits) {
            trait.apply(writer, EntityTypes.PLAYER);
        }
    }

    @Override
    public void applyPose(MetadataContainer writer, EntityPose pose) {
        if (pose == null) {
            return;
        }
        if (pose == EntityPose.SITTING) {
            writer.setPose(EntityPose.CROUCHING);
            return;
        }
        if (pose == EntityPose.STANDING
            || pose == EntityPose.CROUCHING
            || pose == EntityPose.SLEEPING
            || pose == EntityPose.FALL_FLYING
            || pose == EntityPose.SWIMMING
            || pose == EntityPose.SPIN_ATTACK) {
            writer.setPose(pose);
        }
    }

    public UserProfile buildUserProfile(UUID entityUuid, Player owner, @Nullable SkinService skinService) {
        List<TextureProperty> properties = List.of();
        if (skin instanceof SkinSource.Mirror) {
            if (skinService != null) {
                Optional<ResolvedSkin> resolved = skinService.resolveMirror(owner);
                if (resolved.isPresent()) {
                    properties = List.of(com.aether.packet.PacketItemFactory.toTextureProperty(resolved.get()));
                }
            } else {
                User user = PacketEvents.getAPI().getPlayerManager().getUser(owner);
                if (user != null && user.getProfile() != null) {
                    properties = user.getProfile().getTextureProperties();
                }
            }
        } else if (skin instanceof SkinSource.Texture texture) {
            properties = List.of(new TextureProperty("textures", texture.value(), texture.signature()));
        } else if (skin instanceof SkinSource.Named named && skinService != null) {
            Optional<ResolvedSkin> cached = skinService.getCachedNamed(named.identifier());
            if (cached.isPresent()) {
                properties = List.of(com.aether.packet.PacketItemFactory.toTextureProperty(cached.get()));
            }
        }
        return new UserProfile(entityUuid, "", properties);
    }
}
