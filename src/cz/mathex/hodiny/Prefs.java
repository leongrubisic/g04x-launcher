package cz.mathex.hodiny;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Nastavení (město pro počasí, adresa tiskárny) a HTTP helper. */
final class Prefs {
    static final String DEFAULT_PRINTER = "http://192.168.0.101:8630";

    private Prefs() {}

    static SharedPreferences get(Context c) {
        return c.getSharedPreferences("hodiny", Context.MODE_PRIVATE);
    }

    /** Název místa zobrazený u počasí. */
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

    /** Dotaz pro wttr.in – výchozí jsou souřadnice Prahy (centrum). */
    static String weatherQuery(Context c) {
        return get(c).getString("w_query", "43.297,17.017");
    }

    static String printerUrl(Context c) {
        return get(c).getString("printer", DEFAULT_PRINTER);
    }

    static String apiToken(Context c) {
        return get(c).getString("api_token", "");
    }

    static boolean clapEnabled(Context c) {
        return get(c).getBoolean("clap", false);
    }

    static boolean morningOnAlarm(Context c) {
        return get(c).getBoolean("morning_on_alarm", true);
    }

    /** http://host:port z adresy tiskárny (např. …/clock → http://192.168.0.101:8630). */
    static String printerBase(Context c) {
        try {
            URL u = new URL(printerUrl(c));
            return u.getProtocol() + "://" + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
        } catch (Exception e) {
            return "http://192.168.0.101:8630";
        }
    }

    /**
     * Vytiskne ranní zprávu přes API thermoprint-serveru. Bez force nejvýš jednou denně (po vypnutí budíku).
     * Za den se označí až po úspěšném odeslání. Výsledek ukáže jako toast.
     * Vrací false, když je funkce vypnutá nebo chybí token.
     */
    static boolean printMorning(final Context ctx, final boolean force) {
        final Context c = ctx.getApplicationContext();
        final String token = apiToken(c);
        if (token.length() == 0) {
            if (force) toast(c, "Printer API token missing (settings)");
            return false;
        }
        if (!force && !morningOnAlarm(c)) return false;
        final String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
        if (!force && today.equals(get(c).getString("morning_printed", ""))) return false;
        final String url = printerBase(c) + "/api/print/morning";
        new Thread(new Runnable() {
            public void run() {
                String result = "Printer server unreachable (" + printerBase(c) + ")";
                for (int attempt = 0; attempt < 5; attempt++) { // Wi-Fi se po ránu může chvíli probouzet
                    int code = -1;
                    try {
                        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
                        con.setRequestMethod("POST");
                        con.setConnectTimeout(8000);
                        con.setReadTimeout(30000);
                        con.setRequestProperty("Authorization", "Bearer " + token);
                        con.setRequestProperty("Content-Type", "application/json");
                        con.setDoOutput(true);
                        OutputStream os = con.getOutputStream();
                        os.write("{}".getBytes("UTF-8"));
                        os.close();
                        code = con.getResponseCode();
                        con.disconnect();
                    } catch (Exception ignored) {
                    }
                    if (code >= 200 && code < 300) {
                        get(c).edit().putString("morning_printed", today).apply();
                        result = "🖨  Printing the morning report";
                        break;
                    }
                    if (code == 401) { result = "Printer: wrong API token"; break; }
                    if (code == 404) { result = "Server doesn't know /api/print/morning – is the printer address right?"; break; }
                    if (code == 502) result = "Printer: server couldn't load data for the morning report";
                    else if (code > 0) result = "Printer: server error " + code;
                    try {
                        Thread.sleep(10000);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
                toast(c, result);
            }
        }).start();
        return true;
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

    /** Dialog nastavení. Po uložení zavolá done (na UI vlákně). */
    static void showSettings(final Activity a, final Runnable done) {
        int pad = Ui.px(a, .05f);
        LinearLayout box = Ui.box(a, true);
        box.setPadding(pad, pad / 2, pad, 0);

        box.addView(label(a, "Weather location (town or \"lat,lon\")"));
        final EditText city = new EditText(a);
        city.setSingleLine(true);
        city.setText(weatherName(a));
        box.addView(city);

        box.addView(label(a, "thermoprint server address"));
        final EditText url = new EditText(a);
        url.setSingleLine(true);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setText(printerUrl(a));
        box.addView(url);

        box.addView(label(a, "Printer API token (thermoprint → Settings → API)"));
        final EditText token = new EditText(a);
        token.setSingleLine(true);
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        token.setText(apiToken(a));
        box.addView(token);

        TextView test = new TextView(a);
        test.setText("🖨  Test morning print (with the token above)");
        test.setTextColor(Ui.ACCENT);
        test.setPadding(0, Ui.px(a, .03f), 0, Ui.px(a, .02f));
        test.setOnClickListener(new android.view.View.OnClickListener() {
            public void onClick(android.view.View v) {
                get(a).edit().putString("api_token", token.getText().toString().trim())
                        .putString("printer", url.getText().toString().trim().length() > 0
                                ? url.getText().toString().trim() : DEFAULT_PRINTER).apply();
                if (printMorning(a, true)) android.widget.Toast.makeText(a, "Sending…", android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        box.addView(test);

        box.addView(label(a, "Yeelight / Mi LED bulb IP (empty = find automatically)"));
        final EditText bulb = new EditText(a);
        bulb.setSingleLine(true);
        bulb.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        bulb.setText(get(a).getString("bulb_ip", ""));
        box.addView(bulb);

        final android.widget.CheckBox clap = new android.widget.CheckBox(a);
        clap.setText("👏  Clap 2× = pause / play music (microphone)");
        clap.setChecked(clapEnabled(a));
        box.addView(clap);

        final TextView sens = new TextView(a);
        sens.setTextColor(Ui.DIM);
        sens.setTextSize(12);
        sens.setPadding(0, Ui.px(a, .02f), 0, 0);
        box.addView(sens);
        final android.os.Handler hh = new android.os.Handler(android.os.Looper.getMainLooper());
        final boolean[] seen = {false};
        hh.post(new Runnable() {
            public void run() {
                if (sens.isAttachedToWindow()) seen[0] = true;
                else if (seen[0]) return; // dialog zavřený
                sens.setText(MainActivity.sensorDebug() + "\nlight now: " + MainActivity.luxNow + " lx\n" + App.status(a));
                hh.postDelayed(this, 300);
            }
        });

        android.widget.ScrollView sv = new android.widget.ScrollView(a);
        sv.addView(box);

        new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Clock settings · " + Updater.currentVersion(a))
                .setNeutralButton("⟳ Update", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        Updater.check(a);
                    }
                })
                .setView(sv)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String u = url.getText().toString().trim();
                        if (u.length() == 0) u = DEFAULT_PRINTER;
                        if (!u.startsWith("http")) u = "http://" + u;
                        get(a).edit().putString("printer", u)
                                .putString("api_token", token.getText().toString().trim())
                                .putBoolean("clap", clap.isChecked())
                                .putString("bulb_ip", bulb.getText().toString().trim()).apply();
                        Alarms.schedule(a);
                        if (clap.isChecked() && a.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            a.requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 7);
                        }
                        String c = city.getText().toString().trim();
                        if (c.length() > 0 && !c.equals(weatherName(a))) {
                            get(a).edit().putString("w_name", c).putString("w_query", c)
                                    .putLong("weather_ts", 0).apply();
                        }
                        if (done != null) done.run();
                    }
                })
                .show();
    }

    private static TextView label(Activity a, String s) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextColor(Ui.DIM);
        t.setPadding(0, Ui.px(a, .03f), 0, 0);
        return t;
    }
}
