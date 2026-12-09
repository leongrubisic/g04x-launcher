package cz.mathex.hodiny;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Online voice: what you said after the wake word goes to Groq Whisper (speech → text), then a Groq model
 * picks one of the clock's actions (or answers a question). Uses the same key as "AI answers".
 */
final class CloudVoice {
    static final String STT_URL = "https://api.groq.com/openai/v1/audio/transcriptions";
    static final String STT_MODEL = "whisper-large-v3-turbo";

    private CloudVoice() {
    }

    static boolean enabled(Context c) {
        return Ai.enabled(c) && Prefs.get(c).getBoolean("cloud_voice", true);
    }

    // ------------------------------------------------------------------ speech → text
    /** 16 kHz mono PCM → WAV bytes, normalised so quiet speech is loud enough. */
    static byte[] wav(short[] pcm, int n, int rate) {
        int peak = 1;
        for (int i = 0; i < n; i++) peak = Math.max(peak, Math.abs(pcm[i]));
        float gain = Math.min(8f, 24000f / peak);
        ByteArrayOutputStream b = new ByteArrayOutputStream(44 + n * 2);
        int dataLen = n * 2;
        writeStr(b, "RIFF");
        writeInt(b, 36 + dataLen);
        writeStr(b, "WAVEfmt ");
        writeInt(b, 16);
        writeShort(b, 1);
        writeShort(b, 1);
        writeInt(b, rate);
        writeInt(b, rate * 2);
        writeShort(b, 2);
        writeShort(b, 16);
        writeStr(b, "data");
        writeInt(b, dataLen);
        for (int i = 0; i < n; i++) {
            int v = Math.max(-32768, Math.min(32767, Math.round(pcm[i] * gain)));
            b.write(v & 0xFF);
            b.write((v >> 8) & 0xFF);
        }
        return b.toByteArray();
    }

    private static void writeStr(ByteArrayOutputStream b, String s) {
        for (int i = 0; i < s.length(); i++) b.write(s.charAt(i));
    }

    private static void writeInt(ByteArrayOutputStream b, int v) {
        b.write(v & 0xFF);
        b.write((v >> 8) & 0xFF);
        b.write((v >> 16) & 0xFF);
        b.write((v >> 24) & 0xFF);
    }

    private static void writeShort(ByteArrayOutputStream b, int v) {
        b.write(v & 0xFF);
        b.write((v >> 8) & 0xFF);
    }

    /** Text, or null when Groq can't be reached (then the offline result is used). */
    static String transcribe(Context c, short[] pcm, int n) {
        HttpURLConnection con = null;
        try {
            String boundary = "----hodiny" + System.nanoTime();
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            field(body, boundary, "model", STT_MODEL);
            field(body, boundary, "response_format", "json");
            field(body, boundary, "temperature", "0");
            field(body, boundary, "language", Prefs.get(c).getString("voice_lang", "en"));
            field(body, boundary, "prompt", "Hey clock. Set an alarm for seven thirty. What's the weather tomorrow? Play the radio.");
            body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\n"
                    + "Content-Type: audio/wav\r\n\r\n").getBytes("UTF-8"));
            body.write(wav(pcm, n, 16000));
            body.write(("\r\n--" + boundary + "--\r\n").getBytes("UTF-8"));

