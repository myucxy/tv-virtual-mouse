package io.github.livingroomcontrols;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class UserMenus {
    static final String EMPTY = "{\"menus\":[]}";
    record Entry(String title, ControlConfig.Action action) {}
    record Menu(String id, String title, boolean directional, List<Entry> items) {}
    private final Map<String, Menu> menus;

    private UserMenus(Map<String, Menu> menus) { this.menus = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(menus)); }
    Menu get(String id) { return menus.get(id); }
    List<Menu> all() { return List.copyOf(menus.values()); }

    static SharedPreferences preferences(Context context) { return context.getSharedPreferences("user_menus", Context.MODE_PRIVATE); }
    static UserMenus from(Context context) throws Exception { return parse(preferences(context).getString("document", EMPTY)); }

    static UserMenus parse(String data) throws Exception {
        JSONArray definitions = new JSONObject(data).getJSONArray("menus");
        if (definitions.length() > 20) throw new IllegalArgumentException("最多可保存 20 个菜单");
        Map<String, Menu> result = new LinkedHashMap<>();
        for (int i = 0; i < definitions.length(); i++) {
            JSONObject definition = definitions.getJSONObject(i);
            String id = definition.getString("id");
            if (!id.matches("[A-Za-z][A-Za-z0-9_.-]{0,49}")) throw new IllegalArgumentException("菜单 ID 无效：" + id);
            String title = definition.optString("title", id).strip();
            boolean directional = definition.optBoolean("directional");
            JSONArray items = definition.getJSONArray("items");
            if (items.length() < 1 || items.length() > (directional ? 5 : 36)) throw new IllegalArgumentException("菜单项目数量不合适：" + id);
            List<Entry> entries = new ArrayList<>();
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.getJSONObject(index);
                ControlConfig.Action action = ControlConfig.Action.fromJson(item.getJSONObject("action"));
                if (!action.present()) throw new IllegalArgumentException("菜单项需要一个动作：" + id);
                entries.add(new Entry(item.optString("title", action.operation().label), action));
            }
            if (result.putIfAbsent(id, new Menu(id, title, directional, List.copyOf(entries))) != null) {
                throw new IllegalArgumentException("菜单 ID 重复：" + id);
            }
        }
        return new UserMenus(result);
    }
}
