package com.aether.pets.api.math;

/**
 * Immutable 3D double-precision vector used across AetherPets physics, navigation, and actions.
 */
public record Vec3(double x, double y, double z) {

    public static final Vec3 ZERO = new Vec3(0.0, 0.0, 0.0);

    public Vec3 add(double dx, double dy, double dz) {
        return new Vec3(x + dx, y + dy, z + dz);
    }

    public Vec3 add(Vec3 other) {
        return new Vec3(x + other.x, y + other.y, z + other.z);
    }

    public Vec3 subtract(Vec3 other) {
        return new Vec3(x - other.x, y - other.y, z - other.z);
    }

    public Vec3 multiply(double scalar) {
        return new Vec3(x * scalar, y * scalar, z * scalar);
    }

    public double lengthSquared() {
        return x * x + y * y + z * z;
    }

    public double length() {
        return Math.sqrt(lengthSquared());
    }

    public double distanceSquared(Vec3 other) {
        double dx = x - other.x;
        double dy = y - other.y;
        double dz = z - other.z;
        return dx * dx + dy * dy + dz * dz;
    }

    public double distance(Vec3 other) {
        return Math.sqrt(distanceSquared(other));
    }

    public Vec3 normalize() {
        double len = length();
        if (len < 1.0e-9) {
            return ZERO;
        }
        return new Vec3(x / len, y / len, z / len);
    }

    public Vec3 clampLength(double maxLength) {
        double lenSq = lengthSquared();
        if (lenSq <= maxLength * maxLength) {
            return this;
        }
        double len = Math.sqrt(lenSq);
        double scale = maxLength / len;
        return new Vec3(x * scale, y * scale, z * scale);
    }

    public Vec3 horizontal() {
        return new Vec3(x, 0.0, z);
    }
}
