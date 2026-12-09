package cz.mathex.hodiny;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Turns recognised English text into a clock command. Pure Java (no Android), so it can be tested anywhere. */
final class VoiceCommands {
    enum Type {
        TIME, WEATHER, ALARM_SET, ALARM_QUERY, ALARM_CANCEL, TIMER, STOP, PLAY_RADIO, PLAY_MUSIC, PAUSE, NEXT, PREVIOUS,
        SLEEP_TIMER, SEA, MORNING, VOLUME, STANDBY, SHOW_CALENDAR, SHOW_WEATHER, SHOW_HOME, SHOW_ALARMS, TIMER_QUERY, TIMER_CANCEL, CALENDAR_NEXT, THANKS, UNKNOWN
    }

    static final class Command {
        Type type = Type.UNKNOWN;
        int hour = -1, minute = -1, days;  // ALARM_SET
        int seconds;                       // TIMER, SLEEP_TIMER (0 = cancel)
        String label = "";                // ALARM_SET, TIMER: optional name
        int dayOffset;                     // WEATHER: 0 today, 1 tomorrow
        int volume = -1, volumeStep;       // VOLUME: absolute 0..10, or a step
        String heard = "";

        @Override
        public String toString() {
            return type + (hour >= 0 ? " " + hour + ":" + (minute < 10 ? "0" : "") + minute : "") + (days != 0 ? " days=" + days : "")
                    + (seconds > 0 ? " " + seconds + "s" : "") + (dayOffset != 0 ? " +" + dayOffset + "d" : "")
                    + (volume >= 0 ? " vol=" + volume : "") + (volumeStep != 0 ? " step=" + volumeStep : "");
        }
    }

    /** Words the command recogniser may hear (a limited vocabulary makes the small model much more accurate). */
    static final String[] VOCAB = ("what time is it tell me the weather today tomorrow forecast temperature outside hot cold "
            + "set an a alarm alarms for at in on wake up minutes minute hours hour seconds second timer half quarter past to "
            + "cancel delete remove turn off stop pause play resume radio music volume louder quieter softer down max maximum "
            + "switch go sleep standby good night screen morning evening afternoon tonight am pm o'clock oh "
            + "every day weekdays weekend each show calendar agenda next event events home clock when is my what's whats "
            + "song songs track skip previous back last later after the sea wind windy waves water summary briefing how "
            + "thank thanks you please and zero one two three four five six seven eight nine ten eleven twelve thirteen "
            + "fourteen fifteen sixteen seventeen eighteen nineteen twenty thirty forty fifty sixty hundred").split(" ");

    private static final Map<String, Integer> ONES = new HashMap<>();
    private static final Map<String, Integer> TENS = new HashMap<>();

