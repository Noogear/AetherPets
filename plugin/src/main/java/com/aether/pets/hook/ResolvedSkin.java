package com.aether.pets.hook;

import com.destroystokyo.paper.profile.ProfileProperty;
import com.github.retrooper.packetevents.protocol.player.TextureProperty;
import org.jetbrains.annotations.Nullable;

/**
 * Resolved Mojang-signed skin texture pair.
 */
public record ResolvedSkin(String value, @Nullable String signature) {

    public TextureProperty toTextureProperty() {
        return new TextureProperty("textures", value, signature);
    }

    public ProfileProperty toProfileProperty() {
        if (signature != null && !signature.isBlank()) {
            return new ProfileProperty("textures", value, signature);
        }
        return new ProfileProperty("textures", value);
    }
}
