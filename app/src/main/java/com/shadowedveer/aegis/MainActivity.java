package com.shadowedveer.aegis;

import android.app.Activity;
import android.app.AlarmManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.app.NotificationManager;
import android.app.SearchManager;
import android.provider.MediaStore;
import android.database.Cursor;
import android.provider.ContactsContract;
import android.telephony.SmsManager;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    static volatile MainActivity instance;

    private WebView web;
    private TextToSpeech tts;
    private volatile boolean ttsReady = false;
    private String pendingSpeakText = null;
    private String pendingSpeakId = null;
    private SpeechRecognizer recognizer;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newCachedThreadPool();
    private long lastRms = 0;
    private volatile String pendingAction = null;
    private MediaPlayer ringPlayer;
    private ValueCallback<Uri[]> fileCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        instance = this;
        Scheduler.ensureChannel(this);
        CallNotifs.ensureChannels(this);
        CallNotifs.restoreQuick(this);

        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100);
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                try {
                    Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("image/*");
                    startActivityForResult(Intent.createChooser(i, "Choose an image"), 42);
                    return true;
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
            }
        });
        web.addJavascriptInterface(new Bridge(), "Native");
        web.loadUrl("file:///android_asset/index.html");
        setContentView(web);

        tts = new TextToSpeech(this, status -> {
            if (status != TextToSpeech.SUCCESS) return;
            tts.setLanguage(Locale.UK);
            tts.setPitch(0.9f);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { js("window.onTtsStart&&onTtsStart(" + q(id) + ")"); }
                @Override public void onDone(String id) { js("window.onTtsDone&&onTtsDone(" + q(id) + ")"); }
                @Override public void onError(String id) { js("window.onTtsDone&&onTtsDone(" + q(id) + ")"); }
            });
            ttsReady = true;
            if (pendingSpeakText != null) {
                speakNow(pendingSpeakText, pendingSpeakId);
                pendingSpeakText = null;
                pendingSpeakId = null;
            }
        });

        askPermissions();
        handleIncoming(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (handleIncoming(intent)) js("window.onNativeAction&&onNativeAction()");
    }

    private boolean handleIncoming(Intent intent) {
        if (intent == null) return false;
        String act = null;
        if (intent.getBooleanExtra("answer", false)) act = "answer";
        else if (intent.getBooleanExtra("incoming", false)) act = "incoming";
        else if (intent.getBooleanExtra("brief", false)) act = "brief";
        else if (intent.getBooleanExtra("callnow", false)) act = "call";
        else if (intent.getBooleanExtra("wake", false)) act = "wake";
        for (String k : new String[]{"answer", "incoming", "brief", "callnow", "wake"}) intent.removeExtra(k);
        if (act == null) return false;
        pendingAction = act;
        if (act.equals("incoming") || act.equals("answer") || act.equals("wake")) showOverLock(true);
        if (act.equals("wake")) CallNotifs.clearWakePop(this);
        return true;
    }

    private void showOverLock(boolean on) {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(on);
            setTurnScreenOn(on);
        } else if (on) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
    }

    private void askPermissions() {
        List<String> need = new ArrayList<>();
        if (checkSelfPermission("android.permission.RECORD_AUDIO") != PackageManager.PERMISSION_GRANTED) {
            need.add("android.permission.RECORD_AUDIO");
        }
        if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            need.add("android.permission.POST_NOTIFICATIONS");
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 1);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 42 && fileCallback != null) {
            fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data));
            fileCallback = null;
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        js("window.onPermissions&&onPermissions()");
    }

    @Override
    protected void onResume() {
        super.onResume();
        instance = this;
        js("window.onResumeApp&&onResumeApp()");
    }

    @Override
    protected void onDestroy() {
        if (instance == this) instance = null;
        if (tts != null) tts.shutdown();
        if (recognizer != null) recognizer.destroy();
        stopRingPlayer();
        io.shutdownNow();
        super.onDestroy();
    }

    void js(final String code) {
        main.post(() -> { if (web != null) web.evaluateJavascript(code, null); });
    }

    static String q(String s) { return JSONObject.quote(s == null ? "" : s); }

    private void speakNow(String text, String id) {
        int max = TextToSpeech.getMaxSpeechInputLength() - 10;
        if (text.length() > max) text = text.substring(0, max);
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id);
    }

    private void beginListening() {
        if (checkSelfPermission("android.permission.RECORD_AUDIO") != PackageManager.PERMISSION_GRANTED) {
            askPermissions();
            js("window.onSpeechError&&onSpeechError(9)");
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            js("window.onSpeechError&&onSpeechError(-1)");
            return;
        }
        if (tts != null) tts.stop();
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle b) { js("window.onSpeechState&&onSpeechState('listening')"); }
                @Override public void onBeginningOfSpeech() { js("window.onSpeechState&&onSpeechState('hearing')"); }
                @Override public void onRmsChanged(float rms) {
                    long now = System.currentTimeMillis();
                    if (now - lastRms > 70) { lastRms = now; js("window.onRms&&onRms(" + rms + ")"); }
                }
                @Override public void onBufferReceived(byte[] buffer) { }
                @Override public void onEndOfSpeech() { js("window.onSpeechState&&onSpeechState('processing')"); }
                @Override public void onError(int error) { js("window.onSpeechError&&onSpeechError(" + error + ")"); }
                @Override public void onResults(Bundle results) {
                    ArrayList<String> r = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String text = (r != null && !r.isEmpty()) ? r.get(0) : "";
                    js("window.onSpeech&&onSpeech(" + q(text) + ")");
                }
                @Override public void onPartialResults(Bundle partial) {
                    ArrayList<String> r = partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (r != null && !r.isEmpty()) js("window.onPartial&&onPartial(" + q(r.get(0)) + ")");
                }
                @Override public void onEvent(int eventType, Bundle params) { }
            });
        }
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        try {
            recognizer.startListening(i);
        } catch (Exception e) {
            js("window.onSpeechError&&onSpeechError(5)");
        }
    }

    /** Everything the HUD (index.html) can ask the phone to do. */
    class Bridge {

        // ---------- Voice out ----------
        @JavascriptInterface
        public void speak(String text, String id) {
            main.post(() -> {
                if (!ttsReady) { pendingSpeakText = text; pendingSpeakId = id; return; }
                speakNow(text, id);
            });
        }

        @JavascriptInterface
        public void stopSpeaking() { main.post(() -> { if (tts != null) tts.stop(); }); }

        @JavascriptInterface
        public void setVoice(float rate, float pitch) {
            main.post(() -> { if (tts != null) { tts.setSpeechRate(rate); tts.setPitch(pitch); } });
        }

        @JavascriptInterface
        public String listVoices() {
            JSONArray a = new JSONArray();
            try {
                if (ttsReady && tts.getVoices() != null) {
                    for (Voice v : tts.getVoices()) {
                        if (v.getLocale() != null && "en".equals(v.getLocale().getLanguage())) {
                            JSONObject o = new JSONObject();
                            o.put("name", v.getName());
                            o.put("locale", v.getLocale().toString());
                            o.put("network", v.isNetworkConnectionRequired());
                            a.put(o);
                        }
                    }
                }
            } catch (Exception ignored) { }
            return a.toString();
        }

        @JavascriptInterface
        public void setVoiceName(String name) {
            main.post(() -> {
                try {
                    if (!ttsReady || tts.getVoices() == null) return;
                    for (Voice v : tts.getVoices()) {
                        if (v.getName().equals(name)) { tts.setVoice(v); return; }
                    }
                } catch (Exception ignored) { }
            });
        }

        // ---------- Voice in ----------
        @JavascriptInterface
        public void startListening() { main.post(MainActivity.this::beginListening); }

        @JavascriptInterface
        public void stopListening() { main.post(() -> { if (recognizer != null) recognizer.stopListening(); }); }

        @JavascriptInterface
        public void cancelListening() { main.post(() -> { if (recognizer != null) recognizer.cancel(); }); }

        @JavascriptInterface
        public boolean hasMicPermission() {
            return checkSelfPermission("android.permission.RECORD_AUDIO") == PackageManager.PERMISSION_GRANTED;
        }

        @JavascriptInterface
        public void requestPermissions() { main.post(MainActivity.this::askPermissions); }

        // ---------- AI API (only api.anthropic.com and api.groq.com are allowed) ----------
        @JavascriptInterface
        public void httpPost(String url, String headersJson, String body, String cbId) {
            io.execute(() -> {
                int code = 0;
                String resp;
                HttpURLConnection c = null;
                try {
                    if (!url.startsWith("https://api.anthropic.com/") && !url.startsWith("https://api.groq.com/")) throw new Exception("Blocked host");
                    c = (HttpURLConnection) new URL(url).openConnection();
                    c.setRequestMethod("POST");
                    c.setConnectTimeout(20000);
                    c.setReadTimeout(120000);
                    c.setDoOutput(true);
                    JSONObject h = new JSONObject(headersJson);
                    Iterator<String> keys = h.keys();
                    while (keys.hasNext()) { String k = keys.next(); c.setRequestProperty(k, h.getString(k)); }
                    byte[] out = body.getBytes(StandardCharsets.UTF_8);
                    try (OutputStream os = c.getOutputStream()) { os.write(out); }
                    code = c.getResponseCode();
                    InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
                    resp = is == null ? "" : readAll(is);
                } catch (Exception e) {
                    resp = "{\"error\":{\"message\":" + q("Network error: " + e.getMessage()) + "}}";
                } finally {
                    if (c != null) c.disconnect();
                }
                js("window.__http&&__http(" + q(cbId) + "," + code + "," + q(resp) + ")");
            });
        }

        // ---------- Notifications ----------
        @JavascriptInterface
        public String getNotifications() { return NotifStore.load(MainActivity.this).toString(); }

        @JavascriptInterface
        public void clearNotifications() { NotifStore.clear(MainActivity.this); }

        @JavascriptInterface
        public boolean notifAccess() {
            String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
            return flat != null && flat.contains(getPackageName());
        }

        @JavascriptInterface
        public void openNotifAccess() {
            Intent i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        }

        // ---------- Routine / reminders ----------
        @JavascriptInterface
        public void syncRoutine(String json) {
            Scheduler.save(MainActivity.this, json);
            Scheduler.scheduleAll(MainActivity.this);
        }

        @JavascriptInterface
        public void setPersona(String assistantName, String honorific) {
            getSharedPreferences(Scheduler.PREFS, MODE_PRIVATE).edit()
                    .putString("assistant", assistantName)
                    .putString("honorific", honorific)
                    .apply();
        }

        @JavascriptInterface
        public boolean canExactAlarm() {
            if (Build.VERSION.SDK_INT < 31) return true;
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            return am.canScheduleExactAlarms();
        }

        @JavascriptInterface
        public void openExactAlarmSettings() {
            if (Build.VERSION.SDK_INT < 31) return;
            Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        }

        // ---------- Calls & messages (the HUD asks for approval before any of these) ----------
        @JavascriptInterface
        public boolean hasPerm(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

        @JavascriptInterface
        public void askPerm(String p) { main.post(() -> MainActivity.this.requestPermissions(new String[]{p}, 2)); }

        @JavascriptInterface
        public String findContacts(String query) {
            JSONArray out = new JSONArray();
            if (checkSelfPermission("android.permission.READ_CONTACTS") != PackageManager.PERMISSION_GRANTED) return out.toString();
            String[] proj = {ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER};
            List<String> seen = new ArrayList<>();
            try (Cursor c = getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?", new String[]{"%" + query.trim() + "%"},
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
                while (c != null && c.moveToNext() && out.length() < 8) {
                    String name = c.getString(0), num = c.getString(1);
                    if (num == null) continue;
                    String key = name + "|" + num.replaceAll("[^0-9+]", "");
                    if (seen.contains(key)) continue;
                    seen.add(key);
                    JSONObject o = new JSONObject();
                    o.put("name", name);
                    o.put("number", num);
                    out.put(o);
                }
            } catch (Exception ignored) { }
            return out.toString();
        }

        @JavascriptInterface
        public String placeCall(String number) {
            try {
                Uri u = Uri.parse("tel:" + Uri.encode(number));
                boolean can = checkSelfPermission("android.permission.CALL_PHONE") == PackageManager.PERMISSION_GRANTED;
                Intent i = new Intent(can ? Intent.ACTION_CALL : Intent.ACTION_DIAL, u);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return can ? "calling" : "dialer_opened";
            } catch (Exception e) {
                return "error: " + e.getMessage();
            }
        }

        @JavascriptInterface
        public String sendSms(String number, String text) {
            if (checkSelfPermission("android.permission.SEND_SMS") != PackageManager.PERMISSION_GRANTED) return "permission_needed";
            try {
                SmsManager sm = Build.VERSION.SDK_INT >= 31 ? getSystemService(SmsManager.class) : SmsManager.getDefault();
                ArrayList<String> parts = sm.divideMessage(text);
                sm.sendMultipartTextMessage(number, null, parts, null, null);
                return "sent";
            } catch (Exception e) {
                return "error: " + e.getMessage();
            }
        }

        private String whatsappPkg() {
            PackageManager pm = getPackageManager();
            for (String p : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
                try { pm.getPackageInfo(p, 0); return p; } catch (Exception ignored) { }
            }
            return null;
        }

        @JavascriptInterface
        public String whatsappMessage(String number, String text, String countryCode) {
            String pkg = whatsappPkg();
            if (pkg == null) return "not_installed";
            try {
                String n = intl(number, countryCode);
                Intent i = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://api.whatsapp.com/send?phone=" + n + "&text=" + Uri.encode(text)));
                i.setPackage(pkg);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return "opened";
            } catch (Exception e) {
                return "error: " + e.getMessage();
            }
        }

        @JavascriptInterface
        public String whatsappCall(String name, boolean video) {
            String pkg = whatsappPkg();
            if (pkg == null) return "not_installed";
            if (checkSelfPermission("android.permission.READ_CONTACTS") != PackageManager.PERMISSION_GRANTED) return "permission_needed";
            String mime = video ? "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
                                : "vnd.android.cursor.item/vnd.com.whatsapp.voip.call";
            try (Cursor c = getContentResolver().query(ContactsContract.Data.CONTENT_URI,
                    new String[]{ContactsContract.Data._ID, ContactsContract.Data.DISPLAY_NAME},
                    ContactsContract.Data.MIMETYPE + "=? AND " + ContactsContract.Data.DISPLAY_NAME + " LIKE ?",
                    new String[]{mime, "%" + name.trim() + "%"}, ContactsContract.Data.DISPLAY_NAME + " ASC")) {
                if (c == null || !c.moveToFirst()) return "not_found";
                long id = c.getLong(0);
                String who = c.getString(1);
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(Uri.parse("content://com.android.contacts/data/" + id), mime);
                i.setPackage(pkg);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return "calling " + who;
            } catch (Exception e) {
                return "error: " + e.getMessage();
            }
        }

        // ---------- YouTube & Google ----------
        private boolean installed(String pkg) {
            try { getPackageManager().getPackageInfo(pkg, 0); return true; } catch (Exception e) { return false; }
        }

        private void openUrl(String url) {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        }

        @JavascriptInterface
        public String youtube(String query, boolean music) {
            String web = "https://www.youtube.com/results?search_query=" + Uri.encode(query);
            try {
                if (music && installed("com.google.android.apps.youtube.music")) {
                    Intent i = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
                    i.setPackage("com.google.android.apps.youtube.music");
                    i.putExtra(SearchManager.QUERY, query);
                    i.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*");
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    return "playing_in_youtube_music";
                }
                if (installed("com.google.android.youtube")) {
                    Intent i = new Intent(Intent.ACTION_SEARCH);
                    i.setPackage("com.google.android.youtube");
                    i.putExtra("query", query);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    return "youtube_search_opened";
                }
                openUrl(web);
                return "opened_in_browser";
            } catch (Exception e) {
                try { openUrl(web); return "opened_in_browser"; } catch (Exception e2) { return "error: " + e2.getMessage(); }
            }
        }

        @JavascriptInterface
        public String googleSearch(String query) {
            try {
                Intent i = new Intent(Intent.ACTION_WEB_SEARCH);
                i.putExtra(SearchManager.QUERY, query);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return "opened";
            } catch (Exception e) {
                try { openUrl("https://www.google.com/search?q=" + Uri.encode(query)); return "opened_in_browser"; }
                catch (Exception e2) { return "error: " + e2.getMessage(); }
            }
        }

        // ---------- Briefing calls ----------
        @JavascriptInterface
        public String consumeAction() { String a = pendingAction; pendingAction = null; return a == null ? "" : a; }

        @JavascriptInterface
        public void callHandled() { CallNotifs.handled(MainActivity.this); }

        @JavascriptInterface
        public void callMissed() { CallNotifs.missed(MainActivity.this); }

        @JavascriptInterface
        public void clearMissed() { CallNotifs.clearMissed(MainActivity.this); }

        @JavascriptInterface
        public void setQuickNotif(boolean on) { CallNotifs.setQuick(MainActivity.this, on); }

        // ---------- "Hey AEGIS" wake word ----------
        @JavascriptInterface
        public void setWake(boolean on) {
            getSharedPreferences(Scheduler.PREFS, MODE_PRIVATE).edit().putBoolean("wake", on).apply();
            main.post(() -> {
                if (on) WakeService.start(MainActivity.this);
                else { WakeService.stop(MainActivity.this); CallNotifs.restoreQuick(MainActivity.this); }
            });
        }

        @JavascriptInterface
        public String wakeStatus() { return WakeService.status; }

        @JavascriptInterface
        public String wakeHeard() {
            long ago = WakeService.lastHeardAt == 0 ? -1 : (System.currentTimeMillis() - WakeService.lastHeardAt) / 1000;
            return WakeService.lastHeard + "|" + ago;
        }

        @JavascriptInterface
        public void wakeHold(boolean on) { WakeService.hold(on); }

        @JavascriptInterface
        public void setThemeColor(String hex) {
            main.post(() -> {
                try {
                    int c = Color.parseColor(hex);
                    getWindow().setStatusBarColor(c);
                    getWindow().setNavigationBarColor(c);
                    web.setBackgroundColor(c);
                } catch (Exception ignored) { }
            });
        }

        @JavascriptInterface
        public boolean batteryUnrestricted() {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
            return pm.isIgnoringBatteryOptimizations(getPackageName());
        }

        @JavascriptInterface
        public void openBatterySettings() {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception e) {
                Intent i = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            }
        }

        @JavascriptInterface
        public boolean canOverlay() { return Settings.canDrawOverlays(MainActivity.this); }

        @JavascriptInterface
        public void openOverlaySettings() {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        }

        @JavascriptInterface
        public void previewRing() {
            main.post(() -> {
                playRing(false);
                main.postDelayed(MainActivity.this::stopRingPlayer, 3300);
            });
        }

        @JavascriptInterface
        public void startRinging() {
            main.post(() -> {
                CallNotifs.showActive(MainActivity.this);
                playRing(true);
                try {
                    Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                    if (v != null) v.vibrate(VibrationEffect.createWaveform(new long[]{0, 700, 500, 700, 900}, 0));
                } catch (Exception ignored) { }
            });
        }

        @JavascriptInterface
        public void stopRinging() {
            main.post(() -> {
                stopRingPlayer();
                try {
                    Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                    if (v != null) v.cancel();
                } catch (Exception ignored) { }
            });
        }

        @JavascriptInterface
        public void callEnded() { main.post(() -> showOverLock(false)); }

        @JavascriptInterface
        public boolean canFullScreen() {
            if (Build.VERSION.SDK_INT < 34) return true;
            return ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).canUseFullScreenIntent();
        }

        @JavascriptInterface
        public void openFullScreenSettings() {
            if (Build.VERSION.SDK_INT < 34) return;
            Intent i = new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        }

        // ---------- Device ----------
        @JavascriptInterface
        public void vibrate(int ms) {
            try {
                Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                if (v != null) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void keepScreenOn(boolean on) {
            main.post(() -> {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        }

        @JavascriptInterface
        public String launchApp(String name) {
            try {
                PackageManager pm = getPackageManager();
                Intent i = new Intent(Intent.ACTION_MAIN);
                i.addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> list = pm.queryIntentActivities(i, 0);
                String target = name.toLowerCase(Locale.ROOT).trim();
                ResolveInfo best = null;
                int bestScore = 0;
                for (ResolveInfo r : list) {
                    String label = r.loadLabel(pm).toString().toLowerCase(Locale.ROOT);
                    int score = label.equals(target) ? 3 : label.startsWith(target) ? 2 : label.contains(target) ? 1 : 0;
                    if (score > bestScore) { best = r; bestScore = score; }
                }
                if (best == null) return "";
                Intent li = pm.getLaunchIntentForPackage(best.activityInfo.packageName);
                if (li == null) return "";
                li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(li);
                return best.loadLabel(pm).toString();
            } catch (Exception e) {
                return "";
            }
        }
    }

    private void playRing(boolean loop) {
        stopRingPlayer();
        try {
            ringPlayer = new MediaPlayer();
            ringPlayer.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            ringPlayer.setDataSource(this, CallNotifs.ringUri(this));
            ringPlayer.setLooping(loop);
            ringPlayer.prepare();
            ringPlayer.start();
        } catch (Exception e) {
            stopRingPlayer();
        }
    }

    private void stopRingPlayer() {
        if (ringPlayer != null) {
            try { ringPlayer.stop(); } catch (Exception ignored) { }
            ringPlayer.release();
            ringPlayer = null;
        }
    }

    /** 07123 456789 + "44" -> 447123456789 (WhatsApp wants full international digits). */
    static String intl(String number, String cc) {
        String n = number.trim();
        boolean plus = n.startsWith("+");
        String d = n.replaceAll("[^0-9]", "");
        if (plus) return d;
        if (d.startsWith("00")) return d.substring(2);
        String code = cc == null ? "" : cc.replaceAll("[^0-9]", "");
        if (d.startsWith("0") && !code.isEmpty()) return code + d.substring(1);
        return d;
    }

    private static String readAll(InputStream is) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
        is.close();
        return bo.toString("UTF-8");
    }
}
