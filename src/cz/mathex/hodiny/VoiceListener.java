package cz.mathex.hodiny;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Owns the microphone while the voice assistant is on: listens for the wake phrase, then for one command,
 * all offline (Vosk). Every audio block is also given to the clap detector, so claps keep working.
 */
final class VoiceListener {
    interface Listener {
        void onWake();

        void onPartial(String text);

        /** text: from the command vocabulary; free: free speech (only when AI answers are on, else ""). */
        void onCommand(String text, String free);

        /** Online mode: the recorded command (16 kHz PCM) plus what the offline recogniser made of it. */
        void onAudio(short[] pcm, int n, String offline);

        void onTimeout();

        /** The speech model couldn't be loaded (e.g. not enough memory). */
        void onFailed(String why);
    }

    static final String[] WAKE_PHRASES = {"hey clock", "okay clock", "hello clock", "computer", "hey jarvis"};
    private static final int RATE = 16000, BLOCK = 512;
    private static final long COMMAND_MAX = 8000, SILENCE_GIVE_UP = 4500;

    /** Diagnostics for Settings → Voice. */
    static volatile String state = "not started", heardWake = "", lastCommand = "";
    /** Last finished things the wake listener heard, newest first ("hey clock · loud 3100 · woke"). */
    static final java.util.LinkedList<String> wakeLog = new java.util.LinkedList<>();

