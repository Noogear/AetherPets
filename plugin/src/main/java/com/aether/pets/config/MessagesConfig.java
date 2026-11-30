package com.aether.pets.config;

import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * Declarative localization message schema for {@code messages.yml} bound via {@code aether-config}.
 */
@Header("AetherPets 本地化消息配置（支持 MiniMessage 与 {占位符}）")
public record MessagesConfig(
    @Default("<dark_gray>[<gradient:#38bdf8:#a855f7><bold>AetherPets</bold></gradient><dark_gray>] ")
    String prefix,

    @Default("<prefix><red>你没有权限执行此操作。")
    String noPermission,

    @Default("<prefix><red>该命令仅限玩家在游戏内执行。")
    String playerOnly,

    @Default("<prefix><red>找不到在线玩家: <white>{player}</white>。")
    String invalidPlayer,

    @Default("<prefix><red>未找到名为 <white>{pet}</white> 的宠物模板。")
    String petNotFound,

    @Default("<prefix><red>你尚未解锁宠物 <white>{pet}</white>。")
    String petNoPermission,

    @Default("<prefix><green>已成功召唤宠物 <aqua>{pet}</aqua>。")
    String petSwitched,

    @Default("<prefix><green>你的浮空宠物已 <bold>开启</bold>。")
    String petEnabled,

    @Default("<prefix><yellow>你的浮空宠物已 <bold>隐藏</bold>。")
    String petDisabled,

    @Default("<prefix><red>当前所在世界 <white>{world}</white> 已被列入宠物禁用列表。")
    String petWorldBlacklisted,

    @Default("<prefix><green>宠物昵称已设置为 <white>{nickname}</white>。")
    String petRenamed,

    @Default("<prefix><red>昵称长度超出限制，最多允许 <yellow>{max}</yellow> 个字符。")
    String petRenameTooLong,

    @Default("<prefix><green>宠物头顶名牌已 <bold>显示</bold>。")
    String nametagShown,

    @Default("<prefix><yellow>宠物头顶名牌已 <bold>隐藏</bold>。")
    String nametagHidden,

    @Default("<prefix><aqua>复活随机切换宠物已 <bold>开启</bold>。")
    String randomEnabled,

    @Default("<prefix><gray>复活随机切换宠物已 <bold>关闭</bold>。")
    String randomDisabled,

    @Default("<prefix><red>你当前没有正在激活的宠物。")
    String noActivePet,

    @Default("<prefix><green>已触发宠物动作 <aqua>{action}</aqua>。")
    String actionStarted,

    @Default("<prefix><yellow>动作 <aqua>{action}</aqua> 被更高优先级的动作阻止。")
    String actionBlocked,

    @Default("<prefix><yellow>已停止当前正在执行的宠物动作。")
    String actionStopped,

    @Default("<prefix><red>未找到名为 <white>{action}</white> 的已注册动作。")
    String actionNotFound,

    @Default("<prefix><green>已生成 <aqua>{entity}</aqua> 临时预览，正在测试动作 <yellow>{action}</yellow>（使用 <white>/apets action restore</white> 恢复原宠物）。")
    String actionTestStarted,

    @Default("<prefix><aqua>开始顺序演示 <white>{entity}</white> 的全部可执行动作（共 <yellow>{count}</yellow> 个）。")
    String actionTestShowcase,

    @Default("<prefix><red>实体 <white>{entity}</white> 在当前服务端协议版本中不受支持或不存在。")
    String actionTestUnsupported,

    @Default("<prefix><green>已退出临时动作预览并恢复你原本的宠物。")
    String actionRestored,

    @Default("<dark_gray>────── <gradient:#38bdf8:#a855f7><bold>动作列表: {entity} ({archetype})</bold></gradient> <dark_gray>──────")
    String actionListHeader,

    @Default("<gray>{label}: {items}")
    String actionListLine,

    @Default("<dark_gray>── <gray>点击任意动作名即可直接在当前/预览宠物上试播 <dark_gray>──")
    String actionListFooter,

    @Default("<prefix><aqua>请在聊天栏直接输入新的宠物昵称（输入 <white>cancel</white> 取消修改）：")
    String promptRename,

    @Default("<prefix><gray>已取消宠物昵称修改。")
    String renameCancelled,

    @Default("<prefix><green>已为宠物装备 <aqua>{item}</aqua>（槽位: <white>{slot}</white>）。")
    String petEquipped,

    @Default("<prefix><yellow>已卸下宠物的全部自定义穿戴装备。")
    String petEquipCleared,

    @Default("<prefix><red>当前宠物模型不支持穿戴此物品。")
    String petEquipUnsupported,

    @Default("<prefix><green>配置文件、消息与宠物模板已成功重载（共加载 <yellow>{count}</yellow> 个宠物）。")
    String reloadSuccess,

    @Default("<prefix><yellow>部分配置存在错误，已自动回滚保留先前有效快照，请根据诊断提示修复后重试。")
    String reloadPartialFailure,

    @Default("<prefix><gray>正在将所有待保存玩家宠物数据异步写入存储...")
    String saveStarted,

    @Default("<prefix><green>保存完成，本次共提交 <yellow>{count}</yellow> 条变更数据。")
    String saveFinished,

    @Default("<dark_gray>────── <gradient:#38bdf8:#a855f7><bold>已加载宠物模板 ({count})</bold></gradient> <dark_gray>──────")
    String listHeader,

    @Default("<gray>- <aqua>{id}</aqua> <dark_gray>(<white>{entity}</white>) <gray>→ {display}")
    String listEntry,

    @Default("<dark_gray>────── <gradient:#38bdf8:#a855f7><bold>宠物模板详情: {id}</bold></gradient> <dark_gray>──────")
    String infoHeader,

    @Default("<gray>{key}: <white>{value}")
    String infoLine,

    @Default("<dark_gray>──────────────────────────────────")
    String infoFooter,

    @Default("<dark_gray>────── <gradient:#38bdf8:#a855f7><bold>AetherPets 性能调试面板</bold></gradient> <dark_gray>──────")
    String debugHeader,

    @Default("<gray>活跃宠物: <aqua>{active_pets}</aqua> <dark_gray>| <gray>网格追踪玩家: <aqua>{tracked_players}</aqua> <dark_gray>| <gray>交互路由实体: <aqua>{routed_entities}</aqua> <dark_gray>| <gray>拓扑版本: <white>{topology_version}")
    String debugSummary,

    @Default("<gray>异步引擎: <white>{workers} 模拟线程 + 1 IO 线程</white> <dark_gray>| <gray>待处理指令: <white>{pending}</white> <dark_gray>| <gray>末帧耗时: <aqua>{tick_us}µs</aqua>")
    String debugRuntime,

    @Default("<dark_gray>  • <gray>分片 <white>#{index}</white> (<aqua>{name}</aqua>): 宠物 <white>{pets}</white> <dark_gray>| <gray>指令 <white>{pending}</white> <dark_gray>| <gray>耗时 <aqua>{tick_us}µs</aqua> <dark_gray>| <gray>合并冲刷 <green>{flushed}</green> 人")
    String debugShard,

    @Default("<gray>当前宠物: <yellow>{pet}</yellow> <dark_gray>| <gray>实体: <white>{entity}</white> <dark_gray>| <gray>坐标: <white>{x}, {y}, {z}</white> <dark_gray>| <gray>可见玩家: <white>{viewers}</white> <dark_gray>| <gray>动作: <white>{action}")
    String debugPetDetail,

    @Default("<dark_gray>──────────────────────────────────")
    String debugFooter,

    @Default("<green>已开启")
    String statusEnabled,

    @Default("<red>已关闭")
    String statusDisabled,

    @Default("<green>显示")
    String statusShown,

    @Default("<gray>隐藏")
    String statusHidden,

    @Default("<gray>无")
    String statusNone
) {

    public static final MessagesConfig DEFAULT = new MessagesConfig(
        "<dark_gray>[<gradient:#38bdf8:#a855f7><bold>AetherPets</bold></gradient><dark_gray>] ",
        "<prefix><red>你没有权限执行此操作。",
        "<prefix><red>该命令仅限玩家在游戏内执行。",
        "<prefix><red>找不到在线玩家: <white>{player}</white>。",
        "<prefix><red>未找到名为 <white>{pet}</white> 的宠物模板。",
        "<prefix><red>你尚未解锁宠物 <white>{pet}</white>。",
        "<prefix><green>已成功召唤宠物 <aqua>{pet}</aqua>。",
        "<prefix><green>你的浮空宠物已 <bold>开启</bold>。",
        "<prefix><yellow>你的浮空宠物已 <bold>隐藏</bold>。",
        "<prefix><red>当前所在世界 <white>{world}</white> 已被列入宠物禁用列表。",
        "<prefix><green>宠物昵称已设置为 <white>{nickname}</white>。",
        "<prefix><red>昵称长度超出限制，最多允许 <yellow>{max}</yellow> 个字符。",
        "<prefix><green>宠物头顶名牌已 <bold>显示</bold>。",
        "<prefix><yellow>宠物头顶名牌已 <bold>隐藏</bold>。",
        "<prefix><aqua>复活随机切换宠物已 <bold>开启</bold>。",
        "<prefix><gray>复活随机切换宠物已 <bold>关闭</bold>。",
        "<prefix><red>你当前没有正在激活的宠物。",
        "<prefix><green>已触发宠物动作 <aqua>{action}</aqua>。",
        "<prefix><yellow>动作 <aqua>{action}</aqua> 被更高优先级的动作阻止。",
        "<prefix><yellow>已停止当前正在执行的宠物动作。",
        "<prefix><red>未找到名为 <white>{action}</white> 的已注册动作。",
        "<prefix><green>已生成 <aqua>{entity}</aqua> 临时预览，正在测试动作 <yellow>{action}</yellow>（使用 <white>/apets action restore</white> 恢复原宠物）。",
        "<prefix><aqua>开始顺序演示 <white>{entity}</white> 的全部可执行动作（共 <yellow>{count}</yellow> 个）。",
        "<prefix><red>实体 <white>{entity}</white> 在当前服务端协议版本中不受支持或不存在。",
        "<prefix><green>已退出临时动作预览并恢复你原本的宠物。",
        "<dark_gray>────── <gradient:#38bdf8:#a855f7><bold>动作列表: {entity} ({archetype})</bold></gradient> <dark_gray>──────",
        "<gray>{label}: {items}",
        "<dark_gray>── <gray>点击任意动作名即可直接在当前/预览宠物上试播 <dark_gray>──",
        "<prefix><aqua>请在聊天栏直接输入新的宠物昵称（输入 <white>cancel</white> 取消修改）：",
        "<prefix><gray>已取消宠物昵称修改。",
        "<prefix><green>已为宠物装备 <aqua>{item}</aqua>（槽位: <white>{slot}</white>）。",
        "<prefix><yellow>已卸下宠物的全部自定义穿戴装备。",
        "<prefix><red>当前宠物模型不支持穿戴此物品。",
        "<prefix><green>配置文件、消息与宠物模板已成功重载（共加载 <yellow>{count}</yellow> 个宠物）。",
        "<prefix><yellow>部分配置存在错误，已自动回滚保留先前有效快照，请根据诊断提示修复后重试。",
        "<prefix><gray>正在将所有待保存玩家宠物数据异步写入存储...",
        "<prefix><green>保存完成，本次共提交 <yellow>{count}</yellow> 条变更数据。",
        "<dark_gray>────── <gradient:#38bdf8:#a855f7><bold>已加载宠物模板 ({count})</bold></gradient> <dark_gray>──────",
        "<gray>- <aqua>{id}</aqua> <dark_gray>(<white>{entity}</white>) <gray>→ {display}",
        "<dark_gray>────── <gradient:#38bdf8:#a855f7><bold>宠物模板详情: {id}</bold></gradient> <dark_gray>──────",
        "<gray>{key}: <white>{value}",
        "<dark_gray>──────────────────────────────────",
        "<dark_gray>────── <gradient:#38bdf8:#a855f7><bold>AetherPets 性能调试面板</bold></gradient> <dark_gray>──────",
        "<gray>活跃宠物: <aqua>{active_pets}</aqua> <dark_gray>| <gray>网格追踪玩家: <aqua>{tracked_players}</aqua> <dark_gray>| <gray>交互路由实体: <aqua>{routed_entities}</aqua> <dark_gray>| <gray>拓扑版本: <white>{topology_version}",
        "<gray>异步引擎: <white>{workers} 模拟线程 + 1 IO 线程</white> <dark_gray>| <gray>待处理指令: <white>{pending}</white> <dark_gray>| <gray>末帧耗时: <aqua>{tick_us}µs</aqua>",
        "<dark_gray>  • <gray>分片 <white>#{index}</white> (<aqua>{name}</aqua>): 宠物 <white>{pets}</white> <dark_gray>| <gray>指令 <white>{pending}</white> <dark_gray>| <gray>耗时 <aqua>{tick_us}µs</aqua> <dark_gray>| <gray>合并冲刷 <green>{flushed}</green> 人",
        "<gray>当前宠物: <yellow>{pet}</yellow> <dark_gray>| <gray>实体: <white>{entity}</white> <dark_gray>| <gray>坐标: <white>{x}, {y}, {z}</white> <dark_gray>| <gray>可见玩家: <white>{viewers}</white> <dark_gray>| <gray>动作: <white>{action}",
        "<dark_gray>──────────────────────────────────",
        "<green>已开启",
        "<red>已关闭",
        "<green>显示",
        "<gray>隐藏",
        "<gray>无"
    );

    public MessagesConfig {
        prefix = nonNull(prefix);
        noPermission = nonNull(noPermission);
        playerOnly = nonNull(playerOnly);
        invalidPlayer = nonNull(invalidPlayer);
        petNotFound = nonNull(petNotFound);
        petNoPermission = nonNull(petNoPermission);
        petSwitched = nonNull(petSwitched);
        petEnabled = nonNull(petEnabled);
        petDisabled = nonNull(petDisabled);
        petWorldBlacklisted = nonNull(petWorldBlacklisted);
        petRenamed = nonNull(petRenamed);
        petRenameTooLong = nonNull(petRenameTooLong);
        nametagShown = nonNull(nametagShown);
        nametagHidden = nonNull(nametagHidden);
        randomEnabled = nonNull(randomEnabled);
        randomDisabled = nonNull(randomDisabled);
        noActivePet = nonNull(noActivePet);
        actionStarted = nonNull(actionStarted);
        actionBlocked = nonNull(actionBlocked);
        actionStopped = nonNull(actionStopped);
        actionNotFound = nonNull(actionNotFound);
        actionTestStarted = nonNull(actionTestStarted);
        actionTestShowcase = nonNull(actionTestShowcase);
        actionTestUnsupported = nonNull(actionTestUnsupported);
        actionRestored = nonNull(actionRestored);
        actionListHeader = nonNull(actionListHeader);
        actionListLine = nonNull(actionListLine);
        actionListFooter = nonNull(actionListFooter);
        promptRename = nonNull(promptRename);
        renameCancelled = nonNull(renameCancelled);
        petEquipped = nonNull(petEquipped);
        petEquipCleared = nonNull(petEquipCleared);
        petEquipUnsupported = nonNull(petEquipUnsupported);
        reloadSuccess = nonNull(reloadSuccess);
        reloadPartialFailure = nonNull(reloadPartialFailure);
        saveStarted = nonNull(saveStarted);
        saveFinished = nonNull(saveFinished);
        listHeader = nonNull(listHeader);
        listEntry = nonNull(listEntry);
        infoHeader = nonNull(infoHeader);
        infoLine = nonNull(infoLine);
        infoFooter = nonNull(infoFooter);
        debugHeader = nonNull(debugHeader);
        debugSummary = nonNull(debugSummary);
        debugRuntime = nonNull(debugRuntime);
        debugShard = nonNull(debugShard);
        debugPetDetail = nonNull(debugPetDetail);
        debugFooter = nonNull(debugFooter);
        statusEnabled = nonNull(statusEnabled);
        statusDisabled = nonNull(statusDisabled);
        statusShown = nonNull(statusShown);
        statusHidden = nonNull(statusHidden);
        statusNone = nonNull(statusNone);
    }

    public Map<String, String> toMap() {
        return Map.ofEntries(
            Map.entry("prefix", prefix),
            Map.entry("no-permission", noPermission),
            Map.entry("player-only", playerOnly),
            Map.entry("invalid-player", invalidPlayer),
            Map.entry("pet-not-found", petNotFound),
            Map.entry("pet-no-permission", petNoPermission),
            Map.entry("pet-switched", petSwitched),
            Map.entry("pet-enabled", petEnabled),
            Map.entry("pet-disabled", petDisabled),
            Map.entry("pet-world-blacklisted", petWorldBlacklisted),
            Map.entry("pet-renamed", petRenamed),
            Map.entry("pet-rename-too-long", petRenameTooLong),
            Map.entry("nametag-shown", nametagShown),
            Map.entry("nametag-hidden", nametagHidden),
            Map.entry("random-enabled", randomEnabled),
            Map.entry("random-disabled", randomDisabled),
            Map.entry("no-active-pet", noActivePet),
            Map.entry("action-started", actionStarted),
            Map.entry("action-blocked", actionBlocked),
            Map.entry("action-stopped", actionStopped),
            Map.entry("action-not-found", actionNotFound),
            Map.entry("action-test-started", actionTestStarted),
            Map.entry("action-test-showcase", actionTestShowcase),
            Map.entry("action-test-unsupported", actionTestUnsupported),
            Map.entry("action-restored", actionRestored),
            Map.entry("action-list-header", actionListHeader),
            Map.entry("action-list-line", actionListLine),
            Map.entry("action-list-footer", actionListFooter),
            Map.entry("prompt-rename", promptRename),
            Map.entry("rename-cancelled", renameCancelled),
            Map.entry("pet-equipped", petEquipped),
            Map.entry("pet-equip-cleared", petEquipCleared),
            Map.entry("pet-equip-unsupported", petEquipUnsupported),
            Map.entry("reload-success", reloadSuccess),
            Map.entry("reload-partial-failure", reloadPartialFailure),
            Map.entry("save-started", saveStarted),
            Map.entry("save-finished", saveFinished),
            Map.entry("list-header", listHeader),
            Map.entry("list-entry", listEntry),
            Map.entry("info-header", infoHeader),
            Map.entry("info-line", infoLine),
            Map.entry("info-footer", infoFooter),
            Map.entry("debug-header", debugHeader),
            Map.entry("debug-summary", debugSummary),
            Map.entry("debug-runtime", debugRuntime),
            Map.entry("debug-shard", debugShard),
            Map.entry("debug-pet-detail", debugPetDetail),
            Map.entry("debug-footer", debugFooter),
            Map.entry("status-enabled", statusEnabled),
            Map.entry("status-disabled", statusDisabled),
            Map.entry("status-shown", statusShown),
            Map.entry("status-hidden", statusHidden),
            Map.entry("status-none", statusNone)
        );
    }

    private static String nonNull(@Nullable String s) {
        return s != null ? s : "";
    }
}
