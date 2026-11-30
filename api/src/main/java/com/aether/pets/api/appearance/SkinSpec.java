package com.aether.pets.api.appearance;

/**
 * Skin configuration for {@code PLAYER}-typed pet appearances or skull items.
 */
public sealed interface SkinSpec permits SkinSpec.Mirror, SkinSpec.Texture, SkinSpec.Named {

    static SkinSpec mirror() {
        return Mirror.INSTANCE;
    }

    static SkinSpec texture(String value, String signature) {
        return new Texture(value, signature);
    }

    static SkinSpec named(String identifier) {
        return new Named(identifier);
    }

    final class Mirror implements SkinSpec {
        public static final Mirror INSTANCE = new Mirror();

        private Mirror() {
        }
    }

    record Texture(String value, String signature) implements SkinSpec {
    }

    record Named(String identifier) implements SkinSpec {
    }
}
