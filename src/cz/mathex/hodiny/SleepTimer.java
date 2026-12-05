package cz.mathex.hodiny;

import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;

/** "Turn the music off in 30 minutes": fades the volume out, stops radio and music, then restores the volume. */
final class SleepTimer {
    static final int[] STEPS = {0, 15, 30, 45, 60, 90};
    private static final long FADE_MS = 30000;
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static long endAt;
    private static Context app;

    private SleepTimer() {
    }

    static boolean active() {
        return endAt > System.currentTimeMillis();
    }

    /** Minutes left (rounded up), 0 when off. */
    static int minutesLeft() {
        long left = endAt - System.currentTimeMillis();
        return left <= 0 ? 0 : (int) ((left + 59999) / 60000);
    }

    /** Sets the timer; 0 minutes cancels it. */
    static void set(Context c, int minutes) {
        app = c.getApplicationContext();
        H.removeCallbacks(fire);
        stopFade(true);
        if (minutes <= 0) {
            endAt = 0;
            return;
        }
        endAt = System.currentTimeMillis() + minutes * 60000L;
        H.postDelayed(fire, Math.max(0, minutes * 60000L - FADE_MS));
    }

    /** Next step for a "tap to cycle" button: off → 15 → 30 → 45 → 60 → 90 → off. */
    static int nextStep() {
        int left = minutesLeft();
        for (int s : STEPS) if (s > left + 1) return s;
        return 0;
    }

    static String label() {
        int m = minutesLeft();
        return m == 0 ? "☾ Sleep" : "☾ " + m + " min";
    }

    private static int fadeFrom = -1; // volume before the fade, -1 = not fading
    private static long fadeT0;

    private static AudioManager am() {
        return (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
    }

    private static void stopFade(boolean restore) {
        H.removeCallbacks(fadeStep);
        if (fadeFrom >= 0 && restore) am().setStreamVolume(AudioManager.STREAM_MUSIC, fadeFrom, 0);
        fadeFrom = -1;
    }

    private static final Runnable fire = new Runnable() {
        public void run() {
            fadeFrom = am().getStreamVolume(AudioManager.STREAM_MUSIC);
            fadeT0 = System.currentTimeMillis();
            H.post(fadeStep);
        }
    };

    private static final Runnable fadeStep = new Runnable() {
        public void run() {
            float p = Math.min(1f, (System.currentTimeMillis() - fadeT0) / (float) FADE_MS);
            am().setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(fadeFrom * (1 - p)), 0);
            if (p < 1f) {
                H.postDelayed(this, 1000);
                return;
            }
            Music.stopAll(app);
            endAt = 0;
            final int back = fadeFrom;
            fadeFrom = -1;
            H.postDelayed(new Runnable() {
                public void run() {
                    am().setStreamVolume(AudioManager.STREAM_MUSIC, back, 0);
                }
            }, 1500);
        }
    };
}
