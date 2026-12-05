package cz.mathex.hodiny;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Sea and wind for the coast: waves and sea temperature (Open-Meteo Marine) plus wind with its Adriatic name
 * (bura, jugo, maestral…) and gusts (Open-Meteo). DHMZ's marine forecast has no machine-readable feed.
 */
final class Sea {
    private static final long EVERY = 60 * 60 * 1000L;
    static final int STRONG_GUST = 50; // km/h – from here on it's shown on standby

    private Sea() {
    }

    static boolean enabled(Context c) {
        return Prefs.get(c).getBoolean("sea_on", true);
    }

    /** Adriatic wind name for a direction the wind comes FROM. */
    static String windName(double deg) {
        String[] n = {"Tramontana", "Bura", "Levant", "Jugo", "Oštro", "Lebić", "Pulenat", "Maestral"};
        return n[(int) Math.floor(((deg % 360) + 360 + 22.5) % 360 / 45.0)];
    }

    /** Spoken/ASCII name (TTS reads "Oštro" badly in English). */
    static String sayName(String name) {
        return name.replace("š", "sh").replace("ć", "ch");
    }

    static int beaufort(double kmh) {
        double[] lim = {1, 6, 12, 20, 29, 39, 50, 62, 75, 89, 103, 118};
        for (int i = 0; i < lim.length; i++) if (kmh < lim[i]) return i;
        return 12;
    }

    static String seaState(double m) {
        if (m < 0.1) return "calm";
        if (m < 0.5) return "slight";
        if (m < 1.25) return "moderate";
        if (m < 2.5) return "rough";
        if (m < 4) return "very rough";
        return "high";
    }

    /** Cached model or null: {wave, sst, wind, gust, dir, name, at, hours:[{t,wave,wind,gust,dir}]}. */
    static JSONObject model(Context c) {
        try {
            String js = Prefs.get(c).getString("sea_model", null);
            return js == null ? null : new JSONObject(js);
        } catch (Exception e) {
            return null;
        }
    }

