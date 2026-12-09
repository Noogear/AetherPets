package com.aether.pets.storage;

import com.aether.database.AetherDatabase;
import com.aether.database.DatabaseConfig;
import com.aether.database.SchemaMigration;
import com.aether.database.SchemaMigrator;
import com.aether.database.TableRepo;
import com.aether.pets.api.pet.UserPetData;

import java.io.File;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

public final class SqlUserStorage implements UserStorage {
    private final AetherDatabase database;
    private final TableRepo<UserPetRow, UUID> users;
    private final Executor ioExecutor;

    public SqlUserStorage(File dataFolder, DatabaseConfig settings, Executor ioExecutor) {
        this.database = AetherDatabase.builder(dataFolder.toPath(),
                settings.withDefaultPrefix("aetherpets_").withSqliteForeignKeys(false))
                .poolName("AetherPetsPool").build();
        this.users = database.repo(UserPetRowTable.INSTANCE);
        this.ioExecutor = Objects.requireNonNull(ioExecutor);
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
        return users.findByIdAsync(uuid).thenApply(row -> row.map(UserPetRow::toDomain)
                .orElseGet(() -> new UserPetData(uuid, "", defaultPetId, defaultEnabled, null, defaultNicknameVisible, false)));
    }

    @Override
    public CompletableFuture<Void> save(UserPetData data) {
        return users.upsertGroupedAsync(UserPetRow.from(data)).thenApply(ignored -> null);
    }

    @Override
    public CompletableFuture<Void> saveBatch(Collection<UserPetData> batch) {
        if (batch == null || batch.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        return users.upsertBatchAsyncOwned(batch.stream().filter(Objects::nonNull).map(UserPetRow::from).toList());
    }

    @Override
    public void close() {
        database.close();
    }
}
