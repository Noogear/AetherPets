package com.aether.pets.config;

import com.aether.config.codec.CodecRegistry;
import com.aether.config.codec.ConfigCodec;
import com.aether.config.diagnostic.ConfigDecodeException;
import com.aether.config.node.ConfigNode;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.view.ConfigSection;
import com.aether.pets.api.math.Vec3;

import java.util.List;
import java.util.Set;

/**
 * Registers Paper/Adventure and AetherPets domain {@link ConfigCodec}s onto {@link CodecRegistry}.
 */
public final class AetherPetsCodecs {

    private static final Set<String> VEC3_KEYS = Set.of("x", "y", "z");

    private AetherPetsCodecs() {
    }

    public static final ConfigCodec<Vec3> VEC3 = ConfigCodec.of(
        value -> {
            ConfigSection sec = value.asSection();
            if (sec.isEmpty()) {
                throw new ConfigDecodeException("三维向量必须为包含 x/y/z 的映射");
            }
            sec.warnUnknownKeys(VEC3_KEYS);
            return new Vec3(
                sec.getDouble("x", 0.0),
                sec.getDouble("y", 0.0),
                sec.getDouble("z", 0.0)
            );
        },
        (vec, ctx) -> ConfigNode.MapNode.ofEntries(List.of(
            ConfigNode.MapEntry.of("x", ConfigNode.ScalarNode.of(vec.x())),
            ConfigNode.MapEntry.of("y", ConfigNode.ScalarNode.of(vec.y())),
            ConfigNode.MapEntry.of("z", ConfigNode.ScalarNode.of(vec.z()))
        ))
    );

    public static final ConfigCodec<MainConfig.HitboxMode> HITBOX_MODE = PaperCodecs.lenientEnumCodec(
        MainConfig.HitboxMode.class,
        MainConfig.HitboxMode.INTERACTION_ENTITY,
        "碰撞箱模式"
    );

    public static final ConfigCodec<MainConfig.BillboardMode> BILLBOARD_MODE = PaperCodecs.lenientEnumCodec(
        MainConfig.BillboardMode.class,
        MainConfig.BillboardMode.VERTICAL,
        "朝向模式"
    );

    public static CodecRegistry registerDefaults(CodecRegistry registry) {
        PaperCodecs.registerDefaults(registry);
        com.aether.item.ItemCodecs.registerDefaults(registry);
        return registry
            .register(Vec3.class, VEC3)
            .register(MainConfig.HitboxMode.class, HITBOX_MODE)
            .register(MainConfig.BillboardMode.class, BILLBOARD_MODE);
    }
}
