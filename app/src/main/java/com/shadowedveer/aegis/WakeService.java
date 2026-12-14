package com.shadowedveer.aegis;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.res.AssetManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Listens for "Hey AEGIS" entirely on the phone (Vosk, offline).
 * Nothing is recorded or sent anywhere; when the phrase is heard it opens AEGIS.
 */
public class WakeService extends Service implements RecognitionListener {

    static volatile WakeService instance;
    static volatile String status = "off";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private Model model;
    private SpeechService speech;
    private boolean appInFront = false;
    private boolean triggered = false;
    private long lastTrigger = 0;
    private String wakeName = "aegis";

    static void start(Context c) {
        if (c.checkSelfPermission("android.permission.RECORD_AUDIO") != PackageManager.PERMISSION_GRANTED) {
            status = "error: microphone permission needed";
            return;
        }
        try {
            c.startForegroundService(new Intent(c, WakeService.class));
        } catch (Exception e) {
            status = "error: " + e.getMessage();
        }
    }

    static void stop(Context c) {
        c.stopService(new Intent(c, WakeService.class));
    }

    /** Called by the app: pause while AEGIS is open on screen, resume when it leaves. */
    static void pauseFor(boolean appVisible) {
        WakeService s = instance;
        if (s != null) s.main.post(() -> s.setAppInFront(appVisible));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        try {
            Notification n = CallNotifs.wakeNotification(this);
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(CallNotifs.ID_QUICK, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } else {
                startForeground(CallNotifs.ID_QUICK, n);
            }
        } catch (Exception e) {
            status = "error: " + e.getMessage();
            stopSelf();
            return;
        }
        wakeName = getSharedPreferences(Scheduler.PREFS, MODE_PRIVATE)
                .getString("assistant", "AEGIS").toLowerCase(Locale.ROOT).trim();
        status = "loading";
        bg.execute(this::loadModel);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void loadModel() {
        try {
            File dir = new File(getFilesDir(), "vosk-model");
            File done = new File(dir, ".ready");
            if (!done.exists()) {
                deleteTree(dir);
                copyAssets(getAssets(), "vosk-model", dir);
                done.createNewFile();
            }
            model = new Model(dir.getAbsolutePath());
            main.post(this::listen);
        } catch (Throwable e) {
            status = "error: " + e.getMessage();
        }
    }

    private void listen() {
        if (model == null || speech != null || appInFront) {
            if (model != null && appInFront) status = "paused";
            return;
        }
        try {
            JSONArray g = new JSONArray();
            g.put("hey " + wakeName);
            g.put("okay " + wakeName);
            g.put(wakeName);
            if (wakeName.equals("aegis")) { g.put("hey ages"); g.put("hey egis"); }
            g.put("[unk]");
            Recognizer rec = new Recognizer(model, 16000.0f, g.toString());
            speech = new SpeechService(rec, 16000.0f);
            speech.startListening(this);
            triggered = false;
            status = "listening";
        } catch (Exception e) {
            status = "error: " + e.getMessage();
            speech = null;
        }
    }

    private void release() {
        if (speech != null) {
            try { speech.stop(); speech.shutdown(); } catch (Exception ignored) { }
            speech = null;
        }
    }

    private void setAppInFront(boolean front) {
        appInFront = front;
        if (front) {
            release();
            if (model != null) status = "paused";
        } else {
            listen();
        }
    }

    private boolean isWake(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty() || t.equals("[unk]")) return false;
        return t.contains(wakeName) || (wakeName.equals("aegis") && (t.contains("hey ages") || t.contains("hey egis")));
    }

    private void handle(String json, String key, boolean partial) {
        try {
            String text = new JSONObject(json).optString(key, "");
            // On partial results only react to the full "hey <name>" phrase, to avoid false alarms.
            if (partial && !text.trim().toLowerCase(Locale.ROOT).startsWith("hey ")) return;
            if (isWake(text)) trigger();
        } catch (Exception ignored) { }
    }

    private void trigger() {
        long now = System.currentTimeMillis();
        if (triggered || now - lastTrigger < 4000) return;
        triggered = true;
        lastTrigger = now;
        release();                 // free the microphone for the conversation
        status = "paused";
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Exception ignored) { }

        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra("wake", true);
        boolean opened = false;
        if (Settings.canDrawOverlays(this)) {
            try { startActivity(i); opened = true; } catch (Exception ignored) { }
        }
        if (!opened) CallNotifs.wakeFallback(this);

        // If the app never comes to the front (e.g. the pop-up was ignored), start listening again.
        main.postDelayed(() -> { if (!appInFront) { triggered = false; listen(); } }, 15000);
    }

    // ---- Vosk callbacks ----
    @Override public void onPartialResult(String hypothesis) { handle(hypothesis, "partial", true); }
    @Override public void onResult(String hypothesis) { handle(hypothesis, "text", false); }
    @Override public void onFinalResult(String hypothesis) { handle(hypothesis, "text", false); }
    @Override public void onError(Exception e) {
        status = "error: " + e.getMessage();
        release();
        main.postDelayed(this::listen, 3000);
    }
    @Override public void onTimeout() { release(); listen(); }

    @Override
    public void onDestroy() {
        instance = null;
        status = "off";
        release();
        if (model != null) { try { model.close(); } catch (Exception ignored) { } }
        bg.shutdownNow();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---- model files ----
    private static void copyAssets(AssetManager am, String path, File out) throws Exception {
        String[] list = am.list(path);
        if (list == null || list.length == 0) {
            out.getParentFile().mkdirs();
            try (InputStream in = am.open(path); OutputStream os = new FileOutputStream(out)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }
            return;
        }
        out.mkdirs();
        for (String name : list) copyAssets(am, path + "/" + name, new File(out, name));
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }
}
