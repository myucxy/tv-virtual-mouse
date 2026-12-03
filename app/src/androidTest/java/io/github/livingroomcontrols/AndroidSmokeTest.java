package io.github.livingroomcontrols;

import android.app.Activity;
import android.app.Instrumentation;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;

public final class AndroidSmokeTest extends Instrumentation {
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            launchActivityWithTvNavigation();
            restoresVersionedMappingAndParsesMacroConditions();
            cursorReceivesDpadAndClicksInAndroid();
            result.putString("stream", "\nPASS: TV launch, mapping, backups, macros, compatibility key filter and accessibility cursor click.\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "\nFAIL: " + android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void launchActivityWithTvNavigation() {
        Intent launch = new Intent(getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity = (MainActivity) startActivitySync(launch);
        try {
            waitForIdleSync();
            runOnMainSync(() -> {
                View focus = activity.getCurrentFocus();
                require(focus instanceof Button, "Initial view must focus a button");
                require(((Button) focus).getText().toString().equals("添加按键"), "Initial focus must be on Add mapping");
                require(focus.performClick(), "Mapping editor must open");
            });
            waitForIdleSync();
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            waitForIdleSync();
        } finally { runOnMainSync(activity::finish); }
    }

    private static void restoresVersionedMappingAndParsesMacroConditions() throws Exception {
        var binding = new ControlConfig.Binding("test", 23, 0, "com.imgo.pad", new ControlConfig.Action(ControlConfig.Operation.CURSOR, ""),
                ControlConfig.Action.NONE, ControlConfig.Action.NONE);
        ControlConfig state = ControlConfig.defaults().save(binding);
        require(binding.equals(ControlConfig.fromJson(state.exportJson()).find(23, 0, "com.imgo.pad")), "Mapping round trip");
        MacroProgram program = MacroProgram.parse("""
                {"macros":[{"id":"when-pad","triggers":[{"event":"app_enter","value":"com.imgo.pad"}],"steps":[
                {"kind":"if","condition":{"left":"{event.value}","op":"EQ","right":"com.imgo.pad"},
                "then":[{"kind":"action","operation":"CURSOR_OPEN"}]}]}]}
                """);
        require(program.matching("app_enter", "com.imgo.pad").size() == 1, "Macro should match target package");
        require(program.matching("app_enter", "com.other").isEmpty(), "Macro should reject other packages");
    }

    private void cursorReceivesDpadAndClicksInAndroid() throws Exception {
        var automation = getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        if (!shell(automation, "getprop ro.kernel.qemu").strip().equals("1")) {
            throw new IllegalStateException("This instrumentation must run on an emulator");
        }
        String oldServices = shell(automation, "settings get secure enabled_accessibility_services").strip();
        String oldEnabled = shell(automation, "settings get secure accessibility_enabled").strip();
        String ourService = getTargetContext().getPackageName() + "/." + RemoteInputService.class.getSimpleName();
        MainActivity activity = null;
        try {
            String prefix = getTargetContext().getPackageName() + "/";
            String services = java.util.Arrays.stream(oldServices.split(":"))
                    .filter(item -> !item.isBlank() && !item.equals("null") && !item.startsWith(prefix))
                    .collect(java.util.stream.Collectors.joining(":"));
            putSecure(automation, "enabled_accessibility_services", services);
            // Force-stopping the target to begin instrumentation marks a previously bound service as crashed.
            // Allow the accessibility manager to consume the removal before adding the service back.
            long deadline = android.os.SystemClock.elapsedRealtime() + 5000;
            while (shell(automation, "dumpsys accessibility").contains(prefix) && android.os.SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(100);
            }
            putSecure(automation, "enabled_accessibility_services", services.isBlank() ? ourService : services + ":" + ourService);
            putSecure(automation, "accessibility_enabled", "1");
            waitFor(() -> RemoteInputService.current != null, "Accessibility service did not connect");
            Intent launch = new Intent(getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity = (MainActivity) startActivitySync(launch);
            MainActivity target = activity;
            var clicked = new java.util.concurrent.atomic.AtomicBoolean();
            var store = new ConfigStore(target);
            var oldConfig = store.load();
            var mapped = oldConfig.save(new ControlConfig.Binding("smoke-compatibility", 317, 0, "",
                    new ControlConfig.Action(ControlConfig.Operation.CURSOR, ""), ControlConfig.Action.NONE,
                    ControlConfig.Action.NONE));
            try {
                runOnMainSync(() -> saveConfig(store, mapped.withKeyScope(ControlConfig.KeyScope.ALL,
                        java.util.List.of(), java.util.List.of())));
                waitFor(AndroidSmokeTest::filtersKeys, "Global mapping did not request key filtering");
                runOnMainSync(() -> saveConfig(store, mapped.withKeyScope(ControlConfig.KeyScope.BLACKLIST,
                        java.util.List.of(target.getPackageName()), java.util.List.of())));
                waitFor(() -> !filtersKeys(), "Compatibility mode still filters idle keys with mappings present");
                runOnMainSync(() -> saveConfig(store, mapped.withKeyScope(ControlConfig.KeyScope.WHITELIST,
                        java.util.List.of(), java.util.List.of(target.getPackageName()))));
                waitFor(AndroidSmokeTest::filtersKeys, "Whitelisted application did not request key filtering");
                try {
                    shell(automation, "am start -a android.settings.SETTINGS");
                    waitFor(() -> !filtersKeys(), "Leaving the whitelisted app did not release key filtering");
                } finally { sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); }
                waitFor(AndroidSmokeTest::filtersKeys, "Returning to the whitelisted app did not restore key filtering");
                runOnMainSync(() -> saveConfig(store, mapped.withKeyScope(ControlConfig.KeyScope.MANUAL,
                        java.util.List.of(), java.util.List.of())));
                waitFor(() -> !filtersKeys(), "Manual mode still filters idle keys");
                runOnMainSync(() -> {
                    var stage = new android.widget.FrameLayout(target);
                    Button center = new Button(target);
                    center.setText("Pointer target");
                    center.setFocusable(false);
                    center.setOnClickListener(v -> clicked.set(true));
                    int speed = oldConfig.pointerSpeed;
                    var placement = new android.widget.FrameLayout.LayoutParams(speed * 2, 150, android.view.Gravity.CENTER);
                    placement.leftMargin = speed * 3;
                    stage.addView(center, placement);
                    target.setContentView(stage);
                    RemoteInputService.current.execute(new ControlConfig.Action(ControlConfig.Operation.CURSOR_OPEN, ""));
                });
                waitForIdleSync();
                waitFor(AndroidSmokeTest::filtersKeys, "Opening the cursor did not request key filtering");
                sendKeyboardReports(automation, 79, 79, 79, 40);
                waitFor(clicked::get, "The D-pad press did not reach the cursor target");
                sendHidReports(automation, """
                        {"command":"register","id":1,"name":"Smoke remote back","bus":"USB","vid":6353,"pid":16401,
                         "descriptor":[5,12,9,1,161,1,21,0,37,1,10,36,2,117,1,149,1,129,2,117,7,149,1,129,3,192]}
                        {"command":"delay","id":1,"duration":500}
                        {"command":"report","id":1,"report":[1]}
                        {"command":"delay","id":1,"duration":75}
                        {"command":"report","id":1,"report":[0]}
                        {"command":"delay","id":1,"duration":180}
                        """);
                waitFor(() -> !filtersKeys(), "Closing the cursor did not release key filtering");
            } finally { runOnMainSync(() -> saveConfig(store, oldConfig)); }
        } finally {
            if (activity != null) {
                MainActivity target = activity;
                runOnMainSync(target::finish);
            }
            putSecure(automation, "enabled_accessibility_services", oldServices);
            putSecure(automation, "accessibility_enabled", oldEnabled);
        }
    }

    private static boolean filtersKeys() {
        var service = RemoteInputService.current;
        var info = service == null ? null : service.getServiceInfo();
        return info != null && (info.flags & AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS) != 0;
    }

    private static void saveConfig(ConfigStore store, ControlConfig config) {
        try { store.save(config); }
        catch (Exception error) { throw new IllegalStateException(error); }
    }

    private static void sendKeyboardReports(android.app.UiAutomation automation, int... keyUsages) throws Exception {
        // ADB input commands bypass the accessibility key filter. UHID uses Android's normal hardware input path.
        StringBuilder commands = new StringBuilder("""
                {"command":"register","id":1,"name":"Living Room Controls smoke keyboard","bus":"USB","vid":6353,"pid":16401,
                 "descriptor":[5,1,9,6,161,1,5,7,25,224,41,231,21,0,37,1,117,1,149,8,129,2,149,1,117,8,129,3,149,6,117,8,21,0,37,101,5,7,25,0,41,101,129,0,192]}
                {"command":"delay","id":1,"duration":500}
                """);
        for (int key : keyUsages) {
            commands.append("{\"command\":\"report\",\"id\":1,\"report\":[0,0,").append(key).append(",0,0,0,0,0]}\n");
            commands.append("{\"command\":\"delay\",\"id\":1,\"duration\":75}\n");
            commands.append("{\"command\":\"report\",\"id\":1,\"report\":[0,0,0,0,0,0,0,0]}\n");
            commands.append("{\"command\":\"delay\",\"id\":1,\"duration\":180}\n");
        }
        sendHidReports(automation, commands.toString());
    }

    private static void sendHidReports(android.app.UiAutomation automation, String commands) throws Exception {
        var pipes = automation.executeShellCommandRw("hid -");
        try (var input = new android.os.ParcelFileDescriptor.AutoCloseInputStream(pipes[0])) {
            try (var output = new android.os.ParcelFileDescriptor.AutoCloseOutputStream(pipes[1])) {
                output.write(commands.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            input.readAllBytes();
        }
    }
    private static void waitFor(java.util.function.BooleanSupplier condition, String message) throws InterruptedException {
        long end = android.os.SystemClock.elapsedRealtime() + 10000;
        while (!condition.getAsBoolean() && android.os.SystemClock.elapsedRealtime() < end) Thread.sleep(100);
        require(condition.getAsBoolean(), message);
    }

    private static void putSecure(android.app.UiAutomation automation, String name, String value) throws Exception {
        if (value.equals("null") || value.isBlank()) shell(automation, "settings delete secure " + name);
        else {
            require(value.matches("[A-Za-z0-9_.$/:]+"), "Unexpected secure setting value");
            shell(automation, "settings put secure " + name + " " + value);
        }
    }

    private static String shell(android.app.UiAutomation automation, String command) throws Exception {
        try (var stream = new android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))) {
            return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }
    private static void require(boolean valid, String message) { if (!valid) throw new AssertionError(message); }
}

