package cz.mathex.hodiny;

import android.content.Context;
import android.media.AudioManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Carries out a voice command. Returns {text to show, text to speak (optional)}. */
final class Voice {
    private Voice() {
    }

    static boolean enabled(Context c) {
        return Prefs.get(c).getBoolean("voice", false);
    }

    private static String[] say(String s) {
        return new String[]{s, s};
    }

    private static String[] show(String s) {
        return new String[]{s};
    }

    private static String hm(int h, int m) {
        return h + ":" + (m < 10 ? "0" : "") + m;
    }

    private static String when(long t) {
        Calendar now = Calendar.getInstance(), at = Calendar.getInstance();
        at.setTimeInMillis(t);
        String time = hm(at.get(Calendar.HOUR_OF_DAY), at.get(Calendar.MINUTE));
        int days = at.get(Calendar.DAY_OF_YEAR) - now.get(Calendar.DAY_OF_YEAR)
                + 365 * (at.get(Calendar.YEAR) - now.get(Calendar.YEAR));
        if (days == 0) return time + " today";
        if (days == 1) return time + " tomorrow";
        return time + " on " + new SimpleDateFormat("EEEE", Locale.ENGLISH).format(new Date(t));
    }

    private static String duration(int sec) {
        int h = sec / 3600, m = sec % 3600 / 60, s = sec % 60;
        StringBuilder b = new StringBuilder();
        if (h > 0) b.append(h).append(h == 1 ? " hour" : " hours");
        if (m > 0) b.append(b.length() > 0 ? " " : "").append(m).append(m == 1 ? " minute" : " minutes");
        if (s > 0) b.append(b.length() > 0 ? " " : "").append(s).append(s == 1 ? " second" : " seconds");
        return b.toString();
    }

