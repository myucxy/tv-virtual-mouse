package io.github.livingroomcontrols;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.service.notification.NotificationListenerService;

/** Lets Android start the process after standby. This service does not read notifications. */
public final class InputRecoveryListener extends NotificationListenerService {
    private final BroadcastReceiver wake = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!Intent.ACTION_SCREEN_ON.equals(intent.getAction())) return;
            InputRecovery.request(context);
            InputRecovery.restoreAdbIfEnabled(context);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        registerReceiver(wake, new IntentFilter(Intent.ACTION_SCREEN_ON), Context.RECEIVER_NOT_EXPORTED);
    }

    @Override public void onListenerConnected() {
        super.onListenerConnected();
        InputRecovery.request(this);
        InputRecovery.requestAdbAtBoot(this);
    }

    @Override public void onDestroy() {
        unregisterReceiver(wake);
        super.onDestroy();
    }
}
