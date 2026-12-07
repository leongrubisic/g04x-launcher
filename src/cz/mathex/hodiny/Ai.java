package cz.mathex.hodiny;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Answers questions the voice commands don't cover, with a Groq-hosted model (free tier, needs an API key
 * from console.groq.com). Only the recognised text of the question is sent – never audio.
 */
final class Ai {
    static final String URL_CHAT = "https://api.groq.com/openai/v1/chat/completions";
    static final String DEFAULT_MODEL = "openai/gpt-oss-20b";

    private Ai() {
    }

    static String key(Context c) {
        return Prefs.get(c).getString("ai_key", "").trim();
    }

    static String model(Context c) {
        String m = Prefs.get(c).getString("ai_model", "").trim();
        return m.length() > 0 ? m : DEFAULT_MODEL;
    }

    static boolean enabled(Context c) {
        return Prefs.get(c).getBoolean("ai_on", false) && key(c).length() > 0;
    }

    /** What the model should know about where and when it is. */
    private static String context(Context c) {
        StringBuilder s = new StringBuilder();
        Date now = new Date();
        s.append("You are the voice assistant of a small bedside clock in ").append(Prefs.weatherName(c))
                .append(", Croatia. Now it is ").append(new SimpleDateFormat("EEEE d MMMM yyyy, H:mm", Locale.ENGLISH).format(now))
                .append(". ");
        try {
            JSONObject m = new JSONObject(Prefs.get(c).getString("wx_model", "{}"));
            if (m.has("temp")) s.append("Weather now: ").append(Math.round(m.getDouble("temp"))).append(" °C, ")
                    .append(m.optString("desc")).append(". ");
        } catch (Exception ignored) {
        }
        s.append("Your answer is read out loud by text-to-speech: reply in English, in one to three short sentences, "
                + "plain text only – no markdown, lists, emoji or URLs. If you are not sure, say so briefly.");
        return s.toString();
    }

    /** Blocking – call from a background thread. Returns the answer, or a short error message. */
    static String ask(Context c, String question) {
        String key = key(c);
        if (key.length() == 0) return "The AI key is missing. Add it in Settings, Voice.";
        HttpURLConnection con = null;
        try {
            String model = model(c);
            JSONObject body = new JSONObject()
                    .put("model", model)
                    .put("temperature", 0.5)
                    .put("max_completion_tokens", 1000)
                    .put("messages", new JSONArray()
                            .put(new JSONObject().put("role", "system").put("content", context(c)))
                            .put(new JSONObject().put("role", "user").put("content", question)));
            if (model.startsWith("openai/gpt-oss")) body.put("reasoning_effort", "low");
            con = (HttpURLConnection) new URL(URL_CHAT).openConnection();
            con.setRequestMethod("POST");
            con.setConnectTimeout(10000);
            con.setReadTimeout(30000);
            con.setDoOutput(true);
            con.setRequestProperty("Authorization", "Bearer " + key);
            con.setRequestProperty("Content-Type", "application/json");
            OutputStream os = con.getOutputStream();
            os.write(body.toString().getBytes("UTF-8"));
            os.close();
            int code = con.getResponseCode();
            InputStream in = code < 400 ? con.getInputStream() : con.getErrorStream();
            String res = in != null ? new String(Prefs.readAll(in), "UTF-8") : "";
            if (code == 401) return "The AI key was rejected. Check it in Settings, Voice.";
            if (code == 429) return "The AI's free limit is used up for now. Try again later.";
            if (code >= 400) {
                String msg = "";
                try {
                    msg = new JSONObject(res).getJSONObject("error").optString("message");
                } catch (Exception ignored) {
                }
                return "The AI service answered with an error" + (msg.length() > 0 ? ": " + shorten(msg, 120) : " " + code) + ".";
            }
            String text = new JSONObject(res).getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").optString("content", "").trim();
            text = clean(text);
            return text.length() > 0 ? text : "I don't have an answer to that.";
        } catch (java.net.UnknownHostException e) {
            return "No internet connection for the AI.";
        } catch (java.net.SocketTimeoutException e) {
            return "The AI took too long to answer.";
        } catch (Exception e) {
            return "Asking the AI failed.";
        } finally {
            if (con != null) con.disconnect();
        }
    }

    /** One chat turn with our own system prompt; the raw reply, or null on any error (lastError says why). */
    static String chat(Context c, String system, String user, int maxTokens) {
        HttpURLConnection con = null;
        try {
            String model = model(c);
            JSONObject body = new JSONObject().put("model", model).put("temperature", 0.2)
                    .put("max_completion_tokens", maxTokens)
                    .put("messages", new JSONArray()
                            .put(new JSONObject().put("role", "system").put("content", system))
                            .put(new JSONObject().put("role", "user").put("content", user)));
            if (model.startsWith("openai/gpt-oss")) body.put("reasoning_effort", "low");
            con = (HttpURLConnection) new URL(URL_CHAT).openConnection();
            con.setRequestMethod("POST");
            con.setConnectTimeout(6000);
            con.setReadTimeout(20000);
            con.setDoOutput(true);
            con.setRequestProperty("Authorization", "Bearer " + key(c));
            con.setRequestProperty("Content-Type", "application/json");
            OutputStream os = con.getOutputStream();
            os.write(body.toString().getBytes("UTF-8"));
            os.close();
            int code = con.getResponseCode();
            InputStream in = code < 400 ? con.getInputStream() : con.getErrorStream();
            String res = in != null ? new String(Prefs.readAll(in), "UTF-8") : "";
            if (code >= 400) {
                lastError = code == 401 ? "AI key rejected" : code == 429 ? "AI free limit reached" : "AI error " + code;
                return null;
            }
            lastError = null;
            return new JSONObject(res).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "");
        } catch (Exception e) {
            lastError = "no connection to the AI";
            return null;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    static volatile String lastError;

    /** Removes markdown so text-to-speech doesn't read symbols. */
    static String clean(String s) {
        s = s.replaceAll("(?s)<think>.*?</think>", "");
        s = s.replaceAll("\\*\\*|__|`|#+\\s*", "").replaceAll("(?m)^\\s*[-*•]\\s+", "").replaceAll("\\s*\\n+\\s*", " ");
        return shorten(s.trim(), 600);
    }

    private static String shorten(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max).replaceAll("\\s+\\S*$", "") + "…";
    }
}
