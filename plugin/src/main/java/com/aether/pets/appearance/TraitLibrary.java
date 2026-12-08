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

    private TraitLibrary() {
    }

    public static MetadataTrait invisible(boolean invisible) {
        return new MetadataTrait() {
            @Override
            public String id() {
                return "invisible";
            }

            @Override
            public void apply(MetadataContainer writer, EntityType entityType) {
                writer.setInvisible(invisible);
            }
        };
    }

    public static MetadataTrait glowing(boolean glowing) {
        return new MetadataTrait() {
            @Override
            public String id() {
                return "glowing";
            }

            @Override
            public void apply(MetadataContainer writer, EntityType entityType) {
                writer.setGlowing(glowing);
            }
        };
    }

    public static MetadataTrait baby(boolean baby) {
        return new MetadataTrait() {
            @Override
            public String id() {
                return "baby";
            }

            @Override
            public void apply(MetadataContainer writer, EntityType entityType) {
                int index = EntityCapabilities.babyMetadataIndex(entityType);
                if (index >= 0) {
                    writer.setCustomRaw(index, EntityDataTypes.BOOLEAN, baby);
                }
            }
        };
    }

    public static MetadataTrait elytraFlying(boolean flying) {
        return new MetadataTrait() {
            @Override
            public String id() {
                return "elytra_flying";
            }

            @Override
            public void apply(MetadataContainer writer, EntityType entityType) {
                writer.setElytraFlying(flying);
            }
        };
    }

        public static MetadataTrait tamed(boolean tamed) {
        return new MetadataTrait() {
            @Override
            public String id() {
                return "tamed";
            }

            @Override
            public void apply(MetadataContainer writer, EntityType entityType) {
                writer.setTamed(tamed);
            }
        };
    }

    public static MetadataTrait sitting(boolean sitting) {
        return new MetadataTrait() {
            @Override
            public String id() {
                return "sitting";
            }

            @Override
            public void apply(MetadataContainer writer, EntityType entityType) {
                writer.setSitting(sitting);
            }
        };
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
}