    static String[] run(MainActivity a, VoiceCommands.Command c) {
        try {
            switch (c.type) {
                case TIME: {
                    Calendar now = Calendar.getInstance();
                    return say("It's " + hm(now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE)) + ".");
                }
                case WEATHER:
                    return weather(a, c.dayOffset);
                case ALARM_SET: {
                    List<Alarms.Alarm> all = Alarms.load(a);
                    Alarms.Alarm al = new Alarms.Alarm();
                    al.id = Alarms.newId(a);
                    al.hour = c.hour;
                    al.minute = c.minute;
                    al.days = c.days;
                    al.on = true;
                    if (c.label != null) al.label = c.label;
                    all.add(al);
                    Alarms.save(a, all);
                    a.voiceRefresh();
                    String rep = c.days != 0 ? ", " + al.daysText() : "";
                    long next = Alarms.nextTrigger(al, System.currentTimeMillis());
                    return new String[]{"⏰ Alarm set for " + hm(c.hour, c.minute) + rep,
                            "Alarm set for " + when(next) + (c.days != 0 ? ", " + al.daysText() : "") + "."};
                }
                case ALARM_QUERY: {
                    long next = Alarms.expectedNext(a);
                    if (next <= 0) return say("You have no alarms set.");
                    return say("Your next alarm is at " + when(next) + ".");
                }
                case ALARM_CANCEL: {
                    List<Alarms.Alarm> all = Alarms.load(a);
                    long now = System.currentTimeMillis(), best = Long.MAX_VALUE;
                    Alarms.Alarm pick = null;
                    for (Alarms.Alarm al : all) {
                        if (!al.on) continue;
                        long t = Alarms.nextTrigger(al, now);
                        if (t > 0 && t < best) {
                            best = t;
                            pick = al;
                        }
                    }
                    if (pick == null) return say("There's no alarm switched on.");
                    pick.on = false;
                    Alarms.save(a, all);
                    a.voiceRefresh();
                    return say("Turned off the " + pick.timeText() + " alarm.");
                }
                case TIMER: {
                    Timers.Timer tm = Timers.add(a, c.seconds, c.label);
                    if (tm == null) return say("There are too many timers running.");
                    a.voiceRefresh();
                    String nm = tm.label.length() > 0 ? " " + tm.label + " timer" : " timer";
                    return new String[]{"⏱ " + Timers.clock(c.seconds * 1000L) + (tm.label.length() > 0 ? "  " + tm.label : ""),
                            "OK," + nm + " for " + Timers.spoken(c.seconds) + "."};
                }
                case TIMER_QUERY: {
                    java.util.List<Timers.Timer> ts = Timers.load(a);
                    if (ts.isEmpty()) return say("There are no timers running.");
                    long now = System.currentTimeMillis();
                    StringBuilder b = new StringBuilder();
                    for (Timers.Timer t : ts) {
                        if (b.length() > 0) b.append(", ");
                        int sec = (int) ((t.remaining(now) + 999) / 1000);
                        b.append(Timers.spoken(sec)).append(" left on ").append(t.label.length() > 0 ? "the " + t.label + " timer" : "the timer");
                        if (!t.running) b.append(", paused");
                    }
                    return say(Character.toUpperCase(b.charAt(0)) + b.substring(1) + ".");
                }
                case TIMER_CANCEL: {
                    int n = Timers.load(a).size();
                    Timers.cancelAll(a);
                    a.voiceRefresh();
                    return say(n == 0 ? "There are no timers running." : n == 1 ? "Timer cancelled." : "All timers cancelled.");
                }
                case STOP:
                    Music.stopAll(a);
                    a.voiceUi(c.type);
                    return show("Stopped");
                case PAUSE:
                    if (RadioService.nowName != null) RadioService.stop(a);
                    else Music.pause(a);
                    return show("⏸ Paused");
                case NEXT:
                    Music.next(a);
                    return show("⏭ Next");
                case PREVIOUS:
                    Music.previous(a);
                    return show("⏮ Previous");
                case PLAY_RADIO:
                    return radio(a);
                case SEA: {
                    String sea = Sea.spoken(a);
                    if (sea == null) return say("I don't have the sea forecast yet.");
                    String line = Sea.line(a);
                    return new String[]{"🌊 " + (line != null ? line : sea), sea};
                }
                case MORNING: {
                    String m = Morning.text(a);
                    return new String[]{"☀ Good morning", m};
                }
                case PLAY_MUSIC:
                    return show(Music.play(a));
                case SLEEP_TIMER: {
                    int min = (c.seconds + 59) / 60;
                    SleepTimer.set(a, min);
                    a.voiceRefresh();
                    if (min == 0) return say("Sleep timer off.");
                    return say("Music turns off in " + duration(min * 60) + ".");
                }
                case VOLUME: {
                    AudioManager am = (AudioManager) a.getSystemService(Context.AUDIO_SERVICE);
                    int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    int v = c.volume >= 0 ? Math.round(c.volume * max / 10f)
                            : cur + Math.round(c.volumeStep * max / 10f);
                    v = Math.max(0, Math.min(max, v));
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, v, AudioManager.FLAG_SHOW_UI);
                    return show("🔊 Volume " + Math.round(v * 10f / Math.max(1, max)) + " of 10");
                }
                case STANDBY:
                    a.voiceUi(c.type);
                    return say("Good night.");
                case SHOW_CALENDAR:
                case SHOW_WEATHER:
                case SHOW_ALARMS:
                case SHOW_HOME:
                    a.voiceUi(c.type);
                    return show("OK");
                case CALENDAR_NEXT: {
                    String n = a.nextEventText();
                    return say(n != null ? "Next on your calendar: " + n + "." : "Nothing on your calendar in the next two weeks.");
                }
                case THANKS:
                    return say("You're welcome.");
                default:
                    return new String[]{"Sorry, I didn't catch that.", "Sorry, I didn't catch that."};
            }
        } catch (Exception e) {
            return say("Sorry, something went wrong.");
        }
    }

    private static String[] weather(Context c, int dayOffset) throws Exception {
        String js = Prefs.get(c).getString("wx_model", null);
        if (js == null) return say("I don't have the weather yet.");
        JSONObject m = new JSONObject(js);
        String place = m.optString("place");
        if (dayOffset == 0) {
            StringBuilder s = new StringBuilder("In ").append(place).append(" it's ").append(Math.round(m.getDouble("temp")))
                    .append(" degrees, ").append(m.optString("desc")).append(".");
            if (m.has("hi")) s.append(" Today between ").append(Math.round(m.getDouble("lo"))).append(" and ")
                    .append(Math.round(m.getDouble("hi"))).append(" degrees.");
            String rain = m.optString("rain");
            if (rain.length() > 0) s.append(" Expect ").append(rain.replace("%", "percent")).append(".");
            return say(s.toString());
        }
        JSONArray days = m.optJSONArray("days");
        String target = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(System.currentTimeMillis() + dayOffset * 86400000L));
        for (int i = 0; days != null && i < days.length(); i++) {
            JSONObject d = days.getJSONObject(i);
            if (!d.getString("date").equals(target)) continue;
            String s = "Tomorrow in " + place + ": " + Weather.describe(d.getInt("cat")) + ", between "
                    + Math.round(d.getDouble("min")) + " and " + Math.round(d.getDouble("max")) + " degrees";
            String rain = d.optString("rain");
            if (rain.length() > 0) s += ", rain " + rain.replace("%", "percent");
            return say(s + ".");
        }
        return say("I don't have tomorrow's forecast yet.");
    }

    private static String[] radio(Context c) throws Exception {
        android.content.SharedPreferences sp = Prefs.get(c);
        String url = sp.getString("alarm_radio_url", ""), name = sp.getString("alarm_radio_name", "Radio"),
                icon = sp.getString("alarm_radio_favicon", "");
        if (url.length() == 0) {
            JSONArray favs = new JSONArray(c.getSharedPreferences("radio", Context.MODE_PRIVATE).getString("fav", "[]"));
            if (favs.length() == 0) return say("Mark a favourite station in Radio first.");
            JSONObject f = favs.getJSONObject(0);
            url = f.optString("url");
            name = f.optString("name");
            icon = f.optString("favicon");
        }
        RadioService.play(c, name, url, icon);
        return show("📻 " + name);
    }
}
