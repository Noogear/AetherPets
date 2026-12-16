package com.aether.pets.appearance;

import com.aether.pets.api.appearance.MetadataTrait;
import com.aether.packet.MetadataContainer;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataType;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;

import java.util.function.Consumer;

/**
 * Reusable library of composable {@link MetadataTrait} building blocks.
 */
public final class TraitLibrary {

    private static final MetadataTrait INVISIBLE_TRUE = new SimpleTrait("invisible", (writer, type) -> writer.setInvisible(true));
    private static final MetadataTrait INVISIBLE_FALSE = new SimpleTrait("invisible", (writer, type) -> writer.setInvisible(false));
    private static final MetadataTrait GLOWING_TRUE = new SimpleTrait("glowing", (writer, type) -> writer.setGlowing(true));
    private static final MetadataTrait GLOWING_FALSE = new SimpleTrait("glowing", (writer, type) -> writer.setGlowing(false));
    private static final MetadataTrait BABY_TRUE = new SimpleTrait("baby", (writer, type) -> {
        int index = EntityCapabilities.babyMetadataIndex(type);
        if (index >= 0) {
            writer.setCustomRaw(index, EntityDataTypes.BOOLEAN, true);
        }
    });
    private static final MetadataTrait BABY_FALSE = new SimpleTrait("baby", (writer, type) -> {
        int index = EntityCapabilities.babyMetadataIndex(type);
        if (index >= 0) {
            writer.setCustomRaw(index, EntityDataTypes.BOOLEAN, false);
        }
    });
    private static final MetadataTrait ELYTRA_FLYING_TRUE = new SimpleTrait("elytra_flying", (writer, type) -> writer.setElytraFlying(true));
    private static final MetadataTrait ELYTRA_FLYING_FALSE = new SimpleTrait("elytra_flying", (writer, type) -> writer.setElytraFlying(false));
    private static final MetadataTrait TAMED_TRUE = new SimpleTrait("tamed", (writer, type) -> writer.setTamed(true));
    private static final MetadataTrait TAMED_FALSE = new SimpleTrait("tamed", (writer, type) -> writer.setTamed(false));
    private static final MetadataTrait SITTING_TRUE = new SimpleTrait("sitting", (writer, type) -> writer.setSitting(true));
    private static final MetadataTrait SITTING_FALSE = new SimpleTrait("sitting", (writer, type) -> writer.setSitting(false));

    private TraitLibrary() {
    }

    public static MetadataTrait invisible(boolean invisible) {
        return invisible ? INVISIBLE_TRUE : INVISIBLE_FALSE;
    }

    public static MetadataTrait glowing(boolean glowing) {
        return glowing ? GLOWING_TRUE : GLOWING_FALSE;
    }

    public static MetadataTrait baby(boolean baby) {
        return baby ? BABY_TRUE : BABY_FALSE;
    }

    public static MetadataTrait elytraFlying(boolean flying) {
        return flying ? ELYTRA_FLYING_TRUE : ELYTRA_FLYING_FALSE;
    }

    public static MetadataTrait tamed(boolean tamed) {
        return tamed ? TAMED_TRUE : TAMED_FALSE;
    }

    public static MetadataTrait sitting(boolean sitting) {
        return sitting ? SITTING_TRUE : SITTING_FALSE;
    }

    public static MetadataTrait pose(EntityPose pose) {
        return new MetadataTrait() {
            @Override
            public String id() {
                return "pose:" + pose.name().toLowerCase();
            }

            @Override
            public void apply(MetadataContainer writer, EntityType entityType) {
                writer.setPose(pose);
            }
        };
    }

    public static MetadataTrait slimeSize(int size) {
        return new MetadataTrait() {
            @Override
            public String id() {
                return "slime_size";
            }

            @Override
            public void apply(MetadataContainer writer, EntityType entityType) {
                writer.setSlimeSize(size);
            }
        };
    }

    public static MetadataTrait armadilloState(String stateName) {
        return new MetadataTrait() {
            @Override
            public String id() {
                return "armadillo_state:" + stateName;
            }

            @Override
            public void apply(MetadataContainer writer, EntityType entityType) {
                writer.setArmadilloState(stateName);
            }
        };
    }

    public static MetadataTrait armorStandPose(
        float headX, float headY, float headZ,
        float leftArmX, float leftArmY, float leftArmZ,
        float rightArmX, float rightArmY, float rightArmZ,
        float leftLegX, float leftLegY, float leftLegZ,
        float rightLegX, float rightLegY, float rightLegZ
    ) {
        return new MetadataTrait() {
            @Override
            public String id() {
                return "armor_stand_pose";
            }

            @Override
            public void apply(MetadataContainer writer, EntityType entityType) {
                writer.setArmorStandHeadRotation(headX, headY, headZ);
                writer.setArmorStandLeftArmRotation(leftArmX, leftArmY, leftArmZ);
                writer.setArmorStandRightArmRotation(rightArmX, rightArmY, rightArmZ);
                writer.setArmorStandLeftLegRotation(leftLegX, leftLegY, leftLegZ);
                writer.setArmorStandRightLegRotation(rightLegX, rightLegY, rightLegZ);
            }
        };
    }

    public static MetadataTrait customRaw(int index, EntityDataType<?> type, Object value) {
        return new MetadataTrait() {
            @Override
            public String id() {
                return "raw:" + index;
            }

            @Override
            public void apply(MetadataContainer writer, EntityType entityType) {
                writer.setCustomRaw(index, type, value);
            }
        };
    }

    public static MetadataTrait custom(String traitId, Consumer<MetadataContainer> applier) {
        return new MetadataTrait() {
            @Override
            public String id() {
                return traitId;
            }

            @Override
            public void apply(MetadataContainer writer, EntityType entityType) {
                applier.accept(writer);
            }
        };
    }

    @FunctionalInterface
    private interface TraitApplier {
        void apply(MetadataContainer writer, EntityType entityType);
    }

    private record SimpleTrait(String id, TraitApplier applier) implements MetadataTrait {
        @Override
        public void apply(MetadataContainer writer, EntityType entityType) {
            applier.apply(writer, entityType);
        }
    }
}
