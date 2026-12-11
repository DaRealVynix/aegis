package com.shadowedveer.aegis;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

/** Schedules a daily alarm for every routine item. */
final class Scheduler {
    static final String PREFS = "aegis_routine";
    static final String CHANNEL = "routine";
    static final String CALL_CHANNEL = "briefing_calls";
    static final int CALL_NOTIF_ID = 4242;

    private Scheduler() { }

    static void ensureChannel(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Routine reminders", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("Daily routine alerts from AEGIS");
        ch.enableVibration(true);
        ch.enableLights(true);
        ch.setLightColor(Color.RED);
        nm.createNotificationChannel(ch);

        NotificationChannel call = new NotificationChannel(CALL_CHANNEL, "Briefing calls", NotificationManager.IMPORTANCE_HIGH);
        call.setDescription("AEGIS calling you with a briefing");
        Uri ring = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        call.setSound(ring, new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        call.enableVibration(true);
        call.setVibrationPattern(new long[]{0, 900, 600, 900, 600, 900});
        call.setLockscreenVisibility(android.app.Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(call);
    }

    static void save(Context c, String json) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("items", json).apply();
    }

    static JSONArray items(Context c) {
        try {
            return new JSONArray(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("items", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    static JSONObject find(Context c, String id) {
        JSONArray a = items(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o;
        }
        return null;
    }

    static synchronized void scheduleAll(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);

        for (String id : sp.getString("ids", "").split(",")) {
            if (!id.isEmpty()) am.cancel(pending(c, id));
        }

        JSONArray a = items(c);
        StringBuilder ids = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null || !o.optBoolean("enabled", true)) continue;
            String id = o.optString("id");
            long t = nextTrigger(o.optString("time"), o.optJSONArray("days"));
            if (id.isEmpty() || t < 0) continue;
            setAlarm(am, t, pending(c, id));
            ids.append(id).append(',');
        }
        sp.edit().putString("ids", ids.toString()).apply();
    }

    private static PendingIntent pending(Context c, String id) {
        Intent i = new Intent(c, ReminderReceiver.class);
        i.setAction("com.shadowedveer.aegis.REMIND." + id);
        i.putExtra("id", id);
        return PendingIntent.getBroadcast(c, id.hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void setAlarm(AlarmManager am, long t, PendingIntent pi) {
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi);
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi);
            }
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi);
        }
    }

    /** days: 0=Sun … 6=Sat; empty or null = every day. */
    static long nextTrigger(String hhmm, JSONArray days) {
        try {
            String[] p = hhmm.split(":");
            int h = Integer.parseInt(p[0].trim());
            int m = Integer.parseInt(p[1].trim());
            Calendar now = Calendar.getInstance();
            for (int d = 0; d < 8; d++) {
                Calendar c = (Calendar) now.clone();
                c.add(Calendar.DAY_OF_YEAR, d);
                c.set(Calendar.HOUR_OF_DAY, h);
                c.set(Calendar.MINUTE, m);
                c.set(Calendar.SECOND, 0);
                c.set(Calendar.MILLISECOND, 0);
                if (c.getTimeInMillis() <= now.getTimeInMillis() + 1000) continue;
                int dow = c.get(Calendar.DAY_OF_WEEK) - 1;
                if (days == null || days.length() == 0) return c.getTimeInMillis();
                for (int k = 0; k < days.length(); k++) {
                    if (days.optInt(k, -1) == dow) return c.getTimeInMillis();
                }
            }
        } catch (Exception ignored) { }
        return -1;
    }
}
