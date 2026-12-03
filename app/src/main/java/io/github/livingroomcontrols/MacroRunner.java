package io.github.livingroomcontrols;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.util.Log;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

final class MacroRunner {
    private final SharedPreferences config;
    private final SharedPreferences globals;
    private final Handler handler;
    private final Consumer<ControlConfig.Action> execute;
    private final Consumer<String> report;
    private final Function<String, String> runtimeValue;
    private final Map<String, Job> active = new HashMap<>();
    interface ResultLookup {
        void get(String operation, String input, Consumer<String> success, Consumer<Exception> failure);
    }
    private final ResultLookup lookup;
    private MacroProgram program;
    private String lastScheduledMinute = "";
    private long generation;

    MacroRunner(Context context, Handler handler, Consumer<ControlConfig.Action> execute, Consumer<String> report, Function<String, String> runtimeValue, ResultLookup lookup) {
        config = preferences(context);
        globals = context.getSharedPreferences("macro_globals", Context.MODE_PRIVATE);
        this.handler = handler;
        this.execute = execute;
        this.report = report;
        this.runtimeValue = runtimeValue;
        this.lookup = lookup;
        reload();
    }

    static SharedPreferences preferences(Context context) { return context.getSharedPreferences("macro_program", Context.MODE_PRIVATE); }

    void reload() {
        try {
            program = MacroProgram.parse(config.getString("document", MacroProgram.EMPTY));
            stop();
        } catch (Exception error) { Log.w("MacroRunner", "Invalid macro program", error); }
    }

    void stop() { generation++; active.clear(); }

    boolean containsTrigger(String event) { return program != null && program.needs(event); }

    List<MacroProgram.Macro> list() { return program == null ? List.of() : program.all(); }

    void run(String id) {
        if (program == null || program.named(id) == null) { report.accept("找不到宏：" + id); return; }
        start(program.named(id), "manual", "");
    }

    void event(String name, String value) {
        if (program != null) for (MacroProgram.Macro macro : program.matching(name, value)) start(macro, name, value);
    }

    void tick() {
        String time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
        String minute = LocalDate.now() + " " + time;
        if (minute.equals(lastScheduledMinute) || minute.equals(globals.getString("_schedule_checkpoint", ""))) return;
        lastScheduledMinute = minute;
        globals.edit().putString("_schedule_checkpoint", minute).apply();
        event("schedule", time);
    }

    private void start(MacroProgram.Macro macro, String event, String argument) {
        if (active.containsKey(macro.id()) || active.size() >= 8) return;
        Job job = new Job(macro.id(), generation);
        job.locals.put("event", event);
        job.locals.put("event.value", argument);
        job.append(macro.steps());
        active.put(job.id, job);
        handler.post(job);
    }

    private final class Job implements Runnable {
        private final String id;
        private final long started;
        private final Map<String, String> locals = new HashMap<>();
        private final java.util.Set<String> resolving = new java.util.HashSet<>();
        private final ArrayDeque<MacroProgram.Step> pending = new ArrayDeque<>();
        private int executed;

        Job(String id, long started) { this.id = id; this.started = started; }

        void append(List<MacroProgram.Step> steps) {
            for (int i = steps.size() - 1; i >= 0; i--) pending.addFirst(steps.get(i));
        }

        @Override public void run() {
            if (started != generation || active.get(id) != this) return;
            try {
                for (int batch = 0; batch < 10; batch++) {
                    MacroProgram.Step step = pending.pollFirst();
                    if (step == null) { active.remove(id, this); return; }
                    if (++executed > 512) throw new IllegalStateException("宏执行步骤超出上限");
                    if (step instanceof MacroProgram.Wait delay) { handler.postDelayed(this, delay.milliseconds()); return; }
                    if (step instanceof MacroProgram.ActionStep action) {
                        execute.accept(new ControlConfig.Action(action.operation(), expand(action.parameter())));
                    } else if (step instanceof MacroProgram.SetValue value) {
                        String expanded = expand(value.value());
                        set(value.name(), value.global(), expanded);
                    } else if (step instanceof MacroProgram.Capture capture) {
                        String input = expand(capture.value());
                        lookup.get(capture.operation(), input, value -> handler.post(() -> completeCapture(capture, value, null)),
                                error -> handler.post(() -> completeCapture(capture, "", error)));
                        return;
                    } else if (step instanceof MacroProgram.Branch branch) {
                        append(branch.condition().test(this::resolve) ? branch.yes() : branch.no());
                    } else if (step instanceof MacroProgram.Call call) {
                        append(program.named(call.id()).steps());
                    }
                }
                handler.post(this);
            } catch (RuntimeException failure) {
                active.remove(id, this);
                report.accept("宏「" + id + "」：" + failure.getMessage());
            }
        }

        private void completeCapture(MacroProgram.Capture capture, String value, Exception error) {
            if (started != generation || active.get(id) != this) return;
            try {
                if (error != null) throw error;
                if (value.length() > 16384) value = value.substring(0, 16384);
                if (capture.line() > 0) value = value.lines().skip(capture.line() - 1L).findFirst().orElse("");
                if (!capture.regex().isBlank()) {
                    var matcher = java.util.regex.Pattern.compile(expand(capture.regex())).matcher(value);
                    value = matcher.find() ? matcher.group(matcher.groupCount() == 0 ? 0 : 1) : "";
                }
            } catch (Exception failure) {
                value = expand(capture.fallback());
                if (value.isBlank()) report.accept("宏「" + id + "」：" + failure.getMessage());
            }
            set(capture.name(), capture.global(), value == null ? "" : value);
            handler.post(this);
        }

        private void set(String name, boolean global, String value) {
            if (global) globals.edit().putString("variable:" + name, value).apply();
            else locals.put(name, value);
        }
        private String expand(String value) { return MacroProgram.expand(value, this::resolve); }
        private String resolve(String key) {
            if (locals.containsKey(key)) return locals.get(key);
            if (key.equals("date")) return LocalDate.now().toString();
            if (key.equals("time")) return LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
            String builtIn = runtimeValue.apply(key);
            if (builtIn != null) return builtIn;
            String stored = globals.getString("variable:" + key, null);
            if (stored != null) return stored;
            String dynamic = program.dynamicGlobals.get(key);
            if (dynamic == null) return program.initialGlobals.getOrDefault(key, "");
            if (resolving.size() >= 12 || !resolving.add(key)) throw new IllegalArgumentException("动态变量循环引用：" + key);
            try { return expand(dynamic); }
            finally { resolving.remove(key); }
        }
    }
}



