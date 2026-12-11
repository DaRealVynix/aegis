package com.shadowedveer.aegis;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import org.json.JSONObject;

/** Fires when a routine item is due: posts a notification and reschedules. */
public class ReminderReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context c, Intent intent) {
        String id = intent.getStringExtra("id");
        if (id == null) return;
        JSONObject item = Scheduler.find(c, id);
        if (item != null) {
            String title = item.optString("title", "Routine item");
            String time = item.optString("time", "");
            String note = item.optString("note", "");

            SharedPreferences sp = c.getSharedPreferences(Scheduler.PREFS, Context.MODE_PRIVATE);
            String hon = sp.getString("honorific", "sir");
            String name = sp.getString("assistant", "AEGIS");

            Scheduler.ensureChannel(c);
            if ("briefing".equals(item.optString("kind"))) {
                ringForBriefing(c, name, hon);
                Scheduler.scheduleAll(c);
                return;
            }
            Intent open = new Intent(c, MainActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent tap = PendingIntent.getActivity(c, 0, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            String body = title + " — it's time, " + hon + "." + (note.isEmpty() ? "" : " " + note);
            Notification n = new Notification.Builder(c, Scheduler.CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle(name + " · " + time)
                    .setContentText(body)
                    .setStyle(new Notification.BigTextStyle().bigText(body))
                    .setColor(0xFFE0102A)
                    .setCategory(Notification.CATEGORY_REMINDER)
                    .setAutoCancel(true)
                    .setContentIntent(tap)
                    .build();

            boolean allowed = Build.VERSION.SDK_INT < 33 ||
                    c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED;
            if (allowed) {
                NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
                nm.notify(id.hashCode(), n);
            }

            MainActivity a = MainActivity.instance;
            if (a != null) {
                a.js("window.onReminder&&onReminder(" + MainActivity.q(title) + "," + MainActivity.q(time) + ")");
            }
        }
        Scheduler.scheduleAll(c);
    }

    static void ringForBriefing(Context c, String name, String hon) {
        CallNotifs.ring(c);
        MainActivity a = MainActivity.instance;
        if (a != null) a.js("window.onIncomingCall&&onIncomingCall()");
    }
}
