package cz.mathex.hodiny;

import android.content.Context;

import com.k2fsa.sherpa.onnx.KeywordSpotter;
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig;
import com.k2fsa.sherpa.onnx.KeywordSpotterResult;
import com.k2fsa.sherpa.onnx.OnlineStream;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Wake word with sherpa-onnx keyword spotting (a tiny model made for this, ~5 MB, offline, any phrase).
 * Much better at hearing "hey clock" at normal volume than the general speech model.
 */
final class Wake {
    /** Wake phrase → the model's word pieces (from its bpe.model). */
    static final String[][] PHRASES = {
            {"hey clock", "▁HE Y ▁C LO CK"},
            {"okay clock", "▁OKAY ▁C LO CK"},
            {"hello clock", "▁HE LL O ▁C LO CK"},
            {"hey jarvis", "▁HE Y ▁JA R VI S"},
            {"computer", "▁COMP U TER"},
    };
    private static final String[] FILES = {"encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt"};
    static volatile String lastError;

    private KeywordSpotter kws;
    private OnlineStream stream;
    private float[] fbuf = new float[0];

    private Wake() {
    }

    static String tokens(String phrase) {
        for (String[] p : PHRASES) if (p[0].equals(phrase)) return p[1];
        return null;
    }

    /** Copies the model out of the APK once (the native code reads files). */
    private static File modelDir(Context c) throws Exception {
        File dir = new File(c.getFilesDir(), "kws");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new Exception("no space");
        String ver = Updater.currentVersion(c);
        File stamp = new File(dir, "version");
        boolean fresh = stamp.exists() && ver.equals(new String(Prefs.readAll(new java.io.FileInputStream(stamp)), "UTF-8"));
        if (!fresh) {
            for (String f : FILES) {
                InputStream in = c.getAssets().open("kws/" + f);
                OutputStream out = new FileOutputStream(new File(dir, f));
                byte[] b = new byte[64 * 1024];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
                out.close();
                in.close();
            }
            OutputStream o = new FileOutputStream(stamp);
            o.write(ver.getBytes("UTF-8"));
            o.close();
        }
        return dir;
    }

    // Loading the model takes ~10 s on the clock, so one spotter is kept between listener restarts.
    private static Wake cached;
    private static String cachedKey;
    private boolean inUse;

    private static synchronized void warm(Context c, String phrase, int sens) {
        String key = phrase + "|" + sens;
        if (cached != null && key.equals(cachedKey)) return;
        if (cached != null && cached.inUse) return;
        Wake w = create(c, phrase, sens);
        if (w == null) return;
        if (cached != null) cached.release();
        cached = w;
        cachedKey = key;
    }

    /** A ready spotter for this phrase (reused when possible); give it back with done(). */
    static synchronized Wake acquire(Context c, String phrase, int sens) {
        String key = phrase + "|" + sens;
        if (cached != null && key.equals(cachedKey) && !cached.inUse) {
            cached.inUse = true;
            cached.reset();
            return cached;
        }
        Wake w = create(c, phrase, sens);
        if (w == null) return null;
        w.inUse = true;
        if (cached == null || !cached.inUse) {
            if (cached != null) cached.release();
            cached = w;
            cachedKey = key;
        }
        return w;
    }

    /** Loads the spotter in the background when the app starts, so the first "hey clock" doesn't wait ~10 s. */
    static void preload(final Context c) {
        if (!Voice.enabled(c)) return;
        new Thread(new Runnable() {
            public void run() {
                warm(c, VoiceListener.wakePhrase(c), Prefs.get(c).getInt("voice_sens", 1));
            }
        }, "wake-preload").start();
    }

    /** The listener stopped: keep the cached one, free any extra. */
    static synchronized void done(Wake w) {
        if (w == null) return;
        if (w == cached) {
            w.inUse = false;
        } else {
            w.release();
        }
    }

    /** null when this phrase has no keyword model or the native part can't load (lastError says why). */
    static Wake create(Context c, String phrase, int sens) {
        String tok = tokens(phrase);
        if (tok == null) {
            lastError = "no keyword model for \"" + phrase + "\"";
            return null;
        }
        try {
            File dir = modelDir(c);
            // boost and threshold per sensitivity: strict / normal / sensitive
            String boost = sens == 0 ? ":2.0 #0.18" : sens == 1 ? ":3.0 #0.08" : ":3.5 #0.04";
            File kw = new File(dir, "keywords.txt");
            OutputStream o = new FileOutputStream(kw);
            o.write((tok + " " + boost + " @WAKE\n").getBytes("UTF-8"));
            o.close();

            KeywordSpotterConfig cfg = new KeywordSpotterConfig();
            cfg.modelConfig.transducer.encoder = new File(dir, "encoder.onnx").getPath();
            cfg.modelConfig.transducer.decoder = new File(dir, "decoder.onnx").getPath();
            cfg.modelConfig.transducer.joiner = new File(dir, "joiner.onnx").getPath();
            cfg.modelConfig.tokens = new File(dir, "tokens.txt").getPath();
            cfg.modelConfig.numThreads = 1;
            cfg.keywordsFile = kw.getPath();
            cfg.numTrailingBlanks = 1;
            Wake w = new Wake();
            w.kws = new KeywordSpotter(null, cfg);
            w.stream = w.kws.createStream("");
            lastError = null;
            return w;
        } catch (Throwable t) {
            lastError = "keyword spotter: " + t;
            android.util.Log.e("Hodiny", "keyword spotter failed to start", t);
            return null;
        }
    }

    /** Feeds 16 kHz audio; true when the wake phrase was just heard. */
    boolean feed(short[] buf, int n, float gain) {
        if (fbuf.length != n) fbuf = new float[n];
        float g = gain / 32768f;
        for (int i = 0; i < n; i++) fbuf[i] = Math.max(-1f, Math.min(1f, buf[i] * g));
        stream.acceptWaveform(fbuf, 16000);
        boolean hit = false;
        while (kws.isReady(stream)) {
            kws.decode(stream);
            KeywordSpotterResult r = kws.getResult(stream);
            if (r != null && r.keyword != null && r.keyword.length() > 0) {
                hit = true;
                kws.reset(stream);
            }
        }
        return hit;
    }

    void reset() {
        kws.reset(stream);
    }

    void release() {
        if (stream != null) stream.release();
        if (kws != null) kws.release();
        stream = null;
        kws = null;
    }
}
