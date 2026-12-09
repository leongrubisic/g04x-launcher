package cz.mathex.hodiny;

import android.app.Activity;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.lang.ref.WeakReference;

/**
 * Alarm ringing as a foreground service: the sound plays even if the alarm screen didn't open.
 * The screen (RingActivity), the notification and the hardware buttons only send "snooze" / "stop".
 */
public class RingService extends Service {
    static final String START = "cz.mathex.hodiny.ring.START";
    static final String SNOOZE = "cz.mathex.hodiny.ring.SNOOZE";
    static final String DISMISS = "cz.mathex.hodiny.ring.DISMISS";

    static final long AUTO_SNOOZE = 10 * 60 * 1000L;
    static final int MAX_AUTO_SNOOZES = 2;

    static volatile boolean ringing;
    static volatile int alarmId;
    static volatile boolean timer;      // a countdown timer is ringing (Snooze = +1 min, no morning summary)
    static volatile String title = "Alarm";
    static WeakReference<Activity> ui;

    private final Handler h = new Handler(Looper.getMainLooper());
    private MediaPlayer player;
    private ToneGenerator tone;
    private AudioManager audio;
    private PowerManager.WakeLock wake;

    private final AudioManager.OnAudioFocusChangeListener focus = new AudioManager.OnAudioFocusChangeListener() {
        public void onAudioFocusChange(int change) {
        }
    };

    private final Runnable auto = new Runnable() {
        public void run() {
            autoSnooze();
        }
    };

    static void start(Context c, int id) {
        c.startService(new Intent(c, RingService.class).setAction(START).putExtra("alarm_id", id));
    }

    static void startTimer(Context c, String name) {
        c.startService(new Intent(c, RingService.class).setAction(START).putExtra("timer", true)
                .putExtra("title", name));
    }

    /** What the snooze button does: minutes for an alarm, +1 min for a timer. */
    static String snoozeLabel(Context c) {
        if (timer) return "+1 min";
        Alarms.Alarm a = Alarms.byId(c, alarmId);
        return "Snooze\n" + (a != null ? a.snoozeMin() : Alarms.SNOOZE_MIN) + " min";
    }

