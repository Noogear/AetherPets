package com.aether.pets.runtime;

import java.util.function.Consumer;

/**
 * Embedded single-writer hashed timing wheel synchronized to {@link PetEventLoop}'s 50ms tick cadence.
 * Provides O(1) insertion, O(1) cancellation via {@link TimerHandle}, and idle park lookahead without
 * heap-based {@code PriorityQueue} overhead.
 */
public final class TickWheel {

    public static final int WHEEL_SIZE = 256;
    public static final int WHEEL_MASK = WHEEL_SIZE - 1;

    public interface TimerHandle {
        void cancel();

        boolean isCancelled();
    }

    private final WheelNode[] buckets = new WheelNode[WHEEL_SIZE];
    private long currentTick;
    private int size;

    public TimerHandle schedule(Runnable task, long delayTicks) {
        long clamped = Math.max(1L, delayTicks);
        int slot = (int) ((currentTick + clamped) & WHEEL_MASK);
        int rounds = (int) ((clamped - 1L) / WHEEL_SIZE);

        WheelNode node = new WheelNode(task, rounds);
        node.next = buckets[slot];
        buckets[slot] = node;
        size++;
        return node;
    }

    public void advanceOneTick(Consumer<Throwable> errorHandler) {
        currentTick++;
        int slot = (int) (currentTick & WHEEL_MASK);
        WheelNode head = buckets[slot];
        if (head == null) {
            return;
        }
        buckets[slot] = null;

        WheelNode carryHead = null;
        WheelNode node = head;
        while (node != null) {
            WheelNode next = node.next;
            node.next = null;
            if (node.cancelled) {
                size = Math.max(0, size - 1);
            } else if (node.remainingRounds > 0) {
                node.remainingRounds--;
                node.next = carryHead;
                carryHead = node;
            } else {
                size = Math.max(0, size - 1);
                try {
                    node.task.run();
                } catch (Throwable t) {
                    errorHandler.accept(t);
                }
            }
            node = next;
        }

        if (carryHead != null) {
            buckets[slot] = carryHead;
        }
    }

    public void advanceBy(long ticks, Consumer<Throwable> errorHandler) {
        long count = Math.max(0L, ticks);
        for (long i = 0L; i < count && size > 0; i++) {
            advanceOneTick(errorHandler);
        }
        if (size == 0 && count > 0L) {
            currentTick += count;
        }
    }

    /**
     * Computes ticks until the earliest non-cancelled scheduled node falls due.
     * Only invoked when {@code tickables.isEmpty()} so idle sleep incurs zero wasted wakeups.
     */
    public long ticksUntilNextDue() {
        if (size == 0) {
            return Long.MAX_VALUE;
        }
        long minTicks = Long.MAX_VALUE;
        for (int offset = 1; offset <= WHEEL_SIZE; offset++) {
            int slot = (int) ((currentTick + offset) & WHEEL_MASK);
            WheelNode node = buckets[slot];
            while (node != null) {
                if (!node.cancelled) {
                    long candidate = ((long) node.remainingRounds * WHEEL_SIZE) + offset;
                    if (candidate < minTicks) {
                        minTicks = candidate;
                    }
                }
                node = node.next;
            }
        }
        return minTicks;
    }

    public long currentTick() {
        return currentTick;
    }

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    public void clear() {
        for (int i = 0; i < WHEEL_SIZE; i++) {
            buckets[i] = null;
        }
        size = 0;
    }

    private static final class WheelNode implements TimerHandle {
        final Runnable task;
        int remainingRounds;
        volatile boolean cancelled;
        WheelNode next;

        WheelNode(Runnable task, int remainingRounds) {
            this.task = task;
            this.remainingRounds = remainingRounds;
        }

        @Override
        public void cancel() {
            this.cancelled = true;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }
    }
}
