package com.aether.pets.pet;

import com.aether.common.cooldown.CooldownManager;
import com.aether.config.paper.MessageBundle;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.text.SafeMiniMessage;
import com.aether.text.SafeProfile;
import com.aether.text.SanitizedText;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.entity.Player;

import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Validates, sanitizes, rate-limits (via {@link CooldownManager}), and applies pet nicknames.
 */
final class PetNicknameService {

    private final AetherPetsRuntime runtime;
    private final CooldownManager renameCooldowns = new CooldownManager();

    PetNicknameService(AetherPetsRuntime runtime) {
        this.runtime = runtime;
    }

    void clearCooldown(UUID uuid) {
        renameCooldowns.clearSubject(uuid);
    }

    boolean tryApplyNickname(Player player, String rawNickname, BiConsumer<Player, String> applier) {
        var msgs = runtime.messageService();
        var cfg = runtime.pluginConfig().nickname();
        String trimmed = rawNickname == null ? "" : rawNickname.trim();
        boolean canColor = cfg.allowMiniMessage()
            && runtime.permissionService().hasPermission(player, "aetherpets.rename.color");
        SafeProfile profile = canColor ? SafeProfile.SAFE_USER : SafeProfile.PLAIN;
        int maxRaw = Math.max(cfg.maxLength() * 8, 256);
        var outcome = SafeMiniMessage.parseAndValidate(
            profile, trimmed, cfg.minLength(), cfg.maxLength(), maxRaw);
        if (!outcome.isOk() || outcome.text() == null) {
            switch (outcome.error()) {
                case VISIBLE_TOO_SHORT -> msgs.send(player, "pet.rename-too-short",
                    MessageBundle.unparsed("min", String.valueOf(cfg.minLength())));
                case VISIBLE_TOO_LONG, RAW_TOO_LONG -> msgs.send(player, "pet.rename-too-long",
                    MessageBundle.unparsed("max", String.valueOf(cfg.maxLength())));
                case null -> {}
            }
            return false;
        }
        SanitizedText sanitized = outcome.text();
        String visible = sanitized.plain();
        if (!cfg.matchesAllowedPattern(visible)) {
            msgs.send(player, "pet.rename-invalid-chars");
            return false;
        }
        if (cfg.containsBlockedWord(visible)) {
            msgs.send(player, "pet.rename-blocked-word");
            return false;
        }
        int cdSec = cfg.cooldownSeconds();
        if (cdSec > 0 && !runtime.permissionService().hasPermission(player, "aetherpets.admin")) {
            long remMs = renameCooldowns.tryAcquireRemainingMillis(player.getUniqueId(), "rename", cdSec * 1000L);
            if (remMs > 0L) {
                long rem = Math.max(1L, (remMs + 999L) / 1000L);
                msgs.send(player, "pet.rename-cooldown",
                    MessageBundle.unparsed("seconds", String.valueOf(rem)));
                return false;
            }
        }
        String stored = canColor
            ? sanitized.raw()
            : (cfg.allowMiniMessage()
                ? MiniMessage.miniMessage().escapeTags(trimmed)
                : trimmed);
        applier.accept(player, stored);
        msgs.send(player, "pet.renamed",
            MessageBundle.component("nickname", sanitized.component()));
        return true;
    }
}
