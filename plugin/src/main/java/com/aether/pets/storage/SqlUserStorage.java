package com.aether.pets.storage;

import com.aether.database.AetherDatabase;
import com.aether.database.DatabaseConfig;
import com.aether.database.SchemaMigration;
import com.aether.database.SchemaMigrator;
import com.aether.pets.api.pet.UserPetData;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.stream.Gatherers;

/**
 * Asynchronous SQL persistence backed by {@link AetherDatabase}.
 */
public final class SqlUserStorage implements UserStorage {

    private static final int BATCH_CHUNK_SIZE = 256;

    private final AetherDatabase database;
    private final String tableName;
    private final Executor ioExecutor;

    public SqlUserStorage(
        File dataFolder,
        DatabaseConfig settings,
        Executor ioExecutor
    ) {
        DatabaseConfig libConfig = settings.withDefaultPrefix("aetherpets_");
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
                    }
                ));
            } catch (SQLException ex) {
                throw new IllegalStateException("初始化 SQL 存储失败", ex);
            }
        }, ioExecutor);
    }

    @Override
    public CompletableFuture<UserPetData> load(UUID uuid, String defaultPetId) {
        return load(uuid, defaultPetId, true, false);
    }

    @Override
    public CompletableFuture<UserPetData> load(
        UUID uuid,
        String defaultPetId,
        boolean defaultEnabled,
        boolean defaultNicknameVisible
    ) {
        String sql = "SELECT username, selected_pet, enabled, nickname, nickname_visible, random_on_respawn, custom_equipment FROM "
            + tableName + " WHERE uuid = ?";
        return database.queryAsync(ioExecutor, conn -> executeLoad(conn, sql, uuid, defaultPetId, defaultEnabled, defaultNicknameVisible));
    }

    @Override
    public CompletableFuture<Void> save(UserPetData data) {
        final String sql = upsertSql();
        final RowSnapshot snapshot = RowSnapshot.from(data);
        return database.executeAsync(ioExecutor, conn -> executeSave(conn, sql, snapshot));
    }

    @Override
    public CompletableFuture<Void> saveBatch(Collection<UserPetData> batch) {
        if (batch == null || batch.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        List<RowSnapshot> snapshots = new ArrayList<>(batch.size());
        for (UserPetData data : batch) {
            if (data != null) {
                snapshots.add(RowSnapshot.from(data));
            }
        }
        if (snapshots.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        final String sql = upsertSql();
        List<List<RowSnapshot>> chunks = snapshots.stream()
            .gather(Gatherers.windowFixed(BATCH_CHUNK_SIZE))
            .toList();
        if (chunks.size() == 1) {
            List<RowSnapshot> chunk = chunks.getFirst();
            return database.transactionAsync(ioExecutor, conn -> executeSaveChunk(conn, sql, chunk));
        }
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (List<RowSnapshot> chunk : chunks) {
            chain = chain.thenCompose(ignored ->
                database.transactionAsync(ioExecutor, conn -> executeSaveChunk(conn, sql, chunk)));
        }
        return chain;
    }

    private String upsertSql() {
        return database.dialect().upsertSql(
            tableName,
            List.of("uuid", "username", "selected_pet", "enabled", "nickname", "nickname_visible", "random_on_respawn", "custom_equipment"),
            List.of("uuid"),
            List.of("username", "selected_pet", "enabled", "nickname", "nickname_visible", "random_on_respawn", "custom_equipment")
        );
    }

    private UserPetData executeLoad(
        Connection conn,
        String sql,
        UUID uuid,
        String defaultPetId,
        boolean defaultEnabled,
        boolean defaultNicknameVisible
    ) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return new UserPetData(uuid, "", defaultPetId, defaultEnabled, null, defaultNicknameVisible, false);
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

    private void executeSave(Connection conn, String sql, RowSnapshot row) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bindSaveParams(ps, row);
            ps.executeUpdate();
        }
    }

    private void executeSaveChunk(Connection conn, String sql, List<RowSnapshot> chunk) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (RowSnapshot row : chunk) {
                bindSaveParams(ps, row);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private static void bindSaveParams(PreparedStatement ps, RowSnapshot row) throws SQLException {
        ps.setString(1, row.uuid());
        ps.setString(2, row.username());
        ps.setString(3, row.selectedPet());
        ps.setBoolean(4, row.enabled());
        if (row.nickname() != null) {
            ps.setString(5, row.nickname());
        } else {
            ps.setNull(5, Types.VARCHAR);
        }
        ps.setBoolean(6, row.nicknameVisible());
        ps.setBoolean(7, row.randomOnRespawn());
        if (row.encodedEquipment() != null) {
            ps.setString(8, row.encodedEquipment());
        } else {
            ps.setNull(8, Types.VARCHAR);
        }
    }

    private record RowSnapshot(
        String uuid,
        String username,
        String selectedPet,
        boolean enabled,
        @Nullable String nickname,
        boolean nicknameVisible,
        boolean randomOnRespawn,
        @Nullable String encodedEquipment
    ) {
        static RowSnapshot from(UserPetData data) {
            return new RowSnapshot(
                data.uuid().toString(),
                data.username(),
                data.selectedPetId(),
                data.enabled(),
                data.nickname(),
                data.nicknameVisible(),
                data.randomOnRespawn(),
                encodeEquipment(data.customEquipment())
            );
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
