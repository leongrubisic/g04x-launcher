package cz.mathex.hodiny;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;

/**
 * Detects a series of claps (2× / 3×) from the microphone. Audio is never stored or sent – only loudness is computed
 * per 32 ms block: a clap = a short sharp peak above the background noise, a double = two peaks 0.2–0.8 s apart.
 */
final class ClapDetector {
    interface Listener {
        /** A series of claps ended: count = 2, 3 or 4 (more counts as 4). */
        void onClaps(int count);
    }

    private static final int RATE = 16000;
    private static final int BLOCK = 512; // 32 ms

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private volatile boolean running;
    private Thread thread;

    /** Last background level and peak (for tuning in settings). */
    static volatile int lastBg, lastPeak;

    /** Strict mode (while an alarm rings): louder, sharper claps needed, so the alarm sound itself doesn't count. */
    private final boolean strict;

    ClapDetector(Listener l) {
        this(l, false);
    }

    ClapDetector(Listener l, boolean strict) {
        listener = l;
        this.strict = strict;
    }

    void start() {
        if (running) return;
        running = true;
        thread = new Thread(new Runnable() {
            public void run() {
                loop();
            }
        }, "clap");
        thread.start();
    }

    void stop() {
        running = false;
        if (thread != null) thread.interrupt();
        thread = null;
    }

    private void loop() {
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
                if (n > 0) feed(buf, n);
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

    // detection state (used by our own loop, or fed by the voice listener, which owns the mic then)
    private double bg = 300; // background noise level (RMS), adapts slowly
    private long lastClap = 0, cooldownUntil = 0;
    private int loudBlocks = 0, count = 0;

    /** Analyse one block of 16 kHz mono audio (any length; ~32 ms blocks work best). */
    void feed(short[] buf, int n) {
        int peak = 0;
        double sum = 0;
        for (int i = 0; i < n; i++) {
            int v = Math.abs(buf[i]);
            if (v > peak) peak = v;
            sum += (double) buf[i] * buf[i];
        }
        double rms = Math.sqrt(sum / n);
        lastBg = (int) bg;
        lastPeak = peak;
        long now = System.currentTimeMillis();
        // series ended: 0.9 s since the last clap without another
        if (count > 0 && now - lastClap > 900) {
            final int c = Math.min(4, count);
            count = 0;
            if (c >= 2) {
                cooldownUntil = now + 1200;
                main.post(new Runnable() {
                    public void run() {
                        listener.onClaps(c);
                    }
                });
            }
        }
        boolean loud = strict ? peak > 12000 && rms > bg * 6 : peak > 5500 && rms > bg * 3.5;
        if (loud) {
            loudBlocks++;
        } else {
            // a clap is short: at most 3 loud blocks (~96 ms, echo included); longer sounds (music, speech) are ignored
            if (loudBlocks >= 1 && loudBlocks <= 3 && now > cooldownUntil) {
                long gap = now - lastClap;
                if (count > 0 && gap > 150 && gap <= 900) {
                    count++;
                } else if (count == 0 || gap > 900) {
                    count = 1;
                }
                if (gap > 150) lastClap = now;
            }
            loudBlocks = 0;
            bg = bg + (rms - bg) * 0.02; // background learns only from quiet blocks
            if (bg < 50) bg = 50;
        }
    }
}
