package io.github.livingroomcontrols;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

final class ControlConfig {
    static final int SCHEMA = 1;
    static final int MAX_BINDINGS = 128;
    private final List<Binding> bindings;
    private final List<String> excludedPackages;
    private final List<String> allowedPackages;
    final int pointerSpeed;
    final int doublePressMs;
    final int longPressMs;
    final KeyScope keyScope;

    enum KeyScope { ALL, BLACKLIST, WHITELIST, MANUAL }

    ControlConfig(List<Binding> bindings, List<String> excludedPackages, List<String> allowedPackages,
                  int pointerSpeed, int doublePressMs, int longPressMs, KeyScope keyScope) {
        if (bindings.size() > MAX_BINDINGS || excludedPackages.size() > MAX_BINDINGS || allowedPackages.size() > MAX_BINDINGS) {
            throw new IllegalArgumentException("配置条目过多");
        }
        this.bindings = List.copyOf(bindings);
        this.excludedPackages = List.copyOf(excludedPackages);
        this.allowedPackages = List.copyOf(allowedPackages);
        this.pointerSpeed = bounded(pointerSpeed, 8, 160);
        this.doublePressMs = bounded(doublePressMs, 150, 650);
        this.longPressMs = bounded(longPressMs, this.doublePressMs + 40, 2000);
        this.keyScope = keyScope;
    }

    static ControlConfig defaults() {
        return new ControlConfig(List.of(), List.of(), List.of(), 36, 300, 650, KeyScope.ALL);
    }

    List<Binding> bindings() { return bindings; }
    List<String> excludedPackages() { return excludedPackages; }
    List<String> allowedPackages() { return allowedPackages; }

    boolean allowsBackgroundKeys(String foreground) {
        return switch (keyScope) {
            case ALL -> true;
            case BLACKLIST -> !foreground.isEmpty() && !excludedPackages.contains(foreground);
            case WHITELIST -> allowedPackages.contains(foreground);
            case MANUAL -> false;
        };
    }

    Binding find(int key, int scan, String foreground) {
        if (!allowsBackgroundKeys(foreground)) return null;
        Binding best = null;
        int currentScore = -1;
        for (Binding entry : bindings) {
            if (!entry.matches(key, scan, foreground)) continue;
            int score = (entry.foreground.isEmpty() ? 0 : 2) + (entry.scanCode == 0 ? 0 : 1);
            if (score > currentScore) {
                currentScore = score;
                best = entry;
            }
        }
        return best;
    }

    boolean hasBackgroundBindings(String foreground, boolean remapping) {
        if (!allowsBackgroundKeys(foreground)) return false;
        return bindings.stream().anyMatch(binding -> binding.appliesTo(foreground) && binding.enabled(remapping));
    }

    ControlConfig save(Binding binding) {
        ArrayList<Binding> updated = new ArrayList<>(bindings);
        updated.removeIf(existing -> existing.id.equals(binding.id) || existing.sameInput(binding));
        updated.add(binding);
        return new ControlConfig(updated, excludedPackages, allowedPackages, pointerSpeed, doublePressMs, longPressMs, keyScope);
    }

    ControlConfig remove(String id) {
        ArrayList<Binding> updated = new ArrayList<>(bindings);
        updated.removeIf(item -> item.id.equals(id));
        return new ControlConfig(updated, excludedPackages, allowedPackages, pointerSpeed, doublePressMs, longPressMs, keyScope);
    }

    ControlConfig withSettings(int speed, int doubleMs, int longMs) {
        return new ControlConfig(bindings, excludedPackages, allowedPackages, speed, doubleMs, longMs, keyScope);
    }

    ControlConfig withKeyScope(KeyScope scope, List<String> excluded, List<String> allowed) {
        return new ControlConfig(bindings, excluded, allowed, pointerSpeed, doublePressMs, longPressMs, scope);
    }

    String exportJson() throws JSONException {
        JSONArray entries = new JSONArray();
        for (Binding binding : bindings) entries.put(binding.toJson());
        return new JSONObject().put("version", SCHEMA).put("bindings", entries)
                .put("excluded", new JSONArray(excludedPackages)).put("pointerSpeed", pointerSpeed)
                .put("doublePressMs", doublePressMs).put("longPressMs", longPressMs)
                .put("allowed", new JSONArray(allowedPackages)).put("keyScope", keyScope.name()).toString(2);
    }

