package com.aether.pets.config;

import com.aether.database.DatabaseConfig;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.NonBlank;
import com.aether.config.annotation.PostLoad;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.RequiresRestart;
import com.aether.config.annotation.Version;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.diagnostic.DiagnosticCategory;
import com.aether.config.node.SourceSpan;
import com.aether.config.paper.PaperCodecs;
import com.aether.config.paper.SoundSpec;
import com.aether.item.ItemMatcher;
import com.aether.pets.api.math.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;

/**
 * Declarative immutable schema for {@code config.yml}, bound and synchronized via {@code aether-config}.
 */
@Header({
    "AetherPets 主配置文件",
    "适配 Paper & Folia 1.21.4+ 高性能纯发包浮空宠物插件",
    "本地化消息请查看 lang/zh_CN.yml，宠物模板请查看 pets/ 目录"
})
@Version(value = 3, key = "config-version", autoBackup = true)
public record MainConfig(
    @Comment("插件默认语言（支持 zh_CN / en_US）")
    @Default("zh_CN")
    String locale,

    @Comment("主命令名、别名与描述配置（修改主命令或别名后需重启服务器生效）")
    @RequiresRestart("commands")
    CommandSettings commands,

    @Comment("数据存储配置（支持 YAML / SQLITE / MYSQL / MARIADB / POSTGRESQL）")
    DatabaseConfig database,

    @Comment("全局运行参数")
    GeneralSettings settings,

    @Comment("自动隐藏与死亡收回策略配置")
    VisibilitySettings visibility,

    @Comment("宠物自定义昵称长度、字符集、违禁词、冷却与富文本配置")
    NicknameSettings nickname,

    @Comment("浮空跟随与物理动力学参数")
    MovementSettings movement,

    @Comment("发包与视野追踪性能优化参数")
    PerformanceSettings performance,

    @Comment("发包实体交互、碰撞箱与穿戴物品风控配置")
    InteractionSettings interaction,

    @Comment("权限检查与缓存性能优化配置（支持 LuckPerms 联动）")
    PermissionSettings permissions,

    @Comment("第三方钩子开关配置")
    HooksSettings hooks,

    @Comment("宠物头顶悬浮名牌（TextDisplay）样式配置")
    NametagSettings nametag,

    @Comment("Display 展示实体与盔甲架默认渲染参数")
    VisualSettings visual
) {

    public MainConfig(
        String locale,
        CommandSettings commands,
        DatabaseConfig database,
        GeneralSettings settings,
        NicknameSettings nickname,
        MovementSettings movement,
        PerformanceSettings performance,
        InteractionSettings interaction,
        PermissionSettings permissions,
        HooksSettings hooks,
        NametagSettings nametag
    ) {
        this(
            locale, commands, database, settings, VisibilitySettings.DEFAULT,
            nickname, movement, performance, interaction, permissions, hooks, nametag, VisualSettings.DEFAULT
        );
    }

    public MainConfig {
        if (locale == null || locale.isBlank()) { locale = "zh_CN"; }
        if (commands == null) { commands = CommandSettings.DEFAULT; }
        if (database == null) {
            database = DatabaseConfig.defaults("aetherpets", "YAML", "data/storage.db", 8);
        }
        if (settings == null) {
            settings = GeneralSettings.DEFAULT;
        }
        if (visibility == null) {
            visibility = VisibilitySettings.DEFAULT;
        }
        if (nickname == null) {
            nickname = NicknameSettings.DEFAULT;
        }
        if (movement == null) {
            movement = MovementSettings.DEFAULT;
        }
        if (performance == null) {
            performance = PerformanceSettings.DEFAULT;
        }
        if (interaction == null) {
            interaction = InteractionSettings.DEFAULT;
        }
        if (permissions == null) {
            permissions = PermissionSettings.DEFAULT;
        }
        if (hooks == null) {
            hooks = HooksSettings.DEFAULT;
        }
        if (nametag == null) {
            nametag = NametagSettings.DEFAULT;
        }
        if (visual == null) {
            visual = VisualSettings.DEFAULT;
        }
    }

    public enum FilterMode {
        BLACK_LIST,
        WHITE_LIST
    }

    public record CommandSettings(
        @Default("aetherpets") String primary,
        List<String> aliases,
        @Default("AetherPets management command") String description
    ) {
        public static final CommandSettings DEFAULT = new CommandSettings(
            "aetherpets",
            List.of("pet", "pets", "ap", "apets"),
            "AetherPets management command"
        );

        public CommandSettings {
            primary = (primary == null || primary.isBlank()) ? "aetherpets" : primary.trim().toLowerCase(Locale.ROOT);
            aliases = aliases == null ? List.of("pet", "pets", "ap", "apets") : aliases.stream()
                .filter(s -> s != null && !s.isBlank()).map(s -> s.trim().toLowerCase(Locale.ROOT)).toList();
            description = (description == null || description.isBlank()) ? "AetherPets management command" : description;
        }
    }

    public record HooksSettings(
        @Comment("是否启用 SkinsRestorer 皮肤同步联动")
        @Default("true") boolean skinsRestorerEnabled,
        @Comment("是否启用 PlaceholderAPI 占位符扩展联动")
        @Default("true") boolean placeholderApiEnabled
    ) {
        public static final HooksSettings DEFAULT = new HooksSettings(true, true);
    }

    public static final class NicknameSettings {
        @Comment("宠物自定义昵称最小可见字符长度")
        @Range(min = 1, max = 64, clamp = true)
        @Default("1")
        private int minLength = 1;

        @Comment("宠物自定义昵称最大可见字符长度（不含 MiniMessage 标签）")
        @Range(min = 1, max = 128, clamp = true)
        @Default("32")
        private int maxLength = 32;

        @Comment("允许字符的正则表达式（留空表示不限制字符集）")
        @Default("")
        private String allowedPattern = "";

        @Comment("禁止包含的违禁词列表（不区分大小写子串匹配）")
        private List<String> blockedWords = List.of();

        @Comment("改名冷却时间（单位：秒，0 表示无冷却）")
        @Range(min = 0, max = 86400, clamp = true)
        @Default("0")
        private int cooldownSeconds = 0;

        @Comment("是否允许拥有 aetherpets.rename.color 权限的玩家在昵称中使用 MiniMessage 颜色/渐变标签")
        @Default("false")
        private boolean allowMiniMessage = false;

        private transient @org.jetbrains.annotations.Nullable Pattern compiledPattern;
        private transient List<String> normalizedBlockedWords = List.of();

        public static final NicknameSettings DEFAULT = new NicknameSettings();

        @PostLoad
        void compile() {
            if (minLength < 1) minLength = 1;
            if (maxLength < minLength) maxLength = minLength;
            if (cooldownSeconds < 0) cooldownSeconds = 0;
            if (allowedPattern == null || allowedPattern.isBlank()) {
                compiledPattern = null;
            } else {
                try {
                    compiledPattern = Pattern.compile(allowedPattern);
                } catch (PatternSyntaxException ignored) {
                    compiledPattern = null;
                }
            }
            blockedWords = blockedWords == null ? List.of() : List.copyOf(blockedWords);
            normalizedBlockedWords = blockedWords.stream()
                .filter(w -> w != null && !w.isBlank())
                .map(w -> w.toLowerCase(Locale.ROOT))
                .toList();
        }

        public int minLength() { return minLength; }
        public int maxLength() { return maxLength; }
        public String allowedPattern() { return allowedPattern != null ? allowedPattern : ""; }
        public List<String> blockedWords() { return blockedWords; }
        public int cooldownSeconds() { return cooldownSeconds; }
        public boolean allowMiniMessage() { return allowMiniMessage; }

        public boolean matchesAllowedPattern(String visibleText) {
            Pattern p = compiledPattern;
            if (p == null && allowedPattern != null && !allowedPattern.isBlank()) {
                try {
                    p = Pattern.compile(allowedPattern);
                    compiledPattern = p;
                } catch (PatternSyntaxException ignored) {
                    return true;
                }
            }
            return p == null || p.matcher(visibleText).matches();
        }

        public boolean containsBlockedWord(String visibleText) {
            if (normalizedBlockedWords.isEmpty()) {
                return false;
            }
            String lower = visibleText.toLowerCase(Locale.ROOT);
            for (String word : normalizedBlockedWords) {
                if (lower.contains(word)) {
                    return true;
                }
            }
            return false;
        }
    }


    public enum HitboxMode {
        INTERACTION_ENTITY,
        NATIVE,
        NONE
    }

    public enum EquipMode {
        COSMETIC,
        PHYSICAL
    }

    public enum FollowMode {
        COMFORT_HOVER,
        SHOULDER_FOLLOW
    }

    public enum BillboardMode {
        FIXED((byte) 0),
        VERTICAL((byte) 1),
        HORIZONTAL((byte) 2),
        CENTER((byte) 3);

        private final byte ordinalByte;

        BillboardMode(byte ordinalByte) {
            this.ordinalByte = ordinalByte;
        }

        public byte ordinalByte() {
            return ordinalByte;
        }
    }


    public static final class GeneralSettings {
        @Comment("新玩家首次进服默认选中的宠物模板 ID")
        @NonBlank
        @Default("allay")
        private String defaultPet = "allay";

        @Comment("新玩家首次进服是否默认开启宠物显示")
        @Default("true")
        private boolean defaultEnabled = true;

        @Comment("新玩家首次进服是否默认显示宠物头顶名牌")
        @Default("false")
        private boolean defaultNicknameVisible = false;

        @Comment("玩家修改宠物昵称后是否自动开启名牌显示")
        @Default("true")
        private boolean autoShowNametagOnRename = true;

        @Comment("是否在支持的 Paper 版本优先使用 Dialog 原生输入弹窗（关闭则使用聊天栏输入）")
        @Default("true")
        private boolean preferDialog = true;

        @Comment("主人死亡时是否立即收回宠物")
        @Default("true")
        private boolean despawnOnDeath = true;

        @Comment("宠物模板未单独指定 scale 时的全局默认缩放倍率")
        @Range(min = 0.05, max = 10.0, clamp = true)
        @Default("0.65")
        private double defaultScale = 0.65;

        @Comment("宠物模板未单独指定高度偏移时的默认 Y 轴额外偏移")
        @Range(min = -5.0, max = 5.0, clamp = true)
        @Default("0.0")
        private double defaultHeightOffset = 0.0;

        @Comment("世界过滤模式: BLACK_LIST（禁用列表）/ WHITE_LIST（仅允许白名单世界）")
        @Default("BLACK_LIST")
        private FilterMode worldFilterMode = FilterMode.BLACK_LIST;

        @Comment("禁止宠物出现的世界名称列表（忽略大小写；BLACK_LIST 模式生效）")
        private List<String> worldBlacklist = List.of("blacklisted_world");

        @Comment("仅允许宠物出现的世界名称列表（忽略大小写；WHITE_LIST 模式生效）")
        private List<String> worldWhitelist = List.of();

        private transient Set<String> normalizedBlacklist = Set.of("blacklisted_world");
        private transient Set<String> normalizedWhitelist = Set.of();

        public static final GeneralSettings DEFAULT = new GeneralSettings();

        @PostLoad
        void freeze() {
            if (defaultPet == null || defaultPet.isBlank()) {
                defaultPet = "allay";
            }
            if (worldFilterMode == null) {
                worldFilterMode = FilterMode.BLACK_LIST;
            }
            worldBlacklist = worldBlacklist == null ? List.of() : List.copyOf(worldBlacklist);
            normalizedBlacklist = worldBlacklist.stream()
                .map(s -> s.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
            worldWhitelist = worldWhitelist == null ? List.of() : List.copyOf(worldWhitelist);
            normalizedWhitelist = worldWhitelist.stream()
                .map(s -> s.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        }

        public String defaultPet() {
            return defaultPet;
        }

        public boolean defaultEnabled() {
            return defaultEnabled;
        }

        public boolean defaultNicknameVisible() {
            return defaultNicknameVisible;
        }

        public boolean autoShowNametagOnRename() {
            return autoShowNametagOnRename;
        }

        public boolean preferDialog() {
            return preferDialog;
        }

        public boolean despawnOnDeath() {
            return despawnOnDeath;
        }

        public double defaultScale() {
            return defaultScale;
        }

        public double defaultHeightOffset() {
            return defaultHeightOffset;
        }

        public FilterMode worldFilterMode() {
            return worldFilterMode;
        }

        public List<String> worldBlacklist() {
            return worldBlacklist;
        }

        public List<String> worldWhitelist() {
            return worldWhitelist;
        }

        public Set<String> normalizedBlacklist() {
            return normalizedBlacklist;
        }

        public Set<String> normalizedWhitelist() {
            return normalizedWhitelist;
        }

        public boolean isWorldAllowed(@Nullable String worldName) {
            if (worldName == null || worldName.isBlank()) {
                return false;
            }
            String lower = worldName.toLowerCase(Locale.ROOT);
            if (worldFilterMode == FilterMode.WHITE_LIST) {
                return normalizedWhitelist.contains(lower);
            }
            return !normalizedBlacklist.contains(lower);
        }
    }

    public static final class VisibilitySettings {
        @Comment("主人隐身药水生效时是否自动隐藏宠物")
        @Default("true")
        private boolean hideWhenInvisible = true;

        @Comment("主人处于隐身管理模式（vanished metadata）时是否自动隐藏宠物")
        @Default("true")
        private boolean hideWhenVanished = true;

        @Comment("主人进入战斗状态时是否暂时隐藏宠物")
        @Default("false")
        private boolean hideInCombat = false;

        @Comment("战斗隐藏持续时间（秒）")
        @Range(min = 1, max = 300, clamp = true)
        @Default("10")
        private int combatHideSeconds = 10;

        @Comment("自动隐藏宠物的玩家游戏模式列表（默认仅 SPECTATOR）")
        private List<String> hiddenGamemodes = List.of("SPECTATOR");

        private transient Set<GameMode> compiledHiddenGameModes = EnumSet.of(GameMode.SPECTATOR);

        public static final VisibilitySettings DEFAULT = new VisibilitySettings();

        @PostLoad
        void compile() {
            EnumSet<GameMode> modes = EnumSet.noneOf(GameMode.class);
            if (hiddenGamemodes != null) {
                for (String raw : hiddenGamemodes) {
                    if (raw == null || raw.isBlank()) {
                        continue;
                    }
                    try {
                        modes.add(GameMode.valueOf(raw.trim().toUpperCase(Locale.ROOT)));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
            hiddenGamemodes = hiddenGamemodes == null ? List.of() : List.copyOf(hiddenGamemodes);
            compiledHiddenGameModes = modes.isEmpty() ? Set.of() : Set.copyOf(modes);
        }

        public boolean hideWhenInvisible() {
            return hideWhenInvisible;
        }

        public boolean hideWhenVanished() {
            return hideWhenVanished;
        }

        public boolean hideInCombat() {
            return hideInCombat;
        }

        public int combatHideSeconds() {
            return combatHideSeconds;
        }

        public List<String> hiddenGamemodes() {
            return hiddenGamemodes;
        }

        public boolean isGameModeHidden(@Nullable GameMode mode) {
            return mode != null && compiledHiddenGameModes.contains(mode);
        }
    }

    public static final class MovementSettings {
        @Comment("跟随模式: COMFORT_HOVER（推荐，舒适半径内原地悬停并面向主人，转视角绝不乱跑）/ SHOULDER_FOLLOW（肩侧伴飞，静止转视角时锁定位置）")
        @Default("COMFORT_HOVER")
        private FollowMode followMode = FollowMode.COMFORT_HOVER;

        @Comment("COMFORT_HOVER 模式下的舒适悬停外半径（格；主人移动超出此距离时才温柔跟上）")
        @Range(min = 1.0, max = 8.0, clamp = true)
        @Default("2.2")
        private double comfortRadius = 2.2;

        @Comment("COMFORT_HOVER 模式下的追随停靠目标半径（格；需小于等于 comfort-radius）")
        @Range(min = 0.8, max = 6.0, clamp = true)
        @Default("1.5")
        private double stopRadius = 1.5;

        @Comment("SHOULDER_FOLLOW 模式下的默认肩部偏移（x=右肩横向，y=相对眼高垂直偏移，z=前后偏移，负数为身后）")
        private Vec3 shoulderOffset = new Vec3(0.9, 0.35, -0.75);

        @Comment("浮空移动最大速度（格/秒）")
        @Range(min = 1.0, max = 40.0, clamp = true)
        @Default("11.0")
        private double maxSpeed = 11.0;

        @Comment("临界阻尼弹簧刚度（越大跟随越紧致）")
        @Range(min = 1.0, max = 100.0, clamp = true)
        @Default("26.0")
        private double springStiffness = 26.0;

        @Comment("临界阻尼系数（抑制过冲与来回晃动）")
        @Range(min = 0.5, max = 50.0, clamp = true)
        @Default("9.8")
        private double springDamping = 9.8;

        @Comment("浮空上下呼吸起伏振幅（格，仅作用于渲染层，不漂移物理坐标）")
        @Range(min = 0.0, max = 1.5, clamp = true)
        @Default("0.14")
        private double bobbingAmplitude = 0.14;

        @Comment("浮空呼吸起伏频率（弧度/tick）")
        @Range(min = 0.01, max = 1.0, clamp = true)
        @Default("0.12")
        private double bobbingFrequency = 0.12;

        @Comment("3D 轻量避障排斥力强度（防止贴墙、地面和天花板穿模）")
        @Range(min = 0.0, max = 50.0, clamp = true)
        @Default("16.0")
        private double avoidanceStrength = 16.0;

        @Comment("与主人距离超过该值时触发安全螺旋瞬移（格）")
        @Range(min = 6.0, max = 128.0, clamp = true)
        @Default("24.0")
        private double teleportDistance = 24.0;

        @Comment("主人停止移动多久后判定为静止状态（tick，影响待机动作与发包节流，默认 20）")
        @Range(min = 1, max = 1200, clamp = true)
        @Default("20")
        private int idleDelayTicks = 20;

        @Comment("COMFORT_HOVER 模式下宠物与主人之间保持的最小个人空间半径（格）")
        @Range(min = 0.2, max = 4.0, clamp = true)
        @Default("0.85")
        private double personalRadius = 0.85;

        public static final MovementSettings DEFAULT = new MovementSettings();

        @PostLoad
        void validate() {
            if (followMode == null) {
                followMode = FollowMode.COMFORT_HOVER;
            }
            if (stopRadius > comfortRadius) {
                stopRadius = comfortRadius;
            }
            if (shoulderOffset == null) {
                shoulderOffset = new Vec3(0.9, 0.35, -0.75);
            }
        }

        public FollowMode followMode() {
            return followMode;
        }

        public double comfortRadius() {
            return comfortRadius;
        }

        public double stopRadius() {
            return stopRadius;
        }

        public Vec3 shoulderOffset() {
            return shoulderOffset;
        }

        public double maxSpeed() {
            return maxSpeed;
        }

        public double springStiffness() {
            return springStiffness;
        }

        public double springDamping() {
            return springDamping;
        }

        public double bobbingAmplitude() {
            return bobbingAmplitude;
        }

        public double bobbingFrequency() {
            return bobbingFrequency;
        }

        public double avoidanceStrength() {
            return avoidanceStrength;
        }

        public double teleportDistance() {
            return teleportDistance;
        }

        public int idleDelayTicks() {
            return idleDelayTicks;
        }

        public double personalRadius() {
            return personalRadius;
        }
    }

    public record PerformanceSettings(
        @Comment("统一视野可见距离（格，进入该范围才通过发包生成宠物）")
        @Range(min = 4.0, max = 128.0, clamp = true)
        @Default("36.0")
        double viewDistance,

        @Comment("视野差分检测周期（单位：tick；结合空间网格拓扑版本号缓存，静止时几乎零开销）")
        @Range(min = 1, max = 200, clamp = true)
        @Default("10")
        int viewerRefreshIntervalTicks,

        @Comment("主人静止且无动作时的降频同步间隔（单位：tick；设为 1 保持 20Hz 呼吸起伏丝滑无顿挫，不呼吸时底层发包器会自动零发包）")
        @Range(min = 1, max = 20, clamp = true)
        @Default("1")
        int lodIdleIntervalTicks,

        @Comment("位移静默阈值（格，低于该位移且无旋转变化时不发移动包）")
        @Range(min = 0.0001, max = 0.1, clamp = true)
        @Default("0.002")
        double moveEpsilon,

        @Comment("角度静默阈值（度，低于该角度变化时不发转向包）")
        @Range(min = 0.1, max = 15.0, clamp = true)
        @Default("1.0")
        float rotationEpsilon,

        @Comment("周期性绝对坐标纠偏间隔（单位：tick，防止相对移动定点小数累积误差）")
        @Range(min = 10, max = 400, clamp = true)
        @Default("40")
        int forceTeleportIntervalTicks,

        @Comment("专用异步分片模拟循环线程数（0 = 自动按 CPU 核心数分配 1~4 线程，也可手动固定 1~8）")
        @Range(min = 0, max = 8, clamp = true)
        @Default("0")
        int workerThreads,

        @Comment("主人状态与局部避障掩码采样间隔（单位：tick，1 = 每 tick 采样最顺滑，2 = 减半主线程采样开销）")
        @Range(min = 1, max = 10, clamp = true)
        @Default("1")
        int snapshotIntervalTicks
    ) {
        public static final PerformanceSettings DEFAULT = new PerformanceSettings(36.0, 10, 1, 0.002, 1.0f, 40, 0, 1);

        public double viewDistanceSq() {
            return viewDistance * viewDistance;
        }

        public int chunkRadius() {
            return Math.max(1, (int) Math.ceil(viewDistance / 16.0));
        }

        public double moveEpsilonSq() {
            return moveEpsilon * moveEpsilon;
        }
    }

    public record EquipFilterSettings(
        @Comment("穿戴材质过滤模式: BLACK_LIST / WHITE_LIST")
        @Default("BLACK_LIST") FilterMode filterMode,
        @Comment("禁止或仅允许穿戴的物品列表（支持原版材质、MATERIAL@CMD、#标签 与 craftengine:/itemsadder: 等自定义物品）")
        List<String> materials,
        @Comment("是否禁止穿戴带自定义名称的物品（防误投重要/绑定装备）")
        @Default("false") boolean blockNamedItems,
        @Comment("是否禁止穿戴带附魔的物品")
        @Default("false") boolean blockEnchantedItems,
        @Comment("是否禁止穿戴带自定义模型/ItemModel/PDC 数据的物品")
        @Default("false") boolean blockCustomItems,
        @Comment("用于右键一键卸下宠物装备的物品材质（默认 SHEARS）")
        @Default("SHEARS") String unequipMaterial,
        @Comment("是否允许将带有 CustomModelData / ItemModel / 头部 Equippable 的自定义物品作为帽子穿戴到宠物头部")
        @Default("true") boolean allowCustomHats
    ) {
        public static final EquipFilterSettings DEFAULT = new EquipFilterSettings(
            FilterMode.BLACK_LIST, List.of(), false, false, false, "SHEARS", true
        );

        public EquipFilterSettings(
            FilterMode filterMode,
            List<String> materials,
            boolean blockNamedItems,
            boolean blockEnchantedItems,
            boolean blockCustomItems,
            String unequipMaterial
        ) {
            this(filterMode, materials, blockNamedItems, blockEnchantedItems, blockCustomItems, unequipMaterial, true);
        }

        public EquipFilterSettings {
            if (filterMode == null) filterMode = FilterMode.BLACK_LIST;
            materials = materials == null ? List.of() : materials.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .toList();
            if (unequipMaterial == null || unequipMaterial.isBlank()) unequipMaterial = "SHEARS";
        }

        public Material resolvedUnequipMaterial() {
            Material m = Material.matchMaterial(unequipMaterial.trim());
            return m != null ? m : Material.SHEARS;
        }

        public boolean isMaterialAllowed(Material material) {
            if (material == null) {
                return false;
            }
            boolean listed = materials.stream().anyMatch(s -> s.equalsIgnoreCase(material.name()));
            return filterMode == FilterMode.WHITE_LIST ? listed : !listed;
        }

        public boolean isItemAllowed(@Nullable ItemStack item) {
            if (item == null) {
                return false;
            }
            if (materials.isEmpty()) {
                return filterMode == FilterMode.BLACK_LIST;
            }
            boolean matched = ItemMatcher.matchesAny(item, ItemMatcher.parseAll(materials));
            return filterMode == FilterMode.WHITE_LIST ? matched : !matched;
        }
    }

    public record InteractionSettings(
        @Comment("碰撞箱模式: INTERACTION_ENTITY（推荐，独立隐形发包交互盒）/ NATIVE（主实体原生碰撞）/ NONE（完全穿透）")
        @Default("INTERACTION_ENTITY")
        HitboxMode hitboxMode,

        @Range(min = 0.2, max = 4.0, clamp = true)
        @Default("0.8")
        float defaultHitboxWidth,

        @Range(min = 0.2, max = 4.0, clamp = true)
        @Default("0.9")
        float defaultHitboxHeight,

        @Comment("同玩家同实体交互包防抖窗口（毫秒，自动合并右键触发的 INTERACT 与 INTERACT_AT）")
        @Range(min = 0, max = 2000, clamp = true)
        @Default("150")
        long debounceMs,

        @Comment("是否允许主人潜行右键宠物快捷打开管理菜单")
        @Default("true")
        boolean sneakRightClickMenu,

        @Comment("是否允许主人手持可穿戴装备/物品右键宠物为其换装（手持卸装物品右键可卸下全部穿戴）")
        @Default("true")
        boolean equipEnabled,

        @Comment("右键穿戴模式: COSMETIC（纯外观投影，不消耗背包物品）/ PHYSICAL（真实消耗背包物品并在卸下时返还）")
        @Default("COSMETIC")
        EquipMode equipMode,

        @Comment("是否要求潜行（Shift+右键）携带物品时才为宠物换装（避免普通手持物品右键抚摸时误换装；空手潜行右键仍会打开菜单）")
        @Default("true")
        boolean equipRequireSneak,

        @Comment("宠物穿戴装备风控过滤与卸装工具配置")
        EquipFilterSettings equipFilter,

        @Comment("为宠物穿戴自定义装备时的提示音效（支持 none 静音或 key;volume;pitch）")
        @Default("item.armor.equip_generic;0.75;1.15")
        SoundSpec equipSound,

        @Comment("一键卸下宠物自定义穿戴装备时的提示音效")
        @Default("entity.sheep.shear;0.7;1.2")
        SoundSpec unequipSound
    ) {
        public static final InteractionSettings DEFAULT = new InteractionSettings(
            HitboxMode.INTERACTION_ENTITY, 0.8f, 0.9f, 150L, true, true, EquipMode.COSMETIC, true,
            EquipFilterSettings.DEFAULT,
            SoundSpec.of("item.armor.equip_generic", 0.75f, 1.15f),
            SoundSpec.of("entity.sheep.shear", 0.7f, 1.2f)
        );

        public InteractionSettings(
            HitboxMode hitboxMode,
            float defaultHitboxWidth,
            float defaultHitboxHeight,
            long debounceMs,
            boolean sneakRightClickMenu,
            boolean equipEnabled,
            EquipMode equipMode,
            boolean equipRequireSneak,
            EquipFilterSettings equipFilter
        ) {
            this(
                hitboxMode, defaultHitboxWidth, defaultHitboxHeight, debounceMs,
                sneakRightClickMenu, equipEnabled, equipMode, equipRequireSneak, equipFilter,
                SoundSpec.of("item.armor.equip_generic", 0.75f, 1.15f),
                SoundSpec.of("entity.sheep.shear", 0.7f, 1.2f)
            );
        }

        public InteractionSettings {
            if (hitboxMode == null) hitboxMode = HitboxMode.INTERACTION_ENTITY;
            if (equipMode == null) equipMode = EquipMode.COSMETIC;
            if (equipFilter == null) equipFilter = EquipFilterSettings.DEFAULT;
            if (equipSound == null) equipSound = SoundSpec.of("item.armor.equip_generic", 0.75f, 1.15f);
            if (unequipSound == null) unequipSound = SoundSpec.of("entity.sheep.shear", 0.7f, 1.2f);
        }
    }

    public record PermissionSettings(
        @Comment("是否优先接入 LuckPerms CachedPermissionData 进行 O(1) 内存权限查询（未安装时自动回退 Bukkit）")
        @Default("true")
        boolean useLuckperms,

        @Comment("是否开启玩家已解锁宠物列表缓存（大幅消除打开菜单或 Tab 补全时的全量遍历开销）")
        @Default("true")
        boolean cacheUnlockedPets,

        @Comment("回退 Bukkit 模式下的解锁列表短效缓存过期时间（毫秒；LuckPerms 模式下由事件实时自动失效）")
        @Range(min = 0, max = 60000, clamp = true)
        @Default("5000")
        long fallbackCacheTtlMs
    ) {
        public static final PermissionSettings DEFAULT = new PermissionSettings(true, true, 5000L);
    }

    public static final class NametagSettings {
        @Comment("宠物头顶名牌格式（支持 MiniMessage，使用 {nickname} / {owner} / {pet} / {pet_id} 占位符）")
        @Default("<gradient:#7dd3fc:#c084fc>{nickname}</gradient>")
        private String format = "<gradient:#7dd3fc:#c084fc>{nickname}</gradient>";

        @Comment("未设置自定义昵称时是否同样套用 nametag.format 模板渲染宠物默认名称")
        @Default("true")
        private boolean applyFormatWithoutNickname = true;

        @Comment("名牌朝向约束: FIXED / VERTICAL / HORIZONTAL / CENTER")
        @Default("VERTICAL")
        private BillboardMode billboard = BillboardMode.VERTICAL;

        @Range(min = 40, max = 512, clamp = true)
        @Default("200")
        private int lineWidth = 200;

        @Comment("背景颜色（支持 #AARRGGBB、#RRGGBB、'transparent' 或 'default'）")
        @Default("transparent")
        private String backgroundColor = "transparent";

        @Range(min = -128, max = 127, clamp = true)
        @Default("-1")
        private byte textOpacity = -1;

        @Default("true")
        private boolean shadow = true;

        @Default("false")
        private boolean seeThrough = false;

        @Comment("名牌缩放最小下限")
        @Range(min = 0.05, max = 5.0, clamp = true)
        @Default("0.5")
        private float minScale = 0.5f;

        @Comment("名牌相对宠物缩放倍率的额外增量")
        @Range(min = 0.0, max = 3.0, clamp = true)
        @Default("0.25")
        private float scaleBonus = 0.25f;

        @Comment("常规实体名牌相对乘骑点的垂直偏移")
        @Range(min = -2.0, max = 4.0, clamp = true)
        @Default("0.25")
        private float yOffset = 0.25f;

        @Comment("Marker 盔甲架名牌的垂直偏移")
        @Range(min = -2.0, max = 4.0, clamp = true)
        @Default("0.65")
        private float markerYOffset = 0.65f;

        private transient int parsedBackgroundArgb = 0;

        public static final NametagSettings DEFAULT = new NametagSettings();

        @PostLoad
        void parseColors() {
            if (format == null) format = "<gradient:#7dd3fc:#c084fc>{nickname}</gradient>";
            if (billboard == null) billboard = BillboardMode.VERTICAL;
            if (minScale < 0.05f) minScale = 0.05f;
            parsedBackgroundArgb = PaperCodecs.decodeArgbColor(backgroundColor, 0);
        }

        public String format() {
            return format;
        }

        public boolean applyFormatWithoutNickname() {
            return applyFormatWithoutNickname;
        }

        public BillboardMode billboard() {
            return billboard;
        }

        public int lineWidth() {
            return lineWidth;
        }

        public int backgroundArgb() {
            return parsedBackgroundArgb;
        }

        public byte textOpacity() {
            return textOpacity;
        }

        public boolean shadow() {
            return shadow;
        }

        public boolean seeThrough() {
            return seeThrough;
        }

        public float minScale() {
            return minScale;
        }

        public float scaleBonus() {
            return scaleBonus;
        }

        public float yOffset() {
            return yOffset;
        }

        public float markerYOffset() {
            return markerYOffset;
        }
    }

    public record ArmorStandPosePreset(
        Vec3 head,
        Vec3 body,
        Vec3 leftArm,
        Vec3 rightArm,
        Vec3 leftLeg,
        Vec3 rightLeg
    ) {
        public static final ArmorStandPosePreset STANDING_DEFAULT = new ArmorStandPosePreset(
            new Vec3(0, 0, 0), new Vec3(0, 0, 0),
            new Vec3(-10, 0, -10), new Vec3(-15, 0, 10),
            new Vec3(-1, 0, -1), new Vec3(1, 0, 1)
        );
        public static final ArmorStandPosePreset SITTING_DEFAULT = new ArmorStandPosePreset(
            new Vec3(5, 0, 0), new Vec3(0, 0, 0),
            new Vec3(-45, 0, -10), new Vec3(-45, 0, 10),
            new Vec3(-80, -12, 0), new Vec3(-80, 12, 0)
        );
        public static final ArmorStandPosePreset CROUCHING_DEFAULT = new ArmorStandPosePreset(
            new Vec3(18, 0, 0), new Vec3(15, 0, 0),
            new Vec3(-45, 0, -10), new Vec3(-45, 0, 10),
            new Vec3(-80, -12, 0), new Vec3(-80, 12, 0)
        );
        public static final ArmorStandPosePreset SLEEPING_DEFAULT = new ArmorStandPosePreset(
            new Vec3(75, 0, 0), new Vec3(80, 0, 0),
            new Vec3(65, 0, -5), new Vec3(65, 0, 5),
            new Vec3(75, 0, -2), new Vec3(75, 0, 2)
        );

        public ArmorStandPosePreset {
            if (head == null) head = Vec3.ZERO;
            if (body == null) body = Vec3.ZERO;
            if (leftArm == null) leftArm = Vec3.ZERO;
            if (rightArm == null) rightArm = Vec3.ZERO;
            if (leftLeg == null) leftLeg = Vec3.ZERO;
            if (rightLeg == null) rightLeg = Vec3.ZERO;
        }
    }

    public record ArmorStandPosePresets(
        ArmorStandPosePreset standing,
        ArmorStandPosePreset sitting,
        ArmorStandPosePreset crouching,
        ArmorStandPosePreset sleeping
    ) {
        public static final ArmorStandPosePresets DEFAULT = new ArmorStandPosePresets(
            ArmorStandPosePreset.STANDING_DEFAULT,
            ArmorStandPosePreset.SITTING_DEFAULT,
            ArmorStandPosePreset.CROUCHING_DEFAULT,
            ArmorStandPosePreset.SLEEPING_DEFAULT
        );

        public ArmorStandPosePresets {
            if (standing == null) standing = ArmorStandPosePreset.STANDING_DEFAULT;
            if (sitting == null) sitting = ArmorStandPosePreset.SITTING_DEFAULT;
            if (crouching == null) crouching = ArmorStandPosePreset.CROUCHING_DEFAULT;
            if (sleeping == null) sleeping = ArmorStandPosePreset.SLEEPING_DEFAULT;
        }
    }

    public record VisualSettings(
        @Comment("ItemDisplay 物品展示变换模式: NONE / THIRDPERSON_LEFTHAND / THIRDPERSON_RIGHTHAND / FIRSTPERSON_LEFTHAND / FIRSTPERSON_RIGHTHAND / HEAD / GUI / GROUND / FIXED")
        @Default("FIXED")
        String itemDisplayTransform,

        @Comment("Display 实体默认插值时长（tick，0~40）")
        @Range(min = 0, max = 40, clamp = true)
        @Default("2")
        int displayInterpolationDuration,

        @Comment("动作中粒子默认基础扩散速度")
        @Range(min = 0.0, max = 2.0, clamp = true)
        @Default("0.02")
        double particleSpeed,

        @Comment("盔甲架各基础姿态预设（standing / sitting / crouching / sleeping）")
        ArmorStandPosePresets armorStandPoses
    ) {
        public static final VisualSettings DEFAULT = new VisualSettings(
            "FIXED", 2, 0.02, ArmorStandPosePresets.DEFAULT
        );

        public VisualSettings {
            if (itemDisplayTransform == null || itemDisplayTransform.isBlank()) {
                itemDisplayTransform = "FIXED";
            }
            displayInterpolationDuration = Math.max(0, Math.min(40, displayInterpolationDuration));
            particleSpeed = Double.isFinite(particleSpeed) ? Math.max(0.0, particleSpeed) : 0.02;
            if (armorStandPoses == null) {
                armorStandPoses = ArmorStandPosePresets.DEFAULT;
            }
        }

        public byte resolvedDisplayTransformOrdinal() {
            return parseDisplayTransformOrdinal(itemDisplayTransform, (byte) 8);
        }

        public static byte parseDisplayTransformOrdinal(@Nullable String raw, byte fallback) {
            if (raw == null || raw.isBlank()) {
                return fallback;
            }
            String norm = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_');
            return switch (norm) {
                case "NONE" -> (byte) 0;
                case "THIRDPERSON_LEFTHAND", "THIRD_PERSON_LEFT_HAND" -> (byte) 1;
                case "THIRDPERSON_RIGHTHAND", "THIRD_PERSON_RIGHT_HAND" -> (byte) 2;
                case "FIRSTPERSON_LEFTHAND", "FIRST_PERSON_LEFT_HAND" -> (byte) 3;
                case "FIRSTPERSON_RIGHTHAND", "FIRST_PERSON_RIGHT_HAND" -> (byte) 4;
                case "HEAD" -> (byte) 5;
                case "GUI" -> (byte) 6;
                case "GROUND" -> (byte) 7;
                case "FIXED" -> (byte) 8;
                default -> {
                    try {
                        int val = Integer.parseInt(norm);
                        yield (val >= 0 && val <= 8) ? (byte) val : fallback;
                    } catch (NumberFormatException ignored) {
                        yield fallback;
                    }
                }
            };
        }
    }
}
