package io.github.livingroomcontrols;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

import java.util.concurrent.TimeUnit;

final class UpdateController {
    static final int UNKNOWN_SOURCES_REQUEST = 13;
    private static final String PENDING_PERMISSION = "updatePendingPermission";
    private static final String LAST_CHECK = "lastSuccessfulUpdateCheck";
    private static final String LAST_ATTEMPT = "lastUpdateAttempt";
    private static final String AUTO_CHECK = "automaticUpdateCheck";
    private static final long CHECK_INTERVAL = TimeUnit.DAYS.toMillis(1);
    private static final long RETRY_INTERVAL = TimeUnit.MINUTES.toMillis(15);
    private final MainActivity activity;
    private final SharedPreferences preferences;
    private boolean foreground;
    private boolean checking;
    private boolean manualCheck;
    private boolean downloading;
    private boolean waitingForPermission;

    UpdateController(MainActivity activity, Bundle state) {
        this.activity = activity;
        preferences = activity.getSharedPreferences("release_updates", MainActivity.MODE_PRIVATE);
        waitingForPermission = state != null && state.getBoolean(PENDING_PERMISSION);
    }

    void resume() {
        foreground = true;
        if (activity.hasWindowFocus()) autoCheck();
    }

    void autoCheck() {
        if (!BuildConfig.DEBUG && preferences.getBoolean(AUTO_CHECK, true)
                && visible() && checkDue(LAST_CHECK, CHECK_INTERVAL) && checkDue(LAST_ATTEMPT, RETRY_INTERVAL)) check(false);
    }

    private boolean checkDue(String setting, long interval) {
        long elapsed = System.currentTimeMillis() - preferences.getLong(setting, 0);
        return elapsed >= interval || elapsed < 0;
    }

    void pause() { foreground = false; }

    void save(Bundle state) { state.putBoolean(PENDING_PERMISSION, waitingForPermission); }

    void showSettings() {
        new AlertDialog.Builder(activity).setTitle("应用更新 · 当前版本 " + BuildConfig.VERSION_NAME)
                .setMultiChoiceItems(new String[]{"自动检查更新"}, new boolean[]{preferences.getBoolean(AUTO_CHECK, true)},
                        (dialog, which, checked) -> preferences.edit().putBoolean(AUTO_CHECK, checked).apply())
                .setNegativeButton("关闭", null)
                .setPositiveButton("检查更新", (dialog, which) -> check(true)).show();
    }

    private void check(boolean manual) {
        if (downloading || waitingForPermission) return;
        if (BuildConfig.DEBUG) {
            if (manual) toast("当前是调试版，请从 GitHub Releases 安装正式版以使用应用内更新");
            return;
        }
        if (manual && !manualCheck) toast("正在检查更新…");
        manualCheck |= manual;
        if (checking) return;
        checking = true;
        preferences.edit().putLong(LAST_ATTEMPT, System.currentTimeMillis()).apply();
        new Thread(() -> {
            try {
                var release = ReleaseUpdates.latest(BuildConfig.VERSION_CODE);
                activity.runOnUiThread(() -> finishCheck(release, null));
            } catch (Exception error) {
                activity.runOnUiThread(() -> finishCheck(null, error));
            }
        }, "release-check").start();
    }

    private void finishCheck(ReleaseUpdates.Release release, Exception error) {
        boolean manual = manualCheck;
        checking = false;
        manualCheck = false;
        if (!visible()) return;
        if (error != null) {
            if (manual) toast("检查更新失败：" + error.getMessage());
            return;
        }
        if (release != null && !manual && !activity.hasWindowFocus()) return;
        preferences.edit().putLong(LAST_CHECK, System.currentTimeMillis()).apply();
        if (release == null) {
            if (manual) toast("暂无新版本");
            return;
        }
        String notes = release.notes();
        if (notes.length() > 700) notes = notes.substring(0, 700) + "…";
        new AlertDialog.Builder(activity).setTitle("发现新版本 " + release.tag())
                .setMessage("当前版本 " + BuildConfig.VERSION_NAME + (notes.isEmpty() ? "" : "\n\n" + notes))
                .setNegativeButton("稍后", null)
                .setPositiveButton("下载并安装", (dialog, which) -> download(release)).show();
    }

    private void download(ReleaseUpdates.Release release) {
        downloading = true;
        var progress = new AlertDialog.Builder(activity).setMessage("正在下载并验证 APK…").setCancelable(false).show();
        var context = activity.getApplicationContext();
        new Thread(() -> {
            try {
                ReleaseUpdates.download(context, release);
                activity.runOnUiThread(() -> finishDownload(progress, null));
            } catch (Exception error) {
                activity.runOnUiThread(() -> finishDownload(progress, error));
            }
        }, "release-download").start();
    }

    private void finishDownload(AlertDialog progress, Exception error) {
        downloading = false;
        if (activity.isDestroyed()) return;
        progress.dismiss();
        if (!visible()) return;
        if (error != null) {
            toast("下载更新失败：" + error.getMessage());
        } else if (activity.getPackageManager().canRequestPackageInstalls()) {
            openInstaller();
        } else {
            new AlertDialog.Builder(activity).setTitle("允许安装更新")
                    .setMessage("请在系统设置中允许 TV 虚拟空鼠安装应用。返回后将打开安装确认界面。")
                    .setNegativeButton("稍后", null)
                    .setPositiveButton("打开系统设置", (dialog, which) -> openPermissionSettings()).show();
        }
    }

    private void openPermissionSettings() {
        try {
            waitingForPermission = true;
            activity.startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.fromParts("package", activity.getPackageName(), null)), UNKNOWN_SOURCES_REQUEST);
        } catch (ActivityNotFoundException | SecurityException error) {
            waitingForPermission = false;
            toast("电视未提供安装权限设置，请手动从 GitHub Releases 下载 APK");
        }
    }

    void onPermissionResult() {
        if (!waitingForPermission) return;
        waitingForPermission = false;
        if (activity.getPackageManager().canRequestPackageInstalls()) openInstaller();
        else toast("尚未允许安装应用");
    }

    private void openInstaller() {
        var apk = ReleaseUpdates.apkFile(activity);
        if (!apk.isFile()) {
            toast("更新文件已被清理，请重新检查更新");
            return;
        }
        try {
            var uri = ReleaseApkProvider.uri(activity);
            activity.startActivity(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, ReleaseApkProvider.APK_TYPE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (ActivityNotFoundException | SecurityException error) {
            toast("电视未提供安装界面，请手动从 GitHub Releases 安装 APK");
        }
    }

    private boolean visible() { return foreground && !activity.isFinishing() && !activity.isDestroyed(); }

    private void toast(String message) { Toast.makeText(activity, message, Toast.LENGTH_LONG).show(); }
}
