package com.aether.pets.runtime;

import com.aether.runtime.loop.TickWheel;

import com.aether.packet.PacketDispatcher;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

/**
 * Dedicated single-writer asynchronous shard EventLoop running a phased 50ms simulation tick,
 * draining lock-free MPSC commands, advancing an embedded O(1) {@link TickWheel}, and coalescing
 * Netty flushes once per recipient at the end of every active frame.
 */
public final class PetEventLoop {

    public static final long TICK_NANOS = 50_000_000L;
    public static final long TICK_MILLIS = 50L;
    private static final long MIN_PARK_NANOS = 500_000L;

    private final int shardIndex;
    private final long phaseOffsetNanos;
    private final String name;
    private final @Nullable PacketDispatcher packetDispatcher;
    private final PacketDispatcher.FrameBuffer frameBuffer = new PacketDispatcher.FrameBuffer();
    private final Consumer<Throwable> errorHandler;

    private final ConcurrentLinkedQueue<Runnable> commandQueue = new ConcurrentLinkedQueue<>();
    private final Map<UUID, Runnable> tickables = new LinkedHashMap<>();
    private final List<Runnable> tickBuffer = new ArrayList<>();
    private final TickWheel tickWheel = new TickWheel();

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean parked = new AtomicBoolean(false);
    private final AtomicInteger pendingCommands = new AtomicInteger(0);
    private final AtomicInteger assignedLoad = new AtomicInteger(0);

    private volatile long lastTickDurationNanos;
    private volatile int activeCount;
    private volatile int lastFlushedUsers;
    private volatile @Nullable Thread workerThread;

