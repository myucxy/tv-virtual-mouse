package io.github.livingroomcontrols;

import android.content.Context;
import android.graphics.PixelFormat;
import android.net.Uri;
import android.os.Handler;
import android.view.Gravity;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class WebWidget {
    private static final String HOST = "widgets.lrc.invalid";
    private static final String RESOURCE_POLICY = "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; "
            + "img-src 'self' data:; font-src 'self' data:; connect-src 'none'; frame-src 'none'; object-src 'none'; "
            + "base-uri 'none'; form-action 'none'; worker-src 'none'";
    private static final int FILE_LIMIT = 4 * 1024 * 1024;
    private static final int ARCHIVE_LIMIT = 12 * 1024 * 1024;
    private final Context context;
    private final Handler handler;
    private final WindowManager windows;
    private final Supplier<String> foreground;
    private WebView web;

    WebWidget(Context context, Handler handler, Supplier<String> foreground) {
        this.context = context;
        this.handler = handler;
        this.foreground = foreground;
        windows = context.getSystemService(WindowManager.class);
    }

    static String install(Context context, InputStream source) throws Exception {
        File folder = new File(context.getFilesDir(), "widgets");
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("无法创建小组件目录");
        if (installed(context).size() >= 20) throw new IOException("最多保存 20 个小组件");
        String id = UUID.randomUUID().toString();
        File staging = new File(folder, "." + id);
        if (!staging.mkdir()) throw new IOException("无法写入小组件目录");
        try (ZipInputStream zip = new ZipInputStream(source)) {
            int entries = 0;
            int total = 0;
            byte[] buffer = new byte[8192];
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > 256) throw new IOException("ZIP 文件数量过多");
                String name = entry.getName().replace('\\', '/');
                File file = inside(staging, name);
                if (!entry.isDirectory()) {
                    if (!file.getParentFile().isDirectory() && !file.getParentFile().mkdirs()) throw new IOException("无法创建 ZIP 子目录");
                    if (file.exists()) throw new IOException("ZIP 包含重复文件");
                    try (FileOutputStream output = new FileOutputStream(file)) {
                        int written = 0;
                        int count;
                        while ((count = zip.read(buffer)) >= 0) {
                            written += count;
                            total += count;
                            if (written > FILE_LIMIT || total > ARCHIVE_LIMIT) throw new IOException("ZIP 解压大小超限");
                            output.write(buffer, 0, count);
                        }
                    }
                }
                zip.closeEntry();
            }
            if (!new File(staging, "index.html").isFile()) throw new IOException("ZIP 根目录缺少 index.html");
            if (!staging.renameTo(new File(folder, id))) throw new IOException("保存小组件失败");
        } finally { if (staging.exists()) remove(staging); }
        return id;
    }

    static List<String> installed(Context context) {
        File directory = new File(context.getFilesDir(), "widgets");
        File[] children = directory.listFiles(file -> validId(file.getName()) && new File(file, "index.html").isFile());
        List<String> ids = new ArrayList<>();
        if (children != null) {
            java.util.Arrays.sort(children, java.util.Comparator.comparingLong(File::lastModified).reversed());
            for (File item : children) ids.add(item.getName());
        }
        return List.copyOf(ids);
    }

    static void delete(Context context, String id) throws IOException {
        if (!validId(id)) throw new IOException("小组件 ID 无效");
        remove(new File(context.getFilesDir(), "widgets/" + id));
    }

    private static boolean validId(String id) { return id.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"); }
    private static File inside(File directory, String name) throws IOException {
        File file = new File(directory, name).getCanonicalFile();
        if (!file.toPath().startsWith(directory.getCanonicalFile().toPath()) || file.equals(directory.getCanonicalFile())) {
            throw new IOException("ZIP 路径越界");
        }
        return file;
    }

    private static void remove(File file) throws IOException {
        if (!file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) remove(child);
        if (!file.delete()) throw new IOException("无法清理小组件文件");
    }

    void toggle(String id) {
        if (web != null) { stop(); return; }
        List<String> installed = installed(context);
        if (id.isBlank() && !installed.isEmpty()) id = installed.get(0);
        if (!validId(id) || !installed.contains(id)) throw new IllegalArgumentException("请先导入网页小组件 ZIP");
        File folder = new File(context.getFilesDir(), "widgets/" + id);
        WebView view = new WebView(context);
        view.setBackgroundColor(0x00000000);
        view.getSettings().setJavaScriptEnabled(true);
        view.getSettings().setAllowContentAccess(false);
        view.getSettings().setAllowFileAccess(false);
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) { return true; }
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                try {
                    if ("https".equals(url.getScheme()) && HOST.equals(url.getHost()) && url.getPath() != null) {
                        File local = inside(folder, url.getPath().substring(1));
                        if (local.isFile()) {
                            String mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                                    android.webkit.MimeTypeMap.getFileExtensionFromUrl(url.toString()));
                            return new WebResourceResponse(mime == null ? "application/octet-stream" : mime, "utf-8", 200, "OK",
                                    java.util.Map.of("Content-Security-Policy", RESOURCE_POLICY, "X-Content-Type-Options", "nosniff"),
                                    new FileInputStream(local));
                        }
                    }
                } catch (Exception ignored) {}
                return new WebResourceResponse("text/plain", "utf-8", 403, "Blocked", java.util.Map.of(),
                        new ByteArrayInputStream(new byte[0]));
            }
        });
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(dp(360), dp(210),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.END;
        params.x = dp(24);
        params.y = dp(20);
        windows.addView(view, params);
        web = view;
        view.loadUrl("https://" + HOST + "/index.html");
        handler.post(new Runnable() {
            @Override public void run() {
                if (web != view) return;
                String values = "{time:" + JSONObject.quote(LocalDateTime.now().toString()) + ",foreground:" + JSONObject.quote(foreground.get()) +
                        ",sdk:" + android.os.Build.VERSION.SDK_INT + "}";
                view.evaluateJavascript("window.dispatchEvent(new CustomEvent('lrc-state',{detail:" + values + "}));", null);
                handler.postDelayed(this, 2000);
            }
        });
    }

    void stop() {
        if (web == null) return;
        windows.removeView(web);
        web.destroy();
        web = null;
    }

    private int dp(int size) { return Math.round(size * context.getResources().getDisplayMetrics().density); }
}

