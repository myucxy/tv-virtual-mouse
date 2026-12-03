package io.github.livingroomcontrols;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

final class PressRecognizer {
    interface Scheduler {
        void schedule(Runnable runnable, long delayMs);
        void cancel(Runnable runnable);
    }

    private final Scheduler scheduler;
    private final Consumer<ControlConfig.Action> execute;
    private final Map<Long, Press> states = new HashMap<>();

    PressRecognizer(Scheduler scheduler, Consumer<ControlConfig.Action> execute) {
        this.scheduler = scheduler;
        this.execute = execute;
    }

    boolean down(long key, int repeat, ControlConfig.Binding binding, int doubleMs, int longMs) {
        Press previous = states.get(key);
        if (repeat != 0) return previous != null && previous.pressed;
        if (previous != null && previous.pressed) return true;
        if (previous != null) {
            scheduler.cancel(previous.singleTask);
            if (binding != null && previous.binding.equals(binding) && previous.binding.doublePress().present()) {
                previous.pressed = true;
                previous.doubleTapped = true;
                return true;
            }
            finishSingle(key, previous);
        }
        if (binding == null) return false;
        Press current = new Press(binding, doubleMs);
        states.put(key, current);
        if (binding.longPress().present()) {
            current.longTask = () -> {
                if (states.get(key) != current || !current.pressed) return;
                current.longFired = true;
                execute.accept(current.binding.longPress());
            };
            scheduler.schedule(current.longTask, longMs);
        }
        return true;
    }

    boolean up(long key) {
        Press current = states.get(key);
        if (current == null || !current.pressed) return false;
        cancel(current.longTask);
        current.pressed = false;
        if (current.longFired) states.remove(key);
        else if (current.doubleTapped) {
            states.remove(key);
            execute.accept(current.binding.doublePress());
        } else if (current.binding.doublePress().present()) {
            current.singleTask = () -> finishSingle(key, current);
            scheduler.schedule(current.singleTask, current.doubleMs);
        } else finishSingle(key, current);
        return true;
    }

    boolean cancel(long key) {
        Press removed = states.remove(key);
        if (removed == null) return false;
        cancel(removed.longTask);
        cancel(removed.singleTask);
        return removed.pressed;
    }

    boolean hasPressedKeys() { return states.values().stream().anyMatch(press -> press.pressed); }

    void reset() {
        for (Press press : states.values()) {
            cancel(press.longTask);
            cancel(press.singleTask);
        }
        states.clear();
    }

    private void finishSingle(long key, Press press) {
        if (states.get(key) != press) return;
        states.remove(key);
        if (press.binding.single().present()) execute.accept(press.binding.single());
    }

    private void cancel(Runnable runnable) {
        if (runnable != null) scheduler.cancel(runnable);
    }

    private static final class Press {
        final ControlConfig.Binding binding;
        final int doubleMs;
        boolean pressed = true;
        boolean doubleTapped;
        boolean longFired;
        Runnable singleTask;
        Runnable longTask;

        Press(ControlConfig.Binding binding, int doubleMs) {
            this.binding = binding;
            this.doubleMs = doubleMs;
        }
    }
}
