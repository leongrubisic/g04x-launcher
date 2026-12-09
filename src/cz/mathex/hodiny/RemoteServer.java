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
import java.util.Collections;
import java.util.Locale;
import java.util.Map;

/**
 * Small HTTP server for controlling the clock from a phone or PC on the same Wi-Fi.
 * GET / serves the control page (assets/remote.html), /api/* are JSON endpoints.
 */
final class RemoteServer {
    static final int PORT = 8080;
    /** Files of the "install as app" part of the panel → content type. */
    private static final Map<String, String> STATIC = new java.util.HashMap<>();

    static {
        STATIC.put("/manifest.webmanifest", "application/manifest+json");
        STATIC.put("/sw.js", "text/javascript; charset=utf-8");
        STATIC.put("/icon-192.png", "image/png");
        STATIC.put("/icon-512.png", "image/png");
    }
    private static volatile ServerSocket server;
    private static TextToSpeech tts;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private RemoteServer() {
    }

    static boolean enabled(Context c) {
        return Prefs.get(c).getBoolean("remote_on", true);
    }

    /** PIN for the panel. A random one is made on first start; an empty PIN switches the check off. */
    static String pin(Context c) {
        android.content.SharedPreferences sp = Prefs.get(c);
        if (!sp.contains("remote_pin")) {
            String p = String.format(Locale.US, "%04d", new java.security.SecureRandom().nextInt(10000));
            sp.edit().putString("remote_pin", p).apply();
            return p;
        }
        return sp.getString("remote_pin", "");
    }

    private static int fails;
    private static long lockedUntil;

