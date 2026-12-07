package cz.mathex.hodiny;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Debug;
import android.os.Handler;
import android.os.Looper;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedList;
import java.util.Locale;

/**
 * Watches free RAM (the clock has only 1 GB). When it runs low, the biggest optional part – the voice assistant
 * with its speech model (~80 MB) – is paused and caches are dropped; it comes back by itself once there's room again.
 * Alarms, the clock, radio and the web panel are never touched.
 */
final class MemoryGuard {
    static final long LOW_MB = 140, CRITICAL_MB = 90, RECOVER_MB = 240;
    private static final long EVERY = 60 * 1000L;
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static Context app;
    static volatile boolean voicePaused;
    private static int goodChecks;
    private static long lastAvailMb, lastOwnMb;
    private static final LinkedList<String> log = new LinkedList<>();

    private MemoryGuard() {
    }

    static void start(Context c) {
        app = c.getApplicationContext();
        H.removeCallbacks(check);
        H.postDelayed(check, 30000);
    }

    private static final Runnable check = new Runnable() {
        public void run() {
            try {
                MemoryGuard.check();
            } catch (Exception ignored) {
            }
            H.postDelayed(this, EVERY);
        }
    };

    /** Free RAM in MB (what Android can give to apps without killing anything). */
    static long availMb() {
        ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.availMem / (1024 * 1024);
    }

    static long totalMb() {
        ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.totalMem / (1024 * 1024);
    }

    /** What this app uses (proportional set size), MB. */
    static long ownMb() {
        Debug.MemoryInfo mi = new Debug.MemoryInfo();
        Debug.getMemoryInfo(mi);
        return mi.getTotalPss() / 1024;
    }

    private static void check() {
        long avail = availMb();
        lastAvailMb = avail;
        lastOwnMb = ownMb();
        if (avail < LOW_MB) {
            goodChecks = 0;
            shed(avail < CRITICAL_MB ? "critical" : "low");
        } else if (voicePaused && avail > RECOVER_MB && ++goodChecks >= 3) {
            voicePaused = false;
            note("memory back to " + avail + " MB – voice assistant restarted");
            MainActivity.restartMic();
        }
    }

    /** Called from the periodic check and from App.onTrimMemory. */
    static void shed(String why) {
        if (app == null) return;
        System.gc();
        if (!voicePaused && Voice.enabled(app)) {
            voicePaused = true;
            note("memory " + why + " (" + lastAvailMb + " MB free) – voice assistant paused");
            MainActivity.restartMic(); // starts claps only while paused
            VoiceListener.release();
        } else {
            note("memory " + why + " (" + lastAvailMb + " MB free) – caches dropped");
        }
    }

    private static synchronized void note(String s) {
        log.addFirst(new SimpleDateFormat("d/M HH:mm", Locale.US).format(new Date()) + "  " + s);
        while (log.size() > 6) log.removeLast();
    }

    static synchronized java.util.List<String> log() {
        return new java.util.ArrayList<>(log);
    }

    /** "312 MB free of 963 · Hodiny 140 MB" (+ " · voice paused"). */
    static String summary(Context c) {
        if (app == null) app = c.getApplicationContext();
        try {
            if (lastAvailMb == 0) {
                lastAvailMb = availMb();
                lastOwnMb = ownMb();
            }
            return lastAvailMb + " MB free of " + totalMb() + " · Hodiny uses " + lastOwnMb + " MB"
                    + (voicePaused ? " · voice paused (low memory)" : "");
        } catch (Exception e) {
            return "unknown";
        }
    }
}
