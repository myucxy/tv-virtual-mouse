package io.github.livingroomcontrols;

import android.content.Context;
import android.widget.Button;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w960dp-h540dp-land-television-notouch-dpad")
public final class AndroidFrameworkTest {
    @Test public void keyScopesUseTheForegroundAppAndMigrateOldExclusions() throws Exception {
        var binding = new ControlConfig.Binding("tv", 317, 0, "",
                new ControlConfig.Action(ControlConfig.Operation.CURSOR, ""), ControlConfig.Action.NONE,
                ControlConfig.Action.NONE);
        var base = ControlConfig.defaults().save(binding);
        var blocked = List.of("com.cibn.tv");
        var allowed = List.of("io.github.livingroomcontrols");
        var legacy = new org.json.JSONObject(base.exportJson()).put("excluded", new org.json.JSONArray(blocked));
        legacy.remove("keyScope");
        assertNull(ControlConfig.fromJson(legacy.toString()).find(317, 0, "com.cibn.tv"));
        var blacklist = base.withKeyScope(ControlConfig.KeyScope.BLACKLIST, blocked, allowed);
        assertFalse(blacklist.hasBackgroundBindings("com.cibn.tv", true));
        assertEquals(binding, blacklist.find(317, 0, "com.android.tv.settings"));
        var whitelist = ControlConfig.fromJson(base.withKeyScope(ControlConfig.KeyScope.WHITELIST, blocked, allowed).exportJson());
        assertFalse(whitelist.hasBackgroundBindings("", true));
        assertNull(whitelist.find(317, 0, "com.android.tv.settings"));
        assertEquals(binding, whitelist.find(317, 0, "io.github.livingroomcontrols"));
    }

    @Test public void updateSelectionUsesNumericVersionCodesAndAValidGitHubAsset() throws Exception {
        var release = updateRelease("v1.10.2", "sha256:" + "a".repeat(64));
        var available = ReleaseUpdates.parse(release, ReleaseUpdates.versionCode("v1.9.999"));
        assertEquals(1_010_002L, available.versionCode());
        assertEquals("a".repeat(64), available.digest());
        assertNull(ReleaseUpdates.parse(release, available.versionCode()));
        assertNull(ReleaseUpdates.parse(release, available.versionCode() + 1));
        assertNull(ReleaseUpdates.parse(release.put("prerelease", true), 1));
        assertThrows(IOException.class, () -> ReleaseUpdates.versionCode("v1.2.3-beta"));
        assertThrows(IOException.class, () -> ReleaseUpdates.versionCode("v4295.0.1"));
    }

    @Test public void rejectsMissingDigestsAndUnexpectedApkOrigins() throws Exception {
        var release = updateRelease("v1.2.3", "");
        assertThrows(IOException.class, () -> ReleaseUpdates.parse(release, 1));
        var asset = release.getJSONArray("assets").getJSONObject(0);
        asset.put("digest", "sha256:" + "b".repeat(64));
        asset.put("browser_download_url", "https://example.org/tv-virtual-mouse.apk");
        assertThrows(IOException.class, () -> ReleaseUpdates.parse(release, 1));
    }

    private static org.json.JSONObject updateRelease(String tag, String digest) throws Exception {
        var asset = new org.json.JSONObject().put("name", "tv-virtual-mouse.apk").put("state", "uploaded")
                .put("size", 512).put("digest", digest).put("browser_download_url",
                        "https://github.com/myucxy/tv-virtual-mouse/releases/download/" + tag + "/tv-virtual-mouse.apk");
        return new org.json.JSONObject().put("tag_name", tag).put("draft", false).put("prerelease", false)
                .put("assets", new org.json.JSONArray().put(asset));
    }

