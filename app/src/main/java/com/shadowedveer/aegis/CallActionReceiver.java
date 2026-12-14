package com.shadowedveer.aegis;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Handles "Decline" on the call notification and the missed-call check. */
public class CallActionReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        String a = intent.getAction();
        MainActivity m = MainActivity.instance;
        if (CallNotifs.ACT_DECLINE.equals(a)) {
            CallNotifs.handled(c);
            if (m != null) m.js("window.onExternalDecline&&onExternalDecline()");
        } else if (CallNotifs.ACT_WAKE_STOP.equals(a)) {
            c.getSharedPreferences(Scheduler.PREFS, Context.MODE_PRIVATE).edit().putBoolean("wake", false).apply();
            WakeService.stop(c);
            if (m != null) m.js("window.onWakeStopped&&onWakeStopped()");
        } else if (CallNotifs.ACT_MISSED.equals(a)) {
            if ("ringing".equals(CallNotifs.state(c))) {
                CallNotifs.missed(c);
                if (m != null) m.js("window.onExternalMissed&&onExternalMissed()");
            }
        }
    }
}
