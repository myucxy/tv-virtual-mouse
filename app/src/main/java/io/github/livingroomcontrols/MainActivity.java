package io.github.livingroomcontrols;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;

public final class MainActivity extends Activity {
    private static final int EXPORT = 10;
    private static final int IMPORT = 11;
    private static final int WIDGET_IMPORT = 12;
    private static final int BACKUP_LIMIT = 700 * 1024;
    private static final int INK = 0xFFF1F6FA;
    private static final int SECONDARY = 0xFFA7BACB;
    private static final int SURFACE = 0xFF182638;
    private static final int FOCUS = 0xFF79E2C0;
    private ConfigStore store;
    private UpdateController updates;
    private LinearLayout page;
    private Button first;
    private TextView indicator;
    private Button captureButton;
    private boolean capturing;
    private int key = -1;
    private int scan;
    private int tab;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = new ConfigStore(this);
        updates = new UpdateController(this, state);
        render(0);
    }

    private static boolean inForeground;

    static boolean isInForeground() { return inForeground; }

    @Override protected void onResume() {
        super.onResume();
        inForeground = true;
        updateStatus();
        updates.resume();
    }

    @Override protected void onPause() {
        finishCapture();
        inForeground = false;
        updates.pause();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        updates.save(state);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && updates != null) updates.autoCheck();
    }

    private void render(int section) {
        tab = section;
        LinearLayout shell = new LinearLayout(this);
        shell.setPadding(dp(37), dp(24), dp(37), dp(24));
        shell.setBackgroundColor(0xFF101722);
        shell.setOrientation(LinearLayout.VERTICAL);
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(getString(R.string.app_name), 31, INK, true);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(54), 1));
        indicator = text("", 15, FOCUS, false);
        indicator.setPadding(dp(13), dp(8), dp(13), dp(8));
        indicator.setBackground(shape(SURFACE, 20, 0));
        header.addView(indicator);
        shell.addView(header, -1, -2);
        LinearLayout layout = new LinearLayout(this);
        shell.addView(layout, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout navigation = new LinearLayout(this);
        navigation.setOrientation(LinearLayout.VERTICAL);
        navigation.setPadding(0, dp(19), dp(16), 0);
        layout.addView(navigation, dp(176), -1);
        String[] tabs = {"遥控映射", "试用工具", "自动化", "设置和备份"};
        for (int index = 0; index < tabs.length; index++) {
            final int target = index;
            Button item = button(tabs[index], () -> render(target));
            item.setSelected(index == tab);
            navigation.addView(item, row(dp(46), 7));
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setFillViewport(true);
        scroll.setPadding(dp(13), dp(19), dp(12), dp(10));
        layout.addView(scroll, new LinearLayout.LayoutParams(0, -1, 1));
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(page, -1, -2);
        first = null;
        switch (section) {
            case 0 -> mappings();
            case 1 -> tools();
            case 2 -> macros();
            default -> settings();
        }
        setContentView(shell);
        updateStatus();
        if (first != null) {
            Button entry = first;
            entry.setFocusableInTouchMode(true);
            if (!entry.requestFocus()) entry.post(entry::requestFocus);
        }
    }

    private void mappings() {
        heading("遥控映射", "为遥控器按键设置单击、双击和长按。也可以把规则限定在某个应用内。");
        addButton("添加按键", () -> editBinding(null));
        for (ControlConfig.Binding binding : store.load().bindings()) {
            String title = keyName(binding.keyCode(), binding.scanCode());
            String summary = summary(binding.single(), "单击") + summary(binding.doublePress(), "双击") + summary(binding.longPress(), "长按");
            String scope = binding.foreground().isEmpty() ? "全部应用" : binding.foreground();
            addButton(title + "   ·   " + scope + "\n" + summary.trim(), () -> editBinding(binding));
        }
        if (store.load().bindings().isEmpty()) addNote("暂无映射。可以先把常用键的长按设置为「切换鼠标」。");
    }

    private void tools() {
        heading("试用工具", "启用输入服务后，可以在这里试用鼠标与系统操作。");
        addButton("打开无障碍设置", () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        addTool("试用鼠标", ControlConfig.Operation.CURSOR, "");
        addTool("读取光标坐标", ControlConfig.Operation.CURSOR_PICK, "");
        addTool("应用栏", ControlConfig.Operation.APP_DOCK, "");
        addTool("快捷操作", ControlConfig.Operation.DPAD_PANEL, "");
        addTool("最近应用", ControlConfig.Operation.RECENT_APPS, "");
        addTool("时钟", ControlConfig.Operation.CLOCK, "");
        addTool("天气", ControlConfig.Operation.WEATHER, "");
        addTool("系统信息", ControlConfig.Operation.SYSTEM_INFO, "");
        addTool("夜间遮罩", ControlConfig.Operation.NIGHT, "");
        addTool("全黑遮罩（返回键关闭）", ControlConfig.Operation.BLACK_SCREEN, "");
        addTool("截图", ControlConfig.Operation.SCREENSHOT, "");
        addTool("开始或停止录屏", ControlConfig.Operation.SCREEN_RECORD, "");
        addTool("媒体面板", ControlConfig.Operation.MEDIA_PANEL, "");
        addTool("蓝牙设备", ControlConfig.Operation.BLUETOOTH_PANEL, "");
        addTool("显示模式", ControlConfig.Operation.DISPLAY_MODES, "");
        addTool("游戏手柄光标", ControlConfig.Operation.GAMEPAD_MODE, "");
        addButton("导入网页小组件 ZIP", () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), WIDGET_IMPORT));
        for (String id : WebWidget.installed(this)) {
            String caption = id.substring(0, 8);
            addTool("切换网页小组件 " + caption, ControlConfig.Operation.WEB_WIDGET, id);
            addButton("删除小组件 " + caption, () -> new AlertDialog.Builder(this).setTitle("删除这个小组件？")
                    .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) -> {
                        try { WebWidget.delete(this, id); render(1); }
                        catch (Exception error) { message(error); }
                    }).show());
        }
        addTool("30 分钟休眠提醒", ControlConfig.Operation.SLEEP_TIMER, "30");
    }

    private void macros() {
        heading("自动化", "编排宏与菜单，用按键或系统事件启动。");
        addButton("编辑自定义菜单", this::editMenus);
        addButton("编辑宏配置", () -> {
            var preferences = MacroRunner.preferences(this);
            EditText source = field("宏配置 JSON", preferences.getString("document", MacroProgram.EMPTY));
            source.setTypeface(Typeface.MONOSPACE);
            source.setMinLines(12);
            AlertDialog dialog = new AlertDialog.Builder(this).setTitle("编辑宏配置").setView(source)
                    .setNeutralButton("填入示例", null).setNegativeButton("取消", null).setPositiveButton("保存", null).create();
            dialog.setOnShowListener(window -> {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> source.setText(
                        "{\"macros\":[{\"id\":\"clock\",\"label\":\"显示时钟\",\"steps\":[{\"kind\":\"action\",\"operation\":\"CLOCK\"}]}],\"globals\":{}}"));
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                    try {
                        String data = source.getText().toString();
                        if (data.length() > 65536) throw new IllegalArgumentException("宏配置过大");
                        MacroProgram.parse(data);
                        if (!preferences.edit().putString("document", data).commit()) throw new IllegalStateException("保存失败");
                        if (RemoteInputService.current != null) RemoteInputService.current.reloadMacros();
                        dialog.dismiss();
                        render(2);
                    } catch (Exception error) { message(error); }
                });
            });
            dialog.show();
        });
        try {
            for (UserMenus.Menu menu : UserMenus.from(this).all()) {
                addTool("打开「" + menu.title() + "」", ControlConfig.Operation.USER_MENU, menu.id());
            }
            String document = MacroRunner.preferences(this).getString("document", MacroProgram.EMPTY);
            for (MacroProgram.Macro macro : MacroProgram.parse(document).all()) {
                addTool("运行「" + macro.label() + "」", ControlConfig.Operation.RUN_MACRO, macro.id());
            }
        } catch (Exception error) { addNote("宏配置无法读取"); }
    }

    private void editMenus() {
        var preferences = UserMenus.preferences(this);
        EditText source = field("自定义菜单 JSON", preferences.getString("document", UserMenus.EMPTY));
        source.setTypeface(Typeface.MONOSPACE);
        source.setMinLines(10);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("编辑自定义菜单").setView(source)
                .setNeutralButton("填入示例", null).setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> source.setText("""
                    {"menus":[{"id":"quick","title":"我的快捷菜单","directional":true,
                    "items":[{"title":"显示时钟","action":{"type":"CLOCK"}},
                    {"title":"应用栏","action":{"type":"APP_DOCK"}},
                    {"title":"鼠标","action":{"type":"CURSOR"}}]}]}
                    """));
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                try {
                    String data = source.getText().toString();
                    if (data.length() > 65536) throw new IllegalArgumentException("菜单配置过大");
                    UserMenus.parse(data);
                    if (!preferences.edit().putString("document", data).commit()) throw new IllegalStateException("保存失败");
                    dialog.dismiss();
                    render(2);
                } catch (Exception error) { message(error); }
            });
        });
        dialog.show();
    }
    private void settings() {
        heading("设置和备份", "鼠标速度、按键时序、监听范围和配置备份。");
        addButton("开机和唤醒恢复", this::configureInputRecovery);
        addButton("编辑输入设置", this::editSettings);
        addButton("按键监听范围", this::editKeyScope);
        addButton("光标外观与滚动", this::pointerAppearance);
        addButton("鼠标点击方式", this::choosePointerClickMode);
        addButton("应用更新 · " + BuildConfig.VERSION_NAME, updates::showSettings);
        addButton("应用锁", this::configureLock);
        addButton("设置天气地点", this::configureWeather);
        addButton("按应用匹配刷新率", this::editRefreshProfiles);
        addButton("允许蓝牙连接触发器", () -> requestPermissions(new String[]{android.Manifest.permission.BLUETOOTH_CONNECT}, 19));
        addButton("开启媒体通知访问", () -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        addButton("本机 ADB 和网络操作", this::customPermissions);
        addButton("导出配置", () -> startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "living-room-controls.json"), EXPORT));
        addButton("恢复配置", () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT));
        addNote("备份包括映射、宏、菜单、显示规则和光标设置。恢复前会显示确认。");
    }

    private void configureInputRecovery() {
        LinearLayout form = form();
        CheckBox enabled = new CheckBox(this);
        enabled.setText("开机和唤醒后恢复输入服务");
        enabled.setChecked(InputRecovery.enabled(this));
        form.addView(enabled);
        CheckBox restoreAdb = new CheckBox(this);
        restoreAdb.setText("开机和唤醒后恢复 ADB 调试");
        restoreAdb.setChecked(InputRecovery.adbRecoveryEnabled(this));
        form.addView(restoreAdb);
        form.addView(text(InputRecovery.canWrite(this) ? "恢复系统设置：已授权" : "恢复系统设置：等待 ADB 授权", 15, SECONDARY, false));
        form.addView(text(InputRecovery.wakeAccess(this) ? "唤醒恢复入口：已授权" : "唤醒恢复入口：需要通知访问授权", 15, SECONDARY, false));
        new AlertDialog.Builder(this).setTitle("开机和唤醒恢复").setView(wrap(form))
                .setPositiveButton("保存", (dialog, which) -> InputRecovery.save(this, enabled.isChecked(), restoreAdb.isChecked()))
                .setNeutralButton("通知访问设置", (dialog, which) -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)))
                .setNegativeButton("取消", null).show();
    }
    private void choosePointerClickMode() {
        var preferences = CustomActions.settings(this);
        var modes = PointerOverlay.ClickMode.values();
        String[] labels = Arrays.stream(modes).map(mode -> mode.label).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("鼠标点击方式")
                .setSingleChoiceItems(labels, PointerOverlay.ClickMode.load(preferences).ordinal(), (dialog, which) -> {
                    preferences.edit().putString("pointerClickMode", modes[which].name()).apply();
                    dialog.dismiss();
                }).setNegativeButton("取消", null).show();
    }
    private void pointerAppearance() {
        var saved = PointerOverlay.Appearance.load(this);
        LinearLayout form = form();
        EditText size = labeledField(form, "光标大小（dp）", Integer.toString(saved.size()), true);
        EditText color = labeledField(form, "颜色，例如 #79E2C0", String.format(java.util.Locale.ROOT, "#%06X", saved.color() & 0xffffff), false);
        CheckBox arrow = new CheckBox(this);
        arrow.setText("显示箭头形光标");
        arrow.setChecked(saved.arrow());
        form.addView(arrow);
        CheckBox wrap = new CheckBox(this);
        wrap.setText("从屏幕边缘移到另一侧");
        wrap.setChecked(saved.wrap());
        form.addView(wrap);
        CheckBox reverse = new CheckBox(this);
        reverse.setText("反转滚动方向");
        reverse.setChecked(saved.reverseScroll());
        form.addView(reverse);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("光标外观与滚动").setView(wrap(form))
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                int pixels = Integer.parseInt(size.getText().toString());
                if (pixels < 4 || pixels > 45) throw new IllegalArgumentException("光标大小应为 4–45 dp");
                int colorValue = android.graphics.Color.parseColor(color.getText().toString().strip());
                new PointerOverlay.Appearance(pixels, colorValue, arrow.isChecked(), wrap.isChecked(), reverse.isChecked()).save(this);
                dialog.dismiss();
            } catch (Exception error) { message(error); }
        }));
        dialog.show();
    }
    private void editRefreshProfiles() {
        RefreshProfiles profiles = new RefreshProfiles(this);
        LinearLayout form = form();
        EditText rules = labeledField(form, "规则 JSON，例如 {\"com.example.player\":23.976}", profiles.source(), false);
        EditText delay = labeledField(form, "切到应用后等待（秒）", String.valueOf(profiles.delay() / 1000), true);
        CheckBox reset = new CheckBox(this);
        reset.setText("离开应用后恢复系统显示模式");
        reset.setChecked(profiles.restore());
        form.addView(reset);
        CheckBox resolution = new CheckBox(this);
        resolution.setText("允许按规则改变分辨率");
        resolution.setChecked(profiles.changeResolution());
        form.addView(resolution);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("显示规则")
                .setMessage("每个应用可填写固定帧率或 auto。需要先授权本机 ADB。")
                .setView(wrap(form)).setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                profiles.save(rules.getText().toString(), Integer.parseInt(delay.getText().toString()), reset.isChecked(), resolution.isChecked());
                dialog.dismiss();
            } catch (Exception error) { message(error); }
        }));
        dialog.show();
    }
    private void configureWeather() {
        LinearLayout form = form();
        Weather.City saved = null;
        try { saved = Weather.city(this); }
        catch (IllegalArgumentException ignored) {}
        EditText name = labeledField(form, "地点名称", saved == null ? "" : saved.name(), false);
        EditText latitude = labeledField(form, "纬度", saved == null ? "" : String.valueOf(saved.latitude()), false);
        EditText longitude = labeledField(form, "经度", saved == null ? "" : String.valueOf(saved.longitude()), false);
        latitude.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        longitude.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("天气地点").setView(wrap(form))
                .setMessage("将按你填写的经纬度获取 Open-Meteo 天气。")
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                Weather.save(this, new Weather.City(name.getText().toString().strip(), Double.parseDouble(latitude.getText().toString()),
                        Double.parseDouble(longitude.getText().toString())));
                dialog.dismiss();
            } catch (Exception error) { message(error); }
        }));
        dialog.show();
    }
    private void configureLock() {
        LinearLayout form = form();
        EditText currentPin = labeledField(form, "当前密码", "", true);
        currentPin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        EditText newPin = labeledField(form, "新密码（空白保留原密码）", "", true);
        newPin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        EditText packages = labeledField(form, "加锁应用包名，每行一个", String.join("\n", AppLock.apps(this)), false);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("应用锁").setView(wrap(form))
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                java.util.Set<String> names = Arrays.stream(packages.getText().toString().split("\\R")).map(String::strip)
                        .filter(value -> !value.isEmpty()).collect(java.util.stream.Collectors.toSet());
                for (String pkg : names) if (!pkg.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+") || pkg.equals(getPackageName())
                        || pkg.equals("com.android.settings") || pkg.equals("com.android.tv.settings") || pkg.endsWith(".launcher")
                        || pkg.endsWith(".tvhome")) throw new IllegalArgumentException("无法锁定此应用：" + pkg);
                AppLock.save(this, currentPin.getText().toString(), newPin.getText().toString(), names);
                if (RemoteInputService.current != null) RemoteInputService.current.reloadLocks();
                dialog.dismiss();
            } catch (Exception error) { message(error); }
        }));
        dialog.show();
    }
    private void customPermissions() {
        var preferences = CustomActions.settings(this);
        LinearLayout form = form();
        CheckBox allowAdb = new CheckBox(this);
        allowAdb.setText("允许连接本机 ADB 并执行已配置的命令");
        allowAdb.setChecked(preferences.getBoolean("adbAllowed", false));
        form.addView(allowAdb);
        EditText port = labeledField(form, "本机 ADB 端口", String.valueOf(preferences.getInt("adbPort", 5555)), true);
        CheckBox allowNet = new CheckBox(this);
        allowNet.setText("允许已配置的 HTTP 和 TCP 操作");
        allowNet.setChecked(preferences.getBoolean("networkAllowed", false));
        form.addView(allowNet);
        CheckBox allowLog = new CheckBox(this);
        allowLog.setText("允许宏匹配本机 Android 日志");
        allowLog.setChecked(preferences.getBoolean("logAllowed", false));
        form.addView(allowLog);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("自定义操作").setView(wrap(form))
                .setNegativeButton("取消", null).setNeutralButton("保存并配对 ADB", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(ignored -> {
            View.OnClickListener save = view -> {
                try {
                    int tcpPort = Integer.parseInt(port.getText().toString());
                    if (tcpPort < 1 || tcpPort > 65535) throw new IllegalArgumentException("ADB 端口应在 1–65535 内");
                    if (view == dialog.getButton(AlertDialog.BUTTON_NEUTRAL) && !allowAdb.isChecked()) throw new IllegalArgumentException("请勾选允许本机 ADB");
                    if (!preferences.edit().putBoolean("adbAllowed", allowAdb.isChecked())
                            .putBoolean("networkAllowed", allowNet.isChecked()).putBoolean("logAllowed", allowAdb.isChecked() && allowLog.isChecked())
                            .putInt("adbPort", tcpPort).commit()) {
                        throw new IllegalStateException("保存失败");
                    }
                    dialog.dismiss();
                    if (view == dialog.getButton(AlertDialog.BUTTON_NEUTRAL)) {
                        if (RemoteInputService.current != null) RemoteInputService.current.pairAdb();
                        else message(new IllegalStateException("请先启用输入服务"));
                    }
                } catch (Exception error) { message(error); }
            };
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(save);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(save);
        });
        dialog.show();
    }
    private void editBinding(ControlConfig.Binding existing) {
        key = existing == null ? -1 : existing.keyCode();
        scan = existing == null ? 0 : existing.scanCode();
        LinearLayout form = form();
        Button capture = button(key < 0 ? "录入遥控器按键" : keyName(key, scan), () -> {
            capturing = true;
            captureButton.setText("按一下你要映射的键");
            if (RemoteInputService.current != null) RemoteInputService.current.captureKeys(this::captureKey);
        });
        captureButton = capture;
        form.addView(capture, row(dp(48), 5));
        CheckBox exact = new CheckBox(this);
        exact.setText("区分扫描码");
        exact.setChecked(scan > 0);
        form.addView(exact, -1, -2);
        EditText pkg = field("应用包名，留空表示全部应用", existing == null ? "" : existing.foreground());
        form.addView(pkg, row(-2, 7));
        ActionEditor single = new ActionEditor(form, "单击", existing == null ? ControlConfig.Action.NONE : existing.single());
        ActionEditor doubled = new ActionEditor(form, "双击", existing == null ? ControlConfig.Action.NONE : existing.doublePress());
        ActionEditor held = new ActionEditor(form, "长按", existing == null ? ControlConfig.Action.NONE : existing.longPress());
        AlertDialog.Builder builder = new AlertDialog.Builder(this).setTitle(existing == null ? "添加按键映射" : "编辑按键映射")
                .setView(wrap(form)).setNegativeButton("取消", null).setPositiveButton("保存", null);
        if (existing != null) builder.setNeutralButton("移除", (dialog, which) -> save(store.load().remove(existing.id())));
        AlertDialog dialog = builder.create();
        dialog.setOnKeyListener((window, code, event) -> captureKey(event));
        dialog.setOnDismissListener(window -> finishCapture());
        dialog.setOnShowListener(window -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                if (key < 0 || key == KeyEvent.KEYCODE_POWER || key == KeyEvent.KEYCODE_HOME) {
                    throw new IllegalArgumentException("请选择可映射的按键。电源和主页键由系统处理。");
                }
                var item = new ControlConfig.Binding(existing == null ? null : existing.id(), key, exact.isChecked() ? scan : 0,
                        pkg.getText().toString(), single.value(), doubled.value(), held.value());
                store.save(store.load().save(item));
                dialog.dismiss();
                render(0);
            } catch (Exception error) { message(error); }
        }));
        dialog.show();
    }

    private boolean captureKey(KeyEvent event) {
        if (!capturing) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            key = event.getKeyCode();
            scan = event.getScanCode();
            captureButton.setText(keyName(key, scan));
        }
        if (event.getAction() == KeyEvent.ACTION_UP) finishCapture();
        return true;
    }

    private void finishCapture() {
        if (!capturing) return;
        capturing = false;
        if (RemoteInputService.current != null) RemoteInputService.current.captureKeys(null);
    }

    private void editSettings() {
        ControlConfig config = store.load();
        LinearLayout form = form();
        EditText speed = labeledField(form, "鼠标速度（每次按键移动像素）", String.valueOf(config.pointerSpeed), true);
        EditText doubleMs = labeledField(form, "双击间隔（毫秒）", String.valueOf(config.doublePressMs), true);
        EditText longMs = labeledField(form, "长按时长（毫秒）", String.valueOf(config.longPressMs), true);
        AlertDialog box = new AlertDialog.Builder(this).setTitle("输入设置").setView(wrap(form))
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        box.setOnShowListener(window -> box.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                store.save(store.load().withSettings(Integer.parseInt(speed.getText().toString()),
                        Integer.parseInt(doubleMs.getText().toString()), Integer.parseInt(longMs.getText().toString())));
                box.dismiss();
            } catch (Exception error) { message(error); }
        }));
        box.show();
    }

    private void editKeyScope() {
        ControlConfig config = store.load();
        LinearLayout form = form();
        Spinner mode = new Spinner(this, Spinner.MODE_DIALOG);
        ArrayAdapter<String> options = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"所有应用", "黑名单 · 在所选应用中暂停", "白名单 · 仅在所选应用中启用", "仅在打开鼠标或工具时监听"});
        mode.setAdapter(options);
        mode.setSelection(config.keyScope.ordinal());
        form.addView(mode, row(dp(48), 6));
        var apps = scopeApps();
        var blacklist = new java.util.LinkedHashSet<>(config.excludedPackages());
        var whitelist = new java.util.LinkedHashSet<>(config.allowedPackages());
        TextView summary = text("", 15, SECONDARY, false);
        form.addView(summary, row(-2, 6));
        Button choose = button("选择应用", () -> {
            var scope = ControlConfig.KeyScope.values()[mode.getSelectedItemPosition()];
            var selected = scope == ControlConfig.KeyScope.WHITELIST ? whitelist : blacklist;
            chooseScopeApps(apps, selected, () -> showScopeSummary(summary, apps, selected));
        });
        form.addView(choose, row(dp(46), 6));
        mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                var scope = ControlConfig.KeyScope.values()[position];
                boolean hasList = scope == ControlConfig.KeyScope.BLACKLIST || scope == ControlConfig.KeyScope.WHITELIST;
                choose.setVisibility(hasList ? View.VISIBLE : View.GONE);
                if (hasList) showScopeSummary(summary, apps, scope == ControlConfig.KeyScope.WHITELIST ? whitelist : blacklist);
                else summary.setText(scope == ControlConfig.KeyScope.MANUAL
                        ? "从「试用工具」打开鼠标后才监听方向键。" : "在所有应用中使用已配置的快捷键。");
            }

            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("按键监听范围").setView(wrap(form))
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(window -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                store.save(store.load().withKeyScope(ControlConfig.KeyScope.values()[mode.getSelectedItemPosition()],
                        List.copyOf(blacklist), List.copyOf(whitelist)));
                dialog.dismiss();
            } catch (Exception error) { message(error); }
        }));
        dialog.show();
    }

    private LinkedHashMap<String, String> scopeApps() {
        var apps = new LinkedHashMap<String, String>();
        for (var entry : TvOverlay.launchableApps(this)) {
            apps.put(entry.activityInfo.packageName, entry.loadLabel(getPackageManager()).toString());
        }
        return apps;
    }

    private void showScopeSummary(TextView summary, java.util.Map<String, String> apps, java.util.Set<String> selected) {
        String names = selected.stream().limit(3).map(pkg -> apps.getOrDefault(pkg, pkg))
                .collect(java.util.stream.Collectors.joining("、"));
        if (selected.size() > 3) names += " 等 " + selected.size() + " 个应用";
        summary.setText(selected.isEmpty() ? "未选择应用" : names);
    }

    private void chooseScopeApps(java.util.Map<String, String> apps, java.util.Set<String> selected, Runnable onSaved) {
        var choices = new LinkedHashMap<>(apps);
        for (String pkg : selected) choices.putIfAbsent(pkg, pkg);
        String[] packages = choices.keySet().toArray(String[]::new);
        boolean[] checked = new boolean[packages.length];
        for (int i = 0; i < packages.length; i++) checked[i] = selected.contains(packages[i]);
        new AlertDialog.Builder(this).setTitle("选择应用")
                .setMultiChoiceItems(choices.values().toArray(String[]::new), checked, (dialog, which, enabled) -> checked[which] = enabled)
                .setNegativeButton("取消", null).setPositiveButton("确定", (dialog, which) -> {
                    selected.clear();
                    for (int i = 0; i < packages.length; i++) if (checked[i]) selected.add(packages[i]);
                    onSaved.run();
                }).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == UpdateController.UNKNOWN_SOURCES_REQUEST) {
            updates.onPermissionResult();
            return;
        }
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            if (request == EXPORT) {
                try (OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
                    if (output == null) throw new IllegalStateException("无法写入目标文件");
                    org.json.JSONObject backup = new org.json.JSONObject(store.load().exportJson());
                    String macros = MacroRunner.preferences(this).getString("document", MacroProgram.EMPTY);
                    backup.put("macroDocument", new org.json.JSONObject(macros));
                    backup.put("menus", new org.json.JSONObject(UserMenus.preferences(this).getString("document", UserMenus.EMPTY)));
                    RefreshProfiles profiles = new RefreshProfiles(this);
                    backup.put("displayRules", new org.json.JSONObject().put("rules", new org.json.JSONObject(profiles.source()))
                            .put("delay", profiles.delay() / 1000).put("restore", profiles.restore()).put("resolution", profiles.changeResolution()));
                    PointerOverlay.Appearance cursor = PointerOverlay.Appearance.load(this);
                    backup.put("cursor", new org.json.JSONObject().put("size", cursor.size()).put("color", cursor.color())
                            .put("arrow", cursor.arrow()).put("wrap", cursor.wrap()).put("reverseScroll", cursor.reverseScroll()));
                    output.write(backup.toString(2).getBytes(StandardCharsets.UTF_8));
                }
                Toast.makeText(this, "已导出配置", Toast.LENGTH_SHORT).show();
            } else if (request == WIDGET_IMPORT) {
                new Thread(() -> {
                    try (InputStream input = getContentResolver().openInputStream(uri)) {
                        if (input == null) throw new IllegalStateException("无法读取小组件 ZIP");
                        WebWidget.install(this, input);
                        runOnUiThread(() -> { if (!isFinishing()) render(1); });
                    } catch (Exception error) { runOnUiThread(() -> message(error)); }
                }, "widget-import").start();
            } else if (request == IMPORT) {
                ControlConfig imported;
                String macroDocument;
                String menusDocument;
                org.json.JSONObject displayOptions;
                PointerOverlay.Appearance appearance;
                try (InputStream input = getContentResolver().openInputStream(uri)) {
                    if (input == null) throw new IllegalStateException("无法读取备份");
                    byte[] bytes = input.readNBytes(BACKUP_LIMIT + 1);
                    if (bytes.length > BACKUP_LIMIT) throw new IllegalArgumentException("备份文件过大");
                    String json = new String(bytes, StandardCharsets.UTF_8);
                    imported = ControlConfig.fromJson(json);
                    org.json.JSONObject backup = new org.json.JSONObject(json);
                    org.json.JSONObject automation = backup.optJSONObject("macroDocument");
                    macroDocument = automation == null ? null : automation.toString();
                    if (macroDocument != null) MacroProgram.parse(macroDocument);
                    org.json.JSONObject menus = backup.optJSONObject("menus");
                    menusDocument = menus == null ? null : menus.toString();
                    if (menusDocument != null) UserMenus.parse(menusDocument);
                    displayOptions = backup.optJSONObject("displayRules");
                    if (displayOptions != null) {
                        RefreshProfiles.parse(displayOptions.getJSONObject("rules").toString());
                        displayOptions.getBoolean("restore");
                        displayOptions.getBoolean("resolution");
                        int seconds = displayOptions.getInt("delay");
                        if (seconds < 1 || seconds > 30) throw new IllegalArgumentException("备份中的显示延时无效");
                    }
                    org.json.JSONObject cursor = backup.optJSONObject("cursor");
                    appearance = cursor == null ? null : new PointerOverlay.Appearance(cursor.getInt("size"), cursor.getInt("color"),
                            cursor.getBoolean("arrow"), cursor.getBoolean("wrap"), cursor.getBoolean("reverseScroll"));
                }
                new AlertDialog.Builder(this).setTitle("恢复输入配置？")
                        .setMessage("将载入 " + imported.bindings().size() + " 项映射，并替换当前配置。")
                        .setNegativeButton("取消", null).setPositiveButton("恢复", (dialog, which) -> {
                            try {
                                store.save(imported);
                                if (macroDocument != null) {
                                    MacroRunner.preferences(this).edit().putString("document", macroDocument).apply();
                                    if (RemoteInputService.current != null) RemoteInputService.current.reloadMacros();
                                }
                                if (menusDocument != null) UserMenus.preferences(this).edit().putString("document", menusDocument).apply();
                                if (displayOptions != null) new RefreshProfiles(this).save(displayOptions.getJSONObject("rules").toString(),
                                        displayOptions.getInt("delay"), displayOptions.getBoolean("restore"), displayOptions.getBoolean("resolution"));
                                if (appearance != null) appearance.save(this);
                                render(tab);
                            } catch (Exception error) { message(error); }
                        }).show();
            }
        } catch (Exception error) { message(error); }
    }

    private void addTool(String name, ControlConfig.Operation operation, String value) {
        addButton(name, () -> {
            RemoteInputService service = RemoteInputService.current;
            if (service == null) {
                Toast.makeText(this, "请先在系统设置启用输入服务", Toast.LENGTH_SHORT).show();
                return;
            }
            service.execute(new ControlConfig.Action(operation, value));
        });
    }

    private void save(ControlConfig config) {
        try { store.save(config); render(tab); }
        catch (Exception error) { message(error); }
    }

    private void updateStatus() {
        if (indicator != null) indicator.setText(RemoteInputService.current != null ? "输入服务已启用" : "输入服务未连接");
    }

    private void heading(String title, String description) {
        page.addView(text(title, 25, INK, true), row(-2, 8));
        addNote(description);
    }

    private void addNote(String value) { page.addView(text(value, 15, SECONDARY, false), row(-2, 13)); }

    private void addButton(String label, Runnable onClick) {
        Button view = button(label, onClick);
        page.addView(view, row(label.contains("\n") ? dp(66) : dp(46), 8));
        if (first == null) first = view;
    }

    private Button button(String label, Runnable onClick) {
        Button view = new Button(this);
        view.setFocusable(true);
        view.setAllCaps(false);
        view.setText(label);
        view.setTextSize(15);
        view.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        view.setPadding(dp(15), dp(4), dp(15), dp(4));
        int[][] states = {{android.R.attr.state_focused}, {android.R.attr.state_selected}, {}};
        view.setTextColor(new ColorStateList(states, new int[]{0xFF0E2721, FOCUS, INK}));
        StateListDrawable background = new StateListDrawable();
        background.addState(states[0], shape(FOCUS, 12, 0));
        background.addState(states[1], shape(0xFF24394C, 12, FOCUS));
        background.addState(states[2], shape(SURFACE, 12, 0));
        view.setBackground(background);
        view.setOnClickListener(v -> onClick.run());
        return view;
    }

    private GradientDrawable shape(int color, int radius, int border) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (border != 0) shape.setStroke(dp(1), border);
        return shape;
    }

    private TextView text(String label, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private LinearLayout form() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(24), dp(8), dp(24), dp(8));
        return form;
    }

    private ScrollView wrap(LinearLayout body) {
        ScrollView view = new ScrollView(this);
        view.addView(body, -1, -2);
        return view;
    }

    private EditText labeledField(LinearLayout parent, String label, String value, boolean number) {
        parent.addView(text(label, 14, SECONDARY, false), row(-2, 2));
        EditText input = field(label, value);
        if (number) input.setInputType(InputType.TYPE_CLASS_NUMBER);
        parent.addView(input, row(-2, 7));
        return input;
    }

    private EditText field(String hint, String value) {
        EditText field = new EditText(this);
        field.setTextSize(16);
        field.setHint(hint);
        field.setText(value);
        return field;
    }

    private LinearLayout.LayoutParams row(int height, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, height);
        params.bottomMargin = dp(bottom);
        return params;
    }

    private int dp(int value) { return Math.round(getResources().getDisplayMetrics().density * value); }
    private void message(Exception error) { Toast.makeText(this, error.getMessage() == null ? "操作失败" : error.getMessage(), Toast.LENGTH_LONG).show(); }
    private static String summary(ControlConfig.Action action, String label) { return action.present() ? label + " " + action.operation().label + "   " : ""; }
    private static String keyName(int code, int scan) {
        String name = code == 317 && android.os.Build.MODEL.equals("MiTV-MFTR0")
                ? "TV（317）" : KeyEvent.keyCodeToString(code).replace("KEYCODE_", "");
        return name + (scan > 0 ? " / " + scan : "");
    }

    private final class ActionEditor {
        private final Spinner types;
        private final EditText parameter;
        ActionEditor(LinearLayout parent, String label, ControlConfig.Action current) {
            parent.addView(text(label, 15, FOCUS, true), row(-2, 3));
            types = new Spinner(MainActivity.this, Spinner.MODE_DIALOG);
            types.setPrompt(label);
            String[] options = Arrays.stream(ControlConfig.Operation.values()).map(op -> op.label).toArray(String[]::new);
            ArrayAdapter<String> adapter = new ArrayAdapter<>(MainActivity.this, android.R.layout.simple_spinner_dropdown_item, options);
            types.setAdapter(adapter);
            types.setSelection(current.operation().ordinal());
            parent.addView(types, row(dp(40), 2));
            parameter = field("动作参数，例如包名、坐标或分钟数", current.value());
            parent.addView(parameter, row(-2, 8));
        }
        ControlConfig.Action value() {
            return new ControlConfig.Action(ControlConfig.Operation.values()[types.getSelectedItemPosition()], parameter.getText().toString());
        }
    }
}

















