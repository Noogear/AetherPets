package com.aether.pets;

import com.aether.pets.api.interaction.InteractionContext;
import com.aether.pets.api.interaction.InteractionType;
import com.aether.pets.api.interaction.PetInteractionHandler;
import com.aether.pets.interaction.InteractionRegistryImpl;
import com.aether.pets.interaction.PacketInteractionRouter;
import com.aether.runtime.scheduler.AetherScheduler;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class InteractionRouterTest {

    @Test
    void normalizesInteractionTypesAndDebouncesRapidDuplicates() {
        InteractionRegistryImpl registry = new InteractionRegistryImpl();
        PacketInteractionRouter router = new PacketInteractionRouter(registry, new AetherScheduler((org.bukkit.plugin.Plugin) java.lang.reflect.Proxy.newProxyInstance(org.bukkit.plugin.Plugin.class.getClassLoader(), new Class<?>[]{org.bukkit.plugin.Plugin.class}, (p, m, a) -> null)), 150L);

        assertEquals(InteractionType.LEFT_CLICK,
            PacketInteractionRouter.normalizeType(WrapperPlayClientInteractEntity.InteractAction.ATTACK, false));
        assertEquals(InteractionType.SHIFT_LEFT_CLICK,
            PacketInteractionRouter.normalizeType(WrapperPlayClientInteractEntity.InteractAction.ATTACK, true));
        assertEquals(InteractionType.RIGHT_CLICK,
            PacketInteractionRouter.normalizeType(WrapperPlayClientInteractEntity.InteractAction.INTERACT_AT, false));
        assertEquals(InteractionType.SHIFT_RIGHT_CLICK,
            PacketInteractionRouter.normalizeType(WrapperPlayClientInteractEntity.InteractAction.INTERACT, true));

        UUID actor = UUID.randomUUID();
        assertFalse(router.isDebounced(actor, 42, 1000L));
        assertTrue(router.isDebounced(actor, 42, 1050L));
        assertFalse(router.isDebounced(actor, 42, 1200L));
    }

    @Test
    void handlerChainRespectsPriorityAndConsumption() {
        InteractionRegistryImpl registry = new InteractionRegistryImpl();
        List<String> order = new ArrayList<>();

        registry.register(new PetInteractionHandler() {
            @Override public int priority() { return 200; }
            @Override public boolean handle(InteractionContext ctx) {
                order.add("second");
                return false;
            }
        });
        registry.register(new PetInteractionHandler() {
            @Override public int priority() { return 50; }
            @Override public boolean handle(InteractionContext ctx) {
                order.add("first");
                return true;
            }
        });

        boolean consumed = registry.dispatch(new InteractionContext(null, null, InteractionType.RIGHT_CLICK, InteractionHand.MAIN_HAND, null));
        assertTrue(consumed);
        assertEquals(List.of("first"), order);
    }
}
