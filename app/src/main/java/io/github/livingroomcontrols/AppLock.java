package io.github.livingroomcontrols;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

final class AppLock {
    private static final int ROUNDS = 120000;
    private static final String PREF = "app_lock";
    private final SharedPreferences data;
    private final Set<String> locked = new HashSet<>();
    private String activePackage = "";
    private boolean unlocked;
    private long cooldown;
    private int errors;

    AppLock(Context context) { data = context.getSharedPreferences(PREF, Context.MODE_PRIVATE); reload(); }

    void reload() {
        locked.clear();
        locked.addAll(data.getStringSet("packages", Set.of()));
        activePackage = "";
        unlocked = false;
    }

    static Set<String> apps(Context context) { return Set.copyOf(context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getStringSet("packages", Set.of())); }
    static boolean configured(Context context) { return context.getSharedPreferences(PREF, Context.MODE_PRIVATE).contains("digest"); }

    static boolean verify(Context context, String pin) throws Exception {
        SharedPreferences data = context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        if (!data.contains("digest")) return pin.isEmpty();
        if (!pin.matches("[0-9]{4,12}")) return false;
        byte[] salt = Base64.getDecoder().decode(data.getString("salt", ""));
        byte[] expected = Base64.getDecoder().decode(data.getString("digest", ""));
        return MessageDigest.isEqual(expected, derive(pin, salt));
    }

    static void save(Context context, String currentPin, String replacementPin, Set<String> apps) throws Exception {
        if (!verify(context, currentPin)) throw new IllegalArgumentException("当前密码不正确");
        if (!replacementPin.isEmpty() && !replacementPin.matches("[0-9]{4,12}")) throw new IllegalArgumentException("密码需要 4–12 位数字");
        if (!apps.isEmpty() && replacementPin.isEmpty() && !configured(context)) throw new IllegalArgumentException("请先设置密码");
        SharedPreferences.Editor update = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putStringSet("packages", apps);
        if (!replacementPin.isEmpty()) {
            byte[] salt = new byte[16];
            new SecureRandom().nextBytes(salt);
            update.putString("salt", Base64.getEncoder().encodeToString(salt));
            update.putString("digest", Base64.getEncoder().encodeToString(derive(replacementPin, salt)));
        }
        if (!update.commit()) throw new IllegalStateException("无法保存应用锁");
    }

    boolean appChanged(String pkg) {
        if (!activePackage.equals(pkg)) {
            activePackage = pkg;
            unlocked = false;
        }
        return locked.contains(pkg) && !unlocked;
    }

    boolean unlock(Context context, String pin) throws Exception {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now < cooldown) throw new IllegalStateException("请等待几秒再重试");
        if (verify(context, pin)) {
            errors = 0;
            return unlocked = true;
        }
        if (++errors >= 3) { errors = 0; cooldown = now + 10000; }
        return false;
    }

    private static byte[] derive(String pin, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, ROUNDS, 256);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        finally { spec.clearPassword(); }
    }
}
