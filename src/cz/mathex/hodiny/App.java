package cz.mathex.hodiny;

import android.app.AlarmManager;
import android.app.Application;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Watchdog: when the app crashes it records the error and restarts the launcher after 2 s;
 * every 30 min (and after start) it checks that the nearest alarm is scheduled.
 */
public class App extends Application {
    static final String CHECK = "cz.mathex.hodiny.CHECK";

    @Override
    public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    StringWriter sw = new StringWriter();
                    e.printStackTrace(new PrintWriter(sw));
                    String trace = sw.toString();
                    if (trace.length() > 1500) trace = trace.substring(0, 1500);
                    String when = new SimpleDateFormat("d/M HH:mm", Locale.US).format(new Date());
                    Prefs.get(App.this).edit()
                            .putString("last_crash", when + " – " + trace)
                            .putInt("crash_count", Prefs.get(App.this).getInt("crash_count", 0) + 1)
                            .commit();
                    // reopen the home screen after 2 s
                    Intent i = new Intent(App.this, MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    PendingIntent pi = PendingIntent.getActivity(App.this, 9, i, PendingIntent.FLAG_CANCEL_CURRENT);
                    ((AlarmManager) getSystemService(Context.ALARM_SERVICE)).set(AlarmManager.RTC, System.currentTimeMillis() + 2000, pi);
                } catch (Throwable ignored) {
                }
                if (previous != null) previous.uncaughtException(t, e);
                else System.exit(2);
            }
        });
        // after an update: drop the parsed calendar cache so fixes in the iCal parser apply at once
        String ver = Updater.currentVersion(this);
        if (!ver.equals(Prefs.get(this).getString("cache_version", ""))) {
            Prefs.get(this).edit().remove("cal_cache").remove("cal_ts").putString("cache_version", ver).apply();
        }
        scheduleChecks(this);
        Alarms.schedule(this);
        RemoteServer.sync(this); // web control panel on port 8080
        MemoryGuard.start(this); // pauses the voice assistant when RAM runs low
        Wake.preload(this); // the wake-word model takes ~10 s to load
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level == TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_MODERATE)
            MemoryGuard.shed(level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_COMPLETE ? "critical" : "low");
    }

    /** Regular alarm check (survives even if the schedule got lost somewhere). */
    static void scheduleChecks(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = PendingIntent.getBroadcast(c, 8, new Intent(c, AlarmReceiver.class).setAction(CHECK),
                PendingIntent.FLAG_UPDATE_CURRENT);
        am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 60000,
                AlarmManager.INTERVAL_HALF_HOUR, pi);
    }

    /** Text for settings: watchdog status. */
    static String status(Context c) {
        int n = Prefs.get(c).getInt("crash_count", 0);
        String last = Prefs.get(c).getString("last_crash", null);
        String check = Prefs.get(c).getString("last_check", "not yet");
        if (n == 0) return "watchdog: no crashes · last alarm check " + check;
        String first = last != null ? last.split("\n")[0] : "";
        return "watchdog: crashes " + n + " · last " + first + "\nlast alarm check " + check;
    }
}
