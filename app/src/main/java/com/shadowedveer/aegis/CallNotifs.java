package com.shadowedveer.aegis;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

/** Incoming briefing calls, missed calls and the "tap to call AEGIS" notification. */
final class CallNotifs {
    static final String CH_RING = "aegis_call_ring";
    static final String CH_ACTIVE = "aegis_call_active";
    static final String CH_MISSED = "aegis_call_missed";
    static final String CH_QUICK = "aegis_quick_call";
    static final int ID_CALL = 4242, ID_MISSED = 4243, ID_QUICK = 4244;
    static final String ACT_DECLINE = "com.shadowedveer.aegis.DECLINE";
    static final String ACT_MISSED = "com.shadowedveer.aegis.MISSED_CHECK";
    static final String ACT_WAKE_STOP = "com.shadowedveer.aegis.WAKE_STOP";
    static final int ID_WAKE_POP = 4245;

    private CallNotifs() { }

    static Uri ringUri(Context c) {
        return Uri.parse("android.resource://" + c.getPackageName() + "/" + R.raw.aegis_ring);
    }

    static void ensureChannels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        try { nm.deleteNotificationChannel("briefing_calls"); } catch (Exception ignored) { }

        NotificationChannel ring = new NotificationChannel(CH_RING, "Briefing calls (ringing)", NotificationManager.IMPORTANCE_HIGH);
        ring.setDescription("AEGIS ringing you for a scheduled briefing");
        ring.setSound(ringUri(c), new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        ring.enableVibration(true);
        ring.setVibrationPattern(new long[]{0, 700, 500, 700, 500, 700});
        ring.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ring);

        NotificationChannel active = new NotificationChannel(CH_ACTIVE, "Briefing calls (on screen)", NotificationManager.IMPORTANCE_HIGH);
        active.setSound(null, null);
        active.enableVibration(false);
        active.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(active);

        NotificationChannel missed = new NotificationChannel(CH_MISSED, "Missed briefing calls", NotificationManager.IMPORTANCE_DEFAULT);
        nm.createNotificationChannel(missed);

