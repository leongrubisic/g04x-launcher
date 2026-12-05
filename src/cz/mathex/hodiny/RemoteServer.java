package cz.mathex.hodiny;

import android.content.Context;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Small HTTP server for controlling the clock from a phone or PC on the same Wi-Fi.
 * GET / serves the control page (assets/remote.html), /api/* are JSON endpoints.
 */
final class RemoteServer {
    static final int PORT = 8080;
    private static volatile ServerSocket server;
    private static TextToSpeech tts;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private RemoteServer() {
    }

    static boolean enabled(Context c) {
        return Prefs.get(c).getBoolean("remote_on", true);
    }

    /** Starts or stops the server to match the setting. Safe to call repeatedly. */
    static synchronized void sync(final Context c) {
        final Context app = c.getApplicationContext();
        if (!enabled(app)) {
            stop();
            return;
        }
        if (server != null) return;
        try {
            final ServerSocket ss = new ServerSocket(PORT);
            ss.setReuseAddress(true);
            server = ss;
            new Thread(new Runnable() {
                public void run() {
                    while (!ss.isClosed()) {
                        try {
                            final Socket s = ss.accept();
                            new Thread(new Runnable() {
                                public void run() {
                                    handle(app, s);
                                }
                            }, "remote-conn").start();
                        } catch (Exception e) {
                            if (ss.isClosed()) break;
                        }
                    }
                }
            }, "remote-server").start();
        } catch (Exception e) {
            server = null;
        }
    }

    static synchronized void stop() {
        try {
            if (server != null) server.close();
        } catch (Exception ignored) {
        }
        server = null;
    }