    static ControlConfig fromJson(String text) throws JSONException {
        JSONObject object = new JSONObject(text);
        if (object.getInt("version") != SCHEMA) throw new JSONException("不支持此备份版本");
        JSONArray entries = object.getJSONArray("bindings");
        if (entries.length() > MAX_BINDINGS) throw new JSONException("配置条目过多");
        List<Binding> bindings = new ArrayList<>();
        for (int i = 0; i < entries.length(); i++) bindings.add(Binding.fromJson(entries.getJSONObject(i)));
        List<String> excluded = parsePackages(object.optJSONArray("excluded"));
        List<String> allowed = parsePackages(object.optJSONArray("allowed"));
        KeyScope legacyScope = excluded.isEmpty() ? KeyScope.ALL : KeyScope.BLACKLIST;
        KeyScope scope = KeyScope.valueOf(object.optString("keyScope", legacyScope.name()));
        return new ControlConfig(bindings, excluded, allowed, object.optInt("pointerSpeed", 36),
                object.optInt("doublePressMs", 300), object.optInt("longPressMs", 650), scope);
    }

    private static List<String> parsePackages(JSONArray entries) throws JSONException {
        if (entries == null) return List.of();
        if (entries.length() > MAX_BINDINGS) throw new JSONException("配置条目过多");
        List<String> packages = new ArrayList<>();
        for (int i = 0; i < entries.length(); i++) {
            String value = entries.getString(i);
            if (!value.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")) throw new JSONException("无效的包名");
            packages.add(value);
        }
        return packages;
    }

    private static int bounded(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    enum Operation {
        NONE("不执行"), DEFAULT_KEY("执行原按键"), CURSOR("切换鼠标"), CURSOR_OPEN("打开鼠标"), CURSOR_CLOSE("关闭鼠标"), CURSOR_PICK("读取光标坐标"),
        HOME("主页"), BACK("返回"), RECENTS("系统最近任务"), NOTIFICATIONS("通知"),
        QUICK_SETTINGS("快捷设置"), POWER_DIALOG("系统电源菜单"), LAUNCH_APP("打开应用"),
        APP_DOCK("应用栏"), RECENT_APPS("最近用过的应用"), PREVIOUS_APP("上一个应用"),
        TAP("点击屏幕坐标"), SWIPE("滑动屏幕"), VOLUME_UP("提高音量"), VOLUME_DOWN("降低音量"),
        MUTE("静音"), MEDIA("播放或暂停"), NIGHT("夜间遮罩"), BLACK_SCREEN("遮黑屏幕"),
        CLOCK("时钟"), SYSTEM_INFO("系统信息"), SLEEP_TIMER("休眠提醒"), SCREENSHOT("截图"),
        DPAD_PANEL("快捷操作面板"), RUN_MACRO("运行宏"), ADB("本机 ADB 命令"), INPUT_KEY("模拟按键"), HTTP("HTTP 请求"), TCP("TCP 指令"), OPEN_INTENT("发起 Intent"), DISPLAY_MODES("显示模式"), DISPLAY_RESET("恢复显示模式"), MATCH_FRAME_RATE("按指定帧率匹配"), MEDIA_PANEL("媒体面板"), BLUETOOTH_SETTINGS("蓝牙系统设置"), BLUETOOTH_PANEL("已配对蓝牙设备"), SCREEN_RECORD("开始或停止录屏"), WEB_WIDGET("切换网页小组件"), CLOSE_OVERLAYS("关闭工具面板"), REMAP_TOGGLE("启用或暂停映射"),
        LOCK_SCREEN("锁定屏幕"), SLEEP_NOW("立即休眠"), REBOOT("重启设备"), STOP_FOREGROUND("停止前台应用"),
        RESTART_FOREGROUND("重启前台应用"), STOP_RECENT("停止最近使用的应用"), DIALPAD("遥控数字键"), AUTO_FRAME_RATE("检测媒体帧率并匹配"), GAMEPAD_MODE("切换游戏手柄光标"), WEATHER("天气"), LAUNCH_SHORTCUT("打开应用快捷方式"), USER_MENU("打开自定义菜单"), SYSTEM_SETTINGS("打开系统设置"), SCREENSAVER("启动屏幕保护"), POWER_OFF("关闭设备"),
        WIFI_TOGGLE("切换 Wi-Fi"), BLUETOOTH_TOGGLE("切换蓝牙"), VOICE_ASSISTANT("打开语音助手"), INPUT_ASSISTANT("打开文字助手"),
        MEDIA_PLAY("播放"), MEDIA_PAUSE("暂停"), MEDIA_STOP("停止播放"), MEDIA_NEXT("下一项媒体"), MEDIA_PREVIOUS("上一项媒体"),
        MEDIA_FORWARD("快进"), MEDIA_REWIND("快退");

        final String label;
        Operation(String label) { this.label = label; }
    }

    record Action(Operation operation, String value) {
        static final Action NONE = new Action(Operation.NONE, "");

        Action {
            Objects.requireNonNull(operation);
            value = value == null ? "" : value.trim();
            if (value.length() > 4096) throw new IllegalArgumentException("动作参数过长");
            if (operation == Operation.DEFAULT_KEY && !value.isBlank()) {
                int key = Integer.parseInt(value);
                if (key <= 0 || key > 10000) throw new IllegalArgumentException("按键代码无效");
            }
            if (operation == Operation.LAUNCH_APP && !value.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")) {
                throw new IllegalArgumentException("请输入有效的应用包名");
            }
            if (operation == Operation.TAP || operation == Operation.SWIPE) parseCoordinates(value, operation == Operation.TAP ? 2 : 4);
            if (operation == Operation.SLEEP_TIMER && !value.isEmpty()) {
                int minutes = Integer.parseInt(value);
                if (minutes < 1 || minutes > 1440) throw new IllegalArgumentException("计时范围是 1–1440 分钟");
            }
        }

        boolean present() { return operation != Operation.NONE; }

        static int[] parseCoordinates(String text, int count) {
            String[] pieces = text.split("[,，\\s]+", -1);
            if (pieces.length != count) throw new IllegalArgumentException("需要 " + count + " 个坐标");
            int[] coordinates = new int[count];
            for (int i = 0; i < count; i++) {
                coordinates[i] = Integer.parseInt(pieces[i]);
                if (coordinates[i] < 0 || coordinates[i] > 16384) throw new IllegalArgumentException("坐标超出范围");
            }
            return coordinates;
        }

        JSONObject toJson() throws JSONException { return new JSONObject().put("type", operation.name()).put("value", value); }
        static Action fromJson(JSONObject object) throws JSONException {
            if (object == null) return NONE;
            return new Action(Operation.valueOf(object.getString("type")), object.optString("value"));
        }
    }

    record Binding(String id, int keyCode, int scanCode, String foreground, Action single,
                   Action doublePress, Action longPress) {
        Binding {
            if (id == null || id.isBlank()) id = UUID.randomUUID().toString();
            foreground = foreground == null ? "" : foreground.trim();
            if (keyCode < 0 || scanCode < 0 || (keyCode == 0 && scanCode == 0)) throw new IllegalArgumentException("请先录入按键");
            if (!foreground.isEmpty() && !foreground.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")) {
                throw new IllegalArgumentException("前台应用包名无效");
            }
            Objects.requireNonNull(single);
            Objects.requireNonNull(doublePress);
            Objects.requireNonNull(longPress);
            single = defaultAction(single, keyCode);
            doublePress = defaultAction(doublePress, keyCode);
            longPress = defaultAction(longPress, keyCode);
            if (!single.present() && !doublePress.present() && !longPress.present()) throw new IllegalArgumentException("至少选择一个动作");
        }

        private static Action defaultAction(Action action, int key) {
            if (action.operation() != Operation.DEFAULT_KEY || !action.value().isEmpty()) return action;
            if (key <= 0) throw new IllegalArgumentException("原始按键没有可模拟的系统按键代码");
            return new Action(Operation.DEFAULT_KEY, Integer.toString(key));
        }

        boolean matches(int key, int scan, String current) {
            return keyCode == key && (scanCode == 0 || scanCode == scan) && appliesTo(current);
        }

        boolean appliesTo(String current) { return foreground.isEmpty() || foreground.equals(current); }

        boolean enabled(boolean remapping) {
            return remapping || single.operation == Operation.REMAP_TOGGLE
                    || doublePress.operation == Operation.REMAP_TOGGLE || longPress.operation == Operation.REMAP_TOGGLE;
        }

        boolean sameInput(Binding binding) {
            return keyCode == binding.keyCode && scanCode == binding.scanCode && foreground.equals(binding.foreground);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject().put("id", id).put("key", keyCode).put("scan", scanCode)
                    .put("foreground", foreground).put("single", single.toJson())
                    .put("double", doublePress.toJson()).put("long", longPress.toJson());
        }

        static Binding fromJson(JSONObject object) throws JSONException {
            return new Binding(object.optString("id"), object.getInt("key"), object.optInt("scan"),
                    object.optString("foreground"), Action.fromJson(object.optJSONObject("single")),
                    Action.fromJson(object.optJSONObject("double")), Action.fromJson(object.optJSONObject("long")));
        }
    }
}











