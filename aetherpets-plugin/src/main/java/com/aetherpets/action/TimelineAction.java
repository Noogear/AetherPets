package com.aetherpets.action;

import com.aetherpets.api.action.ActionCategory;
import com.aetherpets.api.action.ActionContext;
import com.aetherpets.api.action.ActionResult;
import com.aetherpets.api.action.PetAction;
import com.aetherpets.api.action.StopReason;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Declarative keyframe timeline {@link PetAction} inspired by entity watcher choreographies,
 * supporting fixed-duration animations, persistent effects ({@code durationTicks <= 0}), and
 * zero-boxing primitive {@link TickConsumer} loops.
 */
public final class TimelineAction implements PetAction {

    @FunctionalInterface
    public interface TickConsumer {
        void accept(ActionContext ctx, int elapsedTicks);
    }

    private final String id;
    private final ActionCategory category;
    private final int priority;
    private final int durationTicks;
    private final boolean blockingMovement;
    private final Keyframe[] keyframes;
    private final @Nullable TickConsumer tickHandler;
    private final @Nullable Predicate<ActionContext> stopCondition;
    private final @Nullable Consumer<ActionContext> stopHandler;

    private int cursor;

    private TimelineAction(Builder builder) {
        this.id = builder.id;
        this.category = builder.category;
        this.priority = builder.priority;
        this.durationTicks = builder.durationTicks;
        this.blockingMovement = builder.blockingMovement;
        builder.keyframes.sort(Comparator.comparingInt(k -> k.tick));
        this.keyframes = builder.keyframes.toArray(Keyframe[]::new);
        this.tickHandler = builder.tickHandler;
        this.stopCondition = builder.stopCondition;
        this.stopHandler = builder.stopHandler;
    }

    public static Builder builder(String id, ActionCategory category, int durationTicks) {
        return new Builder(id, category, durationTicks);
    }

    public static Builder persistent(String id, ActionCategory category) {
        return new Builder(id, category, 0);
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public ActionCategory category() {
        return category;
    }

    @Override
    public int priority() {
        return priority;
    }

    @Override
    public boolean isBlockingMovement() {
        return blockingMovement;
    }

    @Override
    public void onStart(ActionContext ctx) {
        cursor = 0;
        triggerDue(ctx, 0);
    }

    @Override
    public ActionResult tick(ActionContext ctx, int elapsedTicks) {
        if (stopCondition != null && stopCondition.test(ctx)) {
            return ActionResult.FINISHED;
        }
        triggerDue(ctx, elapsedTicks);
        if (tickHandler != null) {
            tickHandler.accept(ctx, elapsedTicks);
        }
        return durationTicks > 0 && elapsedTicks >= durationTicks
            ? ActionResult.FINISHED
            : ActionResult.RUNNING;
    }

    @Override
    public void onStop(ActionContext ctx, StopReason reason) {
        if (stopHandler != null) {
            stopHandler.accept(ctx);
        }
    }

    private void triggerDue(ActionContext ctx, int tick) {
        while (cursor < keyframes.length && keyframes[cursor].tick <= tick) {
            keyframes[cursor].handler.accept(ctx);
            cursor++;
        }
    }

    private record Keyframe(int tick, Consumer<ActionContext> handler) {
    }

    public static final class Builder {
        private final String id;
        private final ActionCategory category;
        private final int durationTicks;
        private int priority;
        private boolean blockingMovement;
        private final List<Keyframe> keyframes = new ArrayList<>();
        private @Nullable TickConsumer tickHandler;
        private @Nullable Predicate<ActionContext> stopCondition;
        private @Nullable Consumer<ActionContext> stopHandler;

        private Builder(String id, ActionCategory category, int durationTicks) {
            this.id = id;
            this.category = category;
            this.durationTicks = durationTicks;
            this.priority = category.defaultPriority();
        }

        public Builder priority(int priority) {
            this.priority = priority;
            return this;
        }

        public Builder blocking(boolean blockingMovement) {
            this.blockingMovement = blockingMovement;
            return this;
        }

        public Builder at(int tick, Consumer<ActionContext> handler) {
            this.keyframes.add(new Keyframe(Math.max(0, tick), handler));
            return this;
        }

        public Builder everyTick(TickConsumer handler) {
            this.tickHandler = handler;
            return this;
        }

        public Builder stopWhen(Predicate<ActionContext> condition) {
            this.stopCondition = condition;
            return this;
        }

        public Builder onStop(Consumer<ActionContext> handler) {
            this.stopHandler = handler;
            return this;
        }

        public TimelineAction build() {
            return new TimelineAction(this);
        }
    }
}
