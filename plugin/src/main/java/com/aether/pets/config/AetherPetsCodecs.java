package com.aether.pets.config;

import com.aether.config.codec.CodecRegistry;
import com.aether.config.codec.ConfigCodec;
import com.aether.config.diagnostic.ConfigDecodeException;
import com.aether.config.diagnostic.DiagnosticCategory;
import com.aether.config.node.ConfigNode;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.view.ConfigSection;
import com.aether.config.view.ConfigValue;
import com.aether.pets.api.math.Vec3;

import java.util.List;
import java.util.Locale;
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

    public static final ConfigCodec<MainConfig.DatabaseType> DATABASE_TYPE = enumCodec(
        MainConfig.DatabaseType.class,
        MainConfig.DatabaseType.YAML,
        "数据库类型"
    );

    public static final ConfigCodec<MainConfig.HitboxMode> HITBOX_MODE = enumCodec(
        MainConfig.HitboxMode.class,
        MainConfig.HitboxMode.INTERACTION_ENTITY,
        "碰撞箱模式"
    );

    public static final ConfigCodec<MainConfig.BillboardMode> BILLBOARD_MODE = enumCodec(
        MainConfig.BillboardMode.class,
        MainConfig.BillboardMode.VERTICAL,
        "朝向模式"
    );

    public static CodecRegistry registerDefaults(CodecRegistry registry) {
        PaperCodecs.registerDefaults(registry);
        return registry
            .register(Vec3.class, VEC3)
            .register(MainConfig.DatabaseType.class, DATABASE_TYPE)
            .register(MainConfig.HitboxMode.class, HITBOX_MODE)
            .register(MainConfig.BillboardMode.class, BILLBOARD_MODE);
    }

    public static int parseArgbColor(ConfigSection section, String key, int defaultValue) {
        if (!section.has(key)) {
            return defaultValue;
        }
        return decodeArgb(section.valueExact(key), defaultValue);
    }

    public static int decodeArgb(String raw, int defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        String trimmed = raw.trim();
        if (trimmed.equalsIgnoreCase("transparent") || trimmed.equalsIgnoreCase("none")) {
            return 0;
        }
        if (trimmed.equalsIgnoreCase("default")) {
            return 0x40000000;
        }
        String hex = trimmed;
        if (hex.startsWith("#")) {
            hex = hex.substring(1);
        } else if (hex.startsWith("0x") || hex.startsWith("0X")) {
            hex = hex.substring(2);
        } else {
            try {
                return Integer.parseInt(trimmed);
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        try {
            if (hex.length() == 6) {
                return (0xFF << 24) | Integer.parseUnsignedInt(hex, 16);
            }
            if (hex.length() == 8) {
                return Integer.parseUnsignedInt(hex, 16);
            }
        } catch (NumberFormatException ignored) {
        }
        return defaultValue;
    }

    private static int decodeArgb(ConfigValue value, int defaultValue) {
        String raw = value.asString(null);
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        String trimmed = raw.trim();
        if (trimmed.equalsIgnoreCase("default")) {
            return 0x40000000;
        }
        if (!trimmed.contains(",") && !trimmed.startsWith("#")
            && !trimmed.startsWith("0x") && !trimmed.startsWith("0X")
            && !trimmed.equalsIgnoreCase("transparent") && !trimmed.equalsIgnoreCase("none")) {
            try {
                return Integer.parseInt(trimmed);
            } catch (NumberFormatException ignored) {
                value.diagnostics().warn(
                    DiagnosticCategory.TYPE,
                    value.span(),
                    value.path(),
                    "无效的 ARGB 颜色 '" + raw + "'（期望 #AARRGGBB、#RRGGBB、'transparent' 或整数）。"
                );
                return defaultValue;
            }
        }
        try {
            return PaperCodecs.BUKKIT_COLOR.decode(value).asARGB();
        } catch (ConfigDecodeException ex) {
            value.diagnostics().warn(
                DiagnosticCategory.TYPE,
                value.span(),
                value.path(),
                ex.getMessage() + "，已回退默认值。"
            );
            return defaultValue;
        }
    }

    private static <E extends Enum<E>> ConfigCodec<E> enumCodec(Class<E> type, E fallback, String label) {
        return ConfigCodec.of(
            value -> {
                String raw = value.asString(fallback.name());
                if (raw == null || raw.isBlank()) {
                    return fallback;
                }
                try {
                    return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException ex) {
                    value.diagnostics().warn(
                        DiagnosticCategory.TYPE,
                        value.span(),
                        value.path(),
                        "未知的" + label + " '" + raw + "'，已回退为 " + fallback.name() + "。"
                    );
                    return fallback;
                }
            },
            (enumVal, ctx) -> ConfigNode.ScalarNode.of(enumVal.name())
        );
    }
}
