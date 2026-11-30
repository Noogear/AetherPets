package com.aether.pets.config;

import com.aether.config.core.AetherDataLayout;
import com.aether.config.core.ConfigHandle;
import com.aether.config.core.ConfigManager;
import com.aether.config.core.ReloadResult;
import com.aether.config.core.ResourceProvider;
import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.paper.AetherMessageService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;

/**
 * Plugin localization facade backed by {@link AetherMessageService}.
 */
public final class MessageService {

    private final AetherMessageService<MessagesConfig> delegate;
    private final java.util.concurrent.ConcurrentHashMap<String, Component> staticCache = new java.util.concurrent.ConcurrentHashMap<>();

    public MessageService() {
        this.delegate = new AetherMessageService<>(
            MessagesConfig.DEFAULT.toMap(),
            MessagesConfig.DEFAULT.prefix()
        );
    }

    public MessageService(
        ConfigManager configManager,
        Path dataDirectory,
        ResourceProvider resourceProvider
    ) {
        this(configManager, dataDirectory, resourceProvider, AetherDataLayout.DEFAULT_LOCALE);
    }

    public MessageService(
        ConfigManager configManager,
        Path dataDirectory,
        ResourceProvider resourceProvider,
        @Nullable String locale
    ) {
        AetherDataLayout layout = AetherDataLayout.of(dataDirectory);
        String resolved = AetherDataLayout.normalizeLocale(locale);
        this.delegate = new AetherMessageService<>(
            configManager,
            layout.langFile(resolved),
            resourceProvider,
            layout.langResource(resolved),
            MessagesConfig.class,
            MessagesConfig.DEFAULT,
            MessagesConfig::toMap,
            MessagesConfig::prefix
        );
    }

    public ReloadResult<MessagesConfig> reload() {
        staticCache.clear();
        return delegate.reload();
    }

    public ConfigDiagnostics lastDiagnostics() {
        return delegate.lastDiagnostics();
    }

    public @Nullable ConfigHandle<MessagesConfig> handle() {
        return delegate.handle();
    }

    public void setPrefix(@Nullable String prefix) {
        staticCache.clear();
        delegate.setPrefix(prefix);
    }

    public String raw(String key) {
        String value = delegate.rawOrNull(key);
        return value != null ? value : "";
    }

    public Component message(String key, TagResolver... placeholders) {
        String raw = delegate.rawOrNull(key);
        if (raw == null || raw.isEmpty()) {
            return Component.empty();
        }
        if (placeholders == null || placeholders.length == 0) {
            return staticCache.computeIfAbsent(key, ignored -> delegate.render(key));
        }
        return delegate.render(key, placeholders);
    }

    public void send(CommandSender sender, String key, TagResolver... placeholders) {
        delegate.send(sender, key, placeholders);
    }

    public Component deserialize(@Nullable String miniMessageText, TagResolver... extraResolvers) {
        return delegate.deserializeUi(miniMessageText, extraResolvers);
    }

    public List<Component> deserializeLines(@Nullable List<String> lines, TagResolver... extraResolvers) {
        return delegate.deserializeLines(lines, extraResolvers);
    }

    public static TagResolver unparsed(String key, String value) {
        return AetherMessageService.placeholder(key, value);
    }

    public static TagResolver parsed(String key, String value) {
        return AetherMessageService.parsed(key, value);
    }

    public static TagResolver component(String key, Component value) {
        return AetherMessageService.component(key, value);
    }
}
