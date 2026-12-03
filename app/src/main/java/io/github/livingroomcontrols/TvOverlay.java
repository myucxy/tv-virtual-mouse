package io.github.livingroomcontrols;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.StatFs;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

final class TvOverlay {
    private final AccessibilityService context;
    private final WindowManager windows;
    private final Handler handler;
    private final Runnable onKeyOverlayChanged;
    private View panel;
    private View shade;
    private View clock;
    private View information;
    private TextView weather;
    private boolean black;

    TvOverlay(AccessibilityService context, Handler handler, Runnable onKeyOverlayChanged) {
        this.context = context;
        this.handler = handler;
        this.onKeyOverlayChanged = onKeyOverlayChanged;
        windows = context.getSystemService(WindowManager.class);
    }

    record MenuItem(String label, Runnable click) {}

    private View lockScreen;

    boolean isLocked() { return lockScreen != null; }

    void showLock(java.util.function.Consumer<String> submit, Runnable goHome) {
        if (lockScreen != null) return;
        LinearLayout outer = new LinearLayout(context);
        outer.setGravity(Gravity.CENTER);
        outer.setBackgroundColor(0xFF101722);
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(17), dp(20), dp(15));
        card.setBackground(round(0xFF182638, 18));
        outer.addView(card, dp(340), -2);
        card.addView(title("应用已锁定"));
        android.widget.EditText pin = new android.widget.EditText(context);
        pin.setHint("输入数字密码");
        pin.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        card.addView(pin, -1, -2);
        Button unlock = entry("解锁");
        unlock.setOnClickListener(view -> {
            String value = pin.getText().toString();
            pin.setText("");
            submit.accept(value);
        });
        Button home = entry("返回主页");
        home.setOnClickListener(view -> goHome.run());
        card.addView(unlock);
        card.addView(home);
        WindowManager.LayoutParams params = parameters(-1, -1, Gravity.FILL, WindowManager.LayoutParams.FLAG_SECURE, 0, 0);
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        windows.addView(outer, params);
        lockScreen = outer;
        pin.requestFocus();
    }

    void hideLock() { remove(lockScreen); lockScreen = null; }
    private List<MenuItem> directionalItems;

    void showDirectional(String headline, List<MenuItem> items) {
        hidePanel();
        directionalItems = List.copyOf(items);
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(18));
        box.setBackground(round(0xFF182638, 18));
        box.addView(title(headline));
        String[] labels = {"↑", "←", "确定", "→", "↓"};
        for (int index = 0; index < directionalItems.size() && index < labels.length; index++) {
            TextView label = title(labels[index] + "   " + directionalItems.get(index).label());
            label.setTextSize(16);
            label.setPadding(dp(8), dp(6), dp(8), dp(6));
            box.addView(label);
        }
        panel = box;
        windows.addView(panel, parameters(dp(278), -2, Gravity.END | Gravity.CENTER_VERTICAL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, 16, 0));
        onKeyOverlayChanged.run();
    }

    boolean directional(KeyEvent event) {
        if (directionalItems == null) return false;
        int index = switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP -> 0;
            case KeyEvent.KEYCODE_DPAD_LEFT -> 1;
            case KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> 2;
            case KeyEvent.KEYCODE_DPAD_RIGHT -> 3;
            case KeyEvent.KEYCODE_DPAD_DOWN -> 4;
            default -> -1;
        };
        if (index == -1) return false;
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled() && index < directionalItems.size()) {
            MenuItem selected = directionalItems.get(index);
            hidePanel();
            selected.click().run();
        }
        return true;
    }
    void showPanel(String headline, List<MenuItem> items) {
        hidePanel();
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(17), dp(20), dp(19));
        content.setBackground(round(0xFF182638, 18));
        TextView title = title(headline);
        title.setPadding(dp(6), dp(3), dp(6), dp(12));
        content.addView(title);
        ScrollView scroll = new ScrollView(context);
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, Math.min(dp(345), dp(48) * (items.size() + 1))));
        Button first = null;
        for (MenuItem item : items) {
            Button button = entry(item.label());
            button.setOnClickListener(view -> { hidePanel(); item.click().run(); });
            list.addView(button, -1, dp(48));
            if (first == null) first = button;
        }
        Button close = entry("关闭面板");
        close.setOnClickListener(view -> hidePanel());
        list.addView(close, -1, dp(48));
        panel = content;
        windows.addView(panel, parameters(dp(345), -2, Gravity.END | Gravity.CENTER_VERTICAL, 0, 16, 0));
        (first == null ? close : first).requestFocus();
        onKeyOverlayChanged.run();
    }

    void showAppDock(java.util.function.Consumer<String> launch) {
        List<MenuItem> items = new ArrayList<>();
        var manager = context.getPackageManager();
        launchableApps(context).forEach(entry -> items.add(new MenuItem(entry.loadLabel(manager).toString(),
                () -> launch.accept(entry.activityInfo.packageName))));
        showPanel("应用栏", items);
    }

    static List<ResolveInfo> launchableApps(android.content.Context context) {
        var manager = context.getPackageManager();
        LinkedHashMap<String, ResolveInfo> apps = new LinkedHashMap<>();
        for (String category : List.of(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (ResolveInfo entry : manager.queryIntentActivities(intent, 0)) {
                apps.putIfAbsent(entry.activityInfo.packageName, entry);
            }
        }
        return apps.values().stream().sorted((left, right) -> String.CASE_INSENSITIVE_ORDER.compare(
                left.loadLabel(manager).toString(), right.loadLabel(manager).toString())).toList();
    }

    boolean handleBack(KeyEvent event) {
        if (event.getKeyCode() != KeyEvent.KEYCODE_BACK) return false;
        if (panel == null && !black) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (panel != null) hidePanel();
            else hideShade();
        }
        return true;
    }

    boolean needsKeys() { return panel != null || black; }

    void hidePanel() {
        if (panel == null) return;
        remove(panel);
        panel = null;
        directionalItems = null;
        onKeyOverlayChanged.run();
    }

    void hideShade() {
        if (shade == null) return;
        remove(shade);
        shade = null;
        boolean wasBlack = black;
        black = false;
        if (wasBlack) onKeyOverlayChanged.run();
    }

    void toggleShade(boolean fullBlack) {
        boolean shouldOpen = shade == null || black != fullBlack;
        hideShade();
        if (!shouldOpen) return;
        View view = new View(context);
        view.setBackgroundColor(fullBlack ? 0xFF000000 : 0x88000010);
        windows.addView(view, parameters(-1, -1, Gravity.FILL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, 0, 0));
        shade = view;
        black = fullBlack;
        if (black) onKeyOverlayChanged.run();
    }

    void toggleClock() {
        if (clock != null) { remove(clock); clock = null; return; }
        android.widget.TextClock text = new android.widget.TextClock(context);
        text.setFormat12Hour("h:mm a");
        text.setFormat24Hour("HH:mm");
        text.setTextSize(22);
        text.setTypeface(Typeface.MONOSPACE);
        configureBadge(text);
        windows.addView(text, badgeParams(Gravity.TOP | Gravity.END));
        clock = text;
    }

    boolean hasWeather() { return weather != null; }

    void weather(String label) {
        if (weather == null) {
            TextView text = title(label);
            configureBadge(text);
            windows.addView(text, badgeParams(Gravity.BOTTOM | Gravity.END));
            weather = text;
        } else weather.setText(label);
    }

    void hideWeather() { remove(weather); weather = null; }
    void toggleInformation() {
        if (information != null) { remove(information); information = null; return; }
        TextView text = title("");
        configureBadge(text);
        windows.addView(text, badgeParams(Gravity.TOP | Gravity.START));
        information = text;
        handler.post(new Runnable() {
            @Override public void run() {
                if (information != text) return;
                Context app = context.getApplicationContext();
                BatteryManager battery = app.getSystemService(BatteryManager.class);
                int charge = battery == null ? Integer.MIN_VALUE : battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                StatFs disk = new StatFs(app.getFilesDir().getPath());
                String date = DateFormat.getMediumDateFormat(app).format(new java.util.Date());
                String display = app.getResources().getDisplayMetrics().widthPixels + " × " + app.getResources().getDisplayMetrics().heightPixels;
                var manager = app.getSystemService(android.app.ActivityManager.class);
                var memory = new android.app.ActivityManager.MemoryInfo();
                manager.getMemoryInfo(memory);
                var connectivity = app.getSystemService(android.net.ConnectivityManager.class);
                var network = connectivity.getActiveNetwork();
                var link = network == null ? null : connectivity.getLinkProperties(network);
                String address = link == null ? "离线" : link.getLinkAddresses().stream()
                        .map(android.net.LinkAddress::getAddress).filter(java.net.Inet4Address.class::isInstance)
                        .findFirst().map(java.net.InetAddress::getHostAddress).orElse("在线");
                float rate = DisplayModes.primary(app).getMode().getRefreshRate();
                text.setText(date + "   ·   " + display + "   ·   " + String.format(java.util.Locale.ROOT, "%.2f Hz", rate)
                        + "\nAndroid " + Build.VERSION.RELEASE + "   ·   内存 " + Formatter.formatFileSize(app, memory.availMem)
                        + "\n存储 " + Formatter.formatFileSize(app, disk.getAvailableBytes()) + "   ·   " + address
                        + (charge >= 0 && charge <= 100 ? "   ·   电量 " + charge + "%" : ""));
                handler.postDelayed(this, 5000);
            }
        });
    }

    private void configureBadge(TextView text) {
        text.setTextColor(0xFFF4F8FC);
        text.setPadding(dp(14), dp(10), dp(14), dp(10));
        text.setBackground(round(0xE6182638, 12));
    }

    private WindowManager.LayoutParams badgeParams(int gravity) {
        return parameters(-2, -2, gravity, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, 24, 20);
    }

    void destroy() {
        hideWeather();
        hideLock();
        hidePanel();
        hideShade();
        remove(clock); clock = null;
        remove(information); information = null;
    }

    private void remove(View view) { if (view != null) windows.removeView(view); }

    private TextView title(String label) {
        TextView view = new TextView(context);
        view.setText(label);
        view.setTextSize(19);
        view.setTextColor(0xFFF4F8FC);
        return view;
    }

    private Button entry(String label) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        return button;
    }

    private WindowManager.LayoutParams parameters(int width, int height, int gravity, int flags, int x, int y) {
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        params.gravity = gravity;
        params.x = dp(x);
        params.y = dp(y);
        return params;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private int dp(int value) { return Math.round(context.getResources().getDisplayMetrics().density * value); }
}