    static {
        String[] o = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
                "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"};
        for (int i = 0; i < o.length; i++) ONES.put(o[i], i);
        String[] t = {"twenty", "thirty", "forty", "fifty", "sixty"};
        for (int i = 0; i < t.length; i++) TENS.put(t[i], 20 + i * 10);
    }

    private VoiceCommands() {
    }

    static List<String> tokens(String text) {
        String s = text.toLowerCase().replace("[unk]", " ").replace("what's", "what is").replace("whats", "what is")
                .replace("a.m.", "am").replace("p.m.", "pm").replaceAll("[^a-z0-9' ]", " ");
        List<String> out = new ArrayList<>();
        for (String w : s.trim().split("\\s+")) if (w.length() > 0) out.add(w);
        // "a m" / "p m" as two words
        for (int i = 0; i + 1 < out.size(); i++) {
            if ((out.get(i).equals("a") || out.get(i).equals("p")) && out.get(i + 1).equals("m")) {
                out.set(i, out.get(i) + "m");
                out.remove(i + 1);
            }
        }
        return out;
    }

    private static boolean has(List<String> t, String... any) {
        for (String w : any) if (t.contains(w)) return true;
        return false;
    }

    private static boolean phrase(List<String> t, String p) {
        return Collections2.indexOf(t, Arrays.asList(p.split(" "))) >= 0;
    }

    /** Number at position i ("seven", "twenty five", "45"): {value, tokens used} or null. */
    static int[] number(List<String> t, int i) {
        if (i >= t.size()) return null;
        String w = t.get(i);
        if (w.matches("\\d{1,3}")) return new int[]{Integer.parseInt(w), 1};
        if (ONES.containsKey(w)) return new int[]{ONES.get(w), 1};
        if (TENS.containsKey(w)) {
            int v = TENS.get(w);
            if (i + 1 < t.size() && ONES.containsKey(t.get(i + 1)) && ONES.get(t.get(i + 1)) > 0 && ONES.get(t.get(i + 1)) < 10)
                return new int[]{v + ONES.get(t.get(i + 1)), 2};
            return new int[]{v, 1};
        }
        if ((w.equals("a") || w.equals("an")) && i + 1 < t.size()
                && has(t.subList(i + 1, i + 2), "minute", "hour", "second")) return new int[]{1, 1};
        return null;
    }

    /** Clock time in the text: {hour, minute} or null. */
    static int[] time(List<String> t) {
        boolean pm = has(t, "pm", "evening", "afternoon", "tonight");
        boolean am = has(t, "am", "morning");
        for (int i = 0; i < t.size(); i++) {
            String w = t.get(i);
            int h = -1, m = 0;
            if (w.equals("half") && i + 2 < t.size() && t.get(i + 1).equals("past")) {
                int[] n = number(t, i + 2);
                if (n != null) { h = n[0]; m = 30; }
            } else if (w.equals("quarter") && i + 2 < t.size() && (t.get(i + 1).equals("past") || t.get(i + 1).equals("to"))) {
                int[] n = number(t, i + 2);
                if (n != null) {
                    if (t.get(i + 1).equals("past")) { h = n[0]; m = 15; } else { h = n[0] - 1; m = 45; }
                }
            } else {
                int[] n = number(t, i);
                if (n == null) continue;
                int j = i + n[1];
                // "ten past seven", "twenty to eight"
                if (j + 1 < t.size() && (t.get(j).equals("past") || t.get(j).equals("to")) && n[0] < 60) {
                    int[] hh = number(t, j + 1);
                    if (hh != null) {
                        if (t.get(j).equals("past")) { h = hh[0]; m = n[0]; } else { h = hh[0] - 1; m = 60 - n[0]; }
                    }
                }
                if (h < 0) {
                    // "seven thirty", "seven oh five", "seven o'clock", "nineteen", "7"
                    if (j < t.size() && t.get(j).equals("minutes")) continue; // a duration, not a time
                    if (j < t.size() && (t.get(j).equals("hours") || t.get(j).equals("hour"))) continue;
                    h = n[0];
                    if (j < t.size() && t.get(j).equals("oh")) {
                        int[] mm = number(t, j + 1);
                        if (mm != null && mm[0] < 10) m = mm[0];
                    } else {
                        int[] mm = number(t, j);
                        if (mm != null && mm[0] < 60) m = mm[0];
                    }
                }
            }
            if (h < 0) continue;
            if (h == 0 && !am) h = 0;
            if (h < 0) h += 24;
            if (pm && h < 12) h += 12;
            if (am && h == 12) h = 0;
            if (h > 23 || m > 59) return null;
            return new int[]{h, m};
        }
        return null;
    }

    /** Duration in seconds ("ten minutes", "an hour", "half an hour", "one hour thirty minutes"), or 0. */
    static int duration(List<String> t) {
        if (phrase(t, "half an hour")) return 1800;
        int total = 0;
        for (int i = 0; i < t.size(); i++) {
            int[] n = number(t, i);
            if (n == null) continue;
            int j = i + n[1];
            if (j >= t.size()) break;
            String u = t.get(j);
            if (u.startsWith("hour")) total += n[0] * 3600;
            else if (u.startsWith("minute")) total += n[0] * 60;
            else if (u.startsWith("second")) total += n[0];
            else continue;
            i = j;
        }
        return total;
    }

    static Command parse(String text) {
        Command c = new Command();
        c.heard = text == null ? "" : text.replace("[unk]", "").trim();
        List<String> t = tokens(c.heard);
        if (t.isEmpty()) return c;

        if (phrase(t, "good morning") || has(t, "summary", "briefing")) {
            c.type = Type.MORNING;
            return c;
        }
        if (has(t, "sea", "waves", "wind", "windy") && !has(t, "alarm", "timer")) {
            c.type = Type.SEA;
            return c;
        }
        if (has(t, "thank", "thanks")) {
            c.type = Type.THANKS;
            return c;
        }
        // sleep timer: "sleep timer thirty minutes", "turn the music off in an hour", "cancel the sleep timer"
        boolean media = has(t, "music", "radio", "song", "songs");
        if ((has(t, "sleep") && (has(t, "timer") || duration(t) > 0))
                || (media && has(t, "off", "stop") && has(t, "in", "after") && duration(t) > 0)) {
            c.type = Type.SLEEP_TIMER;
            c.seconds = has(t, "cancel", "delete", "remove") ? 0 : duration(t);
            if (c.seconds == 0 && !has(t, "cancel", "delete", "remove", "off", "stop")) c.type = Type.UNKNOWN;
            return c;
        }
        if (has(t, "timer", "timers")) {
            if (has(t, "cancel", "delete", "remove", "stop") || phrase(t, "turn off")) {
                c.type = Type.TIMER_CANCEL;
                return c;
            }
            if (phrase(t, "how long") || phrase(t, "how much") || has(t, "left", "remaining")) {
                c.type = Type.TIMER_QUERY;
                return c;
            }
            c.seconds = duration(t);
            c.type = c.seconds > 0 ? Type.TIMER : Type.UNKNOWN;
            return c;
        }
        boolean alarmWord = has(t, "alarm", "alarms") || phrase(t, "wake me");
        if (alarmWord) {
            if (has(t, "cancel", "delete", "remove") || phrase(t, "turn off") || (has(t, "off") && !has(t, "set"))) {
                c.type = Type.ALARM_CANCEL;
                return c;
            }
            int[] tm = time(t);
            if (tm != null) {
                c.type = Type.ALARM_SET;
                c.hour = tm[0];
                c.minute = tm[1];
                if (phrase(t, "every day") || phrase(t, "each day")) c.days = 0x7F;
                else if (has(t, "weekdays")) c.days = 0x1F;
                else if (has(t, "weekend")) c.days = 0x60;
                return c;
            }
            c.type = Type.ALARM_QUERY;
            return c;
        }
        if (has(t, "show")) {
            if (has(t, "calendar", "agenda", "events")) c.type = Type.SHOW_CALENDAR;
            else if (has(t, "weather", "forecast")) c.type = Type.SHOW_WEATHER;
            else if (has(t, "alarms", "timers")) c.type = Type.SHOW_ALARMS;
            else if (has(t, "home", "clock")) c.type = Type.SHOW_HOME;
            if (c.type != Type.UNKNOWN) return c;
        }
        if (has(t, "calendar", "agenda", "event", "events")) {
            c.type = Type.CALENDAR_NEXT;
            return c;
        }
        if (has(t, "weather", "temperature", "forecast", "outside", "hot", "cold")) {
            c.type = Type.WEATHER;
            c.dayOffset = has(t, "tomorrow") ? 1 : 0;
            return c;
        }
        if (has(t, "time") && !has(t, "timer")) {
            c.type = Type.TIME;
            return c;
        }
        if (has(t, "volume", "louder", "quieter", "softer")) {
            c.type = Type.VOLUME;
            if (has(t, "max", "maximum")) c.volume = 10;
            else if (has(t, "louder", "up")) c.volumeStep = 2;
            else if (has(t, "quieter", "softer", "down")) c.volumeStep = -2;
            else {
                for (int i = 0; i < t.size(); i++) {
                    int[] n = number(t, i);
                    if (n != null && n[0] <= 10) {
                        c.volume = n[0];
                        break;
                    }
                }
                if (c.volume < 0) c.type = Type.UNKNOWN;
            }
            return c;
        }
        if (has(t, "sleep", "standby") || phrase(t, "good night") || phrase(t, "screen off")) {
            c.type = Type.STANDBY;
            return c;
        }
        if (has(t, "pause")) {
            c.type = Type.PAUSE;
            return c;
        }
        if (has(t, "stop") || (has(t, "off") && media)) {
            c.type = Type.STOP;
            return c;
        }
        if (has(t, "next", "skip")) {
            c.type = Type.NEXT;
            return c;
        }
        if (has(t, "previous") || (has(t, "back", "last") && media)) {
            c.type = Type.PREVIOUS;
            return c;
        }
        if (has(t, "radio")) {
            c.type = Type.PLAY_RADIO;
            return c;
        }
        if (has(t, "play", "resume", "music")) {
            c.type = Type.PLAY_MUSIC;
            return c;
        }
        if (phrase(t, "what time") || t.equals(Arrays.asList("time"))) c.type = Type.TIME;
        return c;
    }

    /** Small helper: index of a sub-list. */
    static final class Collections2 {
        static int indexOf(List<String> list, List<String> sub) {
            outer:
            for (int i = 0; i + sub.size() <= list.size(); i++) {
                for (int j = 0; j < sub.size(); j++) if (!list.get(i + j).equals(sub.get(j))) continue outer;
                return i;
            }
            return -1;
        }
    }
}
