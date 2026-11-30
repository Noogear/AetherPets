package com.aether.pets.storage;

import com.aether.config.common.DatabaseConfigSection;

import com.aether.config.core.AetherDataLayout;
import com.aether.database.AetherDatabase;
import com.aether.database.DatabaseConfig;
import com.aether.database.DatabaseType;
import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.config.MainConfig;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Asynchronous SQL persistence backed by {@link AetherDatabase}.
 */
public final class SqlUserStorage implements UserStorage {

    private final AetherDatabase database;
    private final String tableName;
    private final boolean isSqlite;
    private final Executor ioExecutor;

    public SqlUserStorage(
        File dataFolder,
        DatabaseConfigSection settings,
        Executor ioExecutor
    ) {
        DatabaseType type = switch (settings.normalizedType()) {
            case "MYSQL" -> DatabaseType.MYSQL;
            case "MARIADB" -> DatabaseType.MARIADB;
            case "POSTGRESQL" -> DatabaseType.POSTGRESQL;
            default -> DatabaseType.SQLITE;
        };
        this.isSqlite = type == DatabaseType.SQLITE;
        String prefix = (settings.tablePrefix() == null || settings.tablePrefix().isBlank()) ? "aetherpets_" : settings.tablePrefix();
        String extraParams = isSqlite
            ? null
            : "useSSL=" + settings.useSsl()
                + "&allowPublicKeyRetrieval=" + settings.allowPublicKeyRetrieval()
                + "&rewriteBatchedStatements=true&characterEncoding=utf8";

        DatabaseConfig libConfig = new DatabaseConfig(
            type,
            AetherDataLayout.DEFAULT_SQLITE_FILE,
            settings.host(),
            settings.port(),
            settings.database(),
            settings.username(),
            settings.password(),
            prefix,
            Math.max(2, settings.maxPoolSize()),
            10_000L,
            extraParams
        );
        this.database = new AetherDatabase(dataFolder.toPath(), libConfig, "AetherPetsPool");
        this.tableName = database.table("users");
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "ioExecutor");
    }

    @Override
    public CompletableFuture<Void> init() {
        return CompletableFuture.runAsync(() -> {
            try {
                database.initialize();
                database.execute(conn -> {
                    try (Statement st = conn.createStatement()) {
                        st.execute(createTableSql());
                        migrateSchemaQuietly(st);
                    }
                });
            } catch (SQLException ex) {
                throw new IllegalStateException("初始化 SQL 存储失败", ex);
            }
        }, ioExecutor);
    }

    @Override
    public CompletableFuture<UserPetData> load(UUID uuid, String defaultPetId) {
        String sql = "SELECT username, selected_pet, enabled, nickname, nickname_visible, random_on_respawn, custom_equipment FROM "
            + tableName + " WHERE uuid = ?";
        return database.queryAsync(ioExecutor, conn -> executeLoad(conn, sql, uuid, defaultPetId));
    }

    @Override
    public CompletableFuture<Void> save(UserPetData data) {
        final String sql = isSqlite
            ? """
              INSERT INTO %s (uuid, username, selected_pet, enabled, nickname, nickname_visible, random_on_respawn, custom_equipment)
              VALUES (?, ?, ?, ?, ?, ?, ?, ?)
              ON CONFLICT(uuid) DO UPDATE SET
                username = excluded.username,
                selected_pet = excluded.selected_pet,
                enabled = excluded.enabled,
                nickname = excluded.nickname,
                nickname_visible = excluded.nickname_visible,
                random_on_respawn = excluded.random_on_respawn,
                custom_equipment = excluded.custom_equipment
              """.formatted(tableName)
            : """
              INSERT INTO %s (uuid, username, selected_pet, enabled, nickname, nickname_visible, random_on_respawn, custom_equipment)
              VALUES (?, ?, ?, ?, ?, ?, ?, ?)
              ON DUPLICATE KEY UPDATE
                username = VALUES(username),
                selected_pet = VALUES(selected_pet),
                enabled = VALUES(enabled),
                nickname = VALUES(nickname),
                nickname_visible = VALUES(nickname_visible),
                random_on_respawn = VALUES(random_on_respawn),
                custom_equipment = VALUES(custom_equipment)
              """.formatted(tableName);

        final String uuidStr = data.uuid().toString();
        final String username = data.username();
        final String selectedPet = data.selectedPetId();
        final boolean enabled = data.enabled();
        final String nickname = data.nickname();
        final boolean nicknameVisible = data.nicknameVisible();
        final boolean randomOnRespawn = data.randomOnRespawn();
        final String encodedEquipment = encodeEquipment(data.customEquipment());

        return database.executeAsync(ioExecutor, conn ->
            executeSave(conn, sql, uuidStr, username, selectedPet, enabled, nickname, nicknameVisible, randomOnRespawn, encodedEquipment)
        );
    }

    private UserPetData executeLoad(Connection conn, String sql, UUID uuid, String defaultPetId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return new UserPetData(uuid, "", defaultPetId, true, null, false, false);
                }
                UserPetData data = new UserPetData(
                    uuid,
                    rs.getString("username"),
                    rs.getString("selected_pet"),
                    rs.getBoolean("enabled"),
                    rs.getString("nickname"),
                    rs.getBoolean("nickname_visible"),
                    rs.getBoolean("random_on_respawn")
                );
                data.replaceCustomEquipment(decodeEquipment(rs.getString("custom_equipment")));
                return data;
            }
        }
    }

    private void executeSave(
        Connection conn,
        String sql,
        String uuidStr,
        String username,
        String selectedPet,
        boolean enabled,
        String nickname,
        boolean nicknameVisible,
        boolean randomOnRespawn,
        String encodedEquipment
    ) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuidStr);
            ps.setString(2, username);
            ps.setString(3, selectedPet);
            ps.setBoolean(4, enabled);
            if (nickname != null) {
                ps.setString(5, nickname);
            } else {
                ps.setNull(5, Types.VARCHAR);
            }
            ps.setBoolean(6, nicknameVisible);
            ps.setBoolean(7, randomOnRespawn);
            if (encodedEquipment != null) {
                ps.setString(8, encodedEquipment);
            } else {
                ps.setNull(8, Types.VARCHAR);
            }
            ps.executeUpdate();
        }
    }

    private void migrateSchemaQuietly(Statement st) {
        try {
            st.execute("ALTER TABLE " + tableName + " ADD COLUMN custom_equipment TEXT NULL");
        } catch (SQLException ignored) {
            // Column already exists on initialized databases
        }
    }

    private static String encodeEquipment(Map<String, String> eq) {
        if (eq == null || eq.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : eq.entrySet()) {
            if (!sb.isEmpty()) {
                sb.append('\n');
            }
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return sb.toString();
    }

    private static Map<String, String> decodeEquipment(String raw) {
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

    private String createTableSql() {
        return """
            CREATE TABLE IF NOT EXISTS %s (
                uuid VARCHAR(36) NOT NULL PRIMARY KEY,
                username VARCHAR(32) NOT NULL,
                selected_pet VARCHAR(64) NOT NULL,
                enabled BOOLEAN NOT NULL DEFAULT TRUE,
                nickname VARCHAR(128) NULL,
                nickname_visible BOOLEAN NOT NULL DEFAULT FALSE,
                random_on_respawn BOOLEAN NOT NULL DEFAULT FALSE,
                custom_equipment TEXT NULL
            );
            """.formatted(tableName);
    }

    @Override
    public void close() {
        database.close();
    }
}