    public PetEventLoop(
        int shardIndex,
        int totalShards,
        String name,
        @Nullable PacketDispatcher packetDispatcher,
        @Nullable Consumer<Throwable> errorHandler
    ) {
        this.shardIndex = Math.max(0, shardIndex);
        int normalizedShards = Math.max(1, totalShards);
        this.phaseOffsetNanos = normalizedShards > 1
            ? (TICK_NANOS * this.shardIndex) / normalizedShards
            : 0L;
        this.name = name;
        this.packetDispatcher = packetDispatcher;
        this.errorHandler = errorHandler != null ? errorHandler : Throwable::printStackTrace;
    }

    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        Thread thread = new Thread(this::runLoop, name);
        thread.setDaemon(true);
        this.workerThread = thread;
        thread.start();
    }

    public void execute(Runnable command) {
        if (command == null || !running.get()) {
            return;
        }
        if (Thread.currentThread() == workerThread) {
            runSafely(command);
            return;
        }
        commandQueue.offer(command);
        pendingCommands.incrementAndGet();
        if (parked.compareAndSet(true, false)) {
            LockSupport.unpark(workerThread);
        }
    }

    public TickWheel.TimerHandle scheduleDelayed(Runnable task, long delayMillis) {
        DeferredTimerHandle handle = new DeferredTimerHandle();
        if (task == null || !running.get()) {
            handle.cancel();
            return handle;
        }
        long delayTicks = Math.max(1L, (Math.max(1L, delayMillis) + TICK_MILLIS - 1L) / TICK_MILLIS);
        execute(() -> {
            if (!handle.isCancelled()) {
                TickWheel.TimerHandle real = tickWheel.schedule(task, delayTicks);
                handle.bind(real);
            }
        });
        return handle;
    }

    public void registerTickable(UUID id, Runnable tickTask) {
        execute(() -> {
            tickables.put(id, tickTask);
            activeCount = tickables.size();
        });
    }

    public void unregisterTickable(UUID id, @Nullable Runnable onUnregistered) {
        if (!running.get()) {
            if (onUnregistered != null) {
                runSafely(onUnregistered);
            }
            return;
        }
        execute(() -> {
            tickables.remove(id);
            activeCount = tickables.size();
            if (onUnregistered != null) {
                runSafely(onUnregistered);
            }
        });
    }

    public int incrementAssignedLoad() {
        return assignedLoad.incrementAndGet();
    }

    public int decrementAssignedLoad() {
        return assignedLoad.updateAndGet(val -> Math.max(0, val - 1));
    }

    public int assignedLoad() {
        return assignedLoad.get();
    }

    public int shardIndex() {
        return shardIndex;
    }

    public long phaseOffsetNanos() {
        return phaseOffsetNanos;
    }

    public boolean isLoopThread() {
        return Thread.currentThread() == workerThread;
    }

    public boolean isRunning() {
        return running.get();
    }

    public String name() {
        return name;
    }

    public int activeCount() {
        return activeCount;
    }

    public int pendingCommands() {
        return Math.max(0, pendingCommands.get());
    }

    public long lastTickDurationNanos() {
        return lastTickDurationNanos;
    }

    public int lastFlushedUsers() {
        return lastFlushedUsers;
    }

    public int scheduledTimerCount() {
        return tickWheel.size();
    }

    public void shutdown(long timeoutMillis) {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        Thread thread = workerThread;
        if (thread != null) {
            parked.set(false);
            LockSupport.unpark(thread);
            if (Thread.currentThread() != thread && timeoutMillis > 0L) {
                try {
                    thread.join(timeoutMillis);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private void runLoop() {
        long nextTickNanos = System.nanoTime() + TICK_NANOS + phaseOffsetNanos;
        while (running.get()) {
            boolean didTick = false;
            if (packetDispatcher != null) {
                packetDispatcher.beginFrame(frameBuffer);
            }
            try {
                drainCommands();

                long now = System.nanoTime();
                if (now >= nextTickNanos) {
                    didTick = true;
                    long tickStart = now;
                    tickWheel.advanceOneTick(errorHandler);
                    if (!tickables.isEmpty()) {
                        tickBuffer.clear();
                        tickBuffer.addAll(tickables.values());
                        for (int i = 0, size = tickBuffer.size(); i < size; i++) {
                            runSafely(tickBuffer.get(i));
                        }
                        tickBuffer.clear();
                    }
                    lastTickDurationNanos = System.nanoTime() - tickStart;
                    nextTickNanos += TICK_NANOS;
                    if (nextTickNanos < now - TICK_NANOS) {
                        nextTickNanos = now + TICK_NANOS;
                    }
                }
            } finally {
                if (packetDispatcher != null) {
                    int flushed = packetDispatcher.endFrame();
                    if (didTick || flushed > 0) {
                        lastFlushedUsers = flushed;
                    }
                }
            }

            if (!commandQueue.isEmpty()) {
                continue;
            }

            if (tickables.isEmpty()) {
                long dueTicks = tickWheel.ticksUntilNextDue();
                if (dueTicks == Long.MAX_VALUE) {
                    parked.set(true);
                    if (commandQueue.isEmpty() && running.get()) {
                        LockSupport.park();
                    }
                    parked.set(false);
                    nextTickNanos = System.nanoTime() + TICK_NANOS + phaseOffsetNanos;
                    continue;
                }

                long parkStart = System.nanoTime();
                long waitNanos = dueTicks * TICK_NANOS;
                parked.set(true);
                if (commandQueue.isEmpty() && running.get()) {
                    LockSupport.parkNanos(waitNanos);
                }
                parked.set(false);
                long elapsedTicks = Math.max(0L, (System.nanoTime() - parkStart) / TICK_NANOS);
                if (elapsedTicks > 0L) {
                    if (packetDispatcher != null) {
                        packetDispatcher.beginFrame(frameBuffer);
                    }
                    try {
                        tickWheel.advanceBy(elapsedTicks, errorHandler);
                    } finally {
                        if (packetDispatcher != null) {
                            int flushed = packetDispatcher.endFrame();
                            if (flushed > 0) {
                                lastFlushedUsers = flushed;
                            }
                        }
                    }
                }
                nextTickNanos = System.nanoTime() + TICK_NANOS + phaseOffsetNanos;
                continue;
            }

            long waitNanos = nextTickNanos - System.nanoTime();
            if (waitNanos > MIN_PARK_NANOS) {
                parked.set(true);
                if (commandQueue.isEmpty() && running.get()) {
                    LockSupport.parkNanos(waitNanos);
                }
                parked.set(false);
            }
        }

        if (packetDispatcher != null) {
            packetDispatcher.beginFrame(frameBuffer);
        }
        try {
            drainCommands();
        } finally {
            if (packetDispatcher != null) {
                packetDispatcher.endFrame();
            }
        }
        tickables.clear();
        tickWheel.clear();
        activeCount = 0;
    }

    private void drainCommands() {
        Runnable cmd;
        while ((cmd = commandQueue.poll()) != null) {
            pendingCommands.decrementAndGet();
            runSafely(cmd);
        }
    }

    private void runSafely(Runnable task) {
        try {
            task.run();
        } catch (Throwable t) {
            errorHandler.accept(t);
        }
    }

    private static final class DeferredTimerHandle implements TickWheel.TimerHandle {
        private volatile boolean cancelled;
        private volatile @Nullable TickWheel.TimerHandle delegate;

        void bind(TickWheel.TimerHandle real) {
            this.delegate = real;
            if (cancelled) {
                real.cancel();
            }
        }

        @Override
        public void cancel() {
            this.cancelled = true;
            TickWheel.TimerHandle target = this.delegate;
            if (target != null) {
                target.cancel();
            }
        }

        @Override
        public boolean isCancelled() {
            TickWheel.TimerHandle target = this.delegate;
            return cancelled || (target != null && target.isCancelled());
        }

        @Override
        public boolean isDone() {
            TickWheel.TimerHandle d = this.delegate;
            return d != null && d.isDone();
        }
    }
}
