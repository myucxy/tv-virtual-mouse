package io.github.livingroomcontrols;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

final class RefreshProfiles {
    record Rule(String pkg, float fps, boolean detect) {}
    private final SharedPreferences preferences;

    RefreshProfiles(Context context) { preferences = context.getSharedPreferences("refresh_profiles", Context.MODE_PRIVATE); }

    static List<Rule> parse(String input) throws Exception {
        JSONObject rules = new JSONObject(input);
        if (rules.length() > 25) throw new IllegalArgumentException("最多 25 条显示规则");
        List<Rule> result = new ArrayList<>();
        Iterator<String> keys = rules.keys();
        while (keys.hasNext()) {
            String pkg = keys.next();
            if (!pkg.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")) throw new IllegalArgumentException("无效应用包名：" + pkg);
            Object value = rules.get(pkg);
            if (value.equals("auto")) { result.add(new Rule(pkg, Float.NaN, true)); continue; }
            if (!(value instanceof Number number)) throw new IllegalArgumentException("需要帧率或 auto：" + pkg);
            float fps = number.floatValue();
            if (!Float.isFinite(fps) || fps <= 0 || fps > 240) throw new IllegalArgumentException("帧率超出范围：" + pkg);
            result.add(new Rule(pkg, fps, false));
        }
        return List.copyOf(result);
    }

    String source() { return preferences.getString("rules", "{}"); }
    long delay() { return preferences.getInt("delay", 3) * 1000L; }
    boolean restore() { return preferences.getBoolean("restore", true); }
    boolean changeResolution() { return preferences.getBoolean("resolution", false); }
    Rule rule(String pkg) {
        try { return parse(source()).stream().filter(rule -> rule.pkg().equals(pkg)).findFirst().orElse(null); }
        catch (Exception error) { android.util.Log.w("RefreshProfiles", "Invalid display profiles", error); return null; }
    }

    void save(String rules, int delay, boolean restore, boolean resolution) throws Exception {
        parse(rules);
        if (delay < 1 || delay > 30) throw new IllegalArgumentException("延时必须在 1–30 秒内");
        if (!preferences.edit().putString("rules", rules).putInt("delay", delay).putBoolean("restore", restore)
                .putBoolean("resolution", resolution).commit()) throw new IllegalStateException("保存失败");
    }
}
