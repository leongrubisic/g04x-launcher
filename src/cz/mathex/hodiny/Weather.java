package cz.mathex.hodiny;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Weather from a choice of sources, turned into one model the screens draw:
 * DHMZ (Croatian Meteorological Service, default), Open-Meteo, or wttr.in.
 *
 * Model (JSON): src, srcLabel, place, station, lat, lon, temp, cat, day, desc, hi, lo, rain,
 * hours[{h, cat, day, t}], days[{date, max, min, cat, rain}], sunrise, sunset, note, updated.
 */
final class Weather {
    static final String DHMZ = "dhmz", OPEN_METEO = "openmeteo", WTTR = "wttr";
    static final String[] SOURCES = {DHMZ, OPEN_METEO, WTTR};
    static final String[] LABELS = {"DHMZ (Croatia)", "Open-Meteo", "wttr.in"};

    // condition categories
    static final int CLEAR = 0, PARTLY = 1, CLOUDY = 2, OVERCAST = 3, FOG = 4, DRIZZLE = 5, RAIN = 6,
            HEAVY_RAIN = 7, SLEET = 8, SNOW = 9, STORM = 10;

    private Weather() {
    }

    static String source(Context c) {
        String s = Prefs.get(c).getString("weather_src", DHMZ);
        for (String k : SOURCES) if (k.equals(s)) return s;
        return DHMZ;
    }

    static String label(String src) {
        for (int i = 0; i < SOURCES.length; i++) if (SOURCES[i].equals(src)) return LABELS[i];
        return src;
    }

    static int icon(int cat, boolean day) {
        switch (cat) {
            case CLEAR: return day ? R.drawable.w_sun : R.drawable.w_moon;
            case PARTLY: return day ? R.drawable.w_partly : R.drawable.w_cloud;
            case CLOUDY: case OVERCAST: return R.drawable.w_cloud;
            case FOG: return R.drawable.w_fog;
            case SNOW: case SLEET: return R.drawable.w_snow;
            case STORM: return R.drawable.w_storm;
            default: return R.drawable.w_rain;
        }
    }

    static String describe(int cat) {
        switch (cat) {
            case CLEAR: return "clear";
            case PARTLY: return "partly cloudy";
            case CLOUDY: return "cloudy";
            case OVERCAST: return "overcast";
            case FOG: return "fog";
            case DRIZZLE: return "drizzle";
            case RAIN: return "rain";
            case HEAVY_RAIN: return "heavy rain";
            case SLEET: return "sleet";
            case SNOW: return "snow";
            case STORM: return "thunderstorm";
            default: return "";
        }
    }

    /** WMO weather codes (Open-Meteo). */
    static int fromWmo(int c) {
        if (c == 0) return CLEAR;
        if (c <= 2) return PARTLY;
        if (c == 3) return OVERCAST;
        if (c == 45 || c == 48) return FOG;
        if (c >= 51 && c <= 57) return DRIZZLE;
        if (c == 65 || c == 82) return HEAVY_RAIN;
        if ((c >= 61 && c <= 67) || c == 80 || c == 81) return c == 66 || c == 67 ? SLEET : RAIN;
        if ((c >= 71 && c <= 77) || c == 85 || c == 86) return SNOW;
        if (c >= 95) return STORM;
        return CLOUDY;
    }

    /** World Weather Online codes (wttr.in). */
    static int fromWwo(int c) {
        switch (c) {
            case 113: return CLEAR;
            case 116: return PARTLY;
            case 119: return CLOUDY;
            case 122: return OVERCAST;
            case 143: case 248: case 260: return FOG;
            case 263: case 266: case 281: case 284: return DRIZZLE;
            case 302: case 305: case 308: case 356: case 359: return HEAVY_RAIN;
            case 182: case 185: case 311: case 314: case 317: case 320: case 350: case 362: case 365: case 374: case 377:
                return SLEET;
            case 179: case 227: case 230: case 323: case 326: case 329: case 332: case 335: case 338: case 368: case 371:
                return SNOW;
            case 200: case 386: case 389: case 392: case 395: return STORM;
            default: return RAIN;
        }
    }