    @Test public void launchesTvHomeWithFocusableMappingEditor() {
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup().visible()) {
            MainActivity activity = controller.get();
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            java.util.ArrayList<android.view.View> matches = new java.util.ArrayList<>();
            activity.getWindow().getDecorView().findViewsWithText(matches, "添加按键", android.view.View.FIND_VIEWS_WITH_TEXT);
            Button entry = matches.stream().filter(Button.class::isInstance).map(Button.class::cast).findFirst().orElseThrow();
            assertTrue(entry.isFocusable());
            assertTrue(entry.performClick());
            assertTrue(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().isShowing());
        }
    }

    @Test public void persistsMappingsAndEnforcesExclusions() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        ConfigStore config = new ConfigStore(context);
        var binding = new ControlConfig.Binding("test", 23, 0, "com.imgo.pad", new ControlConfig.Action(ControlConfig.Operation.CURSOR, ""),
                ControlConfig.Action.NONE, ControlConfig.Action.NONE);
        config.save(ControlConfig.defaults().save(binding));
        assertEquals(binding, new ConfigStore(context).load().find(23, 0, "com.imgo.pad"));
        assertNull(new ConfigStore(context).load().find(23, 0, "com.other.app"));
    }

    @Test public void manifestRegistersOptInAccessibilityService() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var component = new android.content.ComponentName(context, RemoteInputService.class);
        var service = context.getPackageManager().getServiceInfo(component, android.content.pm.PackageManager.GET_META_DATA);
        assertEquals("android.permission.BIND_ACCESSIBILITY_SERVICE", service.permission);
        assertTrue(service.metaData.containsKey("android.accessibilityservice"));
    }

    @Test public void widgetImporterBlocksTraversalAndRequiresEntrypoint() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        String id = WebWidget.install(context, new ByteArrayInputStream(archive("index.html")));
        assertTrue(WebWidget.installed(context).contains(id));
        assertThrows(java.io.IOException.class, () -> WebWidget.install(context, new ByteArrayInputStream(archive("../index.html"))));
        assertThrows(java.io.IOException.class, () -> WebWidget.install(context, new ByteArrayInputStream(archive("unrelated.txt"))));
        WebWidget.delete(context, id);
        assertFalse(WebWidget.installed(context).contains(id));
    }

    @Test public void menusAndRefreshProfilesRejectInvalidConfiguration() throws Exception {
        UserMenus menus = UserMenus.parse("""
                {"menus":[{"id":"pad","title":"预览","directional":true,"items":[
                {"action":{"type":"LAUNCH_APP","value":"com.imgo.pad"}}, {"action":{"type":"CURSOR"}}]}]}
                """);
        assertTrue(menus.get("pad").directional());
        assertEquals(ControlConfig.Operation.LAUNCH_APP, menus.get("pad").items().get(0).action().operation());
        assertThrows(IllegalArgumentException.class, () -> UserMenus.parse("{\"menus\":[{\"id\":\"bad\",\"items\":[]}] }"));
        List<RefreshProfiles.Rule> rules = RefreshProfiles.parse("{\"com.player.test\":23.976,\"com.other.app\":\"auto\"}");
        assertEquals(2, rules.size());
        assertEquals(23.976f, rules.stream().filter(rule -> !rule.detect()).findFirst().orElseThrow().fps(), 0.001f);
        assertThrows(IllegalArgumentException.class, () -> RefreshProfiles.parse("{\"com.player.test\":400}"));
    }

    @Test public void macroValidatesCallsAndMatchesNewLogLines() throws Exception {
        MacroProgram program = MacroProgram.parse("""
                {"macros":[{"id":"listen","triggers":[{"event":"log","value":"Player started"}],"steps":[
                  {"kind":"capture","name":"fps","operation":"CALC","value":"6 * 4"},
                  {"kind":"if","condition":{"left":"{fps}","op":"EQ","right":"24"},
                    "then":[{"kind":"action","operation":"CLOCK"}]}]}]}
                """);
        assertTrue(program.needs("log"));
        assertEquals(1, program.matching("log", "2026 Player started at 24 fps").size());
        assertTrue(program.matching("log", "Player stopped").isEmpty());
        assertThrows(org.json.JSONException.class, () -> MacroProgram.parse("""
                {"macros":[{"id":"cycle","steps":[{"kind":"call","id":"cycle"}]}]}
                """));
    }
    @Test public void inputRecoveryPreservesOtherAccessibilityServices() {
        var own = new android.content.ComponentName("io.github.livingroomcontrols", "io.github.livingroomcontrols.RemoteInputService");
        String peer = "app.orchard.tv/.guard.HomeGuardService";
        String ownShort = own.flattenToShortString();
        String ownLong = own.flattenToString();
        assertEquals(List.of(peer, ownShort), InputRecovery.withService(peer, own, true));
        assertEquals(List.of(peer, ownLong), InputRecovery.withService(peer + ":" + ownLong + ":" + ownShort, own, true));
        assertEquals(List.of(peer), InputRecovery.withService(peer + ":" + ownShort, own, false));
        assertTrue(InputRecovery.withService(null, own, false).isEmpty());
    }
    private static byte[] archive(String filename) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(filename));
            zip.write("<h1>Example</h1>".getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }
}



