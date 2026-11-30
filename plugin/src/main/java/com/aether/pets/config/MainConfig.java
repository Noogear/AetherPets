package com.aether.pets.config;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Key;
import com.aether.config.annotation.NonBlank;
import com.aether.config.annotation.PostLoad;
import com.aether.config.annotation.Range;
import com.aether.config.annotation.Version;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.diagnostic.DiagnosticCategory;
import com.aether.config.node.SourceSpan;
import com.aether.pets.api.math.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Material;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Declarative immutable schema for {@code config.yml}, bound and synchronized via {@code aether-config}.
 */
@Header({
    "AetherPets 主配置文件",
    "适配 Paper & Folia 1.21.4+ 高性能纯发包浮空宠物插件",
    "本地化消息请查看 lang/zh_CN.yml，宠物模板请查看 pets/ 目录"
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record MainConfig(
    @Comment("数据存储配置（支持 YAML / SQLITE / MYSQL / MARIADB）")
    @Default("zh_CN")
    String locale,

    DatabaseSettings database,

    @Comment("全局运行参数")
    GeneralSettings settings,

    @Comment("浮空跟随与物理动力学参数")
    MovementSettings movement,

    @Comment("发包与视野追踪性能优化参数")
    PerformanceSettings performance,

    @Comment("发包实体交互与碰撞箱配置")
    InteractionSettings interaction,

    @Comment("权限检查与缓存性能优化配置（支持 LuckPerms 联动）")
    PermissionSettings permissions,

    @Comment("宠物头顶悬浮名牌（TextDisplay）样式配置")
    NametagSettings nametag,

    @Comment("宠物选择菜单界面（GUI）自定义配置")
    GuiSettings gui
) {

    public MainConfig {
        if (locale == null || locale.isBlank()) { locale = "zh_CN"; }
        if (database == null) {
            database = DatabaseSettings.DEFAULT;
        }
        if (settings == null) {
            settings = GeneralSettings.DEFAULT;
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
        if (nametag == null) {
            nametag = NametagSettings.DEFAULT;
        }
        if (gui == null) {
            gui = GuiSettings.DEFAULT;
        }
    }

    public enum DatabaseType {
        YAML,
        SQLITE,
        MYSQL,
        MARIADB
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

    public record DatabaseSettings(
        @Comment("存储后端类型: YAML / SQLITE / MYSQL / MARIADB")
        @Default("YAML")
        DatabaseType type,

        @NonBlank
        @Default("localhost")
        String host,

        @Range(min = 1, max = 65535, clamp = true)
        @Default("3306")
        int port,

        @NonBlank
        @Default("aetherpets")
        String database,

        @NonBlank
        @Default("root")
        String username,

        @Default("password")
        String password,

        @Key("table-prefix")
        @Default("aetherpets_")
        String tablePrefix,

        @Key("use-ssl")
        @Default("false")
        boolean useSsl,

        @Key("allow-public-key-retrieval")
        @Default("true")
        boolean allowPublicKeyRetrieval,

        @Key("max-pool-size")
        @Range(min = 1, max = 64, clamp = true)
        @Default("8")
        int maxPoolSize,

        @Key("auto-save-interval-ticks")
        @Comment("脏数据定时异步保存间隔（单位：tick，1200 ticks = 60 秒；设为 0 则仅在玩家退出与关服时保存）")
        @Range(min = 0, clamp = true)
        @Default("1200")
        long autoSaveIntervalTicks
    ) {
        public String prefix() { return tablePrefix; }

        public static final DatabaseSettings DEFAULT = new DatabaseSettings(
            DatabaseType.YAML, "localhost", 3306, "aetherpets", "root", "password",
            "aetherpets_", false, true, 8, 1200L
        );

        public DatabaseSettings {
            if (type == null) type = DatabaseType.YAML;
            if (host == null || host.isBlank()) host = "localhost";
            if (database == null || database.isBlank()) database = "aetherpets";
            if (username == null || username.isBlank()) username = "root";
            if (password == null) password = "";
            if (tablePrefix == null) tablePrefix = "aetherpets_";
        }
    }

    public static final class GeneralSettings {
        @Key("default-pet")
        @Comment("新玩家首次进服默认选中的宠物模板 ID")
        @NonBlank
        @Default("allay")
        private String defaultPet = "allay";

        @Key("default-scale")
        @Comment("宠物模板未单独指定 scale 时的全局默认缩放倍率")
        @Range(min = 0.05, max = 10.0, clamp = true)
        @Default("0.65")
        private double defaultScale = 0.65;

        @Key("default-height-offset")
        @Comment("宠物模板未单独指定高度偏移时的默认 Y 轴额外偏移")
        @Range(min = -5.0, max = 5.0, clamp = true)
        @Default("0.0")
        private double defaultHeightOffset = 0.0;

        @Key("max-nickname-length")
        @Comment("宠物自定义昵称最大字符长度（不含格式化标签，防止恶意超长文本）")
        @Range(min = 1, max = 128, clamp = true)
        @Default("32")
        private int maxNicknameLength = 32;

        @Key("world-blacklist")
        @Comment("禁止宠物出现的世界名称列表（忽略大小写）")
        private List<String> worldBlacklist = List.of("blacklisted_world");

        private transient Set<String> normalizedBlacklist = Set.of("blacklisted_world");

        public static final GeneralSettings DEFAULT = new GeneralSettings();

        @PostLoad
        void freeze() {
            if (defaultPet == null || defaultPet.isBlank()) {
                defaultPet = "allay";
            }
            worldBlacklist = worldBlacklist == null ? List.of() : List.copyOf(worldBlacklist);
            normalizedBlacklist = worldBlacklist.stream()
                .map(s -> s.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        }

        public String defaultPet() {
            return defaultPet;
        }

        public double defaultScale() {
            return defaultScale;
        }

        public double defaultHeightOffset() {
            return defaultHeightOffset;
        }

        public int maxNicknameLength() {
            return maxNicknameLength;
        }

        public List<String> worldBlacklist() {
            return worldBlacklist;
        }

        public Set<String> normalizedBlacklist() {
            return normalizedBlacklist;
        }
    }

    public static final class MovementSettings {
        @Key("follow-mode")
        @Comment("跟随模式: COMFORT_HOVER（推荐，舒适半径内原地悬停并面向主人，转视角绝不乱跑）/ SHOULDER_FOLLOW（肩侧伴飞，静止转视角时锁定位置）")
        @Default("COMFORT_HOVER")
        private FollowMode followMode = FollowMode.COMFORT_HOVER;

        @Key("comfort-radius")
        @Comment("COMFORT_HOVER 模式下的舒适悬停外半径（格；主人移动超出此距离时才温柔跟上）")
        @Range(min = 1.0, max = 8.0, clamp = true)
        @Default("2.2")
        private double comfortRadius = 2.2;

        @Key("stop-radius")
        @Comment("COMFORT_HOVER 模式下的追随停靠目标半径（格；需小于等于 comfort-radius）")
        @Range(min = 0.8, max = 6.0, clamp = true)
        @Default("1.5")
        private double stopRadius = 1.5;

        @Key("shoulder-offset")
        @Comment("SHOULDER_FOLLOW 模式下的默认肩部偏移（x=右肩横向，y=相对眼高垂直偏移，z=前后偏移，负数为身后）")
        private Vec3 shoulderOffset = new Vec3(0.9, 0.35, -0.75);

        @Key("max-speed")
        @Comment("浮空移动最大速度（格/秒）")
        @Range(min = 1.0, max = 40.0, clamp = true)
        @Default("11.0")
        private double maxSpeed = 11.0;

        @Key("spring-stiffness")
        @Comment("临界阻尼弹簧刚度（越大跟随越紧致）")
        @Range(min = 1.0, max = 100.0, clamp = true)
        @Default("26.0")
        private double springStiffness = 26.0;

        @Key("spring-damping")
        @Comment("临界阻尼系数（抑制过冲与来回晃动）")
        @Range(min = 0.5, max = 50.0, clamp = true)
        @Default("9.8")
        private double springDamping = 9.8;

        @Key("bobbing-amplitude")
        @Comment("浮空上下呼吸起伏振幅（格，仅作用于渲染层，不漂移物理坐标）")
        @Range(min = 0.0, max = 1.5, clamp = true)
        @Default("0.14")
        private double bobbingAmplitude = 0.14;

        @Key("bobbing-frequency")
        @Comment("浮空呼吸起伏频率（弧度/tick）")
        @Range(min = 0.01, max = 1.0, clamp = true)
        @Default("0.12")
        private double bobbingFrequency = 0.12;

        @Key("avoidance-strength")
        @Comment("3D 轻量避障排斥力强度（防止贴墙、地面和天花板穿模）")
        @Range(min = 0.0, max = 50.0, clamp = true)
        @Default("16.0")
        private double avoidanceStrength = 16.0;

        @Key("teleport-distance")
        @Comment("与主人距离超过该值时触发安全螺旋瞬移（格）")
        @Range(min = 6.0, max = 128.0, clamp = true)
        @Default("24.0")
        private double teleportDistance = 24.0;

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
    }

    public record PerformanceSettings(
        @Key("view-distance")
        @Comment("统一视野可见距离（格，进入该范围才通过发包生成宠物）")
        @Range(min = 4.0, max = 128.0, clamp = true)
        @Default("36.0")
        double viewDistance,

        @Key("viewer-refresh-interval-ticks")
        @Comment("视野差分检测周期（单位：tick；结合空间网格拓扑版本号缓存，静止时几乎零开销）")
        @Range(min = 1, max = 200, clamp = true)
        @Default("10")
        int viewerRefreshIntervalTicks,

        @Key("lod-idle-interval-ticks")
        @Comment("主人静止且无动作时的降频同步间隔（单位：tick；设为 1 保持 20Hz 呼吸起伏丝滑无顿挫，不呼吸时底层发包器会自动零发包）")
        @Range(min = 1, max = 20, clamp = true)
        @Default("1")
        int lodIdleIntervalTicks,

        @Key("move-epsilon")
        @Comment("位移静默阈值（格，低于该位移且无旋转变化时不发移动包）")
        @Range(min = 0.0001, max = 0.1, clamp = true)
        @Default("0.002")
        double moveEpsilon,

        @Key("rotation-epsilon")
        @Comment("角度静默阈值（度，低于该角度变化时不发转向包）")
        @Range(min = 0.1, max = 15.0, clamp = true)
        @Default("1.0")
        float rotationEpsilon,

        @Key("force-teleport-interval-ticks")
        @Comment("周期性绝对坐标纠偏间隔（单位：tick，防止相对移动定点小数累积误差）")
        @Range(min = 10, max = 400, clamp = true)
        @Default("40")
        int forceTeleportIntervalTicks,

        @Key("worker-threads")
        @Comment("专用异步分片模拟循环线程数（0 = 自动按 CPU 核心数分配 1~4 线程，也可手动固定 1~8）")
        @Range(min = 0, max = 8, clamp = true)
        @Default("0")
        int workerThreads,

        @Key("snapshot-interval-ticks")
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

    public record InteractionSettings(
        @Key("hitbox-mode")
        @Comment("碰撞箱模式: INTERACTION_ENTITY（推荐，独立隐形发包交互盒）/ NATIVE（主实体原生碰撞）/ NONE（完全穿透）")
        @Default("INTERACTION_ENTITY")
        HitboxMode hitboxMode,

        @Key("default-hitbox-width")
        @Range(min = 0.2, max = 4.0, clamp = true)
        @Default("0.8")
        float defaultHitboxWidth,

        @Key("default-hitbox-height")
        @Range(min = 0.2, max = 4.0, clamp = true)
        @Default("0.9")
        float defaultHitboxHeight,

        @Key("debounce-ms")
        @Comment("同玩家同实体交互包防抖窗口（毫秒，自动合并右键触发的 INTERACT 与 INTERACT_AT）")
        @Range(min = 0, max = 2000, clamp = true)
        @Default("150")
        long debounceMs,

        @Key("sneak-right-click-menu")
        @Comment("是否允许主人潜行右键宠物快捷打开管理菜单")
        @Default("true")
        boolean sneakRightClickMenu,

        @Key("equip-enabled")
        @Comment("是否允许主人手持可穿戴装备/物品右键宠物为其换装（手持剪刀右键可卸下全部穿戴）")
        @Default("true")
        boolean equipEnabled,

        @Key("equip-mode")
        @Comment("右键穿戴模式: COSMETIC（纯外观投影，不消耗背包物品）/ PHYSICAL（真实消耗背包物品并在卸下时返还）")
        @Default("COSMETIC")
        EquipMode equipMode,

        @Key("equip-require-sneak")
        @Comment("是否要求潜行（Shift+右键）携带物品时才为宠物换装（避免普通手持物品右键抚摸时误换装；空手潜行右键仍会打开菜单）")
        @Default("true")
        boolean equipRequireSneak
    ) {
        public static final InteractionSettings DEFAULT = new InteractionSettings(
            HitboxMode.INTERACTION_ENTITY, 0.8f, 0.9f, 150L, true, true, EquipMode.COSMETIC, true
        );

        public InteractionSettings {
            if (hitboxMode == null) hitboxMode = HitboxMode.INTERACTION_ENTITY;
            if (equipMode == null) equipMode = EquipMode.COSMETIC;
        }
    }

    public record PermissionSettings(
        @Key("use-luckperms")
        @Comment("是否优先接入 LuckPerms CachedPermissionData 进行 O(1) 内存权限查询（未安装时自动回退 Bukkit）")
        @Default("true")
        boolean useLuckPerms,

        @Key("cache-unlocked-pets")
        @Comment("是否开启玩家已解锁宠物列表缓存（大幅消除打开菜单或 Tab 补全时的全量遍历开销）")
        @Default("true")
        boolean cacheUnlockedPets,

        @Key("fallback-cache-ttl-ms")
        @Comment("回退 Bukkit 模式下的解锁列表短效缓存过期时间（毫秒；LuckPerms 模式下由事件实时自动失效）")
        @Range(min = 0, max = 60000, clamp = true)
        @Default("5000")
        long fallbackCacheTtlMs
    ) {
        public static final PermissionSettings DEFAULT = new PermissionSettings(true, true, 5000L);
    }

    public static final class NametagSettings {
        @Comment("宠物头顶名牌格式（支持 MiniMessage，使用 {nickname} 代表昵称）")
        @Default("<gradient:#7dd3fc:#c084fc>{nickname}</gradient>")
        private String format = "<gradient:#7dd3fc:#c084fc>{nickname}</gradient>";

        @Comment("名牌朝向约束: FIXED / VERTICAL / HORIZONTAL / CENTER")
        @Default("VERTICAL")
        private BillboardMode billboard = BillboardMode.VERTICAL;

        @Key("line-width")
        @Range(min = 40, max = 512, clamp = true)
        @Default("200")
        private int lineWidth = 200;

        @Key("background-color")
        @Comment("背景颜色（支持 #AARRGGBB、#RRGGBB、'transparent' 或 'default'）")
        @Default("transparent")
        private String backgroundColor = "transparent";

        @Key("text-opacity")
        @Range(min = -128, max = 127, clamp = true)
        @Default("-1")
        private byte textOpacity = -1;

        @Default("true")
        private boolean shadow = true;

        @Key("see-through")
        @Default("false")
        private boolean seeThrough = false;

        @Key("scale-bonus")
        @Comment("名牌相对宠物缩放倍率的额外增量")
        @Range(min = 0.0, max = 3.0, clamp = true)
        @Default("0.25")
        private float scaleBonus = 0.25f;

        @Key("y-offset")
        @Comment("常规实体名牌相对乘骑点的垂直偏移")
        @Range(min = -2.0, max = 4.0, clamp = true)
        @Default("0.25")
        private float yOffset = 0.25f;

        @Key("marker-y-offset")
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
            parsedBackgroundArgb = AetherPetsCodecs.decodeArgb(backgroundColor, 0);
        }

        public String format() {
            return format;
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

    public static final class GuiSettings {
        @Comment("宠物菜单标题（支持 MiniMessage）")
        @Default("<gradient:#38bdf8:#c084fc>AetherPets</gradient> <dark_gray>|</dark_gray> <gray>宠物菜单")
        private String title = "<gradient:#38bdf8:#c084fc>AetherPets</gradient> <dark_gray>|</dark_gray> <gray>宠物菜单";

        @Key("selected-suffix")
        @Default(" <green>✔</green>")
        private String selectedSuffix = " <green>✔</green>";

        @Key("selected-lore")
        private List<String> selectedLore = List.of("<green>▶ 当前已启用此宠物");

        @Key("available-lore")
        private List<String> availableLore = List.of("<gray>▶ 点击召唤此宠物");

        private GuiButtonItem border = GuiButtonItem.of(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());

        @Key("no-pets")
        private GuiButtonItem noPets = GuiButtonItem.of(Material.BARRIER, "<red>暂无已解锁的宠物", List.of("<gray>请联系管理员获取对应权限"));

        @Key("previous-page")
        private GuiButtonItem previousPage = GuiButtonItem.of(Material.ARROW, "<yellow>◀ 上一页", List.of());

        @Key("next-page")
        private GuiButtonItem nextPage = GuiButtonItem.of(Material.ARROW, "<yellow>下一页 ▶", List.of());

        @Key("toggle-enabled")
        private GuiButtonItem toggleEnabled = GuiButtonItem.of(
            Material.LIME_DYE,
            "<green>宠物状态: 已开启",
            List.of("<gray>点击临时隐藏当前宠物")
        );

        @Key("toggle-disabled")
        private GuiButtonItem toggleDisabled = GuiButtonItem.of(
            Material.RED_DYE,
            "<red>宠物状态: 已隐藏",
            List.of("<gray>点击重新召唤当前宠物")
        );

        @Key("random-enabled")
        private GuiButtonItem randomEnabled = GuiButtonItem.of(
            Material.CONDUIT,
            "<aqua>复活随机宠物: <green>开启</green>",
            List.of("<gray>每次复活时将从已解锁宠物中随机切换", "<yellow>点击关闭")
        );

        @Key("random-disabled")
        private GuiButtonItem randomDisabled = GuiButtonItem.of(
            Material.CONDUIT,
            "<gray>复活随机宠物: <red>关闭</red>",
            List.of("<gray>每次复活时将保持当前宠物", "<yellow>点击开启")
        );

        @Key("nickname-button")
        private GuiButtonItem nicknameButton = GuiButtonItem.of(
            Material.NAME_TAG,
            "<gold>宠物昵称: <white>{nickname}</white>",
            List.of(
                "<gray>当前名牌显示: {status}",
                "<dark_gray>────────────────────",
                "<yellow>左键: <white>在聊天栏输入新昵称",
                "<yellow>右键: <white>切换名牌显示/隐藏"
            )
        );

        public static final GuiSettings DEFAULT = new GuiSettings();

        @PostLoad
        void freeze() {
            if (title == null) title = "<gradient:#38bdf8:#c084fc>AetherPets</gradient> <dark_gray>|</dark_gray> <gray>宠物菜单";
            if (selectedSuffix == null) selectedSuffix = " <green>✔</green>";
            selectedLore = selectedLore == null ? List.of() : List.copyOf(selectedLore);
            availableLore = availableLore == null ? List.of() : List.copyOf(availableLore);
            if (border == null) border = DEFAULT.border;
            if (noPets == null) noPets = DEFAULT.noPets;
            if (previousPage == null) previousPage = DEFAULT.previousPage;
            if (nextPage == null) nextPage = DEFAULT.nextPage;
            if (toggleEnabled == null) toggleEnabled = DEFAULT.toggleEnabled;
            if (toggleDisabled == null) toggleDisabled = DEFAULT.toggleDisabled;
            if (randomEnabled == null) randomEnabled = DEFAULT.randomEnabled;
            if (randomDisabled == null) randomDisabled = DEFAULT.randomDisabled;
            if (nicknameButton == null) nicknameButton = DEFAULT.nicknameButton;
        }

        public String title() { return title; }
        public String selectedSuffix() { return selectedSuffix; }
        public List<String> selectedLore() { return selectedLore; }
        public List<String> availableLore() { return availableLore; }
        public GuiButtonItem border() { return border; }
        public GuiButtonItem noPets() { return noPets; }
        public GuiButtonItem previousPage() { return previousPage; }
        public GuiButtonItem nextPage() { return nextPage; }
        public GuiButtonItem toggleEnabled() { return toggleEnabled; }
        public GuiButtonItem toggleDisabled() { return toggleDisabled; }
        public GuiButtonItem randomEnabled() { return randomEnabled; }
        public GuiButtonItem randomDisabled() { return randomDisabled; }
        public GuiButtonItem nicknameButton() { return nicknameButton; }
    }

    public static final class GuiButtonItem {
        private Material material = Material.STONE;
        private String name = "";
        private List<String> lore = List.of();

        public static GuiButtonItem of(Material material, String name, List<String> lore) {
            GuiButtonItem item = new GuiButtonItem();
            item.material = material;
            item.name = name;
            item.lore = List.copyOf(lore);
            return item;
        }

        @PostLoad
        void validateAndFreeze(ConfigDiagnostics diagnostics) {
            if (material == null || (Bukkit.getServer() != null && !material.isItem())) {
                if (diagnostics != null) {
                    diagnostics.warn(
                        DiagnosticCategory.VALIDATION,
                        SourceSpan.UNKNOWN,
                        "gui.item.material",
                        "不支持的 GUI 物品材质 '" + material + "'，已回退为 STONE。"
                    );
                }
                material = Material.STONE;
            }
            if (name == null) name = "";
            lore = lore == null ? List.of() : List.copyOf(lore);
        }

        public Material material() { return material; }
        public String name() { return name; }
        public List<String> lore() { return lore; }
    }
}
