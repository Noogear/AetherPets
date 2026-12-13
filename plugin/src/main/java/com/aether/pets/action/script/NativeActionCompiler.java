package com.aether.pets.action.script;

import com.aether.config.diagnostic.ConfigDiagnostics;
import com.aether.config.diagnostic.DiagnosticCategory;
import com.aether.config.paper.MessageBundle;
import com.aether.config.view.ConfigSection;
import com.aether.packet.MetadataSchemaRegistry;
import com.aether.pets.action.NativeActions;
import com.aether.pets.api.action.PetAction;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleType;
import com.github.retrooper.packetevents.protocol.sound.Sound;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/**
 * Compiles parameterized {@code native:} action factories ({@code curious_look}, {@code dash_strike}).
 */
final class NativeActionCompiler {

    private NativeActionCompiler() {
    }

    static @Nullable Supplier<PetAction> compile(
        String actionId,
        String nativeKind,
        ConfigSection sec,
        int duration,
        ActionTriggerConfig.GlobalSettings global,
        MetadataSchemaRegistry schema,
        ConfigDiagnostics diagnostics,
        @Nullable MessageBundle messages
    ) {
        if ("curious_look".equalsIgnoreCase(nativeKind)) {
            int dur = duration > 0 ? duration : 60;
            double radius = sec.getDouble("radius", 6.0, 1.5, 24.0);
            return NativeActions.curiousLookFactory(dur, radius);
        }
        if ("dash_strike".equalsIgnoreCase(nativeKind)) {
            int windup = sec.getInt("windup", 6, 1, 60);
            int strike = sec.getInt("strike", 10, 2, 100);
            int recover = sec.getInt("recover", 10, 1, 60);
            double lunge = sec.getDouble("lunge", 0.85, 0.2, 4.0);
            double ahead = sec.getDouble("lunge-ahead", 3.0, 1.0, 8.0);
            Sound sound = null;
            float soundVol = 0.0f;
            if (global.soundEnabled() && global.soundVolumeScale() > 0.0) {
                String soundName = sec.getString("sound", "entity.player.attack.sweep");
                sound = ActionDslParser.resolveSound(soundName, actionId, sec.fullPath("sound"), sec.span(), schema, diagnostics, messages);
                soundVol = (float) (0.8 * global.soundVolumeScale());
            }
            Particle<?> particle = null;
            int particleCount = 0;
            if (global.particleEnabled() && global.particleCountScale() > 0.0) {
                String partName = sec.getString("particle", "sweep_attack");
                ParticleType<?> pt = ActionDslParser.resolveParticleType(partName, actionId, sec.fullPath("particle"), sec.span(), diagnostics, messages);
                if (pt != null) {
                    particle = new Particle<>(pt);
                    particleCount = Math.max(1, (int) Math.round(1.0 * global.particleCountScale()));
                }
            }
            return NativeActions.dashStrikeFactory(windup, strike, recover, lunge, ahead, sound, soundVol, particle, particleCount);
        }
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
}
