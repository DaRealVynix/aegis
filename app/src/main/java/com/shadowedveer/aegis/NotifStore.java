package com.shadowedveer.aegis;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/** Keeps the latest 150 captured notifications, newest first. */
final class NotifStore {
    private static final String PREFS = "aegis_notifs";
    private static final int MAX = 150;

    private NotifStore() { }

    static synchronized void add(Context c, JSONObject o) {
        try {
            JSONArray old = load(c);
            JSONArray out = new JSONArray();
            out.put(o);
            for (int i = 0; i < old.length() && out.length() < MAX; i++) {
                JSONObject x = old.getJSONObject(i);
                boolean dup = x.optString("key").equals(o.optString("key"))
                        && x.optString("text").equals(o.optString("text"));
                if (!dup) out.put(x);
            }
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("list", out.toString()).apply();
        } catch (Exception ignored) { }
    }

    static synchronized JSONArray load(Context c) {
        try {
            return new JSONArray(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("list", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    static synchronized void clear(Context c) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("list", "[]").apply();
    }
}
