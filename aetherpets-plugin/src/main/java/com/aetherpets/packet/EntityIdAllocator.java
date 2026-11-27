package com.aetherpets.packet;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lock-free virtual entity ID allocator using a high numeric range to prevent collisions with server entities.
 */
public final class EntityIdAllocator {

    private static final int INITIAL_ID = 1_500_000_000;
    private static final int MAX_ID = 2_100_000_000;

    private final AtomicInteger counter = new AtomicInteger(INITIAL_ID);

    public int nextId() {
        return counter.getAndUpdate(current -> current >= MAX_ID ? INITIAL_ID : current + 1);
    }
}
