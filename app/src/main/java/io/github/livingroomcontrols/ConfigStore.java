package io.github.livingroomcontrols;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

final class ConfigStore {
    static final String CONFIG_KEY = "controls_json";
    private final SharedPreferences preferences;

    ConfigStore(Context context) {
        preferences = context.getSharedPreferences("living_room_controls", Context.MODE_PRIVATE);
    }

    ControlConfig load() {
        String data = preferences.getString(CONFIG_KEY, null);
        if (data != null) {
            try { return ControlConfig.fromJson(data); }
            catch (Exception error) { Log.w("ConfigStore", "Cannot read controls", error); }
        }
        return ControlConfig.defaults();
    }

    void save(ControlConfig config) throws Exception {
        if (!preferences.edit().putString(CONFIG_KEY, config.exportJson()).commit()) {
            throw new IllegalStateException("保存失败");
        }
    }

    void register(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        preferences.registerOnSharedPreferenceChangeListener(listener);
    }

    void unregister(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        preferences.unregisterOnSharedPreferenceChangeListener(listener);
    }
}
