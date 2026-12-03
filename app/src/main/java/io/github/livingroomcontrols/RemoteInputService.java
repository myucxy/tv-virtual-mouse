package io.github.livingroomcontrols;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

public final class RemoteInputService extends AccessibilityService implements SharedPreferences.OnSharedPreferenceChangeListener {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Long> overlayKeys = new HashSet<>();
    private final Set<Long> panelKeys = new HashSet<>();
    private final Set<Integer> syntheticKeys = new HashSet<>();
    private final ArrayDeque<String> recentApps = new ArrayDeque<>();
    private final ExecutorService files = Executors.newSingleThreadExecutor();
    private final ExecutorService commands = Executors.newSingleThreadExecutor();
    private ConfigStore store;
    private ControlConfig config = ControlConfig.defaults();
    private PointerOverlay pointer;
    private TvOverlay overlays;
    private WebWidget widget;
    private AppLock appLock;
    private RefreshProfiles refreshProfiles;
    private Runnable applyRefresh;
    private String managedDisplayApp = "";
    private PressRecognizer recognizer;
    private String foreground = "";
    private String keyForeground = "";
    private boolean connected;
    private final Runnable updateKeyFilter = this::applyKeyFilter;
    private Runnable timer;
    private java.util.function.Predicate<KeyEvent> keyCapture;
    private boolean remapping = true;
    private boolean gamepadMode;
    private MacroRunner macros;
    private android.content.BroadcastReceiver systemEvents;
    private final Runnable schedule = new Runnable() {
        @Override public void run() {
            macros.tick();
            pollLogs();
            main.postDelayed(this, 10000);
        }
    };
    static volatile RemoteInputService current;

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        store = new ConfigStore(this);
        config = store.load();
        store.register(this);
        pointer = new PointerOverlay(this, command -> runAdb(command, false, false), this::requestKeyFilterUpdate);
        overlays = new TvOverlay(this, main, this::requestKeyFilterUpdate);
        widget = new WebWidget(this, main, () -> foreground);
        appLock = new AppLock(this);
        refreshProfiles = new RefreshProfiles(this);
        recognizer = new PressRecognizer(new PressRecognizer.Scheduler() {
            @Override public void schedule(Runnable runnable, long delayMs) { main.postDelayed(runnable, delayMs); }
            @Override public void cancel(Runnable runnable) { main.removeCallbacks(runnable); }
        }, this::execute);
        macros = new MacroRunner(this, main, this::execute, this::notifyUser, this::macroValue, this::macroResult);
        registerSystemEvents();
        MediaWatcher.playback = state -> main.post(() -> macros.event("media", state));
        main.post(schedule);
        current = this;
        connected = true;
        var activeWindow = getRootInActiveWindow();
        if (activeWindow != null && activeWindow.getPackageName() != null) {
            keyForeground = activeWindow.getPackageName().toString();
        }
        requestKeyFilterUpdate();
        InputRecovery.requestAdbAtBoot(this);
        readBootTrigger();
    }

    private void registerSystemEvents() {
        if (systemEvents != null) return;
        android.content.IntentFilter events = new android.content.IntentFilter();
        events.addAction(Intent.ACTION_SCREEN_ON);
        events.addAction(Intent.ACTION_SCREEN_OFF);
        events.addAction(Intent.ACTION_HEADSET_PLUG);
        events.addAction("android.hardware.hdmi.action.HDMI_PLUGGED");
        systemEvents = new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context context, Intent intent) {
                String event = intent.getAction();
                if (Intent.ACTION_SCREEN_ON.equals(event)) macros.event("wake", "");
                if (Intent.ACTION_SCREEN_OFF.equals(event)) { pointer.close(); macros.event("sleep", ""); }
                if (Intent.ACTION_HEADSET_PLUG.equals(event)) macros.event("headset", Integer.toString(intent.getIntExtra("state", 0)));
                if ("android.hardware.hdmi.action.HDMI_PLUGGED".equals(event)) macros.event("hdmi", Boolean.toString(intent.getBooleanExtra("state", false)));
                if (android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED.equals(event)
                        || android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(event)) {
                    android.bluetooth.BluetoothDevice device = intent.getParcelableExtra(android.bluetooth.BluetoothDevice.EXTRA_DEVICE,
                            android.bluetooth.BluetoothDevice.class);
                    if (device != null && checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        macros.event(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED.equals(event)
                                ? "bluetooth_connected" : "bluetooth_disconnected", device.getAddress());
                    }
                }
            }
        };
        registerReceiver(systemEvents, events, android.content.Context.RECEIVER_NOT_EXPORTED);
        android.content.IntentFilter bluetooth = new android.content.IntentFilter();
        bluetooth.addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED);
        bluetooth.addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED);
        registerReceiver(systemEvents, bluetooth, android.content.Context.RECEIVER_EXPORTED);
    }

    void readBootTrigger() {
        var preferences = MacroRunner.preferences(this);
        long received = preferences.getLong(BootTrigger.KEY, 0);
        long delivered = preferences.getLong("last_boot_delivered", 0);
        if (received > delivered) {
            preferences.edit().putLong("last_boot_delivered", received).apply();
            macros.event("boot", "");
        }
    }

    void reloadLocks() { appLock.reload(); }

    void reloadMacros() { if (macros != null) macros.reload(); }

    @Override public void onSharedPreferenceChanged(SharedPreferences preferences, String key) {
        if (ConfigStore.CONFIG_KEY.equals(key)) {
            config = store.load();
            requestKeyFilterUpdate();
        }
    }

    private void requestKeyFilterUpdate() {
        if (!connected) return;
        main.removeCallbacks(updateKeyFilter);
        main.post(updateKeyFilter);
    }

    private void applyKeyFilter() {
        AccessibilityServiceInfo information = getServiceInfo();
        if (information == null) return;
        int flag = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        boolean needed = keyCapture != null || pointer.visible() || overlays.needsKeys()
                || (gamepadMode && config.allowsBackgroundKeys(keyForeground))
                || config.hasBackgroundBindings(keyForeground, remapping)
                || !overlayKeys.isEmpty() || !panelKeys.isEmpty() || recognizer.hasPressedKeys();
        if (((information.flags & flag) != 0) == needed) return;
        information.flags = needed ? information.flags | flag : information.flags & ~flag;
        setServiceInfo(information);
    }

    @Override protected boolean onKeyEvent(KeyEvent event) {
        if (recognizer == null) return false;
        if (keyCapture != null && keyCapture.test(event)) return true;
        int code = event.getKeyCode();
        if (event.getDeviceId() == android.view.KeyCharacterMap.VIRTUAL_KEYBOARD && syntheticKeys.contains(code)) return false;
        if (!overlays.isLocked() && gamepadMode && (pointer.visible() || config.allowsBackgroundKeys(keyForeground))
                && (event.getSource() & android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD) {
            if (code == KeyEvent.KEYCODE_BUTTON_START && event.getAction() == KeyEvent.ACTION_UP) { pointer.toggle(); return true; }
            if (code == KeyEvent.KEYCODE_BUTTON_START) return true;
            if (pointer.visible() && (code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_BUTTON_B)) {
                int mapped = code == KeyEvent.KEYCODE_BUTTON_A ? KeyEvent.KEYCODE_DPAD_CENTER : KeyEvent.KEYCODE_BACK;
                pointer.input(new KeyEvent(event.getDownTime(), event.getEventTime(), event.getAction(), mapped,
                        event.getRepeatCount(), event.getMetaState(), event.getDeviceId(), event.getScanCode(), event.getFlags(), event.getSource()), config.pointerSpeed);
                return true;
            }
        }
        long key = ((long) event.getDeviceId() << 32) | ((long) code << 16) | (event.getScanCode() & 0xffffL);
        if (event.getAction() == KeyEvent.ACTION_UP) {
            if (panelKeys.remove(key)) {
                if (!overlays.isLocked()) overlays.directional(event);
                requestKeyFilterUpdate();
                return true;
            }
            if (overlayKeys.remove(key)) {
                if (pointer.visible() && PointerOverlay.handles(code)) pointer.input(event, config.pointerSpeed);
                requestKeyFilterUpdate();
                return true;
            }
            boolean handled = event.isCanceled() || overlays.isLocked() ? recognizer.cancel(key) : recognizer.up(key);
            if (handled) requestKeyFilterUpdate();
            return handled;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN || overlays.isLocked()) return false;
        if (panelKeys.contains(key)) return true;
        if (overlayKeys.contains(key)) {
            if (pointer.visible() && PointerOverlay.handles(code)) pointer.input(event, config.pointerSpeed);
            return true;
        }
        if (event.getRepeatCount() == 0 && overlays.directional(event)) { panelKeys.add(key); return true; }
        if (code == KeyEvent.KEYCODE_HOME && pointer.visible()) pointer.close();
        if (event.getRepeatCount() == 0 && (overlays.handleBack(event) || (pointer.visible() && PointerOverlay.handles(code)))) {
            overlayKeys.add(key);
            if (pointer.visible()) pointer.input(event, config.pointerSpeed);
            return true;
        }
        if (MainActivity.isInForeground() && isEditorNavigationKey(code)) return false;
        ControlConfig.Binding binding = config.find(code, event.getScanCode(), keyForeground);
        if (binding != null && !binding.enabled(remapping)) binding = null;
        return recognizer.down(key, event.getRepeatCount(), binding, config.doublePressMs, config.longPressMs);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || event.getPackageName() == null) return;
        String next = event.getPackageName().toString();
        // Accessibility overlays also emit window events under this package while another app is in front.
        if (next.equals(getPackageName()) && (!MainActivity.isInForeground() || overlays.isLocked())) return;
        if (next.startsWith("com.android.inputmethod") || next.startsWith("com.google.android.inputmethod")) return;
        if (!next.equals("com.android.systemui") && !next.equals(keyForeground)) {
            keyForeground = next;
            requestKeyFilterUpdate();
        }
        if (next.equals(foreground)) return;
        if (appLock.appChanged(next)) {
            pointer.close();
            overlays.hidePanel();
            overlays.showLock(pin -> {
                try {
                    if (appLock.unlock(this, pin)) overlays.hideLock();
                    else notifyUser("密码不正确");
                } catch (Exception error) { notifyUser(error.getMessage()); }
            }, () -> { global(GLOBAL_ACTION_HOME); overlays.hideLock(); });
        } else overlays.hideLock();
        String previous = foreground;
        foreground = next;
        if (!next.equals("com.android.systemui")) scheduleRefresh(next);
        if (macros != null && !next.equals(getPackageName())) {
            if (!previous.isEmpty() && !previous.equals(getPackageName())) macros.event("app_exit", previous);
            macros.event("app_enter", next);
        }
        if (next.equals(getPackageName()) || !next.contains(".") || next.equals("com.android.systemui")) return;
        recentApps.remove(next);
        recentApps.addFirst(next);
        if (recentApps.size() > 18) recentApps.removeLast();
    }

    private static boolean isEditorNavigationKey(int code) {
        return PointerOverlay.handles(code) || code == KeyEvent.KEYCODE_TAB || code == KeyEvent.KEYCODE_ESCAPE;
    }

    void captureKeys(java.util.function.Predicate<KeyEvent> capture) {
        keyCapture = capture;
        if (capture != null && recognizer != null) recognizer.reset();
        requestKeyFilterUpdate();
    }

    void execute(ControlConfig.Action action) {
        if (pointer == null) return;
        try {
            switch (action.operation()) {
                case NONE -> { }
                case CURSOR -> { overlays.hidePanel(); pointer.toggle(); }
                case CURSOR_OPEN -> { overlays.hidePanel(); pointer.open(); }
                case CURSOR_CLOSE -> pointer.close();
                case CURSOR_PICK -> {
                    overlays.hidePanel();
                    pointer.pick((x, y) -> {
                        String position = x + ", " + y;
                        var clipboard = getSystemService(android.content.ClipboardManager.class);
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("屏幕坐标", position));
                        notifyUser("已复制坐标：" + position);
                    });
                    notifyUser("移动光标，按确定复制坐标");
                }
                case HOME -> global(GLOBAL_ACTION_HOME);
                case SYSTEM_SETTINGS -> openSystemIntent(android.provider.Settings.ACTION_SETTINGS);
                case SCREENSAVER -> runAdb("cmd dreams start-dreaming", false, false);
                case POWER_OFF -> runAdb("svc power shutdown", false, false);
                case WIFI_TOGGLE -> toggleWifi();
                case BLUETOOTH_TOGGLE -> toggleBluetooth();
                case VOICE_ASSISTANT -> openSystemIntent(Intent.ACTION_ASSIST);
                case INPUT_ASSISTANT -> openSystemIntent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS);
                case BACK -> global(GLOBAL_ACTION_BACK);
                case RECENTS -> global(GLOBAL_ACTION_RECENTS);
                case NOTIFICATIONS -> global(GLOBAL_ACTION_NOTIFICATIONS);
                case QUICK_SETTINGS -> global(GLOBAL_ACTION_QUICK_SETTINGS);
                case POWER_DIALOG -> global(GLOBAL_ACTION_POWER_DIALOG);
                case LAUNCH_APP -> launch(action.value());
                case APP_DOCK -> { pointer.close(); overlays.showAppDock(this::launch); }
                case RECENT_APPS -> showRecent();
                case PREVIOUS_APP -> recentApps.stream().filter(pkg -> !pkg.equals(foreground)).findFirst().ifPresentOrElse(this::launch, () -> notifyUser("没有可切换的应用"));
                case TAP -> {
                    int[] points = ControlConfig.Action.parseCoordinates(action.value(), 2);
                    if (!pointer.tap(points[0], points[1], 55)) notifyUser("系统拒绝点击命令");
                }
                case SWIPE -> {
                    int[] points = ControlConfig.Action.parseCoordinates(action.value(), 4);
                    if (!pointer.gesture(points[0], points[1], points[2], points[3], 320)) notifyUser("系统拒绝滑动命令");
                }
                case VOLUME_UP -> audio().adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
                case VOLUME_DOWN -> audio().adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
                case MUTE -> audio().adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI);
                case MEDIA -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                case MEDIA_PLAY -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY);
                case MEDIA_PAUSE -> mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE);
                case MEDIA_STOP -> mediaKey(KeyEvent.KEYCODE_MEDIA_STOP);
                case MEDIA_NEXT -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT);
                case MEDIA_PREVIOUS -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                case MEDIA_FORWARD -> mediaKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD);
                case MEDIA_REWIND -> mediaKey(KeyEvent.KEYCODE_MEDIA_REWIND);
                case NIGHT -> overlays.toggleShade(false);
                case BLACK_SCREEN -> { pointer.close(); overlays.hidePanel(); overlays.toggleShade(true); }
                case CLOCK -> overlays.toggleClock();
                case SYSTEM_INFO -> overlays.toggleInformation();
                case SLEEP_TIMER -> startTimer(action.value());
                case SCREENSHOT -> screenshot();
                case RUN_MACRO -> macros.run(action.value());
                case ADB -> runAdb(action.value(), false, true);
                case INPUT_KEY, DEFAULT_KEY -> {
                    int code = Integer.parseInt(action.value());
                    if (code < 1 || code > KeyEvent.getMaxKeyCode()) throw new IllegalArgumentException("按键代码无效");
                    syntheticKey(code);
                }
                case HTTP -> runNetwork(() -> CustomActions.http(action.value()));
                case TCP -> runNetwork(() -> CustomActions.tcp(action.value()));
                case DISPLAY_MODES -> showDisplayModes();
                case DISPLAY_RESET -> runAdb("cmd display clear-user-preferred-display-mode 0", false, true);
                case MATCH_FRAME_RATE -> matchDisplayMode(Float.parseFloat(action.value()));
                case MEDIA_PANEL -> showMedia();
                case BLUETOOTH_SETTINGS -> openBluetooth();
                case BLUETOOTH_PANEL -> pairedBluetooth();
                case SCREEN_RECORD -> toggleRecording();
                case WEB_WIDGET -> widget.toggle(action.value());
                case CLOSE_OVERLAYS -> { pointer.close(); overlays.hidePanel(); overlays.hideShade(); widget.stop(); }
                case REMAP_TOGGLE -> {
                    remapping = !remapping;
                    requestKeyFilterUpdate();
                    notifyUser(remapping ? "已开启映射" : "已暂停映射");
                }
                case LOCK_SCREEN -> global(GLOBAL_ACTION_LOCK_SCREEN);
                case SLEEP_NOW -> runAdb("input keyevent 223", false, false);
                case REBOOT -> runAdb("svc power reboot", false, false);
                case STOP_FOREGROUND -> stopApplication(foreground, false);
                case RESTART_FOREGROUND -> stopApplication(foreground, true);
                case STOP_RECENT -> {
                    for (String pkg : List.copyOf(recentApps)) if (eligibleToStop(pkg)) stopApplication(pkg, false);
                }
                case DIALPAD -> showDialpad();
                case AUTO_FRAME_RATE -> autoFrameRate();
                case WEATHER -> toggleWeather();
                case USER_MENU -> showUserMenu(action.value());
                case LAUNCH_SHORTCUT -> launchShortcut(action.value());
                case GAMEPAD_MODE -> {
                    gamepadMode = !gamepadMode;
                    if (!gamepadMode) pointer.close();
                    requestKeyFilterUpdate();
                    notifyUser(gamepadMode ? "手柄光标已开启。Start 切换，A 点击，B 退出" : "已关闭手柄光标");
                }
                case OPEN_INTENT -> {
                    try { CustomActions.openIntent(this, action.value()); }
                    catch (Exception error) { notifyUser("Intent 失败：" + error.getMessage()); }
                }
                case DPAD_PANEL -> {
                    pointer.close();
                    showQuickPanel(action.value());
                }
            }
        } catch (RuntimeException error) { notifyUser(error.getMessage() == null ? "执行失败" : error.getMessage()); }
    }

    private void toggleRecording() {
        if (ScreenRecordingService.recording) stopService(new Intent(this, ScreenRecordingService.class));
        else startActivity(new Intent(this, ScreenCaptureRequest.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void openSystemIntent(String action) {
        try { startActivity(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (ActivityNotFoundException error) { notifyUser("系统没有提供此功能"); }
    }

    private void mediaKey(int code) {
        audio().dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        audio().dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

    private void toggleWifi() {
        var wifi = getApplicationContext().getSystemService(android.net.wifi.WifiManager.class);
        if (wifi == null) { notifyUser("系统没有 Wi-Fi 服务"); return; }
        runAdb(wifi.isWifiEnabled() ? "svc wifi disable" : "svc wifi enable", false, false);
    }

    private void toggleBluetooth() {
        var bluetooth = getSystemService(android.bluetooth.BluetoothManager.class);
        var adapter = bluetooth == null ? null : bluetooth.getAdapter();
        if (adapter == null) { notifyUser("系统没有蓝牙适配器"); return; }
        runAdb(adapter.isEnabled() ? "cmd bluetooth_manager disable" : "cmd bluetooth_manager enable", false, false);
    }
    private void openBluetooth() {
        startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void pairedBluetooth() {
        var manager = getSystemService(android.bluetooth.BluetoothManager.class);
        var adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) { notifyUser("系统没有蓝牙适配器"); return; }
        if (checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notifyUser(getString(R.string.bluetooth_permission_needed, getString(R.string.app_name)));
            return;
        }
        pointer.close();
        List<TvOverlay.MenuItem> items = new ArrayList<>();
        for (var device : adapter.getBondedDevices()) {
            String name = device.getName();
            if (name == null || name.isBlank()) name = device.getAddress();
            String classification = "";
            var type = device.getBluetoothClass();
            if (type != null && type.getMajorDeviceClass() == android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO) classification = " · 音频";
            items.add(new TvOverlay.MenuItem(name + classification, this::openBluetooth));
        }
        items.add(new TvOverlay.MenuItem("打开系统蓝牙设置", this::openBluetooth));
        overlays.showPanel("已配对设备", items);
    }
    private void showDialpad() {
        pointer.close();
        List<TvOverlay.MenuItem> digits = new ArrayList<>();
        for (int digit = 0; digit <= 9; digit++) {
            int key = KeyEvent.KEYCODE_0 + digit;
            digits.add(new TvOverlay.MenuItem(Integer.toString(digit), () -> syntheticKey(key)));
        }
        overlays.showPanel("数字键", digits);
    }

    private boolean eligibleToStop(String pkg) {
        if (pkg.isEmpty() || pkg.equals(getPackageName())) return false;
        try {
            android.content.pm.ApplicationInfo app = getPackageManager().getApplicationInfo(pkg, 0);
            return (app.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { return false; }
    }

    private void stopApplication(String pkg, boolean reopen) {
        if (!eligibleToStop(pkg)) { notifyUser("当前应用不可停止"); return; }
        var preferences = CustomActions.settings(this);
        if (!preferences.getBoolean("adbAllowed", false)) { notifyUser("请先启用本机 ADB 操作"); return; }
        int port = preferences.getInt("adbPort", 5555);
        runAsync(() -> {
            String result = LocalAdb.shell(port, "am force-stop " + pkg, false);
            if (reopen && result.isBlank()) main.post(() -> launch(pkg));
            return result;
        }, false);
    }
    private void showMedia() {
        pointer.close();
        MediaWatcher watcher = MediaWatcher.active;
        android.media.session.MediaController item = watcher == null ? null : watcher.selected();
        if (item == null) {
            notifyUser(watcher == null ? "请先开启媒体通知访问权限" : "当前没有活跃的媒体会话");
            return;
        }
        var transport = item.getTransportControls();
        overlays.showPanel(MediaWatcher.title(item), List.of(new TvOverlay.MenuItem("播放", transport::play),
                new TvOverlay.MenuItem("暂停", transport::pause), new TvOverlay.MenuItem("上一项", transport::skipToPrevious),
                new TvOverlay.MenuItem("下一项", transport::skipToNext), new TvOverlay.MenuItem("快进", transport::fastForward),
                new TvOverlay.MenuItem("快退", transport::rewind)));
    }

    private void showDisplayModes() {
        pointer.close();
        Display display = DisplayModes.primary(this);
        List<TvOverlay.MenuItem> entries = new ArrayList<>();
        for (DisplayModes.Mode mode : DisplayModes.supported(display)) {
            entries.add(new TvOverlay.MenuItem(mode.label(), () -> runAdb(mode.adbPreference(display.getDisplayId()), false, true)));
        }
        entries.add(new TvOverlay.MenuItem("恢复系统显示模式", () -> runAdb("cmd display clear-user-preferred-display-mode " + display.getDisplayId(), false, true)));
        overlays.showPanel("显示模式", entries);
    }

    private void toggleWeather() {
        if (overlays.hasWeather()) { overlays.hideWeather(); return; }
        Weather.City place = Weather.city(this);
        if (!CustomActions.settings(this).getBoolean("networkAllowed", false)) {
            notifyUser("请先启用网络操作，以从天气服务读取数据");
            return;
        }
        overlays.weather(place.name() + " · 正在读取");
        runAsync(() -> {
            String text;
            try { text = Weather.forecast(this, place); }
            catch (Exception error) { text = place.name() + " · 暂无天气"; }
            String message = text;
            main.post(() -> { if (overlays.hasWeather()) overlays.weather(message); });
            return "";
        }, false);
    }

    private void launchShortcut(String value) {
        String[] fields = value.split("/", 2);
        if (fields.length != 2 || fields[1].isBlank()) throw new IllegalArgumentException("格式为 应用包名/快捷方式 ID");
        android.content.pm.LauncherApps launcher = getSystemService(android.content.pm.LauncherApps.class);
        if (!launcher.hasShortcutHostPermission()) throw new IllegalStateException("当前系统未提供快捷方式宿主权限");
        launcher.startShortcut(fields[0], fields[1], null, null, android.os.Process.myUserHandle());
    }
    private void scheduleRefresh(String pkg) {
        if (applyRefresh != null) main.removeCallbacks(applyRefresh);
        if (!CustomActions.settings(this).getBoolean("adbAllowed", false)) return;
        RefreshProfiles.Rule rule = refreshProfiles.rule(pkg);
        if (rule == null && managedDisplayApp.isBlank()) return;
        applyRefresh = () -> {
            applyRefresh = null;
            if (!pkg.equals(foreground)) return;
            if (rule == null) {
                if (refreshProfiles.restore()) runAdb("cmd display clear-user-preferred-display-mode 0", false, false);
                managedDisplayApp = "";
            } else {
                managedDisplayApp = pkg;
                if (rule.detect()) autoFrameRate();
                else matchDisplayMode(rule.fps());
            }
        };
        main.postDelayed(applyRefresh, refreshProfiles.delay());
    }
    private void autoFrameRate() {
        String app = foreground;
        if (app.isBlank() || app.equals(getPackageName())) {
            notifyUser("请在播放应用中通过遥控映射启动帧率检测");
            return;
        }
        var settings = CustomActions.settings(this);
        if (!settings.getBoolean("adbAllowed", false)) { notifyUser("请先启用本机 ADB 操作"); return; }
        int port = settings.getInt("adbPort", 5555);
        runAsync(() -> {
            String surfaceList = LocalAdb.shell(port, "dumpsys SurfaceFlinger --list", false);
            List<String> surfaces = surfaceList.lines().filter(line -> line.contains(app) &&
                    (line.contains("SurfaceView") || line.contains("TextureView"))).limit(8).collect(java.util.stream.Collectors.toList());
            float fps = Float.NaN;
            for (String layer : surfaces) {
                fps = FrameSampling.framesPerSecond(LocalAdb.shell(port, "dumpsys SurfaceFlinger --latency " + FrameSampling.quoted(layer), false));
                if (Float.isFinite(fps)) break;
            }
            if (!Float.isFinite(fps)) throw new IllegalStateException("找不到可测量的播放图层");
            float measured = fps;
            main.post(() -> { if (app.equals(foreground)) matchDisplayMode(measured); });
            return "检测到 " + fps + " fps";
        }, true);
    }
    private void matchDisplayMode(float fps) {
        Display display = DisplayModes.primary(this);
        Display.Mode currentMode = display.getMode();
        DisplayModes.Mode candidate = DisplayModes.choose(DisplayModes.supported(display), fps, currentMode.getPhysicalWidth(), currentMode.getPhysicalHeight(), refreshProfiles.changeResolution());
        if (candidate == null) { notifyUser("当前分辨率没有匹配的刷新率"); return; }
        runAdb(candidate.adbPreference(display.getDisplayId()), false, true);
    }
    private void syntheticKey(int code) {
        var settings = CustomActions.settings(this);
        if (!settings.getBoolean("adbAllowed", false)) { notifyUser("模拟按键需要先启用本机 ADB"); return; }
        if (!syntheticKeys.add(code)) return;
        int port = settings.getInt("adbPort", 5555);
        runAsync(() -> {
            try { return LocalAdb.shell(port, "input keyevent " + code, false); }
            finally { main.postDelayed(() -> syntheticKeys.remove(code), 150); }
        }, false);
    }

    void pairAdb() { runAdb("id", true, true); }

    private void runAdb(String command, boolean pair, boolean display) {
        var settings = CustomActions.settings(this);
        if (!settings.getBoolean("adbAllowed", false)) { notifyUser("请先启用本机 ADB 操作"); return; }
        int port = settings.getInt("adbPort", 5555);
        runAsync(() -> LocalAdb.shell(port, command, pair), display);
    }

    private boolean logPollPending;
    private volatile String lastLogTimestamp;

    private void pollLogs() {
        var preferences = CustomActions.settings(this);
        if (logPollPending || !macros.containsTrigger("log") || !preferences.getBoolean("adbAllowed", false)
                || !preferences.getBoolean("logAllowed", false)) {
            return;
        }
        logPollPending = true;
        int port = preferences.getInt("adbPort", 5555);
        commands.execute(() -> {
            try {
                String lastSeen = lastLogTimestamp;
                String command = "logcat -d -t 250 -v epoch";
                String raw = LocalAdb.shell(port, command, false);
                List<String> interested = raw.lines().filter(line -> line.matches("^\\d{9,12}\\.\\d{3,9}\\s.*"))
                        .collect(java.util.stream.Collectors.toList());
                if (interested.isEmpty()) return;
                String last = interested.get(interested.size() - 1).split("\\s", 2)[0];
                lastLogTimestamp = last;
                if (lastSeen == null) return;
                List<String> newer = interested.stream().filter(line -> line.split("\\s", 2)[0].compareTo(lastSeen) > 0)
                        .collect(java.util.stream.Collectors.toList());
                main.post(() -> {
                    if (current != this || !preferences.getBoolean("logAllowed", false)) return;
                    for (String line : newer) macros.event("log", line);
                });
            } catch (Exception error) {
                android.util.Log.w("RemoteInputService", "Cannot read Android log", error);
            } finally { main.post(() -> logPollPending = false); }
        });
    }
    private String macroValue(String key) {
        return switch (key) {
            case "app.package" -> foreground;
            case "app.previous" -> recentApps.stream().filter(pkg -> !pkg.equals(foreground)).findFirst().orElse("");
            case "system.android" -> android.os.Build.VERSION.RELEASE;
            case "system.model" -> android.os.Build.MODEL;
            case "system.volume" -> Integer.toString(audio().getStreamVolume(AudioManager.STREAM_MUSIC));
            case "system.muted" -> Boolean.toString(audio().isStreamMute(AudioManager.STREAM_MUSIC));
            case "display.width" -> Integer.toString(DisplayModes.primary(this).getMode().getPhysicalWidth());
            case "display.height" -> Integer.toString(DisplayModes.primary(this).getMode().getPhysicalHeight());
            case "display.refresh" -> Float.toString(DisplayModes.primary(this).getMode().getRefreshRate());
            case "cursor.enabled" -> Boolean.toString(pointer.visible());
            case "remapping.enabled" -> Boolean.toString(remapping);
            case "recording.enabled" -> Boolean.toString(ScreenRecordingService.recording);
            case "adb.enabled" -> Boolean.toString(CustomActions.settings(this).getBoolean("adbAllowed", false));
            case "media.title" -> {
                MediaWatcher watcher = MediaWatcher.active;
                var controller = watcher == null ? null : watcher.selected();
                yield controller == null ? "" : MediaWatcher.title(controller);
            }
            default -> null;
        };
    }
    private void macroResult(String type, String input, java.util.function.Consumer<String> success, java.util.function.Consumer<Exception> failure) {
        var preferences = CustomActions.settings(this);
        commands.execute(() -> {
            try {
                String result = switch (type) {
                    case "ADB" -> {
                        if (!preferences.getBoolean("adbAllowed", false)) throw new IllegalStateException("请先开启本机 ADB");
                        yield LocalAdb.shell(preferences.getInt("adbPort", 5555), input, false);
                    }
                    case "HTTP", "TCP" -> {
                        if (!preferences.getBoolean("networkAllowed", false)) throw new IllegalStateException("请先开启网络操作");
                        yield type.equals("HTTP") ? CustomActions.http(input) : CustomActions.tcp(input);
                    }
                    case "CALC" -> Arithmetic.evaluate(input);
                    default -> throw new IllegalArgumentException("不能读取这个动作的结果");
                };
                success.accept(result);
            } catch (Exception error) { failure.accept(error); }
        });
    }
    private void runNetwork(Task task) {
        if (!CustomActions.settings(this).getBoolean("networkAllowed", false)) { notifyUser("请先启用 HTTP / TCP 操作"); return; }
        runAsync(task, true);
    }

    private void runAsync(Task task, boolean display) {
        commands.execute(() -> {
            try {
                String response = task.run().strip();
                if (display) main.post(() -> notifyUser(response.isEmpty() ? "操作已完成" : response.substring(0, Math.min(220, response.length()))));
            } catch (Exception error) { main.post(() -> notifyUser("操作失败：" + error.getMessage())); }
        });
    }

    private interface Task { String run() throws Exception; }
    private void showUserMenu(String id) {
        try {
            UserMenus.Menu menu = UserMenus.from(this).get(id);
            if (menu == null) { notifyUser("找不到菜单：" + id); return; }
            pointer.close();
            List<TvOverlay.MenuItem> items = new ArrayList<>();
            for (UserMenus.Entry option : menu.items()) items.add(new TvOverlay.MenuItem(option.title(), () -> execute(option.action())));
            if (menu.directional()) overlays.showDirectional(menu.title(), items);
            else overlays.showPanel(menu.title(), items);
        } catch (Exception error) { notifyUser("菜单无法打开：" + error.getMessage()); }
    }
    private void showQuickPanel(String value) {
        List<TvOverlay.MenuItem> items = new ArrayList<>();
        if (!value.isBlank()) {
            for (String item : value.split("\\R", 5)) {
                if (item.isBlank()) continue;
                String[] parts = item.split("=", 2);
                String[] actionParts = parts.length == 2 ? parts[1].split(":", 2) : parts[0].split(":", 2);
                ControlConfig.Operation operation = ControlConfig.Operation.valueOf(actionParts[0].trim());
                if (operation == ControlConfig.Operation.DPAD_PANEL || operation == ControlConfig.Operation.NONE) continue;
                ControlConfig.Action action = new ControlConfig.Action(operation, actionParts.length == 2 ? actionParts[1] : "");
                items.add(new TvOverlay.MenuItem(parts.length == 2 ? parts[0].trim() : operation.label, () -> execute(action)));
            }
        } else {
            items.add(new TvOverlay.MenuItem("鼠标", () -> execute(new ControlConfig.Action(ControlConfig.Operation.CURSOR, ""))));
            items.add(new TvOverlay.MenuItem("应用栏", () -> execute(new ControlConfig.Action(ControlConfig.Operation.APP_DOCK, ""))));
            items.add(new TvOverlay.MenuItem("返回主页", () -> global(GLOBAL_ACTION_HOME)));
            items.add(new TvOverlay.MenuItem("播放 / 暂停", () -> execute(new ControlConfig.Action(ControlConfig.Operation.MEDIA, ""))));
            items.add(new TvOverlay.MenuItem("关屏遮罩", () -> execute(new ControlConfig.Action(ControlConfig.Operation.BLACK_SCREEN, ""))));
        }
        overlays.showDirectional("快捷操作", items);
    }

    private void showRecent() {
        pointer.close();
        List<TvOverlay.MenuItem> entries = new ArrayList<>();
        for (String pkg : recentApps) {
            try {
                CharSequence name = getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0));
                entries.add(new TvOverlay.MenuItem(name.toString(), () -> launch(pkg)));
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        }
        overlays.showPanel("最近用过的应用", entries);
    }

    private void startTimer(String value) {
        if (timer != null) {
            main.removeCallbacks(timer);
            timer = null;
            notifyUser("已取消休眠提醒");
            return;
        }
        int minutes = value.isBlank() ? 30 : Integer.parseInt(value);
        timer = () -> {
            timer = null;
            notifyUser("休眠时间已到");
            if (CustomActions.settings(this).getBoolean("adbAllowed", false)) runAdb("input keyevent 223", false, false);
            else global(GLOBAL_ACTION_LOCK_SCREEN);
        };
        main.postDelayed(timer, minutes * 60000L);
        notifyUser("将在 " + minutes + " 分钟后休眠");
    }

    private void screenshot() {
        takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
            @Override public void onFailure(int errorCode) { notifyUser("系统拒绝截图（" + errorCode + "）"); }
            @Override public void onSuccess(ScreenshotResult result) {
                var buffer = result.getHardwareBuffer();
                Bitmap bitmap;
                try {
                    Bitmap hardware = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                    if (hardware == null) { notifyUser("无法读取截图"); return; }
                    bitmap = hardware.copy(Bitmap.Config.ARGB_8888, false);
                    hardware.recycle();
                } finally { buffer.close(); }
                files.execute(() -> {
                    String name = "screen-" + System.currentTimeMillis() + ".png";
                    File destination = new File(getFilesDir(), name);
                    try (FileOutputStream output = new FileOutputStream(destination)) {
                        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new java.io.IOException("PNG");
                        main.post(() -> notifyUser("截图已保存到应用文件：" + name));
                    } catch (Exception error) { main.post(() -> notifyUser("截图保存失败")); }
                    finally { bitmap.recycle(); }
                });
            }
        });
    }

    private AudioManager audio() { return getSystemService(AudioManager.class); }

    private void launch(String pkg) {
        Intent intent = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        if (intent == null) intent = getPackageManager().getLaunchIntentForPackage(pkg);
        if (intent == null) { notifyUser("找不到可启动的应用：" + pkg); return; }
        try { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (ActivityNotFoundException error) { notifyUser("应用无法启动：" + pkg); }
    }

    private void global(int action) { if (!performGlobalAction(action)) notifyUser("当前系统没有提供此操作"); }
    private void notifyUser(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }

    @Override public void onInterrupt() { if (pointer != null) pointer.close(); }

    @Override public void onDestroy() {
        connected = false;
        if (current == this) current = null;
        if (store != null) store.unregister(this);
        if (recognizer != null) recognizer.reset();
        if (pointer != null) pointer.close();
        if (overlays != null) overlays.destroy();
        if (widget != null) widget.stop();
        MediaWatcher.playback = null;
        if (macros != null) macros.stop();
        if (systemEvents != null) unregisterReceiver(systemEvents);
        main.removeCallbacksAndMessages(null);
        files.shutdown();
        commands.shutdownNow();
        super.onDestroy();
    }
}





















