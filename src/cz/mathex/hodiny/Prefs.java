package cz.mathex.hodiny;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Settings storage (weather place, calendars) and a small HTTP helper. */
final class Prefs {
    private Prefs() {}

    static SharedPreferences get(Context c) {
        return c.getSharedPreferences("hodiny", Context.MODE_PRIVATE);
    }

    /** iCal links, in order (older versions stored a single "cal_url"). */
    static java.util.List<String> calendarUrls(Context c) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            org.json.JSONArray a = new org.json.JSONArray(get(c).getString("cal_urls", "[]"));
            for (int i = 0; i < a.length(); i++) if (a.optString(i).trim().length() > 0) out.add(a.optString(i).trim());
        } catch (Exception ignored) {
        }
        String old = get(c).getString("cal_url", "").trim();
        if (out.isEmpty() && old.length() > 0) out.add(old);
        return out;
    }

    static void setCalendarUrls(Context c, java.util.List<String> urls) {
        org.json.JSONArray a = new org.json.JSONArray();
        for (String u : urls) if (u != null && u.trim().length() > 0) a.put(u.trim());
        get(c).edit().putString("cal_urls", a.toString()).remove("cal_url").remove("cal_cache").remove("cal_ts").apply();
    }

    static String weatherName(Context c) {
        return get(c).getString("w_name", "Makarska");
    }

    /** Weather query (town or "lat,lon"); default is Makarska. */
    static String weatherQuery(Context c) {
        return get(c).getString("w_query", "43.297,17.017");
    }

    static boolean clapEnabled(Context c) {
        return get(c).getBoolean("clap", false);
    }

    static void toast(final Context c, final String msg) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
            public void run() {
                android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_LONG).show();
            }
        });
    }

    static byte[] readAll(java.io.InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        in.close();
        return bo.toByteArray();
    }

    static String http(String url) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(10000);
        con.setReadTimeout(15000);
        con.setRequestProperty("User-Agent", "Hodiny/1.0");
        try {
            if (con.getResponseCode() != 200) throw new Exception("HTTP " + con.getResponseCode());
            InputStream in = con.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            con.disconnect();
        }
    }
}