    /** Downloads at most once an hour. Background thread only. */
    static void refresh(Context c, boolean force) {
        if (!enabled(c)) return;
        long now = System.currentTimeMillis();
        if (!force && now - Prefs.get(c).getLong("sea_ts", 0) < EVERY) return;
        double lat = 43.29, lon = 17.0; // Makarska
        try {
            JSONObject w = new JSONObject(Prefs.get(c).getString("wx_model", "{}"));
            if (w.has("lat")) {
                lat = w.getDouble("lat");
                lon = w.getDouble("lon");
            }
        } catch (Exception ignored) {
        }
        String ll = String.format(Locale.US, "latitude=%.3f&longitude=%.3f", lat, lon);
        try {
            JSONObject wind = new JSONObject(Prefs.http("https://api.open-meteo.com/v1/forecast?" + ll
                    + "&hourly=wind_speed_10m,wind_direction_10m,wind_gusts_10m&wind_speed_unit=kmh&timezone=auto&forecast_days=3"))
                    .getJSONObject("hourly");
            JSONObject marine = null;
            try {
                marine = new JSONObject(Prefs.http("https://marine-api.open-meteo.com/v1/marine?" + ll
                        + "&hourly=wave_height,sea_surface_temperature&timezone=auto&forecast_days=3")).getJSONObject("hourly");
            } catch (Exception ignored) { // inland or no sea cell nearby – wind only
            }
            JSONArray times = wind.getJSONArray("time");
            String hourNow = new SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.US).format(new Date());
            JSONArray hours = new JSONArray();
            JSONObject cur = null;
            for (int i = 0; i < times.length(); i++) {
                String t = times.getString(i);
                JSONObject h = new JSONObject().put("t", t)
                        .put("wind", wind.getJSONArray("wind_speed_10m").optDouble(i, 0))
                        .put("gust", wind.getJSONArray("wind_gusts_10m").optDouble(i, 0))
                        .put("dir", wind.getJSONArray("wind_direction_10m").optDouble(i, 0));
                if (marine != null) {
                    JSONArray wh = marine.optJSONArray("wave_height"), st = marine.optJSONArray("sea_surface_temperature");
                    if (wh != null && !wh.isNull(i)) h.put("wave", wh.optDouble(i));
                    if (st != null && !st.isNull(i)) h.put("sst", st.optDouble(i));
                }
                if (t.startsWith(hourNow)) cur = h;
                if (t.compareTo(hourNow) >= 0) hours.put(h);
            }
            if (cur == null && hours.length() > 0) cur = hours.getJSONObject(0);
            if (cur == null) throw new Exception("no data");
            JSONObject m = new JSONObject(cur.toString()).put("name", windName(cur.getDouble("dir")))
                    .put("hours", hours).put("at", now);
            Prefs.get(c).edit().putString("sea_model", m.toString()).putLong("sea_ts", now).remove("sea_error").apply();
        } catch (Exception e) {
            Prefs.get(c).edit().putLong("sea_ts", now - EVERY + 10 * 60 * 1000L).putString("sea_error", String.valueOf(e.getMessage())).apply();
        }
    }

    /** "Sea 16° · waves 0.4 m · Bura 25 km/h, gusts 60" */
    static String line(Context c) {
        JSONObject m = model(c);
        if (m == null || !enabled(c)) return null;
        StringBuilder s = new StringBuilder();
        if (m.has("sst")) s.append("sea ").append(Math.round(m.optDouble("sst"))).append("°");
        if (m.has("wave")) s.append(s.length() > 0 ? " · " : "").append("waves ").append(String.format(Locale.US, "%.1f", m.optDouble("wave"))).append(" m");
        s.append(s.length() > 0 ? " · " : "").append(m.optString("name")).append(" ").append(Math.round(m.optDouble("wind")))
                .append(" km/h, gusts ").append(Math.round(m.optDouble("gust")));
        return s.toString();
    }

    /** Strongest gust in the next 12 h, as {gust, dir, hour} – or null when below STRONG_GUST. */
    static JSONObject strongSoon(Context c) {
        JSONObject m = model(c);
        if (m == null || !enabled(c)) return null;
        JSONArray hs = m.optJSONArray("hours");
        JSONObject best = null;
        for (int i = 0; hs != null && i < Math.min(12, hs.length()); i++) {
            JSONObject h = hs.optJSONObject(i);
            if (h.optDouble("gust") >= STRONG_GUST && (best == null || h.optDouble("gust") > best.optDouble("gust"))) best = h;
        }
        return best;
    }

    static String strongText(Context c) {
        JSONObject b = strongSoon(c);
        if (b == null) return null;
        String hour = b.optString("t").length() >= 13 ? b.optString("t").substring(11, 13) : "";
        String now = new SimpleDateFormat("HH", Locale.US).format(new Date());
        return "Strong " + windName(b.optDouble("dir")).toLowerCase(Locale.ENGLISH) + ", gusts " + Math.round(b.optDouble("gust"))
                + " km/h" + (hour.equals(now) ? "" : " around " + Integer.parseInt(hour) + ":00");
    }

    /** Spoken sentence for the voice assistant and the morning summary. */
    static String spoken(Context c) {
        JSONObject m = model(c);
        if (m == null) return null;
        StringBuilder s = new StringBuilder();
        double wind = m.optDouble("wind");
        if (wind < 6) s.append("The wind is calm");
        else s.append(sayName(m.optString("name"))).append(" at ").append(Math.round(wind)).append(" kilometres an hour, gusts ")
                .append(Math.round(m.optDouble("gust")));
        if (m.has("wave")) s.append(", the sea is ").append(seaState(m.optDouble("wave")))
                .append(String.format(Locale.US, " with %.1f metre waves", m.optDouble("wave")));
        if (m.has("sst")) s.append(", water ").append(Math.round(m.optDouble("sst"))).append(" degrees");
        s.append(".");
        String strong = strongText(c);
        if (strong != null && wind < STRONG_GUST) s.append(" Later: ").append(sayName(strong)).append(".");
        return s.toString();
    }
}
