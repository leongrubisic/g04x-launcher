package cz.mathex.hodiny;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Countdown timers – several at once, each with an optional name, pause and +1 min.
 * Every running timer has its own exact wake-up alarm; when it ends it rings like an alarm.
 */
final class Timers {
    static final String FIRE = "cz.mathex.hodiny.TIMER";
    static final int MAX = 8;

    static final class Timer {
        int id;
        String label = "";
        long total;   // ms it was set for
        long end;     // when it ends (running)
        long left;    // ms left (paused)
        boolean running = true;

        long remaining(long now) {
            return running ? Math.max(0, end - now) : left;
        }

        String title() {
            return label == null || label.trim().length() == 0 ? "Timer" : label.trim();
        }
    }

    private Timers() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("alarms", Context.MODE_PRIVATE);
    }

    static synchronized List<Timer> load(Context c) {
        List<Timer> out = new ArrayList<Timer>();
        try {
            JSONArray arr = new JSONArray(sp(c).getString("timers", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Timer t = new Timer();
                t.id = o.getInt("id");
                t.label = o.optString("l", "");
                t.total = o.optLong("t", 0);
                t.end = o.optLong("e", 0);
                t.left = o.optLong("left", 0);
                t.running = o.optBoolean("run", true);
                out.add(t);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static synchronized void save(Context c, List<Timer> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Timer t : list) {
                arr.put(new JSONObject().put("id", t.id).put("l", t.label == null ? "" : t.label).put("t", t.total)
                        .put("e", t.end).put("left", t.left).put("run", t.running));
            }
        } catch (Exception ignored) {
        }
        sp(c).edit().putString("timers", arr.toString()).commit();
    }

    static Timer find(List<Timer> list, int id) {
        for (Timer t : list) if (t.id == id) return t;
        return null;
    }

    /** Starts a new timer; returns it (null if there are already too many). */
    static Timer add(Context c, int seconds, String label) {
        List<Timer> all = load(c);
        if (all.size() >= MAX || seconds <= 0) return null;
        Timer t = new Timer();
        t.id = sp(c).getInt("timer_seq", 0) + 1;
        sp(c).edit().putInt("timer_seq", t.id).apply();
        t.label = label == null ? "" : label.trim();
        if (t.label.length() > 30) t.label = t.label.substring(0, 30);
        t.total = seconds * 1000L;
        t.end = System.currentTimeMillis() + t.total;
        t.running = true;
        all.add(t);
        save(c, all);
        arm(c, t);
        return t;
    }

    static void pause(Context c, int id) {
        List<Timer> all = load(c);
        Timer t = find(all, id);
        if (t == null || !t.running) return;
        t.left = t.remaining(System.currentTimeMillis());
        t.running = false;
        save(c, all);
        disarm(c, id);
    }

    static void resume(Context c, int id) {
        List<Timer> all = load(c);
        Timer t = find(all, id);
        if (t == null || t.running) return;
        t.end = System.currentTimeMillis() + t.left;
        t.running = true;
        save(c, all);
        arm(c, t);
    }

    static void addTime(Context c, int id, int seconds) {
        List<Timer> all = load(c);
        Timer t = find(all, id);
        if (t == null) return;
        if (t.running) t.end += seconds * 1000L;
        else t.left += seconds * 1000L;
        t.total += seconds * 1000L;
        save(c, all);
        if (t.running) arm(c, t);
    }

    static void cancel(Context c, int id) {
        List<Timer> all = load(c);
        Timer t = find(all, id);
        if (t != null) all.remove(t);
        save(c, all);
        disarm(c, id);
    }

    static void cancelAll(Context c) {
        for (Timer t : load(c)) disarm(c, t.id);
        save(c, new ArrayList<Timer>());
    }

    /** The timer has ended: removed from the list (the ring screen shows its name). */
    static Timer finish(Context c, int id) {
        List<Timer> all = load(c);
        Timer t = find(all, id);
        if (t != null) {
            all.remove(t);
            save(c, all);
        }
        return t;
    }

    /** Nearest running timer, or null. */
    static Timer next(Context c) {
        Timer best = null;
        for (Timer t : load(c)) if (t.running && (best == null || t.end < best.end)) best = t;
        return best;
    }

    private static PendingIntent pi(Context c, int id) {
        Intent i = new Intent(c, AlarmReceiver.class).setAction(FIRE).putExtra("timer", id);
        return PendingIntent.getBroadcast(c, 1000 + id, i, PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static void arm(Context c, Timer t) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.end, pi(c, t.id));
    }

    private static void disarm(Context c, int id) {
        ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).cancel(pi(c, id));
    }

    /** After a reboot / update: arm the running ones again; ones that ended meanwhile ring now. */
    static void reschedule(Context c) {
        long now = System.currentTimeMillis();
        for (Timer t : load(c)) {
            if (!t.running) continue;
            if (t.end <= now) t.end = now + 2000;
            arm(c, t);
        }
    }

    static String clock(long ms) {
        long s = (ms + 999) / 1000;
        long h = s / 3600, m = (s / 60) % 60, sec = s % 60;
        String mm = (h > 0 && m < 10 ? "0" : "") + m;
        return (h > 0 ? h + ":" : "") + mm + ":" + (sec < 10 ? "0" : "") + sec;
    }

    static String spoken(int seconds) {
        int h = seconds / 3600, m = (seconds / 60) % 60, s = seconds % 60;
        StringBuilder b = new StringBuilder();
        if (h > 0) b.append(h).append(h == 1 ? " hour" : " hours");
        if (m > 0) b.append(b.length() > 0 ? " " : "").append(m).append(m == 1 ? " minute" : " minutes");
        if (s > 0 || b.length() == 0) b.append(b.length() > 0 ? " " : "").append(s).append(s == 1 ? " second" : " seconds");
        return b.toString();
    }
}
