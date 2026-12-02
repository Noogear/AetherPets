package com.aether.pets.storage;

import com.aether.config.common.DatabaseConfigSection;

import com.aether.config.core.AetherDataLayout;
import com.aether.database.AetherDatabase;
import com.aether.database.DatabaseConfig;
import com.aether.database.SchemaMigration;
import com.aether.database.SchemaMigrator;
import com.aether.pets.api.pet.UserPetData;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.LinkedHashMap;
import java.util.List;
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
    private final Executor ioExecutor;

    public SqlUserStorage(
        File dataFolder,
        DatabaseConfigSection settings,
        Executor ioExecutor
    ) {
        String sqliteFile = (settings.file() != null && !settings.file().isBlank())
            ? settings.file()
            : AetherDataLayout.DEFAULT_SQLITE_FILE;
        DatabaseConfig libConfig = DatabaseConfig.from(
            settings.normalizedType(),
            sqliteFile,
            settings.host(),
            settings.port(),
            settings.database(),
            settings.username(),
            settings.password(),
            settings.tablePrefix(),
            settings.useSsl(),
            settings.allowPublicKeyRetrieval(),
            Math.max(2, settings.maxPoolSize()),
            "aetherpets_"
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
                SchemaMigrator.migrate(database, List.of(
                    new SchemaMigration() {
                        @Override
                        public int version() {
                            return 1;
                        }

                        @Override
                        public void apply(Connection conn, com.aether.database.SqlDialect dialect, String prefix) throws SQLException {
                            try (Statement st = conn.createStatement()) {
                                st.execute(createTableSql());
                            }
                        }
                    },
                    new SchemaMigration() {
                        @Override
                        public int version() {
                            return 2;
                        }

                        @Override
                        public void apply(Connection conn, com.aether.database.SqlDialect dialect, String prefix) throws SQLException {
                            if (!SchemaMigrator.columnExists(conn, tableName, "custom_equipment")) {
                                try (Statement st = conn.createStatement()) {
                                    st.execute("ALTER TABLE " + tableName + " ADD COLUMN custom_equipment TEXT NULL");
                                }
                            }
                        }
                    }
                ));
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
        final String sql = database.dialect().upsertSql(
            tableName,
            java.util.List.of("uuid", "username", "selected_pet", "enabled", "nickname", "nickname_visible", "random_on_respawn", "custom_equipment"),
            java.util.List.of("uuid"),
            java.util.List.of("username", "selected_pet", "enabled", "nickname", "nickname_visible", "random_on_respawn", "custom_equipment")
        );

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