    /** null when the PIN is fine, otherwise the error to send. */
    private static synchronized String checkPin(Context c, String given) {
        String want = pin(c);
        if (want.length() == 0) return null;
        long now = System.currentTimeMillis();
        if (now < lockedUntil) return "Too many wrong PINs – wait a minute";
        if (want.equals(given)) {
            fails = 0;
            return null;
        }
        if (given != null && given.length() > 0 && ++fails >= 5) {
            fails = 0;
            lockedUntil = now + 60000;
            return "Too many wrong PINs – wait a minute";
        }
        return given == null || given.length() == 0 ? "PIN required" : "Wrong PIN";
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

    /** "http://100.x.y.z:8080" when Tailscale (or another VPN in 100.64.0.0/10) is up, else null. */
    static String tailscaleAddress() {
        try {
            for (java.net.NetworkInterface ni : Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp()) continue;
                for (java.net.InetAddress a : Collections.list(ni.getInetAddresses())) {
                    byte[] b = a.getAddress();
                    if (b.length == 4 && (b[0] & 0xFF) == 100 && (b[1] & 0xC0) == 64)
                        return "http://" + a.getHostAddress() + ":" + PORT;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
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
            String givenPin = null;
            for (int i = 1; i < lines.length; i++) {
                String l = lines[i].toLowerCase(Locale.US);
                if (l.startsWith("content-length:")) len = Integer.parseInt(l.substring(15).trim());
                if (l.startsWith("x-pin:")) givenPin = lines[i].substring(6).trim();
            }
            boolean upload = target.startsWith("/api/sound/upload");
            if (upload && len > 12 * 1024 * 1024) {
                send(s.getOutputStream(), 200, "application/json; charset=utf-8",
                        "{\"ok\":false,\"error\":\"file is too big (max 12 MB)\"}".getBytes("UTF-8"));
                return;
            }
            if (upload && checkPin(c, givenPin) != null) len = 0; // don't take a big file without the password
            byte[] body = new byte[Math.min(len, upload ? 12 * 1024 * 1024 : 512 * 1024)];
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
            String raw = upload ? "" : new String(body, 0, got, "UTF-8");
            if (!path.equals("/api/restore") && !upload) parseForm(raw, p);
            if (givenPin == null && p.containsKey("pin")) givenPin = p.get("pin");

            OutputStream out = s.getOutputStream();
            if (method.equals("GET") && (path.equals("/") || path.equals("/index.html"))) {
                send(out, 200, "text/html; charset=utf-8", page(c));
            } else if (method.equals("GET") && STATIC.containsKey(path)) { // app icon, manifest, service worker
                send(out, 200, STATIC.get(path), Prefs.readAll(c.getAssets().open(path.substring(1))));
            } else if (path.startsWith("/api/")) {
                String bad = checkPin(c, givenPin);
                if (bad != null) {
                    send(out, 401, "application/json; charset=utf-8",
                            new JSONObject().put("ok", false).put("auth", true).put("error", bad).toString().getBytes("UTF-8"));
                    return;
                }
                if (path.equals("/api/backup")) {
                    String day = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new java.util.Date());
                    send(out, 200, "application/json; charset=utf-8\r\nContent-Disposition: attachment; filename=\"hodiny-backup-" + day + ".json\"",
                            Backup.export(c).toString(1).getBytes("UTF-8"));
                    return;
                }
                if (path.equals("/api/restore")) p.put("json", raw);
                JSONObject res;
                try {
                    if (upload) {
                        if (!method.equals("POST")) throw new Exception("use POST");
                        res = ok().put("id", AlarmSounds.save(c, p.get("name"), body, got));
                    } else res = api(c, method, path.substring(5), p);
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
            // a browser trying HTTPS first (TLS handshake starts with 0x16): close at once so it falls back to http
            if (b.size() == 0 && ch == 0x16) return null;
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
        String head = "HTTP/1.1 " + code + (code == 200 ? " OK" : code == 401 ? " Unauthorized" : " Not Found") + "\r\n"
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
            case "alarm/add":
            case "alarm/edit": {
                List<Alarms.Alarm> all = Alarms.load(c);
                Alarms.Alarm a;
                if (cmd.equals("alarm/edit")) {
                    a = Alarms.find(all, num(p, "id", -999));
                    if (a == null) throw new Exception("no such alarm");
                } else {
                    a = new Alarms.Alarm();
                    a.id = Alarms.newId(c);
                    all.add(a);
                }
                if (p.containsKey("time") || cmd.equals("alarm/add")) {
                    String[] t = (p.containsKey("time") ? p.get("time") : "").split(":");
                    int h = Integer.parseInt(t[0].trim()), m = Integer.parseInt(t[1].trim());
                    if (h < 0 || h > 23 || m < 0 || m > 59) throw new Exception("bad time");
                    a.hour = h;
                    a.minute = m;
                }
                if (p.containsKey("days")) a.days = num(p, "days", 0) & 0x7F;
                if (p.containsKey("label")) {
                    String l = p.get("label").trim();
                    a.label = l.length() > 30 ? l.substring(0, 30) : l;
                }
                if (p.containsKey("sound")) a.sound = p.get("sound");
                if (p.containsKey("volume")) a.volume = Math.max(-1, Math.min(100, num(p, "volume", -1)));
                if (p.containsKey("snooze")) a.snooze = Math.max(0, Math.min(60, num(p, "snooze", 0)));
                if (p.containsKey("fade")) a.fade = Math.max(-1, Math.min(600, num(p, "fade", -1)));
                a.on = true;
                Alarms.save(c, all);
                refresh();
                return ok().put("id", a.id);
            }
            case "timer/add": {
                int sec = num(p, "seconds", 0);
                if (sec <= 0 || sec > 24 * 3600) throw new Exception("bad time");
                Timers.Timer t = Timers.add(c, sec, p.get("label"));
                if (t == null) throw new Exception("up to " + Timers.MAX + " timers at once");
                refresh();
                return ok().put("id", t.id);
            }
            case "timer/pause":
                Timers.pause(c, num(p, "id", -1));
                return ok();
            case "timer/resume":
                Timers.resume(c, num(p, "id", -1));
                return ok();
            case "timer/plus":
                Timers.addTime(c, num(p, "id", -1), Math.max(1, num(p, "seconds", 60)));
                return ok();
            case "timer/cancel":
                Timers.cancel(c, num(p, "id", -1));
                refresh();
                return ok();
            case "ring/stop":
                if (RingService.ringing) RingService.send(c, RingService.DISMISS);
                return ok();
            case "sound/preview": {
                final String id = p.containsKey("id") ? p.get("id") : "";
                MAIN.post(new Runnable() {
                    public void run() {
                        AlarmSounds.preview(c, id);
                    }
                });
                return ok();
            }
            case "sound/stop":
                MAIN.post(new Runnable() {
                    public void run() {
                        AlarmSounds.stopPreview();
                    }
                });
                return ok();
            case "sound/delete": {
                String id = p.containsKey("id") ? p.get("id") : "";
                if (!AlarmSounds.delete(c, id)) throw new Exception("can't delete that sound");
                List<Alarms.Alarm> all = Alarms.load(c);
                for (Alarms.Alarm a : all) if (id.equals(a.sound)) a.sound = "";
                Alarms.save(c, all);
                if (id.equals(Prefs.get(c).getString("alarm_sound", ""))) Prefs.get(c).edit().remove("alarm_sound").apply();
                return ok();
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
            case "music/play":
                MAIN.post(new Runnable() {
                    public void run() {
                        Music.play(c);
                    }
                });
                return ok();
            case "music/pause":
                Music.pause(c);
                return ok();
            case "music/next":
                Music.next(c);
                return ok();
            case "music/prev":
                Music.previous(c);
                return ok();
            case "music/stop":
                Music.stopAll(c);
                return ok();
            case "sleep": {
                final int min = Math.max(0, Math.min(240, num(p, "min", 0)));
                MAIN.post(new Runnable() {
                    public void run() {
                        SleepTimer.set(c, min);
                        refresh();
                    }
                });
                return ok();
            }
            case "restore": {
                int n = Backup.restore(c, p.get("json"));
                MAIN.post(new Runnable() {
                    public void run() {
                        RemoteServer.sync(c);
                        refresh();
                    }
                });
                return ok().put("restored", n);
            }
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
                if (p.containsKey("sunrise")) e.putInt("sunrise_min", Math.max(0, Math.min(60, num(p, "sunrise", 15))));
                if (p.containsKey("aikey") && p.get("aikey").trim().length() > 0)
                    e.putString("ai_key", p.get("aikey").trim()).putBoolean("ai_on", true);
                if (p.containsKey("region")) e.putString("warn_region", p.get("region").trim()).putLong("warn_ts", 0);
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
                    .put("daysText", a.daysText()).put("on", a.on).put("next", a.on ? Alarms.nextTrigger(a, now) : 0)
                    .put("label", a.label).put("sound", a.sound).put("soundName", AlarmSounds.name(c, a.sound))
                    .put("volume", a.volume).put("snooze", a.snooze).put("fade", a.fade));
        }
        o.put("alarms", al);
        o.put("snoozedUntil", Alarms.snoozeAt(c) > now ? Alarms.snoozeAt(c) : 0);
        o.put("ringing", RingService.ringing ? RingService.title : null);
        JSONArray tm = new JSONArray();
        for (Timers.Timer t : Timers.load(c)) {
            tm.put(new JSONObject().put("id", t.id).put("label", t.title()).put("total", t.total)
                    .put("left", t.remaining(now)).put("running", t.running));
        }
        o.put("timers", tm);
        JSONArray sn = new JSONArray();
        for (AlarmSounds.Sound x : AlarmSounds.list(c)) {
            sn.put(new JSONObject().put("id", x.id).put("name", x.name).put("own", x.uploaded));
        }
        o.put("sounds", sn);
        o.put("defaultSound", AlarmSounds.name(c, Prefs.get(c).getString("alarm_sound", "")));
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
        o.put("sleep", SleepTimer.minutesLeft());
        o.put("ai", Ai.enabled(c));
        o.put("voiceState", VoiceListener.state);
        o.put("voiceLog", new JSONArray(VoiceListener.wakeLog()));
        o.put("memory", MemoryGuard.summary(c));
        String sea = Sea.line(c);
        o.put("sea", sea != null ? sea : "");
        String wind = Sea.strongText(c);
        o.put("wind", wind != null ? wind : "");
        o.put("sunrise", Prefs.get(c).getInt("sunrise_min", 15));
        o.put("region", Warnings.region(c));
        JSONArray warn = new JSONArray();
        for (Warnings.Warning w : Warnings.active(c)) warn.put(new JSONObject().put("text", w.text()).put("level", w.level));
        o.put("warnings", warn);
        android.media.session.MediaController m = Music.external(c);
        if (m != null) {
            android.media.MediaMetadata md = m.getMetadata();
            o.put("music", new JSONObject().put("app", Music.label(c, m.getPackageName())).put("playing", Music.playing(m))
                    .put("title", md != null && md.getString(android.media.MediaMetadata.METADATA_KEY_TITLE) != null
                            ? md.getString(android.media.MediaMetadata.METADATA_KEY_TITLE) : "")
                    .put("artist", md != null && md.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST) != null
                            ? md.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST) : ""));
        } else {
            String mp = Music.pkg(c);
            o.put("music", mp == null ? JSONObject.NULL : new JSONObject().put("app", Music.label(c, mp)).put("playing", false)
                    .put("title", "").put("artist", ""));
        }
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

    private static final java.util.Map<String, Runnable> afterSpeech = new java.util.concurrent.ConcurrentHashMap<>();
    private static int utterances;

    /** Speaks, then runs done on the main thread (also when speaking isn't possible). */
    static void speak(Context c, final String text, final Runnable done) {
        if (text == null || text.trim().length() == 0) {
            if (done != null) MAIN.post(done);
            return;
        }
        final String id = "u" + (++utterances);
        if (done != null) {
            afterSpeech.put(id, done);
            MAIN.postDelayed(new Runnable() { // safety net: no TTS engine / no callback
                public void run() {
                    Runnable r = afterSpeech.remove(id);
                    if (r != null) r.run();
                }
            }, 5000 + text.length() * 120L);
        }
        speakId(c, text, id);
    }

    static void speak(Context c, final String text) {
        speak(c, text, null);
    }

    private static void speakId(Context c, final String text, final String id) {
        if (text == null || text.trim().length() == 0) return;
        if (tts == null) {
            final Context app = c.getApplicationContext();
            tts = new TextToSpeech(app, new TextToSpeech.OnInitListener() {
                public void onInit(int status) {
                    if (status == TextToSpeech.SUCCESS) {
                        tts.setLanguage(Locale.ENGLISH);
                        tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                            public void onStart(String u) {
                            }

                            public void onDone(String u) {
                                finished(u);
                            }

                            public void onError(String u) {
                                finished(u);
                            }
                        });
                        tts.speak(text, TextToSpeech.QUEUE_ADD, null, id);
                    }
                }
            });
        } else {
            tts.speak(text, TextToSpeech.QUEUE_ADD, null, id);
        }
    }

    private static void finished(String id) {
        final Runnable r = id != null ? afterSpeech.remove(id) : null;
        if (r != null) MAIN.post(r);
    }
}