            con = (HttpURLConnection) new URL(STT_URL).openConnection();
            con.setRequestMethod("POST");
            con.setConnectTimeout(6000);
            con.setReadTimeout(15000);
            con.setDoOutput(true);
            con.setRequestProperty("Authorization", "Bearer " + Ai.key(c));
            con.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            OutputStream os = con.getOutputStream();
            body.writeTo(os);
            os.close();
            int code = con.getResponseCode();
            InputStream in = code < 400 ? con.getInputStream() : con.getErrorStream();
            String res = in != null ? new String(Prefs.readAll(in), "UTF-8") : "";
            if (code >= 400) {
                lastError = "speech service " + code;
                return null;
            }
            lastError = null;
            return new JSONObject(res).optString("text", "").trim();
        } catch (Exception e) {
            lastError = "no connection to the speech service";
            return null;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    static volatile String lastError;

    private static void field(ByteArrayOutputStream b, String boundary, String name, String value) throws Exception {
        b.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n").getBytes("UTF-8"));
    }

    // ------------------------------------------------------------------ text → action
    static final class Result {
        VoiceCommands.Command command; // an action for Voice.run, or
        String answer;                 // a spoken answer
    }

    private static final String ACTIONS =
            "Reply with ONE line of JSON and nothing else. Pick the action that fits what the user said:\n"
                    + "{\"action\":\"time\"}\n"
                    + "{\"action\":\"weather\",\"day\":0}   (0 today, 1 tomorrow, up to 6)\n"
                    + "{\"action\":\"alarm_set\",\"hour\":7,\"minute\":30,\"days\":\"once|weekdays|weekend|daily|mon,tue,...\",\"name\":\"\"}  (name only if the user gives one, e.g. \"work\")\n"
                    + "{\"action\":\"alarm_query\"}  {\"action\":\"alarm_cancel\"}\n"
                    + "{\"action\":\"timer\",\"seconds\":600,\"name\":\"\"}  (name if given, e.g. \"pasta\")\n"
                    + "{\"action\":\"timer_query\"}  (how long is left)   {\"action\":\"timer_cancel\"}\n"
                    + "{\"action\":\"stop\"}  (stop the alarm/timer/radio/music)   {\"action\":\"pause\"}  {\"action\":\"next\"}  {\"action\":\"previous\"}\n"
                    + "{\"action\":\"radio\"}  {\"action\":\"music\"}\n"
                    + "{\"action\":\"sleep_timer\",\"minutes\":30}   (0 cancels)\n"
                    + "{\"action\":\"volume\",\"level\":5}  (0-10)  or  {\"action\":\"volume\",\"step\":2} / {\"action\":\"volume\",\"step\":-2}\n"
                    + "{\"action\":\"standby\"}  (good night, go to sleep)\n"
                    + "{\"action\":\"show\",\"page\":\"calendar|weather|alarms|home\"}\n"
                    + "{\"action\":\"calendar_next\"}  (what's next on my calendar)\n"
                    + "{\"action\":\"sea\"}  (sea, waves, wind, bura)\n"
                    + "{\"action\":\"morning\"}  (good morning, daily summary)\n"
                    + "{\"action\":\"thanks\"}\n"
                    + "{\"action\":\"question\"}  for any other question, request or chat (it gets answered separately).\n"
                    + "If the speech is empty or meaningless noise: {\"action\":\"none\"}.";

    static Result interpret(Context c, String said) {
        Result r = new Result();
        try {
            String sys = "You control a bedside clock in " + Prefs.weatherName(c) + ", Croatia. Now: "
                    + new SimpleDateFormat("EEEE d MMMM yyyy, H:mm", Locale.ENGLISH).format(new Date()) + ".\n" + ACTIONS;
            String reply = Ai.chat(c, sys, said, 1000);
            if (reply == null) return null;
            int a = reply.indexOf('{'), b = reply.lastIndexOf('}');
            if (a < 0 || b <= a) { // no JSON: treat it as a question
                r.answer = Ai.ask(c, said);
                return r;
            }
            JSONObject o = new JSONObject(reply.substring(a, b + 1));
            VoiceCommands.Command cmd = new VoiceCommands.Command();
            cmd.heard = said;
            switch (o.optString("action")) {
                case "time": cmd.type = VoiceCommands.Type.TIME; break;
                case "weather":
                    cmd.type = VoiceCommands.Type.WEATHER;
                    cmd.dayOffset = Math.max(0, Math.min(6, o.optInt("day", 0)));
                    break;
                case "alarm_set":
                    cmd.type = VoiceCommands.Type.ALARM_SET;
                    cmd.hour = Math.max(0, Math.min(23, o.optInt("hour", 7)));
                    cmd.minute = Math.max(0, Math.min(59, o.optInt("minute", 0)));
                    cmd.days = days(o.optString("days", "once"));
                    cmd.label = o.optString("name", "");
                    break;
                case "alarm_query": cmd.type = VoiceCommands.Type.ALARM_QUERY; break;
                case "alarm_cancel": cmd.type = VoiceCommands.Type.ALARM_CANCEL; break;
                case "timer":
                    cmd.type = VoiceCommands.Type.TIMER;
                    cmd.seconds = Math.max(1, o.optInt("seconds", 60));
                    cmd.label = o.optString("name", "");
                    break;
                case "timer_query": cmd.type = VoiceCommands.Type.TIMER_QUERY; break;
                case "timer_cancel": cmd.type = VoiceCommands.Type.TIMER_CANCEL; break;
                case "stop": cmd.type = VoiceCommands.Type.STOP; break;
                case "pause": cmd.type = VoiceCommands.Type.PAUSE; break;
                case "next": cmd.type = VoiceCommands.Type.NEXT; break;
                case "previous": cmd.type = VoiceCommands.Type.PREVIOUS; break;
                case "radio": cmd.type = VoiceCommands.Type.PLAY_RADIO; break;
                case "music": cmd.type = VoiceCommands.Type.PLAY_MUSIC; break;
                case "sleep_timer":
                    cmd.type = VoiceCommands.Type.SLEEP_TIMER;
                    cmd.seconds = Math.max(0, o.optInt("minutes", 30)) * 60;
                    break;
                case "volume":
                    cmd.type = VoiceCommands.Type.VOLUME;
                    if (o.has("level")) cmd.volume = Math.max(0, Math.min(10, o.optInt("level")));
                    else cmd.volumeStep = o.optInt("step", 1);
                    break;
                case "standby": cmd.type = VoiceCommands.Type.STANDBY; break;
                case "show": {
                    String p = o.optString("page");
                    cmd.type = p.equals("calendar") ? VoiceCommands.Type.SHOW_CALENDAR
                            : p.equals("weather") ? VoiceCommands.Type.SHOW_WEATHER
                            : p.equals("alarms") ? VoiceCommands.Type.SHOW_ALARMS : VoiceCommands.Type.SHOW_HOME;
                    break;
                }
                case "calendar_next": cmd.type = VoiceCommands.Type.CALENDAR_NEXT; break;
                case "sea": cmd.type = VoiceCommands.Type.SEA; break;
                case "morning": cmd.type = VoiceCommands.Type.MORNING; break;
                case "thanks": cmd.type = VoiceCommands.Type.THANKS; break;
                case "question":
                case "answer":
                    r.answer = Ai.ask(c, said); // a proper answer with the full question context
                    return r;
                default:
                    return r; // none: nothing to do
            }
            r.command = cmd;
            return r;
        } catch (Exception e) { // broken JSON: answer it as a question rather than doing nothing
            r.answer = Ai.ask(c, said);
            return r;
        }
    }

    /** "weekdays" → Mon–Fri bits (bit 0 = Monday). */
    static int days(String s) {
        s = s.toLowerCase(Locale.ROOT);
        if (s.contains("weekday")) return 0x1F;
        if (s.contains("weekend")) return 0x60;
        if (s.contains("daily") || s.contains("every")) return 0x7F;
        String[] d = {"mon", "tue", "wed", "thu", "fri", "sat", "sun"};
        int bits = 0;
        for (int i = 0; i < 7; i++) if (s.contains(d[i])) bits |= 1 << i;
        return bits;
    }
}