    static void send(Context c, String action) {
        c.startService(new Intent(c, RingService.class).setAction(action));
    }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        String a = i != null ? i.getAction() : null;
        if (START.equals(a)) {
            if (ringing) { // something else already rings: keep it, just name both
                String t = i.getBooleanExtra("timer", false) ? i.getStringExtra("title")
                        : alarmTitle(i.getIntExtra("alarm_id", 0));
                if (t != null && !title.contains(t)) title = title + " · " + t;
                Activity act = ui != null ? ui.get() : null;
                if (act instanceof RingActivity) ((RingActivity) act).refreshTitle();
                return START_NOT_STICKY;
            }
            timer = i.getBooleanExtra("timer", false);
            alarmId = timer ? 0 : i.getIntExtra("alarm_id", 0);
            title = timer ? i.getStringExtra("title") : alarmTitle(alarmId);
            if (title == null) title = timer ? "Timer" : "Alarm";
            if (!ringing) {
                ringing = true;
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hodiny:ring");
                wake.acquire(AUTO_SNOOZE + 60000);
                foreground();
                startSound();
                h.postDelayed(auto, AUTO_SNOOZE);
            }
        } else if (SNOOZE.equals(a)) {
            if (ringing && timer) {
                Timers.add(this, 60, title.equals("Timer") ? "" : title);
                stopAll();
            } else if (ringing) {
                Prefs.get(this).edit().putInt("auto_snoozes", 0).apply(); // a person snoozed → someone is at the alarm
                Alarms.snooze(this, alarmId);
                stopAll();
            }
        } else if (DISMISS.equals(a)) {
            if (ringing) dismiss();
        } else if (!ringing) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @SuppressWarnings("deprecation")
    private void foreground() {
        Intent open = new Intent(this, RingActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // open the full alarm screen directly: with the screen on, Android would only show the
        // notification as a small banner (allowed because Hodiny may draw over other apps)
        try {
            startActivity(open);
        } catch (Exception ignored) {
        }
        PendingIntent openPi = PendingIntent.getActivity(this, 20, open, PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent snoozePi = PendingIntent.getService(this, 21,
                new Intent(this, RingService.class).setAction(SNOOZE), PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stopPi = PendingIntent.getService(this, 22,
                new Intent(this, RingService.class).setAction(DISMISS), PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle((timer ? "⏱ " : "⏰ ") + title)
                .setContentText("Tap to open")
                .setCategory(Notification.CATEGORY_ALARM)
                .setPriority(Notification.PRIORITY_MAX)
                .setOngoing(true)
                .setContentIntent(openPi)
                .setFullScreenIntent(openPi, true) // second way to open the alarm screen
                .addAction(android.R.drawable.ic_media_pause, timer ? "+1 min" : "Snooze", snoozePi)
                .addAction(android.R.drawable.ic_lock_idle_alarm, "Stop", stopPi)
                .build();
        startForeground(43, n);
    }

    private long fadeMs, fadeStart;

    /** Gradual alarm: volume rises along a perceptual curve over the fade-in time. */
    private final Runnable fade = new Runnable() {
        public void run() {
            if (player == null || !ringing) return;
            float t = Math.min(1f, (System.currentTimeMillis() - fadeStart) / (float) fadeMs);
            float v = .03f + .97f * t * t;
            try {
                player.setVolume(v, v);
            } catch (Exception ignored) {
            }
            if (t < 1f) h.postDelayed(this, 250);
        }
    };

    private void startSound() {
        audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        audio.requestAudioFocus(focus, AudioManager.STREAM_ALARM, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM);
        Alarms.Alarm al = timer ? null : Alarms.byId(this, alarmId);
        int target = al != null && al.volume > 0 ? al.volume
                : timer ? Prefs.get(this).getInt("timer_volume", 70) : Prefs.get(this).getInt("alarm_volume", 80);
        audio.setStreamVolume(AudioManager.STREAM_ALARM, Math.max(1, Math.round(max * target / 100f)), 0);
        String own = al != null ? al.sound : timer ? Prefs.get(this).getString("timer_sound", "") : "";
        Uri[] candidates = {
                AlarmSounds.uri(this, own),
                AlarmSounds.uri(this, Prefs.get(this).getString("alarm_sound", "")),
                RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM),
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
        };
        for (Uri u : candidates) {
            if (u == null) continue;
            try {
                MediaPlayer p = new MediaPlayer();
                p.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
                p.setDataSource(this, u);
                p.setLooping(true);
                p.prepare();
                fadeMs = (timer ? 0 : al != null && al.fade >= 0 ? al.fade
                        : Prefs.get(this).getInt("alarm_fade_sec", 60)) * 1000L;
                fadeStart = System.currentTimeMillis();
                p.setVolume(fadeMs > 0 ? .03f : 1f, fadeMs > 0 ? .03f : 1f);
                p.start();
                player = p;
                if (fadeMs > 0) h.postDelayed(fade, 250);
                return;
            } catch (Exception ignored) {
            }
        }
        // no sound found – at least a tone
        try {
            tone = new ToneGenerator(AudioManager.STREAM_ALARM, 100);
            tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, (int) AUTO_SNOOZE);
        } catch (Exception ignored) {
        }
    }

    /** Nobody reacts: the alarm snoozes itself twice, the third time it goes quiet (so it doesn't ring all weekend). */
    private void autoSnooze() {
        if (!ringing) return;
        if (timer) { // nobody there: a timer just goes quiet
            stopAll();
            return;
        }
        int n = Prefs.get(this).getInt("auto_snoozes", 0);
        if (n >= MAX_AUTO_SNOOZES) {
            Prefs.get(this).edit().putInt("auto_snoozes", 0).apply();
            Alarms.clearSnooze(this);
            Alarms.schedule(this);
        } else {
            Prefs.get(this).edit().putInt("auto_snoozes", n + 1).apply();
            Alarms.snooze(this, alarmId);
        }
        stopAll();
    }

    private void dismiss() {
        Alarms.clearSnooze(this);
        Alarms.schedule(this);
        stopAll();
        final android.content.Context app = getApplicationContext();
        if (timer) return; // a timer only stops ringing
        if (Morning.enabled(app) && alarmId != 0) { // not after a timer or test alarm
            // after the ringing has let go of the audio: summary first, then the radio
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
                public void run() {
                    RemoteServer.speak(app, Morning.text(app), new Runnable() {
                        public void run() {
                            startRadio(app);
                        }
                    });
                }
            }, 1200);
        } else {
            startRadio(app);
        }
    }

    /** After the alarm is stopped, play the chosen station (Settings → Alarm). */
    static void startRadio(final android.content.Context c) {
        android.content.SharedPreferences sp = Prefs.get(c);
        if (!sp.getBoolean("alarm_radio", false)) return;
        final String url = sp.getString("alarm_radio_url", "");
        if (url.length() == 0) return;
        final String name = sp.getString("alarm_radio_name", "Radio");
        final String fav = sp.getString("alarm_radio_favicon", "");
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
            public void run() {
                RadioService.play(c, name, url, fav);
            }
        }, 1500); // once the ringing has released the audio
    }

    private String alarmTitle(int id) {
        Alarms.Alarm al = Alarms.byId(this, id);
        return al != null ? al.title() : "Alarm";
    }

    private void stopAll() {
        ringing = false;
        h.removeCallbacks(auto);
        h.removeCallbacks(fade);
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
            }
            player.release();
            player = null;
        }
        if (tone != null) {
            tone.release();
            tone = null;
        }
        if (audio != null) audio.abandonAudioFocus(focus);
        if (wake != null && wake.isHeld()) wake.release();
        Activity act = ui != null ? ui.get() : null;
        if (act != null) act.finish();
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (ringing) stopAll();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