    /** DHMZ symbol ("1".."42", "n" suffix = night), as listed for their XML feeds. */
    static int fromDhmz(String s) {
        int n;
        try {
            n = Integer.parseInt(s.trim().replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return -1;
        }
        if (n == 1) return CLEAR;
        if (n >= 2 && n <= 4) return PARTLY;
        if (n == 5) return CLOUDY;
        if (n == 6) return OVERCAST;
        if ((n >= 7 && n <= 11) || (n >= 39 && n <= 42)) return FOG;
        if (n == 12 || n == 13 || n == 26 || n == 27) return RAIN;
        if (n == 14 || n == 28 || n == 32) return HEAVY_RAIN;
        if (n == 15 || n == 25 || n == 29 || (n >= 16 && n <= 18) || n == 30 || n == 31) return STORM;
        if ((n >= 19 && n <= 21) || (n >= 33 && n <= 35)) return SLEET;
        if ((n >= 22 && n <= 24) || (n >= 36 && n <= 38)) return SNOW;
        return -1;
    }

    static boolean dhmzNight(String s) {
        return s != null && s.trim().endsWith("n");
    }

    static final String[] COMPASS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    static String compass(double deg) {
        if (Double.isNaN(deg)) return "";
        return COMPASS[(int) Math.round(((deg % 360) + 360) % 360 / 45.0) % 8];
    }

    /** Wind as "NE 15 km/h" (direction may be empty). */
    static String wind(String dir, double kmh) {
        if (Double.isNaN(kmh)) return "";
        long k = Math.round(kmh);
        if (k < 2) return "calm";
        return (dir != null && dir.length() > 0 ? dir + " " : "") + k + " km/h";
    }

    /** DHMZ station wind direction: degrees, or Croatian letters (S=north, J=south, I=east, Z=west). */
    static String dhmzDir(String v) {
        if (v == null) return "";
        v = v.trim().toUpperCase(Locale.ROOT);
        double d = dbl(v);
        if (!Double.isNaN(d)) return compass(d);
        if (v.matches("[SJIZ]{1,3}")) {
            StringBuilder b = new StringBuilder();
            for (char ch : v.toCharArray()) b.append(ch == 'S' ? 'N' : ch == 'J' ? 'S' : ch == 'I' ? 'E' : 'W');
            return b.toString();
        }
        return v.matches("[NESW]{1,3}") ? v : "";
    }

    /** DHMZ forecast wind ("NE2"): the last digit is the strength class 0–3. */
    static String dhmzWindClass(String v) {
        if (v == null || v.length() == 0) return "";
        char c = v.charAt(v.length() - 1);
        switch (c) {
            case '0': return "calm";
            case '1': return "light wind";
            case '2': return "moderate wind";
            case '3': return "strong wind";
            default: return "";
        }
    }

    static int dhmzWindLevel(String v) {
        if (v == null || v.length() == 0) return 0;
        char c = v.charAt(v.length() - 1);
        return c >= '0' && c <= '3' ? c - '0' : 0;
    }

    // ================================================================== fetching
    /** Blocking: fetch weather from the chosen source (with fallbacks) and build the model. */
    static JSONObject fetch(Context c) throws Exception {
        String src = source(c), q = Prefs.weatherQuery(c), place = Prefs.weatherName(c);
        JSONObject m;
        if (WTTR.equals(src)) {
            m = wttr(new JSONObject(http("https://wttr.in/" + URLEncoder.encode(q, "UTF-8").replace("+", "%20")
                    + "?format=j1&lang=en")), place);
        } else {
            double[] ll = locate(c, q);
            if (DHMZ.equals(src)) {
                try {
                    m = dhmz(ll, place);
                } catch (Exception e) {
                    m = openMeteo(ll, place);
                    m.put("note", "DHMZ unavailable here (" + e.getMessage() + ") – showing Open-Meteo");
                }
            } else {
                m = openMeteo(ll, place);
            }
        }
        StandbyFace.setLocation(m.getDouble("lat"), m.getDouble("lon"));
        if (!m.has("sunrise")) {
            double[] st = StandbyFace.sunTimes(Calendar.getInstance());
            m.put("sunrise", hm(st[0])).put("sunset", hm(st[1]));
        }
        m.put("updated", System.currentTimeMillis());
        return m;
    }

    private static String hm(double h) {
        int m = (int) Math.round(h * 60);
        return (m / 60) + ":" + (m % 60 < 10 ? "0" : "") + (m % 60);
    }

    /** "lat,lon" as given, or the place name geocoded once (Open-Meteo geocoding) and cached. */
    static double[] locate(Context c, String q) throws Exception {
        double[] ll = parseLatLon(q);
        if (ll != null) return ll;
        String key = "geo_" + q.trim().toLowerCase(Locale.ROOT);
        String cached = Prefs.get(c).getString(key, null);
        if (cached != null && (ll = parseLatLon(cached)) != null) return ll;
        JSONObject o = new JSONObject(http("https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&format=json&name="
                + URLEncoder.encode(q.trim(), "UTF-8")));
        JSONArray r = o.optJSONArray("results");
        if (r == null || r.length() == 0) throw new Exception("place not found: " + q);
        JSONObject p = r.getJSONObject(0);
        ll = new double[]{p.getDouble("latitude"), p.getDouble("longitude")};
        Prefs.get(c).edit().putString(key, ll[0] + "," + ll[1]).apply();
        return ll;
    }

    static double[] parseLatLon(String q) {
        if (q == null) return null;
        String[] p = q.trim().split("\\s*,\\s*");
        if (p.length != 2) return null;
        try {
            double lat = Double.parseDouble(p[0]), lon = Double.parseDouble(p[1]);
            if (Math.abs(lat) > 90 || Math.abs(lon) > 180) return null;
            return new double[]{lat, lon};
        } catch (Exception e) {
            return null;
        }
    }

    static byte[] get(String url) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(10000);
        con.setReadTimeout(20000);
        con.setRequestProperty("User-Agent", "Hodiny/3 (home clock)");
        try {
            if (con.getResponseCode() != 200) throw new Exception("HTTP " + con.getResponseCode());
            InputStream in = con.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } finally {
            con.disconnect();
        }
    }

