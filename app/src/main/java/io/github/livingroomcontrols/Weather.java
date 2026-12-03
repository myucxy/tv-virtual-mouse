package io.github.livingroomcontrols;

import android.content.Context;

import org.json.JSONObject;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

final class Weather {
    private static final long FRESHNESS = TimeUnit.MINUTES.toMillis(30);

    record City(String name, double latitude, double longitude) {
        City {
            if (name.isBlank() || !Double.isFinite(latitude) || !Double.isFinite(longitude)
                    || Math.abs(latitude) > 90 || Math.abs(longitude) > 180) throw new IllegalArgumentException("地点或经纬度无效");
        }
    }

    static City city(Context context) {
        var preferences = context.getSharedPreferences("weather", Context.MODE_PRIVATE);
        String name = preferences.getString("name", "");
        if (name.isBlank()) throw new IllegalArgumentException("请先设置天气地点");
        return new City(name, Double.longBitsToDouble(preferences.getLong("lat", 0)), Double.longBitsToDouble(preferences.getLong("lon", 0)));
    }

    static void save(Context context, City city) {
        context.getSharedPreferences("weather", Context.MODE_PRIVATE).edit().putString("name", city.name())
                .putLong("lat", Double.doubleToLongBits(city.latitude())).putLong("lon", Double.doubleToLongBits(city.longitude()))
                .remove("cachedAt").remove("cached").apply();
    }

    static String forecast(Context context, City city) throws Exception {
        var preferences = context.getSharedPreferences("weather", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long timestamp = preferences.getLong("cachedAt", 0);
        String saved = preferences.getString("cached", "");
        if (!saved.isEmpty() && now >= timestamp && now - timestamp <= FRESHNESS) return saved;
        String url = String.format(Locale.ROOT, "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,weather_code", city.latitude(), city.longitude());
        try {
            String result = CustomActions.http(new JSONObject().put("url", url).toString());
            if (!result.startsWith("HTTP 200\n")) throw new java.io.IOException("天气服务暂不可用");
            JSONObject current = new JSONObject(result.substring(result.indexOf('\n') + 1)).getJSONObject("current");
            String label = city.name() + "   " + condition(current.getInt("weather_code")) + "   " + Math.round(current.getDouble("temperature_2m")) + "°C";
            if (city.equals(city(context))) preferences.edit().putString("cached", label).putLong("cachedAt", now).apply();
            return label;
        } catch (Exception error) {
            if (!saved.isEmpty() && city.equals(city(context))) return saved + "（缓存）";
            throw error;
        }
    }

    static String condition(int code) {
        if (code == 0) return "晴";
        if (code <= 2) return "多云";
        if (code == 3) return "阴";
        if (code == 45 || code == 48) return "雾";
        if (code >= 95) return "雷暴";
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return "雪";
        return "雨";
    }
}
