package io.github.livingroomcontrols;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Set;

final class CustomActions {
    private static final int LIMIT = 256 * 1024;
    private static final Set<String> METHODS = Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");

    static SharedPreferences settings(Context context) { return context.getSharedPreferences("action_permissions", Context.MODE_PRIVATE); }

    static String http(String data) throws Exception {
        JSONObject config = new JSONObject(data);
        URI target = URI.create(config.getString("url"));
        if (!Set.of("http", "https").contains(target.getScheme()) || target.getHost() == null || target.getUserInfo() != null) {
            throw new IllegalArgumentException("网址必须使用 HTTP 或 HTTPS");
        }
        String method = config.optString("method", "GET").toUpperCase(java.util.Locale.ROOT);
        if (!METHODS.contains(method)) throw new IllegalArgumentException("HTTP 方法无效");
        int timeout = timeout(config);
        HttpURLConnection connection = (HttpURLConnection) target.toURL().openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(timeout);
            connection.setReadTimeout(timeout);
            connection.setRequestMethod(method);
            JSONObject headers = config.optJSONObject("headers");
            if (headers != null) {
                Iterator<String> names = headers.keys();
                while (names.hasNext()) {
                    String name = names.next();
                    connection.setRequestProperty(name, headers.getString(name));
                }
            }
            if (config.has("body")) {
                if (method.equals("GET") || method.equals("HEAD")) throw new IllegalArgumentException("此方法不能携带请求体");
                connection.setDoOutput(true);
                try (OutputStream output = connection.getOutputStream()) { output.write(config.getString("body").getBytes(StandardCharsets.UTF_8)); }
            }
            int status = connection.getResponseCode();
            try (InputStream body = status >= 400 ? connection.getErrorStream() : connection.getInputStream()) {
                return "HTTP " + status + "\n" + (body == null ? "" : read(body));
            }
        } finally { connection.disconnect(); }
    }

    static String tcp(String data) throws Exception {
        JSONObject config = new JSONObject(data);
        int timeout = timeout(config);
        int port = config.getInt("port");
        if (port < 1 || port > 65535) throw new IllegalArgumentException("TCP 端口无效");
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(config.getString("host"), port), timeout);
            socket.setSoTimeout(timeout);
            socket.getOutputStream().write(config.optString("data").getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().flush();
            if (!config.optBoolean("readReply")) return "TCP 已发送";
            socket.shutdownOutput();
            return read(socket.getInputStream());
        }
    }

    static void openIntent(Context context, String data) throws Exception {
        JSONObject config = new JSONObject(data);
        Intent intent = new Intent(config.optString("action", Intent.ACTION_VIEW));
        String uri = config.optString("uri");
        String mime = config.optString("mime");
        if (!uri.isBlank()) intent.setDataAndType(Uri.parse(uri), mime.isBlank() ? null : mime);
        else if (!mime.isBlank()) intent.setType(mime);
        String pkg = config.optString("package");
        String activity = config.optString("activity");
        if (!pkg.isBlank() && !activity.isBlank()) intent.setClassName(pkg, activity.charAt(0) == '.' ? pkg + activity : activity);
        else if (!pkg.isBlank()) intent.setPackage(pkg);
        JSONObject extras = config.optJSONObject("extras");
        if (extras != null) {
            Iterator<String> keys = extras.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object item = extras.get(key);
                if (item instanceof Boolean value) intent.putExtra(key, value);
                else if (item instanceof Integer value) intent.putExtra(key, value);
                else if (item instanceof Long value) intent.putExtra(key, value);
                else if (item instanceof Double value) intent.putExtra(key, value);
                else if (item instanceof String value) intent.putExtra(key, value);
                else throw new IllegalArgumentException("不支持的 Intent 参数类型：" + key);
            }
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private static int timeout(JSONObject config) { return Math.max(500, Math.min(12000, config.optInt("timeoutMs", 4000))); }

    private static String read(InputStream input) throws Exception {
        long deadline = System.nanoTime() + 15000000000L;
        byte[] buffer = new byte[4096];
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        while (output.size() < LIMIT) {
            if (System.nanoTime() >= deadline) throw new java.io.IOException("读取响应超时");
            int count = input.read(buffer, 0, Math.min(buffer.length, LIMIT - output.size()));
            if (count < 0) break;
            output.write(buffer, 0, count);
        }
        return output.toString(StandardCharsets.UTF_8);
    }
}
