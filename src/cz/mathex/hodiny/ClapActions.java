package cz.mathex.hodiny;

import android.content.Context;

import org.json.JSONObject;

import java.util.Calendar;

/** What a series of claps does: configurable per count (Settings → Microphone). */
final class ClapActions {
    // stored values stay the same as older versions (1 was the removed light)
    static final int NONE = 0, PLAY_PAUSE = 2, WAKE = 3, SAY = 4, LISTEN = 5;
    static final int[] CHOICES = {NONE, PLAY_PAUSE, WAKE, SAY, LISTEN};
    static final String[] LABELS = {"Nothing", "Play/pause", "Wake screen", "Say time", "Listen"};

    static int choiceIndex(int action) {
        for (int i = 0; i < CHOICES.length; i++) if (CHOICES[i] == action) return i;
        return 0;
    }

    // during a ringing alarm
    static final int A_NONE = 0, A_SNOOZE = 1, A_STOP = 2;
    static final String[] ALARM_LABELS = {"Nothing", "Snooze", "Stop"};

    private ClapActions() {
    }

    /** Action for 2, 3 or 4 claps. */
    static int forCount(Context c, int count) {
        int def = count == 2 ? WAKE : count == 3 ? PLAY_PAUSE : SAY;
        int v = Prefs.get(c).getInt("clap" + count, def);
        return choiceIndex(v) > 0 || v == NONE ? v : NONE;
    }

    static boolean alarmEnabled(Context c) {
        return Prefs.get(c).getBoolean("alarm_clap", true);
    }

    /** Alarm action for 2 claps, or 3+ claps. */
    static int alarmForCount(Context c, int count) {
        int n = count <= 2 ? 2 : 3;
        int v = Prefs.get(c).getInt("alarm_clap" + n, n == 2 ? A_SNOOZE : A_STOP);
        return v >= 0 && v < ALARM_LABELS.length ? v : A_NONE;
    }

    /** "It's 7:15. 9 degrees, partly cloudy." */
    static String timeAndWeather(Context c) {
        Calendar now = Calendar.getInstance();
        int m = now.get(Calendar.MINUTE);
        StringBuilder s = new StringBuilder("It's ").append(now.get(Calendar.HOUR_OF_DAY)).append(":").append(m < 10 ? "0" : "")
                .append(m).append(".");
        try {
            JSONObject w = new JSONObject(Prefs.get(c).getString("wx_model", "{}"));
            if (w.has("temp")) {
                long t = Math.round(w.getDouble("temp"));
                s.append(" ").append(t).append(Math.abs(t) == 1 ? " degree" : " degrees");
                String d = w.optString("desc");
                if (d.length() > 0) s.append(", ").append(d);
                s.append(".");
            }
        } catch (Exception ignored) {
        }
        return s.toString();
    }
}
