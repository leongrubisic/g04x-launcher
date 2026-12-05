package cz.mathex.hodiny;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/** All settings, alarms and radio favourites as one JSON file (web panel → Backup), and back. */
final class Backup {
    static final String[] FILES = {"hodiny", "alarms", "radio"};
    /** Caches and device state that shouldn't travel between installs. */
    private static final String[] SKIP = {"wx_model", "weather_ts", "cal_cache", "cal_ts", "cal_from", "cal_to",
            "last_crash", "crash_count", "last_check", "remote_pin", "snooze", "snooze_of", "auto_snoozes", "warn_cache", "warn_ts"};

    private Backup() {
    }

    private static boolean skip(String k) {
        if (k.startsWith("geo_")) return true;
        for (String s : SKIP) if (s.equals(k)) return true;
        return false;
    }

    static JSONObject export(Context c) throws Exception {
        JSONObject files = new JSONObject();
        for (String f : FILES) {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, ?> e : c.getSharedPreferences(f, Context.MODE_PRIVATE).getAll().entrySet()) {
                if (skip(e.getKey())) continue;
                Object v = e.getValue();
                String t;
                Object out = v;
                if (v instanceof String) t = "s";
                else if (v instanceof Integer) t = "i";
                else if (v instanceof Long) t = "l";
                else if (v instanceof Float) t = "f";
                else if (v instanceof Boolean) t = "b";
                else if (v instanceof Set) {
                    t = "set";
                    JSONArray a = new JSONArray();
                    for (Object x : (Set<?>) v) a.put(String.valueOf(x));
                    out = a;
                } else continue;
                o.put(e.getKey(), new JSONObject().put("t", t).put("v", out));
            }
            files.put(f, o);
        }
        return new JSONObject().put("app", "hodiny").put("version", Updater.currentVersion(c))
                .put("created", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(new java.util.Date()))
                .put("prefs", files);
    }

    /** Applies a backup; returns how many values were restored. */
    static int restore(Context c, String json) throws Exception {
        JSONObject root = new JSONObject(json);
        if (!"hodiny".equals(root.optString("app"))) throw new Exception("not a Hodiny backup");
        JSONObject files = root.getJSONObject("prefs");
        int n = 0;
        for (String f : FILES) {
            JSONObject o = files.optJSONObject(f);
            if (o == null) continue;
            SharedPreferences.Editor e = c.getSharedPreferences(f, Context.MODE_PRIVATE).edit();
            Iterator<String> keys = o.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if (skip(k)) continue;
                JSONObject v = o.getJSONObject(k);
                switch (v.optString("t")) {
                    case "s": e.putString(k, v.getString("v")); break;
                    case "i": e.putInt(k, v.getInt("v")); break;
                    case "l": e.putLong(k, v.getLong("v")); break;
                    case "f": e.putFloat(k, (float) v.getDouble("v")); break;
                    case "b": e.putBoolean(k, v.getBoolean("v")); break;
                    case "set": {
                        java.util.Set<String> set = new java.util.HashSet<>();
                        JSONArray a = v.getJSONArray("v");
                        for (int i = 0; i < a.length(); i++) set.add(a.getString(i));
                        e.putStringSet(k, set);
                        break;
                    }
                    default: continue;
                }
                n++;
            }
            e.commit();
        }
        // fresh weather and calendars for the restored places, alarms re-planned
        Prefs.get(c).edit().putLong("weather_ts", 0).remove("cal_cache").remove("cal_ts").commit();
        Alarms.schedule(c);
        return n;
    }
}
