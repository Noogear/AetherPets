package com.aether.pets.config;

import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Two-level sectioned localization schema for {@code lang/<locale>.yml}.
 */
@Header("AetherPets 本地化消息配置（两级模块分节，支持 MiniMessage 与 <key> 占位符）")
public record MessagesConfig(
    @Default("<gradient:#38bdf8:#c084fc>AetherPets</gradient> <dark_gray>»</dark_gray> ")
    String prefix,
    Map<String, String> common,
    Map<String, String> pet,
    Map<String, String> action,
    Map<String, String> list,
    Map<String, String> info,
    Map<String, String> debug,
    Map<String, String> status
) {
    private static final String DEFAULT_PREFIX = "<gradient:#38bdf8:#c084fc>AetherPets</gradient> <dark_gray>»</dark_gray> ";

    private static final Map<String, String> DEFAULT_COMMON = Map.of(
        "no-permission", "<red>你没有权限执行此操作。",
        "player-only", "<red>该命令仅限玩家在游戏内执行。",
        "invalid-player", "<red>找不到在线玩家 <white><player></white>。",
        "reload-success", "<green>配置、语言与宠物模板已 <aqua>重载完成</aqua>（共 <yellow><count></yellow> 个宠物）。",
        "reload-partial-failure", "<yellow>部分配置存在错误，已自动回滚保留先前有效快照。",
        "save-started", "<gray>正在将待保存玩家宠物数据 <aqua>异步写入</aqua> 存储...",
        "save-finished", "<green>保存完成，本次共提交 <yellow><count></yellow> 条变更数据。"
    );

    private static final Map<String, String> DEFAULT_PET = Map.ofEntries(
        Map.entry("not-found", "<red>未找到名为 <white><pet></white> 的宠物模板。"),
        Map.entry("no-permission", "<red>你尚未解锁宠物 <white><pet></white>。"),
        Map.entry("switched", "<green>已召唤宠物 <aqua><pet></aqua>。"),
        Map.entry("enabled", "<green>你的浮空宠物已 <aqua>开启</aqua>。"),
        Map.entry("disabled", "<yellow>你的浮空宠物已 <gold>隐藏</gold>。"),
        Map.entry("world-blacklisted", "<red>当前所在世界 <white><world></white> 已禁止宠物出现。"),
        Map.entry("renamed", "<green>宠物昵称已设置为 <white><nickname></white>。"),
        Map.entry("rename-too-long", "<red>昵称长度超出限制，最多允许 <yellow><max></yellow> 个字符。"),
        Map.entry("nametag-shown", "<green>宠物头顶名牌已 <aqua>显示</aqua>。"),
        Map.entry("nametag-hidden", "<yellow>宠物头顶名牌已 <gray>隐藏</gray>。"),
        Map.entry("random-enabled", "<aqua>复活随机切换宠物已 <green>开启</green>。"),
        Map.entry("random-disabled", "<gray>复活随机切换宠物已 <yellow>关闭</yellow>。"),
        Map.entry("no-active", "<red>你当前没有正在激活的宠物。"),
        Map.entry("prompt-rename", "<aqua>请在聊天栏输入新的宠物昵称（输入 <white>cancel</white> 取消）："),
        Map.entry("rename-cancelled", "<gray>已取消宠物昵称修改。"),
        Map.entry("equipped", "<green>已为宠物装备 <aqua><item></aqua>（槽位 <white><slot></white>）。"),
        Map.entry("equip-cleared", "<yellow>已卸下宠物的全部自定义穿戴装备。"),
        Map.entry("equip-unsupported", "<red>当前宠物模型不支持穿戴此物品。")
    );

    private static final Map<String, String> DEFAULT_ACTION = Map.ofEntries(
        Map.entry("started", "<green>已触发宠物动作 <aqua><action></aqua>。"),
        Map.entry("blocked", "<yellow>动作 <aqua><action></aqua> 被更高优先级的动作阻止。"),
        Map.entry("stopped", "<yellow>已停止当前正在执行的宠物动作。"),
        Map.entry("not-found", "<red>未找到名为 <white><action></white> 的已注册动作。"),
        Map.entry("test-started", "<green>已生成 <aqua><entity></aqua> 临时预览，正在测试动作 <yellow><action></yellow>。"),
        Map.entry("test-showcase", "<aqua>开始顺序演示 <white><entity></white> 的全部可执行动作（共 <yellow><count></yellow> 个）。"),
        Map.entry("test-unsupported", "<red>实体 <white><entity></white> 在当前服务端版本不受支持。"),
        Map.entry("restored", "<green>已退出临时动作预览并恢复原本的宠物。"),
        Map.entry("list-header", "<dark_gray>────── <gradient:#38bdf8:#c084fc>动作列表: <entity> (<archetype>)</gradient> <dark_gray>──────"),
        Map.entry("list-line", "<gray><label>: <items>"),
        Map.entry("list-footer", "<dark_gray>── <gray>点击任意动作名即可直接在当前/预览宠物上试播 <dark_gray>──")
    );

    private static final Map<String, String> DEFAULT_LIST = Map.of(
        "header", "<dark_gray>────── <gradient:#38bdf8:#c084fc>已加载宠物模板 (<count>)</gradient> <dark_gray>──────",
        "entry", "<gray>- <aqua><id></aqua> <dark_gray>(<white><entity></white>) <gray>→ <display>"
    );

    private static final Map<String, String> DEFAULT_INFO = Map.of(
        "header", "<dark_gray>────── <gradient:#38bdf8:#c084fc>宠物模板详情: <id></gradient> <dark_gray>──────",
        "line", "<gray><key>: <white><value>",
        "footer", "<dark_gray>──────────────────────────────────"
    );

    private static final Map<String, String> DEFAULT_DEBUG = Map.of(
        "header", "<dark_gray>────── <gradient:#38bdf8:#c084fc>AetherPets 运行状态</gradient> <dark_gray>──────",
        "summary", "<gray>活跃宠物: <aqua><active_pets></aqua> <dark_gray>| <gray>网格追踪玩家: <aqua><tracked_players></aqua> <dark_gray>| <gray>交互路由实体: <aqua><routed_entities></aqua> <dark_gray>| <gray>拓扑版本: <white><topology_version>",
        "runtime", "<gray>异步引擎: <white><workers> 模拟线程 + 1 IO 线程</white> <dark_gray>| <gray>待处理指令: <white><pending></white> <dark_gray>| <gray>末帧耗时: <aqua><tick_us>µs</aqua>",
        "shard", "<dark_gray>  • <gray>分片 <white>#<index></white> (<aqua><name></aqua>): 宠物 <white><pets></white> <dark_gray>| <gray>指令 <white><pending></white> <dark_gray>| <gray>耗时 <aqua><tick_us>µs</aqua> <dark_gray>| <gray>合并冲刷 <green><flushed></green> 人",
        "pet-detail", "<gray>当前宠物: <yellow><pet></yellow> <dark_gray>| <gray>实体: <white><entity></white> <dark_gray>| <gray>坐标: <white><x>, <y>, <z></white> <dark_gray>| <gray>可见玩家: <white><viewers></white> <dark_gray>| <gray>动作: <white><action>",
        "footer", "<dark_gray>──────────────────────────────────"
    );

    private static final Map<String, String> DEFAULT_STATUS = Map.of(
        "enabled", "<green>已开启",
        "disabled", "<red>已关闭",
        "shown", "<aqua>显示",
        "hidden", "<gray>隐藏",
        "none", "<gray>无"
    );

    public static final MessagesConfig DEFAULT = new MessagesConfig(
        DEFAULT_PREFIX, DEFAULT_COMMON, DEFAULT_PET, DEFAULT_ACTION, DEFAULT_LIST, DEFAULT_INFO, DEFAULT_DEBUG, DEFAULT_STATUS
    );

    public MessagesConfig {
        prefix = prefix != null ? prefix : DEFAULT_PREFIX;
        common = merge(DEFAULT_COMMON, common);
        pet = merge(DEFAULT_PET, pet);
        action = merge(DEFAULT_ACTION, action);
        list = merge(DEFAULT_LIST, list);
        info = merge(DEFAULT_INFO, info);
        debug = merge(DEFAULT_DEBUG, debug);
        status = merge(DEFAULT_STATUS, status);
    }

    public Map<String, String> toMap() {
        Map<String, String> out = new LinkedHashMap<>();
        out.put("prefix", prefix);
        common.forEach((k, v) -> { out.put("common." + k, v); out.put(k, v); });
        pet.forEach((k, v) -> {
            out.put("pet." + k, v);
            switch (k) {
                case "no-active" -> out.put("no-active-pet", v);
                case "nametag-shown", "nametag-hidden", "random-enabled", "random-disabled", "prompt-rename", "rename-cancelled" -> out.put(k, v);
                default -> out.put("pet-" + k, v);
            }
        });
        action.forEach((k, v) -> { out.put("action." + k, v); out.put("action-" + k, v); });
        list.forEach((k, v) -> { out.put("list." + k, v); out.put("list-" + k, v); });
        info.forEach((k, v) -> { out.put("info." + k, v); out.put("info-" + k, v); });
        debug.forEach((k, v) -> { out.put("debug." + k, v); out.put("debug-" + k, v); });
        status.forEach((k, v) -> { out.put("status." + k, v); out.put("status-" + k, v); });
        return Map.copyOf(out);
    }

    private static Map<String, String> merge(Map<String, String> defaults, @Nullable Map<String, String> supplied) {
        Map<String, String> m = new LinkedHashMap<>(defaults);
        if (supplied != null) {
            supplied.forEach((k, v) -> {
                if (k != null && v != null) m.put(k, v);
            });
        }
        return Map.copyOf(m);
    }
}
