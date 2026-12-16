package com.aether.pets.pet;

import com.aether.config.paper.MessageBundle;
import com.aether.pets.api.appearance.PetAppearance;
import com.aether.pets.api.pet.PetDefinition;
import com.aether.pets.appearance.ArmorStandAppearance;
import com.aether.pets.config.MainConfig;
import com.aether.pets.packet.VirtualEntityGroup;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.text.placeholder.CompiledPlaceholderTemplate;
import com.aether.text.placeholder.ExternalPlaceholderBackend;
import com.aether.text.placeholder.PlaceholderEvalScope;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Owns compiled nametag placeholder evaluation (strictly on the owner's entity thread)
 * and thread-safe application to the pet's {@link VirtualEntityGroup}.
 */
final class PetNametagRenderer {

    private final AetherPetsRuntime runtime;
    private final PetDefinition definition;
    private final PetAppearance appearance;
    private final CompiledPlaceholderTemplate compiledDisplayName;

    private volatile @Nullable String cachedNametagFormatRaw;
    private volatile CompiledPlaceholderTemplate compiledNametagFormat = CompiledPlaceholderTemplate.EMPTY;
    private volatile @Nullable String currentNickname;
    private volatile boolean currentNametagVisible;
    private volatile String cachedOwnerName;
    private volatile @Nullable String[] lastDisplayExtVals;
    private volatile @Nullable String[] lastFormatExtVals;
    private volatile @Nullable Component ownerThreadRenderedNametag;
    private volatile @Nullable Component staticDisplayNameComponent;
    private volatile @Nullable AppliedNametag lastAppliedNametag;
    private volatile boolean lastAppliedVisible;

    private record AppliedNametag(
        VirtualEntityGroup group,
        Component component,
        float yOffset,
        float scale,
        byte billboard,
        int lineWidth,
        int backgroundArgb,
        byte textOpacity,
        boolean shadow,
        boolean seeThrough
    ) {
    }

    PetNametagRenderer(
        AetherPetsRuntime runtime,
        PetDefinition definition,
        PetAppearance appearance,
        String initialOwnerName
    ) {
        this.runtime = runtime;
        this.definition = definition;
        this.appearance = appearance;
        this.cachedOwnerName = initialOwnerName;
        this.compiledDisplayName = CompiledPlaceholderTemplate.compileCached(
            MessageBundle.normalizePlaceholders(definition.displayName(), TagResolver.empty())
        );
    }

    boolean isDynamic(MainConfig.NametagSettings style) {
        return !compiledDisplayName.isStatic() || !ensureCompiledNametagFormat(style).isStatic();
    }

    boolean isVisible() {
        return currentNametagVisible;
    }

    @Nullable String currentNickname() {
        return currentNickname;
    }

    void updateState(@Nullable String nickname, boolean visible) {
        this.currentNickname = nickname;
        this.currentNametagVisible = visible;
        this.ownerThreadRenderedNametag = null;
    }

    boolean sampleOnOwnerThread(Player owner, boolean force) {
        this.cachedOwnerName = owner.getName();
        MainConfig.NametagSettings style = runtime.pluginConfig().nametag();
        CompiledPlaceholderTemplate formatTpl = ensureCompiledNametagFormat(style);
        if (compiledDisplayName.isStatic() && formatTpl.isStatic()) {
            return false;
        }
        ExternalPlaceholderBackend extBackend = runtime.messageService().externalPlaceholderBackend();
        if (extBackend == null || !extBackend.isAvailable()) {
            return false;
        }
        return PlaceholderEvalScope.call(() -> {
            String[] nextDisp = !compiledDisplayName.isStatic()
                ? compiledDisplayName.evaluateTokenValues(extBackend, owner, owner)
                : null;
            String[] nextFmt = !formatTpl.isStatic()
                ? formatTpl.evaluateTokenValues(extBackend, owner, owner)
                : null;
            boolean changed = force
                || !CompiledPlaceholderTemplate.valuesEqual(this.lastDisplayExtVals, nextDisp)
                || !CompiledPlaceholderTemplate.valuesEqual(this.lastFormatExtVals, nextFmt);
            if (!changed) {
                return false;
            }
            this.lastDisplayExtVals = nextDisp;
            this.lastFormatExtVals = nextFmt;
            if (compiledDisplayName.hasNativePapiTags() || formatTpl.hasNativePapiTags()) {
                this.ownerThreadRenderedNametag = buildNametagComponent(
                    style, formatTpl, this.currentNickname, this.cachedOwnerName, extBackend, owner, nextDisp, nextFmt
                );
            } else {
                this.ownerThreadRenderedNametag = null;
            }
            return true;
        });
    }

    void applyCurrent(VirtualEntityGroup entityGroup) {
        apply(entityGroup, currentNickname, currentNametagVisible);
    }

    void apply(VirtualEntityGroup entityGroup, @Nullable String nickname, boolean visible) {
        MainConfig.NametagSettings style = runtime.pluginConfig().nametag();
        if (!visible) {
            if (!lastAppliedVisible && lastAppliedNametag == null) {
                return;
            }
            lastAppliedVisible = false;
            lastAppliedNametag = null;
            entityGroup.configureNametag(null, 0.0f, 1.0f, style);
            return;
        }
        CompiledPlaceholderTemplate formatTpl = ensureCompiledNametagFormat(style);
        Component preRendered = this.ownerThreadRenderedNametag;
        Component component;
        if (preRendered != null) {
            component = preRendered;
        } else {
            ExternalPlaceholderBackend extBackend = runtime.messageService().externalPlaceholderBackend();
            // Strictly uses pre-evaluated String[] snapshots from owner's entity thread (never calls PAPI on EventLoop!)
            component = buildNametagComponent(
                style, formatTpl, nickname, this.cachedOwnerName, extBackend, null,
                this.lastDisplayExtVals, this.lastFormatExtVals
            );
        }
        float yOffset = definition.nametagYOffsetOverride() != null
            ? definition.nametagYOffsetOverride()
            : ((appearance instanceof ArmorStandAppearance as && as.isMarker())
                ? style.markerYOffset()
                : style.yOffset());
        float tagScale = (float) Math.max(style.minScale(), appearance.scale() + style.scaleBonus());
        AppliedNametag next = new AppliedNametag(
            entityGroup,
            component,
            yOffset,
            tagScale,
            style.billboard().ordinalByte(),
            style.lineWidth(),
            style.backgroundArgb(),
            style.textOpacity(),
            style.shadow(),
            style.seeThrough()
        );
        if (lastAppliedVisible && next.equals(lastAppliedNametag)) {
            return;
        }
        entityGroup.configureNametag(component, yOffset, tagScale, style);
        lastAppliedNametag = next;
        lastAppliedVisible = true;
    }

    private CompiledPlaceholderTemplate ensureCompiledNametagFormat(MainConfig.NametagSettings style) {
        String rawFmt = style.format();
        if (!Objects.equals(rawFmt, this.cachedNametagFormatRaw)) {
            this.compiledNametagFormat = CompiledPlaceholderTemplate.compileCached(
                MessageBundle.normalizePlaceholders(rawFmt, TagResolver.empty())
            );
            this.cachedNametagFormatRaw = rawFmt;
            this.lastFormatExtVals = null;
            this.ownerThreadRenderedNametag = null;
        }
        return this.compiledNametagFormat;
    }

    private Component buildNametagComponent(
        MainConfig.NametagSettings style,
        CompiledPlaceholderTemplate formatTpl,
        @Nullable String nickname,
        String ownerName,
        @Nullable ExternalPlaceholderBackend extBackend,
        @Nullable Player ownerForNativeTags,
        @Nullable String[] dispVals,
        @Nullable String[] fmtVals
    ) {
        var mm = MiniMessage.miniMessage();
        Component petDisplay;
        if (extBackend != null && dispVals != null && !compiledDisplayName.isStatic()) {
            petDisplay = compiledDisplayName.renderComponentFromValues(dispVals, extBackend, ownerForNativeTags, ownerForNativeTags, mm);
        } else if (compiledDisplayName.isStatic()) {
            Component cached = staticDisplayNameComponent;
            if (cached == null) {
                cached = runtime.messageService().deserialize(definition.displayName());
                staticDisplayNameComponent = cached;
            }
            petDisplay = cached;
        } else {
            petDisplay = runtime.messageService().deserialize(definition.displayName());
        }
        boolean allowMini = runtime.pluginConfig().nickname().allowMiniMessage();
        boolean hasCustomNick = nickname != null && !nickname.isBlank();

        if (!hasCustomNick && !style.applyFormatWithoutNickname()) {
            return petDisplay;
        }
        var nickResolver = hasCustomNick
            ? (allowMini ? MessageBundle.parsed("nickname", nickname) : MessageBundle.unparsed("nickname", nickname))
            : MessageBundle.component("nickname", petDisplay);
        var localResolvers = TagResolver.resolver(
            nickResolver,
            MessageBundle.unparsed("owner", ownerName),
            MessageBundle.component("pet", petDisplay),
            MessageBundle.unparsed("pet_id", definition.id())
        );
        if (extBackend != null && fmtVals != null && !formatTpl.isStatic()) {
            return formatTpl.renderComponentFromValues(fmtVals, extBackend, ownerForNativeTags, ownerForNativeTags, mm, localResolvers);
        }
        return runtime.messageService().deserialize(style.format(), localResolvers);
    }
}
