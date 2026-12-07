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

    static final String[] WAKE_PHRASES = {"hey clock", "okay clock", "hello clock", "computer"};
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
        try {
            state = "loading speech model…";
            if (!Vosk.load()) state = "error: speech library failed to load";
            final long m = Vosk.load() ? model(ctx) : 0;
            if (Vosk.load() && m == 0) state = "error: speech model failed to load (memory?)";
            if (m == 0) {
                post(new Runnable() {
                    public void run() {
                        listener.onFailed(Vosk.load() ? "the speech model could not be loaded" : "speech library missing");
                    }
                });
                // keep claps working without speech
                if (clap != null) runClapsOnly();
                return;
            }
            wakeRec = Vosk.recognizerNew(m, RATE, wakeGrammar(wake));
            cmdRec = Vosk.recognizerNew(m, RATE, grammar(VoiceCommands.VOCAB));
            final boolean cloud = CloudVoice.enabled(ctx); // Groq Whisper + AI understand the command
            if (Ai.enabled(ctx) && !cloud) freeRec = Vosk.recognizerNew(m, RATE, null); // any words, for questions to the AI
            final short[] recBuf = new short[RATE * 10];
            int recN = 0;
            boolean spoke = false;
            long lastVoice = 0;
            float bg = 400; // background noise (RMS), learnt while waiting for the wake word
            final long cmdMax = freeRec != 0 ? 12000 : COMMAND_MAX;
            StringBuilder free = new StringBuilder();

            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            rec = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, BLOCK * 16));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                state = "error: microphone busy or unavailable";
                return;
            }
            rec.startRecording();
            state = "listening for \"" + wake + "\"";
            final int sens = Prefs.get(ctx).getInt("voice_sens", 1); // 0 strict, 1 normal, 2 sensitive
            final int minPeak = sens == 0 ? 3000 : sens == 1 ? 1200 : 0;
            final String[] wakeWords = wake.split(" ");
            final String key = wakeWords[wakeWords.length - 1]; // "clock" – the word that matters
            final float wakeGain = sens == 0 ? 1f : sens == 1 ? 2.5f : 4f; // quiet speech is too quiet for the small model
            short[] gbuf = new short[BLOCK];
            int[] peaks = new int[50]; // ~1.6 s of block peaks: was the phrase spoken loudly enough?
            int pi = 0;
            short[] buf = new short[BLOCK];
            boolean command = false;
            long cmdStart = 0, lastHeard = 0;
            String lastPartial = "";
            while (running) {
                int n = rec.read(buf, 0, BLOCK);
                if (n <= 0) continue;
                if (clap != null) clap.feed(buf, n);
                int pk = 0;
                for (int i = 0; i < n; i++) pk = Math.max(pk, Math.abs(buf[i]));
                level = pk;
                peaks[pi++ % peaks.length] = pk;
                long now = System.currentTimeMillis();
                if (RemoteServer.speaking()) { // don't listen to our own voice
                    if (!command) Vosk.reset(wakeRec);
                    continue;
                }
                if (!command && listenNow) {
                    listenNow = false;
                    command = true;
                    recN = 0;
                    spoke = false;
                    cmdStart = lastHeard = lastVoice = now;
                    lastPartial = "";
                    Vosk.reset(cmdRec);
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
                    for (int i = 0; i < n; i++) gbuf[i] = (short) Math.max(-32768, Math.min(32767, buf[i] * wakeGain));
                    boolean done = Vosk.acceptWaveform(wakeRec, gbuf, n);
                    String raw = done ? Vosk.result(wakeRec) : Vosk.partialResult(wakeRec);
                    String heard = text(raw, done ? "text" : "partial");
                    if (heard.length() > 0) heardWake = heard;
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
                    int loud = 0;
                    for (int p : peaks) loud = Math.max(loud, p);
                    if (done && heard.length() > 0)
                        logWake(heard + "  ·  loud " + loud + (phrase ? (loud >= minPeak ? "  ·  woke" : "  ·  too quiet") : ""));
                    if (counts && phrase && loud >= minPeak) {
                        state = "heard the wake phrase – listening for a command";
                        Vosk.reset(wakeRec);
                        Vosk.reset(cmdRec);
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
                if (cloud) {
                    int take = Math.min(n, recBuf.length - recN);
                    System.arraycopy(buf, 0, recBuf, recN, take);
                    recN += take;
                    for (int i = 0; i < n; i++) gbuf[i] = (short) Math.max(-32768, Math.min(32767, buf[i] * wakeGain));
                    Vosk.acceptWaveform(cmdRec, gbuf, n); // offline result, in case there's no internet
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
                    final String offline = text(Vosk.finalResult(cmdRec), "text");
                    Vosk.reset(cmdRec);
                    Vosk.reset(wakeRec);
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
                Vosk.reset(wakeRec);
                post(new Runnable() {
                    public void run() {
                        if (said.length() > 0 || freeText.length() > 0) listener.onCommand(said, freeText);
                        else listener.onTimeout();
                    }
                });
            }
        } catch (Throwable t) {
            state = "error: " + t;
        } finally {
            if (state.startsWith("listening") || state.startsWith("heard")) state = "stopped";
            if (rec != null) {
                try {
                    rec.stop();
                } catch (Exception ignored) {
                }
                rec.release();
            }
            if (wakeRec != 0) Vosk.recognizerFree(wakeRec);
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