    static String http(String url) throws Exception {
        return new String(get(url), "UTF-8");
    }

    /** DHMZ sometimes serves a wrong certificate; the feeds are public, so fall back to plain HTTP. */
    private static byte[] getDhmz(String url) throws Exception {
        try {
            return get(url);
        } catch (javax.net.ssl.SSLException e) {
            return get("http://" + url.substring("https://".length()));
        }
    }

    // ================================================================== DHMZ
    static final String DHMZ_NOW = "https://vrijeme.hr/hrvatska_n.xml";
    static final String DHMZ_7D = "https://meteo.hr/7d_graf_i_simboli.xml";

    static final class Station {
        String name;
        double lat, lon, temp = Double.NaN, humidity = Double.NaN, pressure = Double.NaN, windMs = Double.NaN;
        String symbol, windDir;
    }

    static final class Slot {
        Calendar time;
        String symbol;
        double temp = Double.NaN, rain;
        String wind;
    }

    private static XmlPullParser parser(byte[] xml) throws Exception {
        XmlPullParserFactory f = XmlPullParserFactory.newInstance();
        XmlPullParser p = f.newPullParser();
        p.setInput(new ByteArrayInputStream(xml), null); // encoding from the XML declaration
        return p;
    }

    private static double dbl(String s) {
        try {
            return Double.parseDouble(s.trim().replace(',', '.'));
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    /** All stations in hrvatska_n.xml (Hrvatska/Grad: GradIme, Lat, Lon, Podatci/Temp, Podatci/VrijemeZnak). */
    static List<Station> parseStations(byte[] xml) throws Exception {
        List<Station> out = new ArrayList<>();
        XmlPullParser p = parser(xml);
        Station cur = null;
        String tag = null;
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev == XmlPullParser.START_TAG) {
                tag = p.getName();
                if ("Grad".equals(tag)) cur = new Station();
            } else if (ev == XmlPullParser.TEXT && cur != null && tag != null) {
                String t = p.getText();
                if (t == null || t.trim().length() == 0) continue;
                switch (tag) {
                    case "GradIme": cur.name = t.trim(); break;
                    case "Lat": cur.lat = dbl(t); break;
                    case "Lon": cur.lon = dbl(t); break;
                    case "Temp": cur.temp = dbl(t); break;
                    case "VrijemeZnak": cur.symbol = t.trim(); break;
                    case "Vlaga": cur.humidity = dbl(t); break;
                    case "Tlak": cur.pressure = dbl(t); break;
                    case "VjetarBrzina": cur.windMs = dbl(t); break;
                    case "VjetarSmjer": cur.windDir = t.trim(); break;
                }
            } else if (ev == XmlPullParser.END_TAG) {
                if ("Grad".equals(p.getName()) && cur != null) {
                    if (cur.name != null) out.add(cur);
                    cur = null;
                }
                tag = null;
            }
        }
        return out;
    }

