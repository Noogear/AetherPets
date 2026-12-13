package com.aether.pets.pet;

import com.aether.pets.api.pet.UserPetData;
import com.aether.pets.runtime.AetherPetsRuntime;
import com.aether.pets.storage.UserStorage;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PetUserWritesTest {
    @Test void quitDoesNotFlushOtherPlayersAndFailureIsRetried() {
        var writes = new PetUserWrites();
        var storage = mock(UserStorage.class);
        var first = user();
        var second = user();
        writes.mark(first);
        writes.mark(second);
        var pending = new CompletableFuture<Void>();
        when(storage.saveBatch(any())).thenReturn(pending).thenReturn(CompletableFuture.completedFuture(null));
        var saved = writes.saveOne(storage, first);
        verify(storage).saveBatch(argThat(batch -> List.copyOf(batch).equals(List.of(first))));
        assertSame(first, writes.latest(first.uuid()));
        pending.completeExceptionally(new IllegalStateException("offline"));
        assertTrue(saved.isCompletedExceptionally());
        assertEquals(2, writes.finish(storage).join());
        assertNull(writes.latest(first.uuid()));
        assertFalse(writes.isDirty());
    }

    @Test void lateLoadCannotResurrectQuitPlayer() {
        var runtime = mock(AetherPetsRuntime.class, RETURNS_DEEP_STUBS);
        var player = mock(Player.class);
        var data = user();
        when(player.getUniqueId()).thenReturn(data.uuid());
        var pending = new CompletableFuture<UserPetData>();
        when(runtime.userStorage().load(any(), any(), anyBoolean(), anyBoolean())).thenReturn(pending);
        var manager = new PetManagerImpl(runtime);
        var result = manager.loadUser(player);
        manager.unloadUser(data.uuid());
        pending.complete(data);
        assertTrue(result.isCompletedExceptionally());
        assertTrue(manager.getUserData(data.uuid()).isEmpty());
    }

    private static UserPetData user() {
        return new UserPetData(UUID.randomUUID(), "Tester", "fox", true, null, true, false);
    }
}
