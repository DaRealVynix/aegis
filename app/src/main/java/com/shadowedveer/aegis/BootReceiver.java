package com.shadowedveer.aegis;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Re-arms routine alarms after a reboot or app update. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        Scheduler.scheduleAll(c);
        CallNotifs.restoreQuick(c);
    }
}
