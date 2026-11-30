package com.aether.pets.action;

/**
 * Lightweight zero-allocation keyframe interpolation helper for limb Euler angles and smooth easing.
 */
public final class KeyframeTrack {

    public record Frame3f(int tick, float x, float y, float z) {
    }

    private KeyframeTrack() {
    }

    public static void sampleEuler(Frame3f[] frames, int tick, float[] out) {
        if (frames == null || frames.length == 0) {
            out[0] = out[1] = out[2] = 0.0f;
            return;
        }
        if (tick <= frames[0].tick()) {
            out[0] = frames[0].x();
            out[1] = frames[0].y();
            out[2] = frames[0].z();
            return;
        }
        int last = frames.length - 1;
        if (tick >= frames[last].tick()) {
            out[0] = frames[last].x();
            out[1] = frames[last].y();
            out[2] = frames[last].z();
            return;
        }
        for (int i = 0; i < last; i++) {
            Frame3f a = frames[i];
            Frame3f b = frames[i + 1];
            if (tick >= a.tick() && tick <= b.tick()) {
                float span = Math.max(1, b.tick() - a.tick());
                float t = smoothstep((tick - a.tick()) / span);
                out[0] = a.x() + (b.x() - a.x()) * t;
                out[1] = a.y() + (b.y() - a.y()) * t;
                out[2] = a.z() + (b.z() - a.z()) * t;
                return;
            }
        }
    }

    public static float smoothstep(float t) {
        float clamped = Math.max(0.0f, Math.min(1.0f, t));
        return clamped * clamped * (3.0f - 2.0f * clamped);
    }
}
