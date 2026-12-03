package io.github.livingroomcontrols;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;

public final class ScreenCaptureRequest extends Activity {
    private static final int GRANT = 80;
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved == null) startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(), GRANT);
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == GRANT && result == RESULT_OK && data != null) {
            startForegroundService(new Intent(this, ScreenRecordingService.class).putExtra("result", result).putExtra("consent", data));
        }
        finish();
    }
}
