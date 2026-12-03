package io.github.livingroomcontrols;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.io.File;

public final class ScreenRecordingService extends Service {
    private static final String STOP = "io.github.livingroomcontrols.STOP_RECORDING";
    private static final String CHANNEL = "screen_recording";
    private static final int NOTIFICATION = 418;
    private MediaProjection projection;
    private MediaRecorder encoder;
    private VirtualDisplay display;
    private File partial;
    private File finished;
    private boolean started;
    static volatile boolean recording;

    @Override public int onStartCommand(Intent input, int flags, int startId) {
        if (input == null || STOP.equals(input.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if (encoding()) return START_NOT_STICKY;
        Intent consent = input.getParcelableExtra("consent", Intent.class);
        if (consent == null) { stopSelf(); return START_NOT_STICKY; }
        try {
            startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            openEncoder(consent, input.getIntExtra("result", 0));
        } catch (Exception error) {
            Log.w("ScreenRecording", "Capture was not started", error);
            Toast.makeText(this, "录屏无法开始：" + error.getMessage(), Toast.LENGTH_LONG).show();
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private Notification notification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "录屏", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, ScreenRecordingService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.presence_video_online)
                .setContentTitle("屏幕录制中").setContentText("从快捷操作或此通知停止录制")
                .addAction(new Notification.Action.Builder(null, "停止录制", stop).build()).setOngoing(true).build();
    }

    private void openEncoder(Intent consent, int result) throws Exception {
        android.view.Display.Mode mode = DisplayModes.primary(this).getMode();
        double scale = Math.min(1, Math.min(1920d / mode.getPhysicalWidth(), 1080d / mode.getPhysicalHeight()));
        int width = (Math.round((float) (mode.getPhysicalWidth() * scale)) / 2) * 2;
        int height = (Math.round((float) (mode.getPhysicalHeight() * scale)) / 2) * 2;
        int density = getResources().getDisplayMetrics().densityDpi;
        File output = getExternalFilesDir(Environment.DIRECTORY_MOVIES);
        if (output == null) output = getFilesDir();
        String name = "recording-" + System.currentTimeMillis();
        partial = new File(output, name + ".part");
        finished = new File(output, name + ".mp4");
        encoder = new MediaRecorder(this);
        encoder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        encoder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        encoder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        encoder.setVideoSize(width, height);
        encoder.setVideoFrameRate(30);
        encoder.setVideoEncodingBitRate(6_000_000);
        encoder.setOutputFile(partial);
        encoder.prepare();
        projection = getSystemService(MediaProjectionManager.class).getMediaProjection(result, consent);
        if (projection == null) throw new IllegalStateException("系统没有批准录制");
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { stopSelf(); }
        }, new Handler(Looper.getMainLooper()));
        display = projection.createVirtualDisplay("Living Room Controls capture", width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, encoder.getSurface(), null, null);
        encoder.start();
        started = true;
        recording = true;
    }

    private boolean encoding() { return encoder != null; }

    @Override public void onDestroy() {
        boolean usable = false;
        if (encoder != null) {
            if (started) {
                try { encoder.stop(); usable = true; }
                catch (RuntimeException error) { Log.w("ScreenRecording", "Cannot finish the output", error); }
            }
            if (display != null) display.release();
            encoder.release();
        }
        if (projection != null) projection.stop();
        recording = false;
        if (partial != null) {
            boolean committed = usable && partial.renameTo(finished);
            if (committed) Toast.makeText(this, "已保存 " + finished.getName(), Toast.LENGTH_LONG).show();
            else if (partial.isFile() && !partial.delete()) Log.w("ScreenRecording", "Cannot remove incomplete file");
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
