package io.github.livingroomcontrols;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class BootTrigger extends BroadcastReceiver {
    static final String KEY = "last_boot_timestamp";

    @Override public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        InputRecovery.request(context);
        InputRecovery.requestAdbAtBoot(context);
        MacroRunner.preferences(context).edit().putLong(KEY, System.currentTimeMillis()).apply();
        RemoteInputService service = RemoteInputService.current;
        if (service != null) service.readBootTrigger();
    }
}