    static synchronized void logWake(String line) {
        wakeLog.addFirst(new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date()) + "  " + line);
        while (wakeLog.size() > 12) wakeLog.removeLast();
    }

    static synchronized java.util.List<String> wakeLog() {
        return new java.util.ArrayList<>(wakeLog);
    }
    static volatile int level;

    /** Step-by-step log of the voice start-up: logcat tag "Hodiny" and Settings → Voice. */
    static void dbg(String s) {
        android.util.Log.i("Hodiny", "voice: " + s);
        logWake("· " + s);
    }
    static volatile float gainNow = 1f;

    /** Microphone tuned for speech recognition (louder, cleaner on most devices), plain mic as fallback. */
    static AudioRecord openMic(Context c, int bufBytes) {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int[] sources = Prefs.get(c).getBoolean("mic_raw", false)
                ? new int[]{MediaRecorder.AudioSource.MIC}
                : new int[]{MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC};
        for (int src : sources) {
            try {
                AudioRecord r = new AudioRecord(src, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                        Math.max(min, bufBytes));
                if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                    micSource = src == MediaRecorder.AudioSource.MIC ? "plain mic" : "voice recognition";
                    return r;
                }
                r.release();
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    static volatile String micSource = "–";

    private static long model;          // loaded once and kept (loading takes a few seconds)
    private static String modelPath;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context ctx;
    private final Listener listener;
    private final ClapDetector clap;
    private final String wake;
    private volatile boolean running, listenNow;
    private Thread thread;

    VoiceListener(Context c, Listener l, ClapDetector clap, String wakePhrase) {
        ctx = c.getApplicationContext();
        listener = l;
        this.clap = clap;
        wake = wakePhrase;
    }

    static String wakePhrase(Context c) {
        int i = Prefs.get(c).getInt("voice_wake", 0);
        return WAKE_PHRASES[i >= 0 && i < WAKE_PHRASES.length ? i : 0];
    }

    void start() {
        if (running) return;
        running = true;
        thread = new Thread(new Runnable() {
            public void run() {
                loop();
            }
        }, "voice");
        thread.start();
    }

    void stop() {
        running = false;
        if (thread != null) thread.interrupt();
        thread = null;
    }

    /** Skip the wake phrase and listen for a command now (tap or clap). */
    void listenNow() {
        listenNow = true;
    }

    /** Frees the speech model (when the assistant is switched off). */
    static synchronized void release() {
        if (model != 0) Vosk.modelFree(model);
        model = 0;
        modelPath = null;
    }

    private static synchronized long model(Context c) {
        String path = VoiceModel.dir(c).getAbsolutePath();
        if (model != 0 && path.equals(modelPath)) return model;
        release();
        model = Vosk.modelNew(path);
        modelPath = model != 0 ? path : null;
        return model;
    }

    /** The wake phrase plus look-alike words, so other speech has somewhere else to go. */
    private static String wakeGrammar(String wake) {
        java.util.LinkedHashSet<String> w = new java.util.LinkedHashSet<>();
        w.add(wake);
        for (String x : wake.split(" ")) w.add(x);
        for (String x : ("hey okay hello hi oh clock lock block look rock talk walk cook o'clock computer commuter "
                + "the a and to it is you that what i no yes so yeah well right now go play stop time").split(" ")) w.add(x);
        return grammar(w.toArray(new String[0]));
    }

    private static String grammar(String... words) {
        JSONArray a = new JSONArray();
        for (String w : words) a.put(w);
        a.put("[unk]");
        return a.toString();
    }

    private static String text(String json, String key) {
        try {
            return new JSONObject(json).optString(key, "").replace("[unk]", "").trim();
        } catch (Exception e) {
            return "";
        }
    }

    private void post(Runnable r) {
        main.post(r);
    }

    private void loop() {
        AudioRecord rec = null;
        long wakeRec = 0, cmdRec = 0, freeRec = 0;
        Wake wk = null;
        try {
            final int sens = Prefs.get(ctx).getInt("voice_sens", 1); // 0 strict, 1 normal, 2 sensitive
            final boolean cloud = CloudVoice.enabled(ctx); // Groq Whisper + AI understand the command
            state = "loading wake word…";
            dbg("start: wake=\"" + wake + "\" sens=" + sens + " cloud=" + cloud + " modelReady=" + VoiceModel.ready(ctx));
            wk = Wake.acquire(ctx, wake, sens); // dedicated keyword spotter (null → the speech model listens for it)
            dbg(wk != null ? "keyword spotter ready" : "keyword spotter unavailable: " + Wake.lastError);
            // the big offline speech model is only needed for offline commands, or as the wake word fallback
            boolean needVosk = wk == null || !cloud;
            if (needVosk) state = "loading speech model…";
            if (needVosk && !Vosk.load()) state = "error: speech library failed to load";
            final long m = needVosk && Vosk.load() && VoiceModel.ready(ctx) ? model(ctx) : 0;
            if (needVosk && Vosk.load() && m == 0) state = "error: speech model failed to load (download it or check memory)";
            dbg("speech model: needed=" + needVosk + " loaded=" + (m != 0));
            if (m == 0 && wk == null) {
                post(new Runnable() {
                    public void run() {
                        listener.onFailed(Vosk.load() ? "the speech model could not be loaded" : "speech library missing");
                    }
                });
                // keep claps working without speech
                if (clap != null) runClapsOnly();
                return;
            }
            if (m != 0 && wk == null) wakeRec = Vosk.recognizerNew(m, RATE, wakeGrammar(wake));
            if (m != 0) cmdRec = Vosk.recognizerNew(m, RATE, grammar(VoiceCommands.VOCAB));
            if (m != 0 && Ai.enabled(ctx) && !cloud) freeRec = Vosk.recognizerNew(m, RATE, null); // any words, for questions to the AI
            final short[] recBuf = new short[RATE * 10];
            int recN = 0;
            boolean spoke = false;
            long lastVoice = 0;
            float bg = 400; // background noise (RMS), learnt while waiting for the wake word
            final long cmdMax = freeRec != 0 ? 12000 : COMMAND_MAX;
            StringBuilder free = new StringBuilder();

            rec = openMic(ctx, BLOCK * 16);
            if (rec == null) {
                state = "error: microphone busy or unavailable";
                return;
            }
            rec.startRecording();
            dbg("microphone open (" + micSource + "), listening");
            state = "listening for \"" + wake + "\"";
            final int minPeak = sens == 0 ? 3000 : sens == 1 ? 1200 : 0;
            final String[] wakeWords = wake.split(" ");
            final String key = wakeWords[wakeWords.length - 1]; // "clock" – the word that matters
            // automatic gain: quiet speech is lifted to a normal level for the recognisers (claps get the raw signal)
            final float maxGain = sens == 0 ? 6f : sens == 1 ? 14f : 24f;
            float wakeGain = 2f;
            short[] gbuf = new short[BLOCK];
            int[] peaks = new int[50]; // ~1.6 s of block peaks: was the phrase spoken loudly enough?
            int pi = 0;
            short[] buf = new short[BLOCK];
            boolean command = false;
            long cmdStart = 0, lastHeard = 0;
            String lastPartial = "";
            long micStart = System.currentTimeMillis();
            int micMax = 0;
            boolean micChecked = false;
            while (running) {
                int n = rec.read(buf, 0, BLOCK);
                if (n <= 0) continue;
                if (!micChecked) { // some devices give pure silence in voice-recognition mode → plain mic
                    for (int i = 0; i < n; i++) micMax = Math.max(micMax, Math.abs(buf[i]));
                    if (System.currentTimeMillis() - micStart > 3000) {
                        micChecked = true;
                        if (micMax < 8 && !Prefs.get(ctx).getBoolean("mic_raw", false)) {
                            Prefs.get(ctx).edit().putBoolean("mic_raw", true).apply();
                            logWake("microphone gave only silence in voice-recognition mode – switched to plain mic");
                            try {
                                rec.stop();
                            } catch (Exception ignored) {
                            }
                            rec.release();
                            rec = openMic(ctx, BLOCK * 16);
                            if (rec == null) {
                                state = "error: microphone busy or unavailable";
                                return;
                            }
                            rec.startRecording();
                            continue;
                        }
                    }
                }
                if (clap != null) clap.feed(buf, n);
                int pk = 0;
                for (int i = 0; i < n; i++) pk = Math.max(pk, Math.abs(buf[i]));
                level = pk;
                peaks[pi++ % peaks.length] = pk;
                int env = 0;
                for (int p : peaks) env = Math.max(env, p);
                float want = Math.max(1f, Math.min(maxGain, 14000f / Math.max(env, 250)));
                wakeGain = want < wakeGain ? want : wakeGain + (want - wakeGain) * .05f; // drop at once, rise slowly
                gainNow = wakeGain;
                long now = System.currentTimeMillis();
                if (RemoteServer.speaking()) { // don't listen to our own voice
                    if (!command && wakeRec != 0) Vosk.reset(wakeRec);
                    if (!command && wk != null) wk.reset();
                    continue;
                }
                if (!command && listenNow) {
                    listenNow = false;
                    command = true;
                    recN = 0;
                    spoke = false;
                    cmdStart = lastHeard = lastVoice = now;
                    lastPartial = "";
                    if (cmdRec != 0) Vosk.reset(cmdRec);
                    if (freeRec != 0) Vosk.reset(freeRec);
                    free.setLength(0);
                    post(new Runnable() {
                        public void run() {
                            listener.onWake();
                        }
                    });
                    continue;
                }
                if (!command) {
                    long sum = 0;
                    for (int i = 0; i < n; i++) sum += (long) buf[i] * buf[i];
                    float rms = (float) Math.sqrt(sum / (double) n);
                    bg = bg * .98f + Math.min(rms, bg * 3) * .02f;
                    boolean kwHit = false, done = false;
                    String heard = "";
                    if (wk != null) {
                        try {
                            kwHit = wk.feed(buf, n, wakeGain);
                        } catch (Throwable t) { // keyword spotter broke: carry on without it
                            android.util.Log.e("Hodiny", "keyword spotter failed", t);
                            Wake.lastError = "failed while listening: " + t;
                            logWake("keyword spotter error: " + t);
                            Wake.done(wk);
                            wk = null;
                            state = "error: keyword spotter failed (" + t.getMessage() + ") – restart voice";
                            break;
                        }
                        if (kwHit) {
                            heard = wake;
                            heardWake = wake;
                            int loud = 0;
                            for (int p : peaks) loud = Math.max(loud, p);
                            logWake(wake + "  ·  loud " + loud + "  ·  woke (keyword spotter)");
                        }
                    }
                    for (int i = 0; i < n; i++) gbuf[i] = (short) Math.max(-32768, Math.min(32767, buf[i] * wakeGain));
                    if (wk == null) done = Vosk.acceptWaveform(wakeRec, gbuf, n);
                    if (wk == null) {
                        String raw = done ? Vosk.result(wakeRec) : Vosk.partialResult(wakeRec);
                        heard = text(raw, done ? "text" : "partial");
                        if (heard.length() > 0) heardWake = heard;
                    }
                    // strict/normal: only a finished utterance counts (partials fire on noise); sensitive: partials too.
                    // The whole phrase must be there as words, spoken loud enough.
                    boolean music = ((android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE)).isMusicActive();
                    boolean phrase = sens == 0 ? heard.equals(wake) : (" " + heard + " ").contains(" " + wake + " ");
                    if (!phrase && sens >= 1 && wakeWords.length > 1) {
                        // "a clock", "okay clock", "hey o'clock": a short phrase ending with the key word also counts
                        String[] hw = heard.split(" ");
                        String last = hw[hw.length - 1];
                        phrase = hw.length >= 2 && hw.length <= 3 && (last.equals(key) || (key.equals("clock") && last.equals("o'clock")));
                    }
                    boolean counts = done || (sens == 2 && !music);
                    if (wk != null) { // the keyword spotter decides on its own
                        phrase = kwHit;
                        counts = kwHit;
                    }
                    int loud = 0;
                    for (int p : peaks) loud = Math.max(loud, p);
                    if (wk == null && done && heard.length() > 0)
                        logWake(heard + "  ·  loud " + loud + (phrase ? (loud >= minPeak ? "  ·  woke" : "  ·  too quiet") : ""));
                    if (counts && phrase && (wk != null || loud >= minPeak)) {
                        state = "heard the wake phrase – listening for a command";
                        if (wakeRec != 0) Vosk.reset(wakeRec);
                        if (cmdRec != 0) Vosk.reset(cmdRec);
                        if (freeRec != 0) Vosk.reset(freeRec);
                        free.setLength(0);
                        command = true;
                        recN = 0;
                        spoke = false;
                        cmdStart = lastHeard = lastVoice = now;
                        lastPartial = "";
                        post(new Runnable() {
                            public void run() {
                                listener.onWake();
                            }
                        });
                    }
                    continue;
                }
                // listening for a command
                if (!cloud && cmdRec == 0) { // woke, but nothing can understand the command
                    command = false;
                    post(new Runnable() {
                        public void run() {
                            listener.onFailed("turn on online voice (Groq key) or download the offline speech model");
                        }
                    });
                    continue;
                }
                if (cloud) {
                    int take = Math.min(n, recBuf.length - recN);
                    System.arraycopy(buf, 0, recBuf, recN, take);
                    recN += take;
                    for (int i = 0; i < n; i++) gbuf[i] = (short) Math.max(-32768, Math.min(32767, buf[i] * wakeGain));
                    if (cmdRec != 0) Vosk.acceptWaveform(cmdRec, gbuf, n); // offline result, in case there's no internet
                    long sum = 0;
                    for (int i = 0; i < n; i++) sum += (long) buf[i] * buf[i];
                    float rms = (float) Math.sqrt(sum / (double) n);
                    if (rms > Math.max(250, bg * 2.2f)) {
                        spoke = true;
                        lastVoice = now;
                    }
                    boolean end = (spoke && now - lastVoice > 900) || now - cmdStart > 9500 || recN >= recBuf.length
                            || (!spoke && now - cmdStart > 5000);
                    if (!end) continue;
                    final String offline = cmdRec != 0 ? text(Vosk.finalResult(cmdRec), "text") : "";
                    if (cmdRec != 0) Vosk.reset(cmdRec);
                    if (wakeRec != 0) Vosk.reset(wakeRec);
                    if (wk != null) wk.reset();
                    command = false;
                    state = "listening for \"" + wake + "\"";
                    if (!spoke) {
                        post(new Runnable() {
                            public void run() {
                                listener.onTimeout();
                            }
                        });
                        continue;
                    }
                    final short[] pcm = java.util.Arrays.copyOf(recBuf, recN);
                    post(new Runnable() {
                        public void run() {
                            listener.onAudio(pcm, pcm.length, offline);
                        }
                    });
                    continue;
                }
                for (int i = 0; i < n; i++) gbuf[i] = (short) Math.max(-32768, Math.min(32767, buf[i] * wakeGain));
                if (freeRec != 0 && Vosk.acceptWaveform(freeRec, gbuf, n)) {
                    String seg = text(Vosk.result(freeRec), "text");
                    if (seg.length() > 0) free.append(free.length() > 0 ? " " : "").append(seg);
                }
                boolean done = Vosk.acceptWaveform(cmdRec, gbuf, n);
                final String said;
                if (done) {
                    said = text(Vosk.result(cmdRec), "text");
                } else {
                    String p = text(Vosk.partialResult(cmdRec), "partial");
                    if (p.length() > 0 && !p.equals(lastPartial)) {
                        lastPartial = p;
                        lastHeard = now;
                        final String pp = p;
                        post(new Runnable() {
                            public void run() {
                                listener.onPartial(pp);
                            }
                        });
                    }
                    if (now - cmdStart < cmdMax && now - lastHeard < SILENCE_GIVE_UP) continue;
                    said = text(Vosk.finalResult(cmdRec), "text");
                }
                if (said.length() == 0 && done && now - cmdStart < cmdMax && now - lastHeard < SILENCE_GIVE_UP) continue;
                if (freeRec != 0) {
                    String seg = text(Vosk.finalResult(freeRec), "text");
                    if (seg.length() > 0) free.append(free.length() > 0 ? " " : "").append(seg);
                    Vosk.reset(freeRec);
                }
                final String freeText = free.toString();
                command = false;
                lastCommand = said;
                state = "listening for \"" + wake + "\"";
                Vosk.reset(cmdRec);
                if (wakeRec != 0) Vosk.reset(wakeRec);
                if (wk != null) wk.reset();
                post(new Runnable() {
                    public void run() {
                        if (said.length() > 0 || freeText.length() > 0) listener.onCommand(said, freeText);
                        else listener.onTimeout();
                    }
                });
            }
        } catch (Throwable t) {
            state = "error: " + t;
            android.util.Log.e("Hodiny", "voice loop crashed", t);
            logWake("voice error: " + t);
        } finally {
            dbg("stopped (running=" + running + ")");
            if (state.startsWith("listening") || state.startsWith("heard")) state = "stopped";
            if (rec != null) {
                try {
                    rec.stop();
                } catch (Exception ignored) {
                }
                rec.release();
            }
            if (wakeRec != 0) Vosk.recognizerFree(wakeRec);
            Wake.done(wk);
            if (cmdRec != 0) Vosk.recognizerFree(cmdRec);
            if (freeRec != 0) Vosk.recognizerFree(freeRec);
        }
    }

    private void runClapsOnly() {
        AudioRecord rec = null;
        try {
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            rec = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, BLOCK * 8));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) return;
            rec.startRecording();
            short[] buf = new short[BLOCK];
            while (running) {
                int n = rec.read(buf, 0, BLOCK);
                if (n > 0) clap.feed(buf, n);
            }
        } catch (Exception ignored) {
        } finally {
            if (rec != null) {
                try {
                    rec.stop();
                } catch (Exception ignored) {
                }
                rec.release();
            }
        }
    }
}
