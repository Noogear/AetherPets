package com.aether.pets.storage;

import com.aether.database.AetherDatabase;
import com.aether.database.DatabaseConfig;
import com.aether.database.SchemaMigration;
import com.aether.database.SchemaMigrator;
import com.aether.database.TableRepo;
import com.aether.database.WriteBehindSqlStore;
import com.aether.pets.api.pet.UserPetData;

import java.io.File;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * SQL user pet storage backed by {@link TableRepo} and {@link WriteBehindSqlStore}
 * (single-flight async preloading, striped locking, dirty-pin protection, and atomic batch flush).
 */
public final class SqlUserStorage implements UserStorage {
    private final AetherDatabase database;
    private final TableRepo<UserPetRow, UUID> users;
    private final WriteBehindSqlStore<UUID, UserPetRow> store;
    private final Executor ioExecutor;

    public SqlUserStorage(File dataFolder, DatabaseConfig settings, Executor ioExecutor) {
        this.database = AetherDatabase.builder(dataFolder.toPath(),
                settings.withDefaultPrefix("aetherpets_").withSqliteForeignKeys(false))
                .poolName("AetherPetsPool").build();
        this.users = database.repo(UserPetRowTable.INSTANCE);
        this.ioExecutor = Objects.requireNonNull(ioExecutor);
        this.store = new WriteBehindSqlStore<>(
                8_192,
                uuid -> users.findByIdAsync(uuid).thenApply(opt -> opt.orElse(null)),
                rows -> users.upsertBatchAsyncOwned(new ArrayList<>(rows))
        );
    }

    @Override
    public CompletableFuture<Void> init() {
        return CompletableFuture.runAsync(() -> {
            try {
                database.initialize();
                SchemaMigrator.migrate(database, List.of(
                        SchemaMigration.of(1, tx -> tx.ensureTables(UserPetRowTable.INSTANCE))));
            } catch (SQLException ex) {
                database.close();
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
            UUID uuid, String defaultPetId, boolean defaultEnabled, boolean defaultNicknameVisible
    ) {
        return store.preloadAsync(uuid).thenApply(row -> row != null
                ? row.toDomain()
                : new UserPetData(uuid, "", defaultPetId, defaultEnabled, null, defaultNicknameVisible, false));
    }

    @Override
    public CompletableFuture<Void> save(UserPetData data) {
        UserPetRow row = UserPetRow.from(data);
        store.putDirty(data.uuid(), row);
        return store.flushDirtyAsync().thenApply(_ -> null);
    }

    @Override
    public CompletableFuture<Void> saveBatch(Collection<UserPetData> batch) {
        if (batch == null || batch.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        for (UserPetData data : batch) {
            if (data != null) {
                store.putDirty(data.uuid(), UserPetRow.from(data));
            }
        }
        return store.flushDirtyAsync().thenApply(_ -> null);
    }

    public CompletableFuture<Integer> flushDirty() {
        return store.flushDirtyAsync();
    }

    public CompletableFuture<Integer> flushAndEvict(UUID uuid) {
        return store.flushAndEvictAsync(uuid, ioExecutor);
    }

    @Override
    public void close() {
        try {
            if (store.hasDirty()) {
                store.flushDirtyAsync().join();
            }
        } finally {
            database.close();
        }
    }
}
