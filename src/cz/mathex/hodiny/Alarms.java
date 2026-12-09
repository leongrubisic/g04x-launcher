package cz.mathex.hodiny;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * Our own alarms (independent of the system Clock app).
 * Stored as JSON in SharedPreferences; only the nearest one is scheduled, via setAlarmClock.
 */
final class Alarms {
    static final String[] DAY_NAMES = {"Mo", "Tu", "We", "Th", "Fr", "Sa", "Su"};
    static final int SNOOZE_MIN = 9;
    static final int SNOOZE_ID = -1;
    static final int SUNRISE_MIN = 10;

    static final class Alarm {
        int id, hour, minute, days; // days: bit 0 = Monday … bit 6 = Sunday, 0 = one-time
        boolean on = true;
        String label = "";   // title shown when it rings ("" = "Alarm")
        String sound = "";   // AlarmSounds id ("" = the default from Settings → Alarm)
        int volume = -1;     // % (-1 = default)
        int snooze = 0;      // minutes (0 = default 9)
        int fade = -1;       // gentle start in seconds (-1 = default)

        String title() {
            return label == null || label.trim().length() == 0 ? "Alarm" : label.trim();
        }

        int snoozeMin() {
            return snooze > 0 ? snooze : SNOOZE_MIN;
        }

        String daysText() {
            if (days == 0) return "once";
            if (days == 0x7F) return "every day";
            if (days == 0x1F) return "Mon – Fri";
            if (days == 0x60) return "weekend";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 7; i++) {
                if ((days & (1 << i)) != 0) {
                    if (sb.length() > 0) sb.append(" ");
                    sb.append(DAY_NAMES[i]);
                }
            }
            return sb.toString();
        }

