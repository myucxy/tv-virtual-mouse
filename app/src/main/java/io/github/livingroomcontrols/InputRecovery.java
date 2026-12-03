package io.github.livingroomcontrols;

import android.Manifest;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

final class InputRecovery {
    private static final String TAG = "LrcInputRecovery";
    private static final long[] CHECK_DELAYS_MS = {0, 1500, 3500, 5000, 10000};
    private static final long[] ADB_BOOT_CHECK_MS = {0, 4000, 12000, 30000};
    private static final long BOOT_RECOVERY_WINDOW_MS = 90000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Runnable CHECK = InputRecovery::check;
    private static int attempt;
    private static Context application;
    private static boolean adbBootChecksScheduled;

    private InputRecovery() {}

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("input_recovery", Context.MODE_PRIVATE);
    }

    static boolean enabled(Context context) {
        return context.getSystemService(UserManager.class).isUserUnlocked() && preferences(context).getBoolean("auto_restore", false);
    }

    static boolean adbRecoveryEnabled(Context context) {
        return context.getSystemService(UserManager.class).isUserUnlocked()
                && preferences(context).getBoolean("restore_adb", false);
    }

    static void save(Context context, boolean restoreInput, boolean restoreAdb) {
        preferences(context).edit().putBoolean("auto_restore", restoreInput)
                .putBoolean("restore_adb", restoreAdb).apply();
        if (restoreInput) request(context);
        else MAIN.removeCallbacks(CHECK);
        if (restoreAdb) restoreAdbIfEnabled(context);
    }

    static void restoreAdbIfEnabled(Context context) {
        if (!adbRecoveryEnabled(context) || !canWrite(context)) return;
        var resolver = context.getContentResolver();
        try {
            if (Settings.Global.getInt(resolver, Settings.Global.ADB_ENABLED, 0) != 0) return;
            if (Settings.Global.putInt(resolver, Settings.Global.ADB_ENABLED, 1)) {
                Log.i(TAG, "Requested ADB restoration");
            } else {
                Log.w(TAG, "System did not accept the ADB setting");
            }
        } catch (SecurityException error) {
            Log.w(TAG, "Could not request ADB restoration", error);
        }
    }

    static void requestAdbAtBoot(Context context) {
        if (adbBootChecksScheduled || SystemClock.elapsedRealtime() >= BOOT_RECOVERY_WINDOW_MS
                || !adbRecoveryEnabled(context) || !canWrite(context)) return;
        adbBootChecksScheduled = true;
        Context app = context.getApplicationContext();
        Log.i(TAG, "Scheduled startup ADB checks");
        for (long delay : ADB_BOOT_CHECK_MS) {
            if (delay == 0) restoreAdbIfEnabled(app);
            else MAIN.postDelayed(() -> restoreAdbIfEnabled(app), delay);
        }
    }

    static boolean canWrite(Context context) {
        return context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean wakeAccess(Context context) {
        return context.getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(context, InputRecoveryListener.class));
    }

    static void request(Context context) {
        if (!enabled(context) || !canWrite(context)) return;
        application = context.getApplicationContext();
        MAIN.removeCallbacks(CHECK);
        attempt = 0;
        MAIN.post(CHECK);
    }

    private static void check() {
        Context context = application;
        if (context == null || !enabled(context) || !canWrite(context) || RemoteInputService.current != null) return;
        if (attempt >= CHECK_DELAYS_MS.length) return;
        boolean rebind = attempt == 2;
        attempt++;
        if (context.getSystemService(UserManager.class).isUserUnlocked()) {
            try {
                var resolver = context.getContentResolver();
                ComponentName service = new ComponentName(context, RemoteInputService.class);
                String current = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                List<String> entries = withService(current, service, true);
                boolean missing = !String.join(":", entries).equals(current);
                if (missing) {
                    restore(context, service);
                } else if (rebind) {
                    // A force-stopped service can remain on the list while the system declines to bind it.
                    String others = String.join(":", withService(current, service, false));
                    if (Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, others)) {
                        MAIN.postDelayed(() -> {
                            if (enabled(context) && canWrite(context)) restore(context, service);
                        }, 650);
                    }
                }
            } catch (RuntimeException error) {
                Log.w(TAG, "Could not restore the input service", error);
            }
        }
        if (attempt < CHECK_DELAYS_MS.length) MAIN.postDelayed(CHECK, CHECK_DELAYS_MS[attempt]);
    }

    private static void restore(Context context, ComponentName service) {
        var resolver = context.getContentResolver();
        String current = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        String updated = String.join(":", withService(current, service, true));
        if (!updated.equals(current)
                && !Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, updated)) return;
        if (Settings.Secure.getInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 0) {
            Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        }
        Log.i(TAG, "Requested accessibility input service restore");
    }

    static List<String> withService(String existing, ComponentName own, boolean enabled) {
        List<String> entries = new ArrayList<>();
        boolean found = false;
        if (existing != null) for (String value : existing.split(":")) {
            if (value.isEmpty()) continue;
            if (own.equals(ComponentName.unflattenFromString(value))) {
                if (enabled && !found) entries.add(value);
                found = true;
            } else entries.add(value);
        }
        if (enabled && !found) entries.add(own.flattenToShortString());
        return entries;
    }
}
