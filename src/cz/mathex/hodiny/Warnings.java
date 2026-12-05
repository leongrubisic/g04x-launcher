package cz.mathex.hodiny;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Official DHMZ weather warnings (yellow / orange / red) from the MeteoAlarm feed for Croatia. */
final class Warnings {
    static final String FEED = "https://feeds.meteoalarm.org/feeds/meteoalarm-legacy-atom-croatia";
    private static final long EVERY = 30 * 60 * 1000L;
    static final int YELLOW = 2, ORANGE = 3, RED = 4;

    static final class Warning {
        String area = "", hazard = "";
        int level;
        long onset, expires;

        String text() {
            String lv = level >= RED ? "Red" : level == ORANGE ? "Orange" : "Yellow";
            return lv + " " + hazard.toLowerCase(Locale.ENGLISH) + " warning" + when();
        }

        String when() {
            long now = System.currentTimeMillis();
            if (onset > now) return " from " + fmt(onset);
            if (expires > 0) return " until " + fmt(expires);
            return "";
        }

        private static String fmt(long t) {
            Calendar c = Calendar.getInstance(), n = Calendar.getInstance();
            c.setTimeInMillis(t);
            String hm = new SimpleDateFormat("H:mm", Locale.US).format(new Date(t));
            if (c.get(Calendar.DAY_OF_YEAR) == n.get(Calendar.DAY_OF_YEAR)) return hm;
            return new SimpleDateFormat("EEE", Locale.ENGLISH).format(new Date(t)) + " " + hm;
        }

        int color() {
            return level >= RED ? 0xFFE0473A : level == ORANGE ? 0xFFF08A24 : 0xFFE8C531;
        }
    }

    private Warnings() {
    }

    static boolean enabled(Context c) {
        return Prefs.get(c).getBoolean("warn_on", true);
    }

    /** Part of the MeteoAlarm area name to match (Makarska is in the Split region). */
    static String region(Context c) {
        return Prefs.get(c).getString("warn_region", "Split");
    }

    /** Area names seen in the last download, for picking the region. */
    static List<String> areas(Context c) {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(Prefs.get(c).getString("warn_areas", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) {
        }
        return out;
    }

    static String status(Context c) {
        return Prefs.get(c).getString("warn_status", "not checked yet");
    }

    /** Warnings for our region that haven't expired, strongest first. */
    static List<Warning> active(Context c) {
        List<Warning> out = new ArrayList<>();
        if (!enabled(c)) return out;
        String reg = region(c).trim().toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        try {
            JSONArray a = new JSONArray(Prefs.get(c).getString("warn_cache", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Warning w = new Warning();
                w.area = o.optString("area");
                w.hazard = o.optString("hazard");
                w.level = o.optInt("level");
                w.onset = o.optLong("onset");
                w.expires = o.optLong("expires");
                if (w.level < YELLOW || (w.expires > 0 && w.expires < now)) continue;
                if (reg.length() > 0 && !w.area.toLowerCase(Locale.ROOT).contains(reg)) continue;
                if (w.onset > now + 36 * 3600 * 1000L) continue; // only today and tomorrow
                boolean dup = false;
                for (Warning x : out) if (x.hazard.equals(w.hazard) && x.level == w.level && x.onset == w.onset) dup = true;
                if (!dup) out.add(w);
            }
        } catch (Exception ignored) {
        }
        Collections.sort(out, new Comparator<Warning>() {
            public int compare(Warning x, Warning y) {
                if (x.level != y.level) return y.level - x.level;
                return Long.compare(x.onset, y.onset);
            }
        });
        return out;
    }

    /** Downloads the feed if the copy is older than 30 min. Call from a background thread. */
    static void refresh(Context c, boolean force) {
        if (!enabled(c)) return;
        long now = System.currentTimeMillis();
        if (!force && now - Prefs.get(c).getLong("warn_ts", 0) < EVERY) return;
        try {
            String xml = Prefs.http(FEED);
            JSONArray all = new JSONArray();
            JSONArray areas = new JSONArray();
            List<String> seen = new ArrayList<>();
            for (Warning w : parse(xml)) {
                all.put(new JSONObject().put("area", w.area).put("hazard", w.hazard).put("level", w.level)
                        .put("onset", w.onset).put("expires", w.expires));
                if (!seen.contains(w.area)) {
                    seen.add(w.area);
                    areas.put(w.area);
                }
            }
            String st = new SimpleDateFormat("d/M HH:mm", Locale.US).format(new Date()) + " · " + all.length() + " in Croatia";
            android.content.SharedPreferences.Editor e = Prefs.get(c).edit().putString("warn_cache", all.toString())
                    .putLong("warn_ts", now).putString("warn_status", st);
            if (areas.length() > 0) e.putString("warn_areas", areas.toString());
            e.apply();
        } catch (Exception ex) {
            Prefs.get(c).edit().putLong("warn_ts", now - EVERY + 5 * 60 * 1000L) // retry in 5 min
                    .putString("warn_status", "download failed: " + ex.getMessage()).apply();
        }
    }

    // ------------------------------------------------------------------ feed parsing
    private static String tag(String xml, String name) {
        Matcher m = Pattern.compile("<(?:[\\w-]+:)?" + name + "(?:\\s[^>]*)?>(.*?)</(?:[\\w-]+:)?" + name + ">",
                Pattern.DOTALL).matcher(xml);
        return m.find() ? unescape(m.group(1).trim()) : "";
    }

    /** Value of a CAP <parameter> (valueName → value), e.g. awareness_level. */
    private static String param(String xml, String name) {
        Matcher m = Pattern.compile(name + "\\s*</(?:[\\w-]+:)?valueName>\\s*<(?:[\\w-]+:)?value>(.*?)</", Pattern.DOTALL).matcher(xml);
        return m.find() ? unescape(m.group(1).trim()) : "";
    }

    private static String unescape(String s) {
        if (s.startsWith("<![CDATA[")) s = s.substring(9, Math.max(9, s.length() - 3));
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
    }

    static long time(String s) {
        if (s == null || s.length() < 19) return 0;
        String t = s.trim().replace("Z", "+00:00");
        try {
            return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).parse(t).getTime();
        } catch (Exception e) {
            try { // offset without colon, e.g. +0100
                return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).parse(t.replaceAll("([+-]\\d\\d):(\\d\\d)$", "$1$2")).getTime();
            } catch (Exception e2) {
                return 0;
            }
        }
    }