        String timeText() {
            return hour + ":" + (minute < 10 ? "0" : "") + minute;
        }
    }

    private Alarms() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("alarms", Context.MODE_PRIVATE);
    }

    static List<Alarm> load(Context c) {
        List<Alarm> out = new ArrayList<Alarm>();
        try {
            JSONArray arr = new JSONArray(sp(c).getString("list", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Alarm a = new Alarm();
                a.id = o.getInt("id");
                a.hour = o.getInt("h");
                a.minute = o.getInt("m");
                a.days = o.optInt("d", 0);
                a.on = o.optBoolean("on", true);
                a.label = o.optString("l", "");
                a.sound = o.optString("s", "");
                a.volume = o.optInt("v", -1);
                a.snooze = o.optInt("sn", 0);
                a.fade = o.optInt("f", -1);
                out.add(a);
            }
        } catch (Exception ignored) {
        }
        java.util.Collections.sort(out, new java.util.Comparator<Alarm>() {
            public int compare(Alarm x, Alarm y) {
                return (x.hour * 60 + x.minute) - (y.hour * 60 + y.minute);
            }
        });
        return out;
    }

    static void save(Context c, List<Alarm> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Alarm a : list) {
                arr.put(new JSONObject().put("id", a.id).put("h", a.hour).put("m", a.minute).put("d", a.days).put("on", a.on)
                        .put("l", a.label == null ? "" : a.label).put("s", a.sound == null ? "" : a.sound)
                        .put("v", a.volume).put("sn", a.snooze).put("f", a.fade));
            }
        } catch (Exception ignored) {
        }
        sp(c).edit().putString("list", arr.toString()).apply();
        schedule(c);
    }

    static int newId(Context c) {
        int id = sp(c).getInt("seq", 0) + 1;
        sp(c).edit().putInt("seq", id).apply();
        return id;
    }

    static Alarm find(List<Alarm> list, int id) {
        for (Alarm a : list) if (a.id == id) return a;
        return null;
    }

    /** Next ring time for an alarm (ms), or -1. */
    static long nextTrigger(Alarm a, long now) {
        if (!a.on) return -1;
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, a.hour);
        c.set(Calendar.MINUTE, a.minute);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        for (int d = 0; d <= 7; d++) {
            if (c.getTimeInMillis() > now) {
                int idx = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7; // Monday = 0
                if (a.days == 0 || (a.days & (1 << idx)) != 0) return c.getTimeInMillis();
            }
            c.add(Calendar.DAY_OF_MONTH, 1);
        }
        return -1;
    }

    /** Next ring of a switched-on alarm (snooze not counted), or -1. */
    static long nextReal(Context c) {
        long now = System.currentTimeMillis(), best = -1;
        for (Alarm a : load(c)) {
            long t = nextTrigger(a, now);
            if (t > 0 && (best < 0 || t < best)) best = t;
        }
        return best;
    }

    static long snoozeAt(Context c) {
        return sp(c).getLong("snooze", 0);
    }

    /** Id of the alarm that is snoozed right now. */
    static int snoozeOf(Context c) {
        return sp(c).getInt("snooze_of", 0);
    }

    /** The alarm that is ringing (also through a snooze), or null for a test. */
    static Alarm byId(Context c, int id) {
        return id > 0 ? find(load(c), id) : null;
    }

    static void snooze(Context c, int alarmId) {
        Alarm a = byId(c, alarmId);
        int min = a != null ? a.snoozeMin() : SNOOZE_MIN;
        sp(c).edit().putLong("snooze", System.currentTimeMillis() + min * 60000L)
                .putInt("snooze_of", alarmId).apply();
        schedule(c);
    }

    static void clearSnooze(Context c) {
        sp(c).edit().remove("snooze").apply();
    }

    /** Time the nearest alarm (or snooze) should be scheduled for; -1 = none. */
    static long expectedNext(Context c) {
        long now = System.currentTimeMillis(), best = -1;
        for (Alarm a : load(c)) {
            long t = nextTrigger(a, now);
            if (t > 0 && (best < 0 || t < best)) best = t;
        }
        long sn = snoozeAt(c);
        if (sn > now && (best < 0 || sn < best)) best = sn;
        return best;
    }

    /** Test alarm: goes through the whole path (scheduling, service, sound, screen) in `seconds` s. */
    static long test(Context c, int seconds) {
        long at = System.currentTimeMillis() + seconds * 1000L;
        sp(c).edit().putLong("snooze", at).putInt("snooze_of", 0).apply();
        schedule(c);
        return at;
    }

    /** Schedules the nearest alarm (or snooze). Call after every change, after boot and after a time change. */
    static void schedule(Context c) {
        long now = System.currentTimeMillis();
        long best = -1;
        int bestId = 0;
        for (Alarm a : load(c)) {
            long t = nextTrigger(a, now);
            if (t > 0 && (best < 0 || t < best)) {
                best = t;
                bestId = a.id;
            }
        }
        long sn = snoozeAt(c);
        if (sn > now && (best < 0 || sn < best)) {
            best = sn;
            bestId = SNOOZE_ID;
        }
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        Intent fire = new Intent(c, AlarmReceiver.class).setAction("cz.mathex.hodiny.FIRE");
        // clears the old bulb sunrise alarm (the sunrise is now done on screen by MainActivity)
        Intent sun = new Intent(c, AlarmReceiver.class).setAction("cz.mathex.hodiny.SUNRISE");
        PendingIntent sunPi = PendingIntent.getBroadcast(c, 2, sun, PendingIntent.FLAG_UPDATE_CURRENT);
        long sunAt = best - SUNRISE_MIN * 60000L;
        am.cancel(sunPi); // the light sunrise was removed; clears one left from older versions
        if (best < 0) {
            am.cancel(PendingIntent.getBroadcast(c, 0, fire, PendingIntent.FLAG_UPDATE_CURRENT));
            return;
        }
        fire.putExtra("id", bestId);
        PendingIntent op = PendingIntent.getBroadcast(c, 0, fire, PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent show = PendingIntent.getActivity(c, 1, new Intent(c, AlarmsActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT);
        am.setAlarmClock(new AlarmManager.AlarmClockInfo(best, show), op);
    }
}
