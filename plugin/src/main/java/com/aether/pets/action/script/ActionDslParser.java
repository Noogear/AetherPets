package com.aether.pets.action.script;

import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.diagnostic.DiagnosticCategory;
import com.aether.config.node.SourceSpan;
import com.aether.config.paper.MessageBundle;
import com.aether.item.CustomItemRegistry;
import com.aether.item.GuiItemSpec;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.pets.api.action.ActionContext;
import com.aether.pets.appearance.AppearanceRegistryImpl;
import com.aether.registry.SchemaDescriptor;
import com.aether.registry.TypeBuilder;
import com.aether.runtime.PaperMaterials;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleType;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.sound.Sound;
import com.github.retrooper.packetevents.protocol.sound.Sounds;
import org.bukkit.Material;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lexes, validates, and emits {@link ActionOp} instructions from declarative action script DSL
 * lines, resolving sounds, particles, poses, semantic traits, statuses, animations, equipment,
 * armor-stand limbs, and display transforms.
 */
final class ActionDslParser {

    record DslLineInput(
        String actionId,
        String rawLine,
        String[] tokens,
        String path,
        SourceSpan span,
        ActionTriggerConfig.GlobalSettings global,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {}

    private static final TypeBuilder<DslLineInput, @Nullable ActionOp> VERBS = createVerbBuilder();

    private ActionDslParser() {
    }

    static TypeBuilder<DslLineInput, @Nullable ActionOp> typeBuilder() {
        return VERBS;
    }

    static List<SchemaDescriptor> schemas() {
        return VERBS.schemas();
    }

    private static TypeBuilder<DslLineInput, @Nullable ActionOp> createVerbBuilder() {
        var b = new TypeBuilder<DslLineInput, @Nullable ActionOp>();
        b.register(in -> parseSound(in.actionId(), in.rawLine(), in.tokens(), in.path(), in.span(), in.global(), in.schema(), in.diagnostics(), in.messages()),
            verbSchema("sound", "sound <id> [volume] [pitch]", "Play a sound effect"), "sound");
        b.register(in -> parseParticle(in.actionId(), in.rawLine(), in.tokens(), in.path(), in.span(), in.global(), in.diagnostics(), in.messages()),
            verbSchema("particle", "particle <type> [count] [spread] [dy]", "Spawn pet-local particles"), "particle");
        b.register(in -> parsePose(in.actionId(), in.tokens(), in.path(), in.span(), in.diagnostics(), in.messages()),
            verbSchema("pose", "pose <entity_pose|reset>", "Apply a temporary entity pose"), "pose");
        b.register(in -> parseTrait(in.actionId(), in.tokens(), in.path(), in.span(), in.diagnostics(), in.messages()),
            verbSchema("trait", "trait <name|reset>", "Apply a whitelisted metadata trait"), "trait");
        b.register(in -> parseStatus(in.actionId(), in.tokens(), in.path(), in.span(), in.diagnostics(), in.messages()),
            verbSchema("status", "status <status_name>", "Emit a whitelisted entity status"), "status");
        b.register(in -> parseAnimation(in.actionId(), in.tokens(), in.path(), in.span(), in.diagnostics(), in.messages()),
            verbSchema("anim", "anim <swing_main|swing_off|hurt|crit|magic_crit>", "Play an entity animation packet"), "anim");
        b.register(in -> parseEquipment(in.actionId(), in.rawLine(), in.tokens(), in.path(), in.span(), in.diagnostics(), in.messages()),
            verbSchema("equip", "equip <slot> <item_spec|clear>", "Temporarily override an equipment slot"), "equip");
        b.register(in -> parseLimb(in.actionId(), in.rawLine(), in.tokens(), in.path(), in.span(), in.diagnostics(), in.messages()),
            verbSchema("limb", "limb <part> <x> <y> <z>", "Rotate an armor stand limb"), "limb");
        b.register(in -> parseDisplay(in.tokens()),
            verbSchema("display", "display <scale|rot|reset> ...", "Transform an item/block display"), "display");
        return b;
    }

    private static SchemaDescriptor verbSchema(String id, String template, String summary) {
        return SchemaDescriptor.builder(id)
                .category("pet_script_verb")
                .owner("aetherpets")
                .template(template)
                .summary(summary)
                .build();
    }

    static @Nullable ActionOp compileLine(
        String actionId,
        String rawLine,
        String path,
        SourceSpan span,
        ActionTriggerConfig.GlobalSettings global,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if (rawLine == null || rawLine.isBlank()) {
            return null;
        }
        String[] tokens = rawLine.trim().split("\\s+");
        String verb = tokens[0].toLowerCase(Locale.ROOT);
        var entry = VERBS.findEntry(verb).orElse(null);
        if (entry == null) {
            diagnostics.warn(
                DiagnosticCategory.SCHEMA, span, path,
                ActionScriptCompiler.diag(messages, "diagnostics.action-unknown-op", "Action '{id}' unknown script verb '{verb}'")
                    .replace("{id}", actionId)
                    .replace("{verb}", verb)
            );
            return null;
        }
        return entry.factory().apply(new DslLineInput(actionId, rawLine, tokens, path, span, global, schema, diagnostics, messages));
    }

    private static @Nullable ActionOp parseSound(
        String actionId,
        String rawLine,
        String[] tokens,
        String path,
        SourceSpan span,
        ActionTriggerConfig.GlobalSettings global,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if (!global.soundEnabled() || global.soundVolumeScale() <= 0.0f) {
            return null;
        }
        if (tokens.length < 2) {
            diagnostics.warn(
                DiagnosticCategory.SCHEMA, span, path,
                ActionScriptCompiler.diag(messages, "diagnostics.action-sound-missing-name", "sound directive missing sound name: {line}")
                    .replace("{line}", rawLine)
            );
            return null;
        }
        Sound sound = resolveSound(tokens[1], actionId, path, span, schema, diagnostics, messages);
        if (sound == null) {
            return null;
        }
        float vol = tokens.length >= 3 ? parseFloatSafe(tokens[2], 0.7f) : 0.7f;
        float pitch = tokens.length >= 4 ? parseFloatSafe(tokens[3], 1.0f) : 1.0f;
        return ActionOp.sound(sound, vol * global.soundVolumeScale(), pitch);
    }

    private static @Nullable ActionOp parseParticle(
        String actionId,
        String rawLine,
        String[] tokens,
        String path,
        SourceSpan span,
        ActionTriggerConfig.GlobalSettings global,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if (!global.particleEnabled() || global.particleCountScale() <= 0.0f) {
            return null;
        }
        if (tokens.length < 2) {
            diagnostics.warn(
                DiagnosticCategory.SCHEMA, span, path,
                ActionScriptCompiler.diag(messages, "diagnostics.action-particle-missing-name", "particle directive missing particle name: {line}")
                    .replace("{line}", rawLine)
            );
            return null;
        }
        ParticleType<?> pt = resolveParticleType(tokens[1], actionId, path, span, diagnostics, messages);
        if (pt == null) {
            return null;
        }
        double ox = 0.0, oy = 0.25, oz = 0.0;
        int count = 1;
        float spread = 0.1f;
        for (int i = 2; i < tokens.length; i++) {
            String arg = tokens[i];
            if (arg.startsWith("count=")) {
                count = Math.max(1, parseIntSafe(arg.substring(6), 1));
            } else if (arg.startsWith("spread=")) {
                spread = Math.max(0.0f, parseFloatSafe(arg.substring(7), 0.1f));
            } else if (arg.contains(",")) {
                String[] xyz = arg.split(",");
                if (xyz.length >= 3) {
                    ox = parseDoubleSafe(xyz[0], 0.0);
                    oy = parseDoubleSafe(xyz[1], 0.25);
                    oz = parseDoubleSafe(xyz[2], 0.0);
                }
            }
        }
        int scaledCount = Math.max(1, Math.round(count * global.particleCountScale()));
        return ActionOp.particle(new Particle<>(pt), ox, oy, oz, scaledCount, spread);
    }

    private static @Nullable ActionOp parsePose(
        String actionId,
        String[] tokens,
        String path,
        SourceSpan span,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if (tokens.length < 2) {
            return null;
        }
        try {
            EntityPose pose = EntityPose.valueOf(tokens[1].toUpperCase(Locale.ROOT));
            return ActionOp.pose(pose);
        } catch (IllegalArgumentException ex) {
            diagnostics.warn(
                DiagnosticCategory.TYPE, span, path,
                ActionScriptCompiler.diag(messages, "diagnostics.action-unknown-pose", "Action '{id}' unknown pose: {value}")
                    .replace("{id}", actionId)
                    .replace("{value}", tokens[1])
            );
            return null;
        }
    }

    private static @Nullable ActionOp parseTrait(
        String actionId,
        String[] tokens,
        String path,
        SourceSpan span,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if (tokens.length < 2) {
            return null;
        }
        NamedTraitRegistry.TraitBinding binding = NamedTraitRegistry.findTrait(tokens[1]);
        if (binding == null) {
            diagnostics.warn(
                DiagnosticCategory.SCHEMA, span, path,
                ActionScriptCompiler.diag(messages, "diagnostics.action-unknown-trait", "Action '{id}' unknown semantic trait: {value}")
                    .replace("{id}", actionId)
                    .replace("{value}", tokens[1])
            );
            return null;
        }
        return ActionOp.trait(binding.trait(), binding.allowedEntities());
    }

    private static @Nullable ActionOp parseStatus(
        String actionId,
        String[] tokens,
        String path,
        SourceSpan span,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if (tokens.length < 2) {
            return null;
        }
        NamedTraitRegistry.StatusBinding binding = NamedTraitRegistry.findStatus(tokens[1]);
        if (binding == null) {
            diagnostics.warn(
                DiagnosticCategory.SCHEMA, span, path,
                ActionScriptCompiler.diag(messages, "diagnostics.action-unknown-status", "Action '{id}' unknown entity status: {value}")
                    .replace("{id}", actionId)
                    .replace("{value}", tokens[1])
            );
            return null;
        }
        return ActionOp.status(binding.statusId(), binding.allowedEntities());
    }

    private static @Nullable ActionOp parseAnimation(
        String actionId,
        String[] tokens,
        String path,
        SourceSpan span,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if (tokens.length < 2) {
            return null;
        }
        try {
            ActionContext.EntityAnimation anim = ActionContext.EntityAnimation.valueOf(tokens[1].toUpperCase(Locale.ROOT));
            return ActionOp.animation(anim);
        } catch (IllegalArgumentException ex) {
            diagnostics.warn(
                DiagnosticCategory.TYPE, span, path,
                ActionScriptCompiler.diag(messages, "diagnostics.action-unknown-anim", "Action '{id}' unknown entity animation: {value}")
                    .replace("{id}", actionId)
                    .replace("{value}", tokens[1])
            );
            return null;
        }
    }

    private static @Nullable ActionOp parseEquipment(
        String actionId,
        String rawLine,
        String[] tokens,
        String path,
        SourceSpan span,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if (tokens.length < 3) {
            return null;
        }
        EquipmentSlot slot = AppearanceRegistryImpl.parseSlot(tokens[1]);
        GuiItemSpec itemSpec = parseEquipItemSpec(tokens[2]);
        if (slot == null || itemSpec == null) {
            diagnostics.warn(
                DiagnosticCategory.TYPE, span, path,
                ActionScriptCompiler.diag(messages, "diagnostics.action-equip-invalid", "Action '{id}' invalid equip slot or item: {line}")
                    .replace("{id}", actionId)
                    .replace("{line}", rawLine)
            );
            return null;
        }
        return ActionOp.equipment(slot, itemSpec);
    }

    private static @Nullable ActionOp parseLimb(
        String actionId,
        String rawLine,
        String[] tokens,
        String path,
        SourceSpan span,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if (tokens.length < 3) {
            return null;
        }
        try {
            ActionContext.Limb limb = ActionContext.Limb.valueOf(tokens[1].toUpperCase(Locale.ROOT));
            String[] xyz = tokens[2].split(",");
            if (xyz.length < 3) {
                return null;
            }
            return ActionOp.limb(
                limb,
                parseFloatSafe(xyz[0], 0f),
                parseFloatSafe(xyz[1], 0f),
                parseFloatSafe(xyz[2], 0f)
            );
        } catch (IllegalArgumentException ex) {
            diagnostics.warn(
                DiagnosticCategory.TYPE, span, path,
                ActionScriptCompiler.diag(messages, "diagnostics.action-limb-invalid", "Action '{id}' invalid armor stand limb directive: {line}")
                    .replace("{id}", actionId)
                    .replace("{line}", rawLine)
            );
            return null;
        }
    }

    private static ActionOp parseDisplay(String[] tokens) {
        float sx = 1f, sy = 1f, sz = 1f;
        float rx = 0f, ry = 0f, rz = 0f, rw = 1f;
        int interp = 4;
        for (int i = 1; i < tokens.length; i++) {
            String arg = tokens[i];
            if (arg.startsWith("scale=")) {
                String[] s = arg.substring(6).split(",");
                if (s.length == 1) {
                    sx = sy = sz = parseFloatSafe(s[0], 1f);
                } else if (s.length >= 3) {
                    sx = parseFloatSafe(s[0], 1f);
                    sy = parseFloatSafe(s[1], 1f);
                    sz = parseFloatSafe(s[2], 1f);
                }
            } else if (arg.startsWith("rot=")) {
                String[] r = arg.substring(4).split(",");
                if (r.length >= 4) {
                    rx = parseFloatSafe(r[0], 0f);
                    ry = parseFloatSafe(r[1], 0f);
                    rz = parseFloatSafe(r[2], 0f);
                    rw = parseFloatSafe(r[3], 1f);
                }
            } else if (arg.startsWith("interp=")) {
                interp = parseIntSafe(arg.substring(7), 4);
            }
        }
        return ActionOp.displayTransform(sx, sy, sz, rx, ry, rz, rw, interp);
    }

    static @Nullable GuiItemSpec parseEquipItemSpec(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return null;
        }
        String trimmed = rawToken.trim();
        if (CustomItemRegistry.hasPrefix(trimmed)) {
            return new GuiItemSpec(
                trimmed, 1, null, List.of(), false, false,
                null, null, null, List.of(), null,
                Map.of(), null, null, null, null, null, false, null, null, null,
                List.of(), List.of(), List.of(), List.of(), List.of()
            );
        }
        String matPart = trimmed;
        Float cmd = null;
        int at = trimmed.indexOf('@');
        if (at > 0 && at < trimmed.length() - 1) {
            matPart = trimmed.substring(0, at);
            try {
                cmd = Float.parseFloat(trimmed.substring(at + 1).trim());
                if (!Float.isFinite(cmd)) return null;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        Material mat = PaperMaterials.find(matPart.toUpperCase(Locale.ROOT));
        if (mat == null) {
            return null;
        }
        if (cmd == null) {
            return GuiItemSpec.simple(mat.name());
        }
        return new GuiItemSpec(
            mat.name(), 1, null, List.of(), false, false,
            null, null, null, List.of(), null,
            Map.of(), null, null, null, null, null, false, null, null, null,
            List.of(cmd), List.of(), List.of(), List.of(), List.of()
        );
    }

    static @Nullable Sound resolveSound(
        String rawName,
        String actionId,
        String path,
        SourceSpan span,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        String normalized = rawName.trim().toLowerCase(Locale.ROOT);
        if (!normalized.contains(":")) {
            normalized = "minecraft:" + normalized;
        }
        Sound sound = Sounds.getByName(normalized);
        if (sound == null) {
            diagnostics.warn(
                DiagnosticCategory.SCHEMA, span, path,
                ActionScriptCompiler.diag(messages, "diagnostics.action-unknown-sound", "Action '{id}' unknown sound '{sound}'.")
                    .replace("{id}", actionId)
                    .replace("{sound}", rawName)
            );
            return null;
        }
        if (schema != null && !schema.isSoundSupported(sound)) {
            return null;
        }
        return sound;
    }

    static @Nullable ParticleType<?> resolveParticleType(
        String rawName,
        String actionId,
        String path,
        SourceSpan span,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        String normalized = rawName.trim().toLowerCase(Locale.ROOT);
        if (!normalized.contains(":")) {
            normalized = "minecraft:" + normalized;
        }
        ParticleType<?> pt = ParticleTypes.getByName(normalized);
        if (pt == null) {
            diagnostics.warn(
                DiagnosticCategory.SCHEMA, span, path,
                ActionScriptCompiler.diag(messages, "diagnostics.action-unknown-particle", "Action '{id}' unknown particle type '{particle}'.")
                    .replace("{id}", actionId)
                    .replace("{particle}", rawName)
            );
        }
        return pt;
    }

    private static int parseIntSafe(String raw, int def) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return def;
        }
    }

    private static float parseFloatSafe(String raw, float def) {
        try {
            return Float.parseFloat(raw.trim());
        } catch (NumberFormatException ex) {
            return def;
        }
    }

    private static double parseDoubleSafe(String raw, double def) {
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException ex) {
            return def;
        }
    }
}