    /** "http://192.168.1.23:8080" or null when not on Wi-Fi. */
    @SuppressWarnings("deprecation")
    static String address(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            int ip = wm.getConnectionInfo().getIpAddress();
            if (ip == 0) return null;
            return "http://" + (ip & 0xFF) + "." + ((ip >> 8) & 0xFF) + "." + ((ip >> 16) & 0xFF) + "."
                    + ((ip >> 24) & 0xFF) + ":" + PORT;
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ HTTP
    private static void handle(Context c, Socket s) {
        try {
            s.setSoTimeout(10000);
            InputStream in = s.getInputStream();
            String head = readHead(in);
            if (head == null) return;
            String[] lines = head.split("\r\n");
            String[] req = lines[0].split(" ");
            if (req.length < 2) return;
            String method = req[0];
            String target = req[1];
            int len = 0;
            for (int i = 1; i < lines.length; i++) {
                String l = lines[i].toLowerCase(Locale.US);
                if (l.startsWith("content-length:")) len = Integer.parseInt(l.substring(15).trim());
            }
            byte[] body = new byte[Math.min(len, 64 * 1024)];
            int got = 0;
            while (got < body.length) {
                int n = in.read(body, got, body.length - got);
                if (n < 0) break;
                got += n;
            }
            String path = target;
            Map<String, String> p = new HashMap<>();
            int q = target.indexOf('?');
            if (q >= 0) {
                path = target.substring(0, q);
                parseForm(target.substring(q + 1), p);
            }
            parseForm(new String(body, 0, got, "UTF-8"), p);

            OutputStream out = s.getOutputStream();
            if (method.equals("GET") && (path.equals("/") || path.equals("/index.html"))) {
                send(out, 200, "text/html; charset=utf-8", page(c));
            } else if (path.startsWith("/api/")) {
                JSONObject res;
                try {
                    res = api(c, method, path.substring(5), p);
                } catch (Exception e) {
                    res = new JSONObject().put("ok", false).put("error", String.valueOf(e.getMessage()));
                }
                send(out, 200, "application/json; charset=utf-8", res.toString().getBytes("UTF-8"));
            } else {
                send(out, 404, "text/plain", "not found".getBytes("UTF-8"));
            }
        } catch (Exception ignored) {
        } finally {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static String readHead(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int prev3 = 0;
        while (b.size() < 16 * 1024) {
            int ch = in.read();
            if (ch < 0) return null;
            b.write(ch);
            prev3 = ((prev3 << 8) | ch) & 0xFFFFFFFF;
            if (prev3 == 0x0D0A0D0A) return new String(b.toByteArray(), "UTF-8");
        }
        return null;
    }

    static void parseForm(String s, Map<String, String> out) {
        if (s == null || s.length() == 0) return;
        for (String kv : s.split("&")) {
            int e = kv.indexOf('=');
            try {
                if (e < 0) out.put(URLDecoder.decode(kv, "UTF-8"), "");
                else out.put(URLDecoder.decode(kv.substring(0, e), "UTF-8"), URLDecoder.decode(kv.substring(e + 1), "UTF-8"));
            } catch (Exception ignored) {
            }
        }
    }

    private static void send(OutputStream out, int code, String type, byte[] body) throws Exception {
        String head = "HTTP/1.1 " + code + (code == 200 ? " OK" : " Not Found") + "\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes("UTF-8"));
        out.write(body);
        out.flush();
    }

    private static byte[] page(Context c) throws Exception {
        return Prefs.readAll(c.getAssets().open("remote.html"));
    }

    // ------------------------------------------------------------------ API
    private static JSONObject ok() throws Exception {
        return new JSONObject().put("ok", true);
    }

    private static int num(Map<String, String> p, String k, int def) {
        try {
            return Integer.parseInt(p.get(k).trim());
        } catch (Exception e) {
            return def;
        }
    }

    static JSONObject api(final Context c, String method, String cmd, Map<String, String> p) throws Exception {
        if (cmd.equals("status")) return status(c);
        if (!method.equals("POST")) throw new Exception("use POST");
        switch (cmd) {
            case "message": {
                final String text = p.containsKey("text") ? p.get("text") : "";
                final int sec = Math.max(3, Math.min(600, num(p, "seconds", 15)));
                MainActivity.remote(new MainActivity.Remote() {
                    public void run(MainActivity a) {
                        a.showRemoteMessage(text, sec);
                    }
                });
                return ok();
            }
            case "speak": {
                final String text = p.containsKey("text") ? p.get("text") : "";
                MAIN.post(new Runnable() {
                    public void run() {
                        speak(c, text);
                    }
                });
                return ok();
            }
            case "alarm/add": {
                String[] t = (p.containsKey("time") ? p.get("time") : "").split(":");
                int h = Integer.parseInt(t[0].trim()), m = Integer.parseInt(t[1].trim());
                if (h < 0 || h > 23 || m < 0 || m > 59) throw new Exception("bad time");
                List<Alarms.Alarm> all = Alarms.load(c);
                Alarms.Alarm a = new Alarms.Alarm();
                a.id = Alarms.newId(c);
                a.hour = h;
                a.minute = m;
                a.days = num(p, "days", 0) & 0x7F;
                a.on = true;
                all.add(a);
                Alarms.save(c, all);
                refresh();
                return ok().put("id", a.id);
            }
            case "alarm/toggle":
            case "alarm/delete": {
                int id = num(p, "id", -999);
                List<Alarms.Alarm> all = Alarms.load(c);
                Alarms.Alarm a = Alarms.find(all, id);
                if (a == null) throw new Exception("no such alarm");
                if (cmd.equals("alarm/delete")) all.remove(a);
                else a.on = !a.on;
                Alarms.save(c, all);
                refresh();
                return ok();
            }
            case "radio/play": {
                JSONArray favs = favourites(c);
                int i = num(p, "i", -1);
                if (i < 0 || i >= favs.length()) throw new Exception("no such station");
                JSONObject f = favs.getJSONObject(i);
                RadioService.play(c, f.optString("name"), f.optString("url"), f.optString("favicon"));
                return ok();
            }
            case "radio/stop":
                RadioService.stop(c);
                return ok();
            case "volume": {
                AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int v = Math.max(0, Math.min(100, num(p, "v", 50)));
                am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(v * max / 100f), 0);
                return ok();
            }
            case "standby": {
                final boolean on = num(p, "on", 1) == 1;
                MainActivity.remote(new MainActivity.Remote() {
                    public void run(MainActivity a) {
                        a.remoteStandby(on);
                    }
                });
                return ok();
            }
            case "light/toggle":
                Yeelight.toggle(c, null);
                return ok();
            case "settings": {
                android.content.SharedPreferences.Editor e = Prefs.get(c).edit();
                if (p.containsKey("weather") && p.get("weather").trim().length() > 0) {
                    String w = p.get("weather").trim();
                    e.putString("w_name", w).putString("w_query", w).putLong("weather_ts", 0);
                }
                if (p.containsKey("source")) {
                    for (String k : Weather.SOURCES) {
                        if (k.equals(p.get("source"))) e.putString("weather_src", k).putLong("weather_ts", 0);
                    }
                }
                if (p.containsKey("calendar")) {
                    java.util.List<String> list = new java.util.ArrayList<>();
                    for (String line : p.get("calendar").split("[\\r\\n]+")) if (line.trim().length() > 0) list.add(line.trim());
                    e.apply();
                    Prefs.setCalendarUrls(c, list);
                    e = Prefs.get(c).edit();
                }
                if (p.containsKey("repo")) e.putString("update_repo", p.get("repo").trim());
                e.apply();
                refresh();
                return ok();
            }
        }
        throw new Exception("unknown command " + cmd);
    }

    private static JSONArray favourites(Context c) {
        try {
            return new JSONArray(c.getSharedPreferences("radio", Context.MODE_PRIVATE).getString("fav", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static JSONObject status(Context c) throws Exception {
        JSONObject o = ok();
        o.put("version", Updater.currentVersion(c));
        JSONArray al = new JSONArray();
        long now = System.currentTimeMillis();
        for (Alarms.Alarm a : Alarms.load(c)) {
            al.put(new JSONObject().put("id", a.id).put("time", a.timeText()).put("days", a.days)
                    .put("daysText", a.daysText()).put("on", a.on).put("next", a.on ? Alarms.nextTrigger(a, now) : 0));
        }
        o.put("alarms", al);
        JSONArray st = new JSONArray();
        JSONArray favs = favourites(c);
        for (int i = 0; i < favs.length(); i++) st.put(favs.getJSONObject(i).optString("name"));
        o.put("stations", st);
        o.put("playing", RadioService.nowName != null ? RadioService.nowName : JSONObject.NULL);
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        o.put("volume", Math.round(100f * am.getStreamVolume(AudioManager.STREAM_MUSIC)
                / Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))));
        o.put("weather", Prefs.weatherName(c));
        o.put("source", Weather.source(c));
        o.put("calendar", android.text.TextUtils.join("\n", Prefs.calendarUrls(c)));
        o.put("repo", Updater.repo(c));
        o.put("light", Yeelight.configured(c));
        return o;
    }

    private static void refresh() {
        MainActivity.remote(new MainActivity.Remote() {
            public void run(MainActivity a) {
                a.remoteRefresh();
            }
        });
    }

    static boolean speaking() {
        try {
            return tts != null && tts.isSpeaking();
        } catch (Exception e) {
            return false;
        }
    }

    static void speak(Context c, final String text) {
        if (text == null || text.trim().length() == 0) return;
        if (tts == null) {
            final Context app = c.getApplicationContext();
            tts = new TextToSpeech(app, new TextToSpeech.OnInitListener() {
                public void onInit(int status) {
                    if (status == TextToSpeech.SUCCESS) {
                        tts.setLanguage(Locale.ENGLISH);
                        tts.speak(text, TextToSpeech.QUEUE_ADD, null, "remote");
                    }
                }
            });
        } else {
            tts.speak(text, TextToSpeech.QUEUE_ADD, null, "remote");
        }
    }
}
