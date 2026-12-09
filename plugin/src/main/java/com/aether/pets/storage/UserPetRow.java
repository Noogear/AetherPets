package com.aether.pets.storage;

import com.aether.database.SqlCodec;
import com.aether.database.SqlDialect;
import com.aether.database.UuidStorageMode;
import com.aether.database.annotation.Codec;
import com.aether.database.annotation.Column;
import com.aether.database.annotation.Id;
import com.aether.database.annotation.Table;
import com.aether.pets.api.pet.UserPetData;
import org.jetbrains.annotations.Nullable;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Table(value = "users", withoutRowId = true)
record UserPetRow(
        @Id UUID uuid,
        @Column(length = 32) String username,
        @Column(length = 64) String selectedPet,
        boolean enabled,
        @Nullable @Column(length = 128) String nickname,
        boolean nicknameVisible,
        boolean randomOnRespawn,
        @Nullable @Codec(EquipmentCodec.class) Map<String, String> customEquipment
) {
    static UserPetRow from(UserPetData data) {
        Map<String, String> eq = data.customEquipment();
        return new UserPetRow(
                data.uuid(), data.username(), data.selectedPetId(), data.enabled(),
                data.nickname(), data.nicknameVisible(), data.randomOnRespawn(),
                eq == null || eq.isEmpty() ? null : Map.copyOf(eq)
        );
    }

    UserPetData toDomain() {
        var data = new UserPetData(uuid, username, selectedPet, enabled, nickname, nicknameVisible, randomOnRespawn);
        data.replaceCustomEquipment(customEquipment == null ? Map.of() : customEquipment);
        return data;
    }

    public static final class EquipmentCodec implements SqlCodec<Map<String, String>> {
        @Override
        public String sqlType(SqlDialect dialect, UuidStorageMode uuidMode) {
            return dialect.textType();
        }

        @Override
        public void write(PreparedStatement ps, int index, Map<String, String> eq) throws SQLException {
            if (eq == null || eq.isEmpty()) {
                ps.setNull(index, Types.VARCHAR);
                return;
            }
            StringBuilder sb = new StringBuilder(eq.size() * 32);
            for (Map.Entry<String, String> entry : eq.entrySet()) {
                if (!sb.isEmpty()) {
                    sb.append('\n');
                }
                sb.append(entry.getKey()).append('=').append(entry.getValue());
            }
            ps.setString(index, sb.toString());
        }

        @Override
        public Map<String, String> read(ResultSet rs, int index) throws SQLException {
            String raw = rs.getString(index);
            if (raw == null || raw.isBlank()) {
                return Map.of();
            }
            Map<String, String> result = new LinkedHashMap<>();
            for (String line : raw.split("\n")) {
                int eq = line.indexOf('=');
                if (eq > 0 && eq < line.length() - 1) {
                    result.put(line.substring(0, eq), line.substring(eq + 1));
                }
            }
            return result;
        }
    }
}