    static double km(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    static Station nearest(List<Station> all, double lat, double lon, double maxKm) {
        Station best = null;
        double bd = maxKm;
        for (Station s : all) {
            if (Double.isNaN(s.temp) || Double.isNaN(s.lat)) continue;
            double d = km(lat, lon, s.lat, s.lon);
            if (d < bd) {
                bd = d;
                best = s;
            }
        }
        return best;
    }

    /** "Zagreb-Maksimir", "ZAGREB_MAKSIMIR", "Čakovec" → comparable keys. */
    static String norm(String s) {
        if (s == null) return "";
        String u = s.toUpperCase(Locale.ROOT).replace('Č', 'C').replace('Ć', 'C').replace('Ž', 'Z').replace('Š', 'S')
                .replace('Đ', 'D');
        return u.replaceAll("[^A-Z0-9]", "");
    }

    /** Forecast slots of the first city in 7d_graf_i_simboli.xml (sedamdana/grad) whose attributes match a name. */
    static List<Slot> parse7d(byte[] xml, String... names) throws Exception {
        List<String> keys = new ArrayList<>();
        for (String n : names) if (n != null && norm(n).length() > 0) keys.add(norm(n));
        // first pass picks the city, by the order of names given
        Map<String, List<Slot>> found = new LinkedHashMap<>();
        XmlPullParser p = parser(xml);
        List<Slot> cur = null;
        Slot slot = null;
        String tag = null;
        int depth = 0;
        SimpleDateFormat df = new SimpleDateFormat("dd.MM.yyyy.", Locale.ROOT);
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev == XmlPullParser.START_TAG) {
                String name = p.getName();
                if ("grad".equalsIgnoreCase(name)) {
                    cur = null;
                    for (int i = 0; i < p.getAttributeCount() && cur == null; i++) {
                        String k = norm(p.getAttributeValue(i));
                        if (keys.contains(k) && !found.containsKey(k)) {
                            cur = new ArrayList<>();
                            found.put(k, cur);
                        }
                    }
                    depth = p.getDepth();
                } else if (cur != null && p.getDepth() == depth + 1) {
                    slot = new Slot();
                    String datum = p.getAttributeValue(null, "datum"), sat = p.getAttributeValue(null, "sat");
                    try {
                        Date d = df.parse(datum.trim());
                        Calendar c = Calendar.getInstance();
                        c.setTime(d);
                        c.set(Calendar.HOUR_OF_DAY, Integer.parseInt(sat.trim()));
                        slot.time = c;
                    } catch (Exception e) {
                        slot = null;
                    }
                }
                tag = name;
            } else if (ev == XmlPullParser.TEXT && slot != null && tag != null) {
                String t = p.getText();
                if (t == null || t.trim().length() == 0) continue;
                switch (tag) {
                    case "simbol": slot.symbol = t.trim(); break;
                    case "t_2m": slot.temp = dbl(t); break;
                    case "oborina": slot.rain = Math.max(0, dbl(t)); break;
                    case "vjetar": slot.wind = t.trim(); break;
                }
            } else if (ev == XmlPullParser.END_TAG) {
                if (cur != null && slot != null && p.getDepth() == depth + 1) {
                    if (slot.symbol != null && !Double.isNaN(slot.temp)) cur.add(slot);
                    slot = null;
                }
                if ("grad".equalsIgnoreCase(p.getName())) cur = null;
                tag = null;
            }
        }
        for (String k : keys) if (found.containsKey(k) && !found.get(k).isEmpty()) return found.get(k);
        return null;
    }

    static JSONObject dhmz(double[] ll, String place) throws Exception {
        Station st = nearest(parseStations(getDhmz(DHMZ_NOW)), ll[0], ll[1], 60);
        if (st == null) throw new Exception("no DHMZ station within 60 km");
        JSONObject m = new JSONObject();
        m.put("src", DHMZ).put("srcLabel", "DHMZ (meteo.hr)").put("place", place).put("station", st.name)
                .put("lat", ll[0]).put("lon", ll[1]).put("temp", st.temp);
        if (!Double.isNaN(st.humidity)) m.put("humidity", Math.round(st.humidity));
        if (!Double.isNaN(st.pressure)) m.put("pressure", Math.round(st.pressure));
        if (!Double.isNaN(st.windMs)) m.put("wind", wind(dhmzDir(st.windDir), st.windMs * 3.6));

        List<Slot> slots = null;
        try {
            String first = st.name.split("[-–(]")[0];
            slots = parse7d(getDhmz(DHMZ_7D), st.name, place, first);
        } catch (Exception ignored) {
        }

        long now = System.currentTimeMillis();
        int cat = fromDhmz(st.symbol == null ? "" : st.symbol);
        boolean night = dhmzNight(st.symbol);
        if (slots != null) {
            fillFromSlots(m, slots, now);
            if (cat < 0 && m.getJSONArray("hours").length() > 0) {
                JSONObject h0 = m.getJSONArray("hours").getJSONObject(0);
                cat = h0.getInt("cat");
                night = !h0.getBoolean("day");
            }
        } else {
            // no DHMZ city forecast for this place: current from DHMZ, forecast from Open-Meteo
            JSONObject om = openMeteo(ll, place);
            for (String k : new String[]{"hi", "lo", "rain", "hours", "days", "byDay", "sunrise", "sunset", "uv"}) if (om.has(k)) m.put(k, om.get(k));
            if (!m.has("feels") && om.has("feels")) m.put("feels", om.get("feels"));
            m.put("note", "Forecast: Open-Meteo (no DHMZ city forecast here)");
            if (cat < 0) cat = om.getInt("cat");
        }
        if (cat < 0) cat = CLOUDY;
        if (st.symbol == null && (slots == null || m.getJSONArray("hours").length() == 0)) {
            int hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
            night = hr < 7 || hr >= 18;
        }
        m.put("cat", cat).put("day", !night).put("desc", describe(cat));
        return m;
    }

    static void fillFromSlots(JSONObject m, List<Slot> slots, long now) throws Exception {
        SimpleDateFormat key = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        String today = key.format(new Date(now));
        JSONArray hours = new JSONArray();
        Map<String, List<Slot>> byDay = new LinkedHashMap<>();
        double rainToday = 0;
        for (Slot s : slots) {
            long t = s.time.getTimeInMillis();
            String k = key.format(s.time.getTime());
            if (k.compareTo(today) >= 0) { // whole days, so today's high/low covers the full day
                if (!byDay.containsKey(k)) byDay.put(k, new ArrayList<Slot>());
                byDay.get(k).add(s);
                if (k.equals(today) && t + 3600000L > now) rainToday += s.rain; // rain still to come
            }
            if (t > now && hours.length() < 4) {
                hours.put(new JSONObject().put("h", s.time.get(Calendar.HOUR_OF_DAY)).put("cat", Math.max(0, fromDhmz(s.symbol)))
                        .put("day", !dhmzNight(s.symbol)).put("t", s.temp));
            }
        }
        JSONArray days = new JSONArray();
        JSONObject per = new JSONObject();
        for (Map.Entry<String, List<Slot>> e : byDay.entrySet()) {
            if (days.length() >= 7) break;
            double mx = -999, mn = 999, rain = 0;
            int windLvl = 0;
            String windTxt = "";
            Slot pick = null;
            JSONArray dayHours = new JSONArray();
            for (Slot s : e.getValue()) {
                mx = Math.max(mx, s.temp);
                mn = Math.min(mn, s.temp);
                rain += s.rain;
                if (dhmzWindLevel(s.wind) >= windLvl) {
                    windLvl = dhmzWindLevel(s.wind);
                    windTxt = dhmzWindClass(s.wind);
                }
                dayHours.put(new JSONObject().put("h", s.time.get(Calendar.HOUR_OF_DAY)).put("cat", Math.max(0, fromDhmz(s.symbol)))
                        .put("day", !dhmzNight(s.symbol)).put("t", s.temp).put("rain", mm(s.rain)).put("wind", dhmzWindClass(s.wind)));
                int h = s.time.get(Calendar.HOUR_OF_DAY);
                if (pick == null || Math.abs(h - 13) < Math.abs(pick.time.get(Calendar.HOUR_OF_DAY) - 13)) pick = s;
            }
            days.put(new JSONObject().put("date", e.getKey()).put("max", mx).put("min", mn)
                    .put("cat", Math.max(0, fromDhmz(pick.symbol))).put("rain", mm(rain)).put("wind", windTxt));
            per.put(e.getKey(), dayHours);
        }
        m.put("hours", hours).put("days", days).put("byDay", per);
        if (days.length() > 0 && days.getJSONObject(0).getString("date").equals(today)) {
            JSONObject d0 = days.getJSONObject(0);
            m.put("hi", d0.getDouble("max")).put("lo", d0.getDouble("min"));
        }
        String r = mm(rainToday);
        m.put("rain", r.length() > 0 ? "rain " + r : "");
    }

    /** Precipitation total as text; nothing under 0.5 mm. */
    static String mm(double v) {
        if (v < 0.5) return "";
        return (v < 10 ? String.format(Locale.US, "%.1f", v) : String.valueOf(Math.round(v))) + " mm";
    }

    // ================================================================== Open-Meteo
    static JSONObject openMeteo(double[] ll, String place) throws Exception {
        JSONObject o = new JSONObject(http(String.format(Locale.US, "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                + "&current=temperature_2m,weather_code,is_day,apparent_temperature,relative_humidity_2m,wind_speed_10m,wind_direction_10m,pressure_msl"
                + "&hourly=temperature_2m,weather_code,is_day,precipitation_probability,wind_speed_10m,wind_direction_10m"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,precipitation_sum,"
                + "wind_speed_10m_max,wind_direction_10m_dominant,uv_index_max,sunrise,sunset"
                + "&timezone=auto&forecast_days=7", ll[0], ll[1])));
        return parseOpenMeteo(o, ll, place, System.currentTimeMillis());
    }

    static JSONObject parseOpenMeteo(JSONObject o, double[] ll, String place, long now) throws Exception {
        JSONObject m = new JSONObject();
        JSONObject cur = o.getJSONObject("current");
        int cat = fromWmo(cur.optInt("weather_code"));
        m.put("src", OPEN_METEO).put("srcLabel", "Open-Meteo").put("place", place).put("lat", ll[0]).put("lon", ll[1])
                .put("temp", cur.getDouble("temperature_2m")).put("cat", cat).put("day", cur.optInt("is_day", 1) == 1)
                .put("desc", describe(cat));
        if (cur.has("apparent_temperature")) m.put("feels", cur.getDouble("apparent_temperature"));
        if (cur.has("relative_humidity_2m")) m.put("humidity", Math.round(cur.getDouble("relative_humidity_2m")));
        if (cur.has("pressure_msl")) m.put("pressure", Math.round(cur.getDouble("pressure_msl")));
        if (cur.has("wind_speed_10m")) m.put("wind", wind(compass(cur.optDouble("wind_direction_10m")), cur.getDouble("wind_speed_10m")));

        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.ROOT);
        JSONObject hr = o.getJSONObject("hourly");
        JSONArray ht = hr.getJSONArray("time"), htemp = hr.getJSONArray("temperature_2m"), hcode = hr.getJSONArray("weather_code"),
                hday = hr.optJSONArray("is_day");
        JSONArray hprob = hr.optJSONArray("precipitation_probability"), hws = hr.optJSONArray("wind_speed_10m"),
                hwd = hr.optJSONArray("wind_direction_10m");
        JSONArray hours = new JSONArray();
        JSONObject per = new JSONObject();
        int skip = 0;
        for (int i = 0; i < ht.length(); i++) {
            String ts = ht.getString(i);
            Date d = iso.parse(ts);
            Calendar c = Calendar.getInstance();
            c.setTime(d);
            int h = c.get(Calendar.HOUR_OF_DAY);
            if (h % 3 == 0) { // every 3 hours for the day details
                String date = ts.substring(0, 10);
                if (!per.has(date)) per.put(date, new JSONArray());
                int pr = hprob != null ? hprob.optInt(i, 0) : 0;
                per.getJSONArray(date).put(new JSONObject().put("h", h).put("cat", fromWmo(hcode.optInt(i)))
                        .put("day", hday == null || hday.optInt(i, 1) == 1).put("t", htemp.optDouble(i))
                        .put("rain", pr >= 10 ? pr + " %" : "")
                        .put("wind", hws != null ? wind(compass(hwd != null ? hwd.optDouble(i) : Double.NaN), hws.optDouble(i)) : ""));
            }
            if (d.getTime() <= now || hours.length() >= 4) continue;
            if (skip++ % 3 != 2) continue; // every 3 hours, like the other sources
            hours.put(new JSONObject().put("h", h).put("cat", fromWmo(hcode.optInt(i)))
                    .put("day", hday == null || hday.optInt(i, 1) == 1).put("t", htemp.optDouble(i)));
        }
        m.put("hours", hours).put("byDay", per);

        JSONObject d = o.getJSONObject("daily");
        JSONArray time = d.getJSONArray("time"), code = d.getJSONArray("weather_code"), max = d.getJSONArray("temperature_2m_max"),
                min = d.getJSONArray("temperature_2m_min"), rain = d.optJSONArray("precipitation_probability_max");
        JSONArray wmax = d.optJSONArray("wind_speed_10m_max"), wdir = d.optJSONArray("wind_direction_10m_dominant"),
                uv = d.optJSONArray("uv_index_max"), psum = d.optJSONArray("precipitation_sum");
        JSONArray days = new JSONArray();
        for (int i = 0; i < time.length() && i < 7; i++) {
            int r = rain != null ? rain.optInt(i, 0) : 0;
            String amount = psum != null ? mm(psum.optDouble(i, 0)) : "";
            String rt = r >= 10 ? r + " %" + (amount.length() > 0 ? " · " + amount : "") : amount;
            JSONObject day = new JSONObject().put("date", time.getString(i)).put("max", max.optDouble(i)).put("min", min.optDouble(i))
                    .put("cat", fromWmo(code.optInt(i))).put("rain", rt);
            if (wmax != null) day.put("wind", wind(compass(wdir != null ? wdir.optDouble(i) : Double.NaN), wmax.optDouble(i)));
            if (uv != null && !Double.isNaN(uv.optDouble(i))) day.put("uv", Math.round(uv.optDouble(i)));
            days.put(day);
        }
        if (uv != null && !Double.isNaN(uv.optDouble(0))) m.put("uv", Math.round(uv.optDouble(0)));
        m.put("days", days);
        if (days.length() > 0) {
            m.put("hi", days.getJSONObject(0).getDouble("max")).put("lo", days.getJSONObject(0).getDouble("min"));
            int r = rain != null ? rain.optInt(0, 0) : 0;
            m.put("rain", r >= 20 ? "rain " + r + " %" : "");
        }
        try {
            m.put("sunrise", clock(d.getJSONArray("sunrise").getString(0))).put("sunset", clock(d.getJSONArray("sunset").getString(0)));
        } catch (Exception ignored) {
        }
        return m;
    }

    /** "2026-12-05T07:02" → "7:02". */
    static String clock(String iso) {
        int t = iso.indexOf('T');
        String s = t >= 0 ? iso.substring(t + 1) : iso;
        return s.startsWith("0") ? s.substring(1) : s;
    }

    // ================================================================== wttr.in
    static JSONObject wttr(JSONObject o, String place) throws Exception {
        JSONObject cur = o.getJSONArray("current_condition").getJSONObject(0);
        JSONObject m = new JSONObject();
        double lat = 43.297, lon = 17.017;
        try {
            JSONObject area = o.getJSONArray("nearest_area").getJSONObject(0);
            lat = Double.parseDouble(area.getString("latitude"));
            lon = Double.parseDouble(area.getString("longitude"));
        } catch (Exception ignored) {
        }
        int cat = fromWwo(cur.optInt("weatherCode"));
        int hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String desc = describe(cat);
        try {
            String v = cur.getJSONArray("weatherDesc").getJSONObject(0).getString("value").trim();
            if (v.length() > 0) desc = v.toLowerCase(Locale.ENGLISH);
        } catch (Exception ignored) {
        }
        m.put("src", WTTR).put("srcLabel", "wttr.in").put("place", place).put("lat", lat).put("lon", lon)
                .put("temp", cur.getDouble("temp_C")).put("cat", cat).put("day", hr >= 7 && hr < 18).put("desc", desc);
        if (cur.has("FeelsLikeC")) m.put("feels", cur.getDouble("FeelsLikeC"));
        if (cur.has("humidity")) m.put("humidity", cur.getLong("humidity"));
        if (cur.has("pressure")) m.put("pressure", cur.getLong("pressure"));
        if (cur.has("windspeedKmph")) m.put("wind", wind(cur.optString("winddir16Point"), cur.getDouble("windspeedKmph")));
        if (cur.has("uvIndex")) m.put("uv", cur.getLong("uvIndex"));

        JSONArray w = o.getJSONArray("weather");
        JSONArray hours = new JSONArray(), days = new JSONArray();
        JSONObject per = new JSONObject();
        for (int d = 0; d < w.length(); d++) {
            JSONObject day = w.getJSONObject(d);
            JSONArray hs = day.getJSONArray("hourly");
            JSONArray dayHours = new JSONArray();
            int rain = 0;
            double windMax = 0;
            String windDir = "";
            for (int i = 0; i < hs.length(); i++) {
                JSONObject h = hs.getJSONObject(i);
                int at = Integer.parseInt(h.getString("time")) / 100;
                int cr = h.optInt("chanceofrain");
                dayHours.put(new JSONObject().put("h", at).put("cat", fromWwo(h.optInt("weatherCode"))).put("day", at >= 7 && at < 18)
                        .put("t", h.getDouble("tempC")).put("rain", cr >= 10 ? cr + " %" : "")
                        .put("wind", wind(h.optString("winddir16Point"), h.optDouble("windspeedKmph"))));
                if (h.optDouble("windspeedKmph") >= windMax) {
                    windMax = h.optDouble("windspeedKmph");
                    windDir = h.optString("winddir16Point");
                }
                if (d == 0 && at + 3 > hr) rain = Math.max(rain, h.optInt("chanceofrain"));
                if (d > 0) rain = Math.max(rain, h.optInt("chanceofrain"));
                if ((d > 0 || at > hr) && hours.length() < 4) {
                    hours.put(new JSONObject().put("h", at).put("cat", fromWwo(h.optInt("weatherCode")))
                            .put("day", at >= 7 && at < 18).put("t", h.getDouble("tempC")));
                }
            }
            JSONObject noon = hs.getJSONObject(Math.min(4, hs.length() - 1));
            per.put(day.getString("date"), dayHours);
            days.put(new JSONObject().put("date", day.getString("date")).put("max", day.getDouble("maxtempC"))
                    .put("min", day.getDouble("mintempC")).put("cat", fromWwo(noon.optInt("weatherCode")))
                    .put("rain", rain >= 10 ? rain + " %" : "").put("wind", wind(windDir, windMax))
                    .put("uv", day.optLong("uvIndex", noon.optLong("uvIndex"))));
            if (d == 0) {
                m.put("hi", day.getDouble("maxtempC")).put("lo", day.getDouble("mintempC"))
                        .put("rain", rain >= 20 ? "rain " + rain + " %" : "");
                try {
                    JSONObject astro = day.getJSONArray("astronomy").getJSONObject(0);
                    m.put("sunrise", HomePages.to24(astro.getString("sunrise"))).put("sunset", HomePages.to24(astro.getString("sunset")));
                } catch (Exception ignored) {
                }
            }
        }
        m.put("hours", hours).put("days", days).put("byDay", per);
        return m;
    }
}
