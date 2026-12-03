package io.github.livingroomcontrols;

import android.content.ComponentName;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.service.notification.NotificationListenerService;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

public final class MediaWatcher extends NotificationListenerService implements MediaSessionManager.OnActiveSessionsChangedListener {
    private final CopyOnWriteArrayList<MediaController> sessions = new CopyOnWriteArrayList<>();
    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState state) {
            Consumer<String> listener = playback;
            if (listener != null && state != null) listener.accept(stateLabel(state));
        }
    };
    private MediaSessionManager manager;
    static volatile MediaWatcher active;
    static volatile Consumer<String> playback;

    @Override public void onListenerConnected() {
        super.onListenerConnected();
        manager = getSystemService(MediaSessionManager.class);
        ComponentName component = new ComponentName(this, MediaWatcher.class);
        manager.addOnActiveSessionsChangedListener(this, component);
        onActiveSessionsChanged(manager.getActiveSessions(component));
        active = this;
    }

    @Override public void onListenerDisconnected() {
        if (active == this) active = null;
        if (manager != null) manager.removeOnActiveSessionsChangedListener(this);
        onActiveSessionsChanged(List.of());
        super.onListenerDisconnected();
    }

    @Override public void onActiveSessionsChanged(List<MediaController> current) {
        for (MediaController controller : sessions) controller.unregisterCallback(callback);
        sessions.clear();
        if (current != null) for (MediaController controller : current) {
            controller.registerCallback(callback);
            sessions.add(controller);
        }
    }

    MediaController selected() { return sessions.stream().filter(item -> item.getPlaybackState() != null &&
            item.getPlaybackState().getState() == PlaybackState.STATE_PLAYING).findFirst().orElse(sessions.isEmpty() ? null : sessions.get(0)); }

    static String title(MediaController session) {
        MediaMetadata data = session.getMetadata();
        return data == null || data.getDescription().getTitle() == null ? session.getPackageName() : data.getDescription().getTitle().toString();
    }

    private static String stateLabel(PlaybackState state) {
        return switch (state.getState()) {
            case PlaybackState.STATE_PLAYING -> "playing";
            case PlaybackState.STATE_PAUSED -> "paused";
            case PlaybackState.STATE_STOPPED -> "stopped";
            case PlaybackState.STATE_BUFFERING -> "buffering";
            default -> "other";
        };
    }
}