        NotificationChannel quick = new NotificationChannel(CH_QUICK, "Quick call AEGIS", NotificationManager.IMPORTANCE_LOW);
        quick.setDescription("A notification you can tap to call AEGIS");
        quick.setShowBadge(false);
        nm.createNotificationChannel(quick);
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(Scheduler.PREFS, Context.MODE_PRIVATE); }
    static String name(Context c) { return prefs(c).getString("assistant", "AEGIS"); }
    static String hon(Context c) { return prefs(c).getString("honorific", "sir"); }
    static void setState(Context c, String s) { prefs(c).edit().putString("call_state", s).apply(); }
    static String state(Context c) { return prefs(c).getString("call_state", ""); }

    private static boolean canPost(Context c) {
        return Build.VERSION.SDK_INT < 33 ||
                c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED;
    }

    private static NotificationManager nm(Context c) {
        return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    /** Opens AEGIS with an action: incoming, answer, call, brief. */
    static PendingIntent activity(Context c, String extra, int req) {
        Intent i = new Intent(c, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra(extra, true);
        return PendingIntent.getActivity(c, req, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent broadcast(Context c, String action, int req) {
        Intent i = new Intent(c, CallActionReceiver.class);
        i.setAction(action);
        return PendingIntent.getBroadcast(c, req, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static Notification incoming(Context c, String channel, boolean insistent) {
        PendingIntent full = activity(c, "incoming", 7);
        Notification n = new Notification.Builder(c, channel)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(name(c) + " is calling")
                .setContentText("Incoming notifications briefing, " + hon(c) + ".")
                .setColor(0xFFE0102A)
                .setCategory(Notification.CATEGORY_CALL)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setFullScreenIntent(full, true)
                .setContentIntent(full)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Decline", broadcast(c, ACT_DECLINE, 8)).build())
                .addAction(new Notification.Action.Builder(null, "Answer", activity(c, "answer", 9)).build())
                .setTimeoutAfter(45000)
                .build();
        if (insistent) n.flags |= Notification.FLAG_INSISTENT;
        return n;
    }

    /** The scheduled moment: ring with the AEGIS tone and arm a missed-call check. */
    static void ring(Context c) {
        ensureChannels(c);
        setState(c, "ringing");
        // Wake the screen briefly so the call is seen straight away.
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aegis:ring");
            wl.acquire(10000);
        } catch (Exception ignored) { }
        if (canPost(c)) nm(c).notify(ID_CALL, incoming(c, CH_RING, true));
        // With "Display over other apps" allowed, open the ringing screen on top of anything.
        if (Settings.canDrawOverlays(c)) {
            try {
                Intent i = new Intent(c, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                i.putExtra("incoming", true);
                c.startActivity(i);
            } catch (Exception ignored) { }
        }
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        long t = System.currentTimeMillis() + 46000;
        PendingIntent check = broadcast(c, ACT_MISSED, 10);
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, check);
            else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, check);
        } catch (SecurityException e) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, check); }
    }

    /** App is ringing on screen itself: keep the notification, without its own sound. */
    static void showActive(Context c) {
        ensureChannels(c);
        if (canPost(c)) nm(c).notify(ID_CALL, incoming(c, CH_ACTIVE, false));
    }

    static void handled(Context c) {
        setState(c, "handled");
        nm(c).cancel(ID_CALL);
    }

    static void missed(Context c) {
        setState(c, "missed");
        nm(c).cancel(ID_CALL);
        if (!canPost(c)) return;
        ensureChannels(c);
        Notification n = new Notification.Builder(c, CH_MISSED)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Missed call from " + name(c))
                .setContentText("Your notifications briefing is waiting. Tap to call back.")
                .setColor(0xFFE0102A)
                .setCategory(Notification.CATEGORY_MISSED_CALL)
                .setContentIntent(activity(c, "brief", 11))
                .addAction(new Notification.Action.Builder(null, "Call back", activity(c, "brief", 12)).build())
                .setAutoCancel(true)
                .build();
        nm(c).notify(ID_MISSED, n);
    }

    static void clearMissed(Context c) { nm(c).cancel(ID_MISSED); }

    /** Notification shown while the wake word service is listening. */
    static Notification wakeNotification(Context c) {
        ensureChannels(c);
        String nm = name(c);
        return new Notification.Builder(c, CH_QUICK)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(nm + " · listening for \"Hey " + nm + "\"")
                .setContentText("Say \"Hey " + nm + "\" or tap to call")
                .setColor(0xFFE0102A)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setShowWhen(false)
                .setOngoing(true)
                .setContentIntent(activity(c, "callnow", 13))
                .addAction(new Notification.Action.Builder(null, "Call", activity(c, "callnow", 14)).build())
                .addAction(new Notification.Action.Builder(null, "Briefing", activity(c, "brief", 15)).build())
                .addAction(new Notification.Action.Builder(null, "Stop listening", broadcast(c, ACT_WAKE_STOP, 17)).build())
                .build();
    }

    /** Used when Android won't let the app open itself: a pop-up to tap (opens full screen when locked). */
    static void wakeFallback(Context c) {
        if (!canPost(c)) return;
        ensureChannels(c);
        PendingIntent open = activity(c, "wake", 16);
        Notification n = new Notification.Builder(c, CH_ACTIVE)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(name(c) + " is listening")
                .setContentText("Tap to talk, " + hon(c) + ".")
                .setColor(0xFFE0102A)
                .setCategory(Notification.CATEGORY_CALL)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setFullScreenIntent(open, true)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setTimeoutAfter(15000)
                .build();
        nm(c).notify(ID_WAKE_POP, n);
    }

    static void clearWakePop(Context c) { nm(c).cancel(ID_WAKE_POP); }

    static void setQuick(Context c, boolean on) {
        prefs(c).edit().putBoolean("quick", on).apply();
        if (WakeService.instance != null) return; // the wake word notification already has Call buttons
        if (!on) { nm(c).cancel(ID_QUICK); return; }
        if (!canPost(c)) return;
        ensureChannels(c);
        Notification n = new Notification.Builder(c, CH_QUICK)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(name(c) + " · standing by")
                .setContentText("Tap to call " + name(c))
                .setColor(0xFFE0102A)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setShowWhen(false)
                .setOngoing(true)
                .setContentIntent(activity(c, "callnow", 13))
                .addAction(new Notification.Action.Builder(null, "Call", activity(c, "callnow", 14)).build())
                .addAction(new Notification.Action.Builder(null, "Briefing", activity(c, "brief", 15)).build())
                .build();
        nm(c).notify(ID_QUICK, n);
    }

    static void restoreQuick(Context c) {
        if (prefs(c).getBoolean("quick", true)) setQuick(c, true);
    }
}
