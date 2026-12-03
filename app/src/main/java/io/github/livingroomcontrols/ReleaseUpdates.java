package io.github.livingroomcontrols;

import android.content.Context;
import android.content.pm.PackageManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

final class ReleaseUpdates {
    private static final String REPO = "myucxy/tv-virtual-mouse";
    private static final String DOWNLOAD_BASE = "https://github.com/" + REPO + "/releases/download/";
    private static final String APK_NAME = "tv-virtual-mouse.apk";
    private static final int MAX_METADATA = 512 * 1024;
    private static final long MAX_APK = 64L * 1024 * 1024;
    private static final Pattern TAG = Pattern.compile("v(0|[1-9][0-9]{0,3})\\.(0|[1-9][0-9]{0,2})\\.(0|[1-9][0-9]{0,2})");
    private static final Pattern SHA256 = Pattern.compile("sha256:[0-9a-f]{64}");

    record Release(String tag, long versionCode, String notes, URL downloadUrl, long size, String digest) {}

    static Release latest(long installedVersion) throws IOException, JSONException {
        var connection = connect(URI.create("https://api.github.com/repos/" + REPO + "/releases/latest").toURL());
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        try {
            int status = connection.getResponseCode();
            if (status == 404) return null;
            if (status != 200) throw new IOException("GitHub 返回 HTTP " + status);
            try (var input = connection.getInputStream()) {
                byte[] body = input.readNBytes(MAX_METADATA + 1);
                if (body.length > MAX_METADATA) throw new IOException("发布信息过大");
                return parse(new JSONObject(new String(body, StandardCharsets.UTF_8)), installedVersion);
            }
        } finally { connection.disconnect(); }
    }

    static Release parse(JSONObject release, long installedVersion) throws JSONException, IOException {
        if (release.getBoolean("draft") || release.getBoolean("prerelease")) return null;
        String tag = release.getString("tag_name");
        long code = versionCode(tag);
        if (code <= installedVersion) return null;
        String url = DOWNLOAD_BASE + tag + "/" + APK_NAME;
        JSONArray assets = release.getJSONArray("assets");
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            if (!APK_NAME.equals(asset.optString("name"))) continue;
            long size = asset.optLong("size");
            String digest = asset.optString("digest");
            if (!"uploaded".equals(asset.optString("state")) || size < 1 || size > MAX_APK
                    || !SHA256.matcher(digest).matches() || !url.equals(asset.optString("browser_download_url"))) {
                throw new IOException("发布附件的大小、地址或 SHA-256 无效");
            }
            return new Release(tag, code, release.optString("body", "").strip(), URI.create(url).toURL(), size, digest.substring(7));
        }
        throw new IOException("这个版本缺少 APK 附件");
    }

    static long versionCode(String tag) throws IOException {
        var match = TAG.matcher(tag);
        if (!match.matches()) throw new IOException("发布标签格式无效");
        long code = Integer.parseInt(match.group(1)) * 1_000_000L
                + Integer.parseInt(match.group(2)) * 1_000L + Integer.parseInt(match.group(3));
        if (code < 1 || code > 2_100_000_000L) throw new IOException("发布版本超出 Android 支持的范围");
        return code;
    }

    static File apkFile(Context context) {
        return new File(context.getCacheDir(), "updates/" + APK_NAME);
    }

    static synchronized void download(Context context, Release release) throws Exception {
        File apk = apkFile(context);
        Files.createDirectories(apk.getParentFile().toPath());
        var partial = context.getCacheDir().toPath().resolve("release-in-progress.apk");
        var digest = MessageDigest.getInstance("SHA-256");
        try {
            var connection = openDownload(release.downloadUrl());
            try (var input = new DigestInputStream(connection.getInputStream(), digest);
                 var output = Files.newOutputStream(partial)) {
                long remaining = release.size();
                byte[] buffer = new byte[32 * 1024];
                while (remaining > 0) {
                    int count = input.read(buffer, 0, (int) Math.min(remaining, buffer.length));
                    if (count < 0) throw new IOException("APK 下载不完整");
                    output.write(buffer, 0, count);
                    remaining -= count;
                }
                if (input.read() != -1 || !HexFormat.of().formatHex(digest.digest()).equals(release.digest())) {
                    throw new IOException("APK 的大小或 SHA-256 校验失败");
                }
            } finally { connection.disconnect(); }
            verifyPackage(context, partial.toFile(), release.versionCode());
            Files.move(partial, apk.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(partial); }
    }

    private static void verifyPackage(Context context, File apk, long versionCode) throws Exception {
        var manager = context.getPackageManager();
        var flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES);
        var installed = manager.getPackageInfo(context.getPackageName(), flags);
        var candidate = manager.getPackageArchiveInfo(apk.getPath(), flags);
        if (candidate == null || !context.getPackageName().equals(candidate.packageName)
                || candidate.getLongVersionCode() != versionCode || versionCode <= installed.getLongVersionCode()) {
            throw new IOException("APK 的包名或版本与发布信息不匹配");
        }
        if (installed.signingInfo == null || candidate.signingInfo == null
                || !Arrays.equals(installed.signingInfo.getApkContentsSigners(), candidate.signingInfo.getApkContentsSigners())) {
            throw new IOException("APK 签名与当前应用不一致");
        }
    }

    private static HttpsURLConnection openDownload(URL url) throws IOException {
        for (int redirect = 0; redirect <= 4; redirect++) {
            var connection = connect(url);
            boolean keep = false;
            try {
                int status = connection.getResponseCode();
                if (status == 200) {
                    keep = true;
                    return connection;
                }
                if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308) {
                    throw new IOException("APK 下载返回 HTTP " + status);
                }
                String location = connection.getHeaderField("Location");
                if (location == null) throw new IOException("APK 下载缺少重定向地址");
                url = new URL(url, location);
                if (!"https".equals(url.getProtocol()) || (url.getPort() != -1 && url.getPort() != 443)
                        || url.getUserInfo() != null || (!"release-assets.githubusercontent.com".equals(url.getHost())
                        && !"objects.githubusercontent.com".equals(url.getHost()))) {
                    throw new IOException("APK 下载跳转到意外的地址");
                }
            } finally { if (!keep) connection.disconnect(); }
        }
        throw new IOException("APK 下载重定向次数过多");
    }

    private static HttpsURLConnection connect(URL url) throws IOException {
        var connection = (HttpsURLConnection) url.openConnection();
        connection.setRequestProperty("User-Agent", "TV-Virtual-Mouse/" + BuildConfig.VERSION_NAME);
        connection.setConnectTimeout(12_000);
        connection.setReadTimeout(20_000);
        connection.setInstanceFollowRedirects(false);
        return connection;
    }

    private ReleaseUpdates() {}
}
