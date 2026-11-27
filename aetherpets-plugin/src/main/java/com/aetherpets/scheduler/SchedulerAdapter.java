package com.aetherpets.scheduler;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

/**
 * Minimal Folia-first scheduler bridge keeping entity/global Bukkit interactions on their
 * owning regions while all pet simulation and timed tasks run inside {@code PetEventLoop}.
 */
public final class SchedulerAdapter {

    private final Plugin plugin;

    public SchedulerAdapter(Plugin plugin) {
        this.plugin = plugin;
    }

    public void runForEntity(Entity entity, Runnable task, @Nullable Runnable retired) {
        entity.getScheduler().run(plugin, scheduledTask -> task.run(), retired);
    }

    public @Nullable ScheduledTask runForEntityLater(
        Entity entity,
        Runnable task,
        @Nullable Runnable retired,
        long delayTicks
    ) {
        return entity.getScheduler().runDelayed(plugin, scheduledTask -> task.run(), retired, Math.max(1L, delayTicks));
    }

    public @Nullable ScheduledTask runForEntityTimer(
        Entity entity,
        Consumer<ScheduledTask> task,
        @Nullable Runnable retired,
        long delayTicks,
        long periodTicks
    ) {
        return entity.getScheduler().runAtFixedRate(
            plugin,
            task,
            retired,
            Math.max(1L, delayTicks),
            Math.max(1L, periodTicks)
        );
    }

    public void runGlobal(Runnable task) {
        Bukkit.getGlobalRegionScheduler().run(plugin, scheduledTask -> task.run());
    }
}