    static int level(String awareness, String title, String severity) {
        String a = (awareness + " " + title).toLowerCase(Locale.ROOT);
        if (a.contains("red")) return RED;
        if (a.contains("orange")) return ORANGE;
        if (a.contains("yellow")) return YELLOW;
        if (a.contains("green")) return 1;
        String sv = severity.toLowerCase(Locale.ROOT);
        if (sv.equals("extreme")) return RED;
        if (sv.equals("severe")) return ORANGE;
        if (sv.equals("moderate")) return YELLOW;
        return 1;
    }

    /** "Wind", "Thunderstorm", "Rain", … from awareness_type ("1; Wind") or the title/event. */
    static String hazard(String type, String title, String event) {
        if (type.contains(";")) {
            String h = type.substring(type.indexOf(';') + 1).trim();
            if (h.length() > 0) return pretty(h);
        }
        Matcher m = Pattern.compile("(?i)(?:yellow|orange|red|green)\\s+(.+?)\\s+warning").matcher(title);
        if (m.find()) return pretty(m.group(1));
        String e = event.replaceAll("(?i)\\b(moderate|severe|extreme|minor|warning|yellow|orange|red)\\b", "").trim();
        return e.length() > 0 ? pretty(e) : "Weather";
    }

    private static String pretty(String s) {
        String k = s.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        if (k.equals("coastalevent")) return "Coastal";
        if (k.equals("forestfire")) return "Forest fire";
        if (k.equals("snowice")) return "Snow/ice";
        if (k.equals("hightemperature")) return "Heat";
        if (k.equals("lowtemperature")) return "Cold";
        if (k.equals("rainflood") || k.equals("flooding")) return "Flood";
        s = s.replace('-', ' ').replaceAll("\\s+", " ").trim();
        return s.length() == 0 ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase(Locale.ENGLISH);
    }

    static List<Warning> parse(String xml) {
        List<Warning> out = new ArrayList<>();
        Matcher m = Pattern.compile("<(?:[\\w-]+:)?entry[\\s>](.*?)</(?:[\\w-]+:)?entry>", Pattern.DOTALL).matcher(xml);
        while (m.find()) {
            String e = m.group(1);
            Warning w = new Warning();
            w.area = tag(e, "areaDesc");
            String title = tag(e, "title");
            if (w.area.length() == 0) { // "… issued for Croatia - Split region"
                int i = title.lastIndexOf(" - ");
                if (i > 0) w.area = title.substring(i + 3).trim();
            }
            w.level = level(param(e, "awareness_level") + " " + tag(e, "awareness_level"), title, tag(e, "severity"));
            w.hazard = hazard(param(e, "awareness_type") + tag(e, "awareness_type"), title, tag(e, "event"));
            w.onset = time(tag(e, "onset"));
            if (w.onset == 0) w.onset = time(tag(e, "effective"));
            w.expires = time(tag(e, "expires"));
            out.add(w);
        }
        return out;
    }
}
