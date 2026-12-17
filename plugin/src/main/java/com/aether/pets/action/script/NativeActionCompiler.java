package com.aether.pets.action.script;

import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.diagnostic.DiagnosticCategory;
import com.aether.config.paper.MessageBundle;
import com.aether.config.view.ConfigSection;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.pets.action.NativeActions;
import com.aether.pets.api.action.PetAction;
import com.aether.registry.SchemaDescriptor;
import com.aether.registry.SchemaDescriptor.FieldDescriptor;
import com.aether.registry.SchemaDescriptor.ParamKind;
import com.aether.registry.TypeBuilder;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleType;
import com.github.retrooper.packetevents.protocol.sound.Sound;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * {@link TypeBuilder}-driven compiler for parameterized {@code native:} action factories
 * ({@code curious_look}, {@code dash_strike}, and future extensions).
 */
final class NativeActionCompiler {

    record NativeCompileInput(
        String actionId,
        ConfigSection sec,
        int duration,
        ActionTriggerConfig.GlobalSettings global,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {}

    record CompiledNative(Supplier<PetAction> factory, boolean blockingMovement) {}

    private static final TypeBuilder<NativeCompileInput, CompiledNative> BUILDER = createDefaultBuilder();

    private NativeActionCompiler() {
    }

    static TypeBuilder<NativeCompileInput, CompiledNative> typeBuilder() {
        return BUILDER;
    }

    static Set<String> registeredParamKeys() {
        Set<String> keys = new LinkedHashSet<>();
        for (SchemaDescriptor sd : BUILDER.schemas()) {
            for (FieldDescriptor fd : sd.fields()) {
                keys.add(fd.key());
            }
        }
        return Set.copyOf(keys);
    }

    private static TypeBuilder<NativeCompileInput, CompiledNative> createDefaultBuilder() {
        var b = new TypeBuilder<NativeCompileInput, CompiledNative>();

        b.register(in -> {
            int dur = in.duration() > 0 ? in.duration() : 60;
            double radius = in.sec().getDouble("radius", 6.0, 1.5, 24.0);
            return new CompiledNative(NativeActions.curiousLookFactory(dur, radius), false);
        }, SchemaDescriptor.builder("curious_look")
                .category("pet_native_action")
                .owner("aetherpets")
                .field(FieldDescriptor.number("radius", false, 6.0, 1.5, 24.0))
                .build(), "curious_look");

        b.register(in -> {
            ConfigSection sec = in.sec();
            int windup = sec.getInt("windup", 6, 1, 60);
            int strike = sec.getInt("strike", 10, 2, 100);
            int recover = sec.getInt("recover", 10, 1, 60);
            double lunge = sec.getDouble("lunge", 0.85, 0.2, 4.0);
            double ahead = sec.getDouble("lunge-ahead", 3.0, 1.0, 8.0);
            Sound sound = null;
            float soundVol = 0.0f;
            if (in.global().soundEnabled() && in.global().soundVolumeScale() > 0.0) {
                String soundName = sec.getString("sound", "entity.player.attack.sweep");
                sound = ActionDslParser.resolveSound(soundName, in.actionId(), sec.fullPath("sound"), sec.span(), in.schema(), in.diagnostics(), in.messages());
                soundVol = (float) (0.8 * in.global().soundVolumeScale());
            }
            Particle<?> particle = null;
            int particleCount = 0;
            if (in.global().particleEnabled() && in.global().particleCountScale() > 0.0) {
                String partName = sec.getString("particle", "sweep_attack");
                ParticleType<?> pt = ActionDslParser.resolveParticleType(partName, in.actionId(), sec.fullPath("particle"), sec.span(), in.diagnostics(), in.messages());
                if (pt != null) {
                    particle = new Particle<>(pt);
                    particleCount = Math.max(1, (int) Math.round(1.0 * in.global().particleCountScale()));
                }
            }
            return new CompiledNative(
                NativeActions.dashStrikeFactory(windup, strike, recover, lunge, ahead, sound, soundVol, particle, particleCount),
                true
            );
        }, SchemaDescriptor.builder("dash_strike")
                .category("pet_native_action")
                .owner("aetherpets")
                .meta("blockingMovement", true)
                .fields(List.of(
                    FieldDescriptor.integer("windup", false, 6, 1.0, 60.0),
                    FieldDescriptor.integer("strike", false, 10, 2.0, 100.0),
                    FieldDescriptor.integer("recover", false, 10, 1.0, 60.0),
                    FieldDescriptor.number("lunge", false, 0.85, 0.2, 4.0),
                    FieldDescriptor.number("lunge-ahead", false, 3.0, 1.0, 8.0),
                    FieldDescriptor.of("sound", ParamKind.SOUND, false).withDefault("entity.player.attack.sweep"),
                    FieldDescriptor.of("particle", ParamKind.PARTICLE, false).withDefault("sweep_attack")
                ))
                .build(), "dash_strike");

        return b;
    }

    static @Nullable CompiledNative compile(
        String actionId,
        String nativeKind,
        ConfigSection sec,
        int duration,
        ActionTriggerConfig.GlobalSettings global,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        var entry = BUILDER.findEntry(nativeKind).orElse(null);
        if (entry == null) {
            diagnostics.error(
                DiagnosticCategory.SCHEMA,
                sec.span(),
                sec.fullPath("native"),
                ActionScriptCompiler.diag(messages, "diagnostics.action-unknown-native", "Action '{id}' uses unknown native kind '{native}'.")
                    .replace("{id}", actionId)
                    .replace("{native}", nativeKind)
            );
            return null;
        }
        return entry.factory().apply(new NativeCompileInput(actionId, sec, duration, global, schema, diagnostics, messages));
    }
}
