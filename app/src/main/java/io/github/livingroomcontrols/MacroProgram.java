package io.github.livingroomcontrols;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class MacroProgram {
    static final String EMPTY = "{\"macros\":[],\"globals\":{}}";
    private static final Pattern VARIABLE = Pattern.compile("\\{([A-Za-z_][A-Za-z0-9_.-]*)\\}");
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_.-]{0,63}");
    private static final Set<String> EVENTS = Set.of("manual", "boot", "wake", "sleep", "app_enter", "app_exit", "schedule", "bluetooth_connected", "bluetooth_disconnected", "headset", "hdmi", "media", "log");
    private final Map<String, Macro> byId;
    final Map<String, String> initialGlobals;
    final Map<String, String> dynamicGlobals;

    private MacroProgram(Map<String, Macro> macros, Map<String, String> globals, Map<String, String> dynamic) {
        byId = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(macros));
        initialGlobals = Map.copyOf(globals);
        dynamicGlobals = Map.copyOf(dynamic);
    }

    static MacroProgram parse(String source) throws JSONException {
        JSONObject root = new JSONObject(source);
        JSONArray entries = root.getJSONArray("macros");
        if (entries.length() > 32) throw new JSONException("最多配置 32 个宏");
        Map<String, Macro> macros = new java.util.LinkedHashMap<>();
        Map<String, String> globals = parseVariables(root.optJSONObject("globals"));
        Map<String, String> dynamic = parseVariables(root.optJSONObject("dynamicGlobals"));
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.getJSONObject(i);
            String id = entry.getString("id");
            checkName(id);
            String label = entry.optString("label", id);
            List<Trigger> triggers = new ArrayList<>();
            JSONArray triggerEntries = entry.optJSONArray("triggers");
            if (triggerEntries != null) {
                for (int n = 0; n < triggerEntries.length(); n++) {
                    JSONObject trigger = triggerEntries.getJSONObject(n);
                    String event = trigger.getString("event");
                    String match = trigger.optString("value");
                    if (!EVENTS.contains(event)) throw new JSONException("未知事件：" + event);
                    if (event.equals("schedule")) LocalTime.parse(match);
                    if (event.equals("log") && (match.isBlank() || match.length() > 180)) throw new JSONException("日志触发必须指定关键词（最多 180 字符）");
                    triggers.add(new Trigger(event, match));
                }
            }
            Macro macro = new Macro(id, label, List.copyOf(triggers), parseSteps(entry.getJSONArray("steps"), 0));
            if (macros.putIfAbsent(id, macro) != null) throw new JSONException("宏 ID 重复：" + id);
        }
        for (Macro macro : macros.values()) validateCalls(macro.steps(), macros, new HashSet<>(Set.of(macro.id())));
        return new MacroProgram(macros, globals, dynamic);
    }

    List<Macro> all() { return List.copyOf(byId.values()); }
    Macro named(String id) { return byId.get(id); }
    boolean needs(String event) { return byId.values().stream().anyMatch(macro -> macro.triggers().stream().anyMatch(trigger -> trigger.event().equals(event))); }

    List<Macro> matching(String event, String value) {
        List<Macro> matches = new ArrayList<>();
        for (Macro macro : byId.values()) {
            if (macro.triggers().stream().anyMatch(trigger -> trigger.matches(event, value))) matches.add(macro);
        }
        return List.copyOf(matches);
    }

    private static Map<String, String> parseVariables(JSONObject source) throws JSONException {
        if (source == null) return Map.of();
        if (source.length() > 64) throw new JSONException("最多配置 64 个宏变量");
        Map<String, String> variables = new HashMap<>();
        Iterator<String> names = source.keys();
        while (names.hasNext()) {
            String key = names.next();
            checkName(key);
            variables.put(key, source.getString(key));
        }
        return variables;
    }
    private static List<Step> parseSteps(JSONArray data, int depth) throws JSONException {
        if (depth > 12 || data.length() > 64) throw new JSONException("宏步骤过多或嵌套过深");
        ArrayList<Step> steps = new ArrayList<>();
        for (int i = 0; i < data.length(); i++) {
            JSONObject row = data.getJSONObject(i);
            Step step = switch (row.getString("kind")) {
                case "action" -> new ActionStep(ControlConfig.Operation.valueOf(row.getString("operation")), row.optString("value"));
                case "wait" -> new Wait(Math.max(0, Math.min(60000, row.getInt("ms"))));
                case "set" -> {
                    String key = row.getString("name");
                    checkName(key);
                    yield new SetValue(key, row.getString("value"), row.optBoolean("global"));
                }
                case "if" -> new Branch(parseCondition(row.getJSONObject("condition"), 0),
                        parseSteps(row.getJSONArray("then"), depth + 1),
                        row.optJSONArray("else") == null ? List.of() : parseSteps(row.getJSONArray("else"), depth + 1));
                case "call" -> new Call(row.getString("id"));
                case "capture" -> {
                    String key = row.getString("name");
                    checkName(key);
                    String operation = row.getString("operation");
                    if (!Set.of("ADB", "HTTP", "TCP", "CALC").contains(operation)) throw new JSONException("不支持此变量来源");
                    yield new Capture(key, operation, row.getString("value"), row.optBoolean("global"), row.optString("regex"), row.optInt("line", 0), row.optString("fallback"));
                }
                default -> throw new JSONException("未知宏步骤：" + row.getString("kind"));
            };
            steps.add(step);
        }
        return List.copyOf(steps);
    }

    private static Condition parseCondition(JSONObject row, int depth) throws JSONException {
        if (depth > 12) throw new JSONException("条件嵌套过深");
        if (row.has("all") || row.has("any")) {
            boolean all = row.has("all");
            JSONArray nodes = row.getJSONArray(all ? "all" : "any");
            if (nodes.length() < 1 || nodes.length() > 32) throw new JSONException("组合条件个数必须为 1–32");
            List<Condition> conditions = new ArrayList<>();
            for (int i = 0; i < nodes.length(); i++) conditions.add(parseCondition(nodes.getJSONObject(i), depth + 1));
            return new Group(all, List.copyOf(conditions));
        }
        return new Compare(row.getString("left"), Comparator.valueOf(row.getString("op")), row.getString("right"));
    }

    private static void validateCalls(List<Step> steps, Map<String, Macro> macros, Set<String> stack) throws JSONException {
        if (stack.size() > 12) throw new JSONException("宏调用嵌套过深");
        for (Step step : steps) {
            if (step instanceof Call call) {
                Macro target = macros.get(call.id());
                if (target == null) throw new JSONException("找不到宏：" + call.id());
                if (!stack.add(call.id())) throw new JSONException("宏循环调用：" + call.id());
                validateCalls(target.steps(), macros, stack);
                stack.remove(call.id());
            } else if (step instanceof Branch branch) {
                validateCalls(branch.yes(), macros, stack);
                validateCalls(branch.no(), macros, stack);
            }
        }
    }

    private static void checkName(String text) throws JSONException {
        if (!NAME.matcher(text).matches()) throw new JSONException("名称无效：" + text);
    }

    static String expand(String text, Function<String, String> resolve) {
        Matcher matcher = VARIABLE.matcher(text);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            String value = resolve.apply(matcher.group(1));
            matcher.appendReplacement(result, Matcher.quoteReplacement(value == null ? "" : value));
        }
        return matcher.appendTail(result).toString();
    }

    record Macro(String id, String label, List<Trigger> triggers, List<Step> steps) {}
    record Trigger(String event, String expected) {
        boolean matches(String kind, String value) {
            if (!kind.equals(event)) return false;
            if (event.equals("log")) return value.contains(expected);
            return expected.isBlank() || expected.equals(value);
        }
    }
    interface Step {}
    record ActionStep(ControlConfig.Operation operation, String parameter) implements Step {}
    record Wait(int milliseconds) implements Step {}
    record SetValue(String name, String value, boolean global) implements Step {}
    record Branch(Condition condition, List<Step> yes, List<Step> no) implements Step {}
    record Call(String id) implements Step {}
    record Capture(String name, String operation, String value, boolean global, String regex, int line, String fallback) implements Step {}
    interface Condition { boolean test(Function<String, String> values); }
    record Group(boolean all, List<Condition> conditions) implements Condition {
        @Override public boolean test(Function<String, String> values) {
            return all ? conditions.stream().allMatch(item -> item.test(values)) : conditions.stream().anyMatch(item -> item.test(values));
        }
    }
    record Compare(String left, Comparator operation, String right) implements Condition {
        @Override public boolean test(Function<String, String> values) {
            String a = expand(left, values);
            String b = expand(right, values);
            return switch (operation) {
                case EQ -> a.equals(b);
                case NE -> !a.equals(b);
                case CONTAINS -> a.contains(b);
                case REGEX -> Pattern.compile(b).matcher(a).find();
                case GT -> number(a).compareTo(number(b)) > 0;
                case GE -> number(a).compareTo(number(b)) >= 0;
                case LT -> number(a).compareTo(number(b)) < 0;
                case LE -> number(a).compareTo(number(b)) <= 0;
            };
        }
        private static java.math.BigDecimal number(String value) { return new java.math.BigDecimal(value.trim()); }
    }
    enum Comparator { EQ, NE, CONTAINS, REGEX, GT, GE, LT, LE }
}




