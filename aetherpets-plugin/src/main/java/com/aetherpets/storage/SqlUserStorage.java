package com.aetherpets.storage;

import com.aetherpets.api.pet.UserPetData;
import com.aetherpets.config.MainConfig;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.io.File;
import java.sql.*;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

/**
 * Asynchronous SQL persistence running on the shared {@code BackgroundIoExecutor}:
 * <ul>
 *     <li>SQLITE: single writer connection with WAL mode ({@code journal_mode=WAL; synchronous=NORMAL}).</li>
 *     <li>MYSQL / MARIADB: HikariCP connection pool with batched writes and sanitized table prefix.</li>
 * </ul>
 */
public final class SqlUserStorage implements UserStorage {

    private final File dataFolder;
    private final MainConfig.DatabaseSettings settings;
    private final String tableName;
    private final boolean isSqlite;
    private final ExecutorService ioExecutor;

    private Connection sqliteConnection;
    private HikariDataSource hikariDataSource;

    public SqlUserStorage(
        File dataFolder,
        MainConfig.DatabaseSettings settings,
        ExecutorService ioExecutor
    ) {
        this.dataFolder = dataFolder;
        this.settings = settings;
        this.isSqlite = settings.type() == MainConfig.DatabaseType.SQLITE;
        this.tableName = sanitizePrefix(settings.prefix()) + "users";
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "ioExecutor");
    }

    @Override
    public CompletableFuture<Void> init() {
        if (isSqlite) {
            return CompletableFuture.runAsync(() -> {
                try {
                    Class.forName("org.sqlite.JDBC");
                    if (!dataFolder.exists()) {
                        dataFolder.mkdirs();
                    }
                    File dbFile = new File(dataFolder, "aetherpets.db");
                    this.sqliteConnection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
                    try (Statement st = sqliteConnection.createStatement()) {
                        st.execute("PRAGMA journal_mode=WAL;");
                        st.execute("PRAGMA synchronous=NORMAL;");
                        st.execute("PRAGMA busy_timeout=5000;");
                        st.execute(createTableSql());
                        migrateSchemaQuietly(st);
                    }
                } catch (Exception ex) {
                    throw new IllegalStateException("初始化 SQLite 存储失败", ex);
                }
            }, ioExecutor);
        }

        HikariConfig hc = new HikariConfig();
        String scheme = settings.type() == MainConfig.DatabaseType.MARIADB ? "mariadb" : "mysql";
        hc.setJdbcUrl("jdbc:" + scheme + "://" + settings.host() + ":" + settings.port() + "/" + settings.database()
            + "?useSSL=" + settings.useSsl()
            + "&allowPublicKeyRetrieval=" + settings.allowPublicKeyRetrieval()
            + "&rewriteBatchedStatements=true"
            + "&characterEncoding=utf8");
        hc.setUsername(settings.username());
        hc.setPassword(settings.password());
        hc.setMaximumPoolSize(Math.max(2, settings.maxPoolSize()));
        hc.setPoolName("AetherPetsPool");
        this.hikariDataSource = new HikariDataSource(hc);

        return CompletableFuture.runAsync(() -> {
            try (Connection conn = hikariDataSource.getConnection();
                 Statement st = conn.createStatement()) {
                st.execute(createTableSql());
                migrateSchemaQuietly(st);
            } catch (SQLException ex) {
                throw new IllegalStateException("初始化 SQL 表结构失败", ex);
            }
        }, ioExecutor);
    }

    @Override
    public CompletableFuture<UserPetData> load(UUID uuid, String defaultPetId) {
        return CompletableFuture.supplyAsync(() -> {
            String sql = "SELECT username, selected_pet, enabled, nickname, nickname_visible, random_on_respawn, custom_equipment FROM "
                + tableName + " WHERE uuid = ?";
            try {
                if (isSqlite) {
                    return executeLoad(sqliteConnection, sql, uuid, defaultPetId);
                }
                try (Connection conn = hikariDataSource.getConnection()) {
                    return executeLoad(conn, sql, uuid, defaultPetId);
                }
            } catch (SQLException ex) {
                throw new IllegalStateException("读取玩家宠物数据失败: " + uuid, ex);
            }
        }, ioExecutor);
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

        return CompletableFuture.runAsync(() -> {
            try {
                if (isSqlite) {
                    executeSave(sqliteConnection, sql, uuidStr, username, selectedPet, enabled, nickname, nicknameVisible, randomOnRespawn, encodedEquipment);
                } else {
                    try (Connection conn = hikariDataSource.getConnection()) {
                        executeSave(conn, sql, uuidStr, username, selectedPet, enabled, nickname, nicknameVisible, randomOnRespawn, encodedEquipment);
                    }
                }
            } catch (SQLException ex) {
                throw new IllegalStateException("保存玩家宠物数据失败: " + uuidStr, ex);
            }
        }, ioExecutor);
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

    private static String sanitizePrefix(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return "aetherpets_";
        }
        return prefix.replaceAll("[^a-zA-Z0-9_]", "");
    }

    @Override
    public void close() {
        if (sqliteConnection != null) {
            try {
                sqliteConnection.close();
            } catch (SQLException ignored) {
            }
        }
        if (hikariDataSource != null) {
            hikariDataSource.close();
        }
    }
}
