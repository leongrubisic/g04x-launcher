package cz.mathex.hodiny;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;

import java.util.List;

/**
 * The music app (OpenTune by default): open it from the ♪ dock tile and control it by voice.
 * Uses the active media sessions when "music control" access is allowed, media keys otherwise.
 */
final class Music {
    /** Known free players, first installed one is the default. */
    static final String[] KNOWN = {
            "com.Arturo254.opentune",   // OpenTune (YouTube Music)
            "oss.krtirtho.spotube",     // Spotube
            "com.metrolist.music",      // Metrolist
            "com.zionhuang.music",      // InnerTune
            "com.maxrave.simpmusic",    // SimpMusic
            "it.fast4x.rimusic",        // RiMusic
            "app.vitune.android",       // ViTune
            "com.spotify.music",        // Spotify
            "com.google.android.apps.youtube.music",
    };

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private Music() {
    }

    static boolean installed(Context c, String pkg) {
        return pkg != null && pkg.length() > 0 && c.getPackageManager().getLaunchIntentForPackage(pkg) != null;
    }

    /** Package of the chosen music app, or null when none is installed. */
    static String pkg(Context c) {
        String p = Prefs.get(c).getString("music_app", "");
        if (installed(c, p)) return p;
        for (String k : KNOWN) if (installed(c, k)) return k;
        return null;
    }

    static String label(Context c, String pkg) {
        try {
            return c.getPackageManager().getApplicationLabel(c.getPackageManager().getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    /** Opens the music app (or says how to get one). */
    static void open(Context c) {
        String p = pkg(c);
        if (p == null) {
            android.widget.Toast.makeText(c, "No music app – install OpenTune from F-Droid", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        launch(c, p);
    }

    /** Starts an app; works from any context (also the web panel's). */
    static boolean launch(Context c, String pkg) {
        Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) return false;
        try {
            c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ sessions
    static List<MediaController> sessions(Context c) {
        try {
            MediaSessionManager m = (MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE);
            return m.getActiveSessions(new ComponentName(c, MediaListener.class));
        } catch (Exception e) {
            return null; // music control not allowed yet
        }
    }

    static boolean playing(MediaController m) {
        PlaybackState s = m.getPlaybackState();
        return s != null && (s.getState() == PlaybackState.STATE_PLAYING || s.getState() == PlaybackState.STATE_BUFFERING);
    }

    /** Session of another app (not our radio): the playing one first, else the first. */
    static MediaController external(Context c) {
        List<MediaController> list = sessions(c);
        if (list == null) return null;
        MediaController first = null;
        for (MediaController m : list) {
            if (m.getPackageName().equals(c.getPackageName())) continue;
            if (playing(m)) return m;
            if (first == null) first = m;
        }
        return first;
    }

    static boolean anyPlaying(Context c) {
        List<MediaController> list = sessions(c);
        if (list != null) {
            for (MediaController m : list) if (playing(m)) return true;
            return false;
        }
        return ((AudioManager) c.getSystemService(Context.AUDIO_SERVICE)).isMusicActive();
    }

    private static void key(Context c, int code) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        long t = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0));
    }

    // ------------------------------------------------------------------ commands
    /** Resumes the music app. Returns what to show; may open the app when it can't start by itself. */
    static String play(final Context c) {
        final String p = pkg(c);
        if (RadioService.nowName != null) RadioService.stop(c);
        MediaController m = external(c);
        if (m != null && (p == null || m.getPackageName().equals(p))) {
            m.getTransportControls().play();
            return "♪ " + label(c, m.getPackageName());
        }
        if (p == null) return "No music app – install OpenTune";
        // wake the app's own media button receiver (playback resumption), then check
        Intent i = new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(p);
        List<ResolveInfo> rs = c.getPackageManager().queryBroadcastReceivers(i, 0);
        if (rs != null && !rs.isEmpty()) {
            i.setComponent(new ComponentName(p, rs.get(0).activityInfo.name));
            long t = SystemClock.uptimeMillis();
            c.sendBroadcast(new Intent(i).putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY, 0)));
            c.sendBroadcast(new Intent(i).putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY, 0)));
        } else {
            key(c, KeyEvent.KEYCODE_MEDIA_PLAY);
        }
        MAIN.postDelayed(new Runnable() {
            public void run() {
                MediaController now = external(c);
                if (now == null || !playing(now)) launch(c, p); // pick something in the app
            }
        }, 4000);
        return "♪ " + label(c, p);
    }

    static void pause(Context c) {
        MediaController m = external(c);
        if (m != null) m.getTransportControls().pause();
        else key(c, KeyEvent.KEYCODE_MEDIA_PAUSE);
    }

    static void next(Context c) {
        MediaController m = external(c);
        if (m != null) m.getTransportControls().skipToNext();
        else key(c, KeyEvent.KEYCODE_MEDIA_NEXT);
    }

    static void previous(Context c) {
        MediaController m = external(c);
        if (m != null) m.getTransportControls().skipToPrevious();
        else key(c, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
    }

    /** Stops everything that plays: our radio and the other app. */
    static void stopAll(Context c) {
        if (RadioService.nowName != null) RadioService.stop(c);
        MediaController m = external(c);
        if (m != null) {
            if (playing(m)) m.getTransportControls().pause();
        } else if (((AudioManager) c.getSystemService(Context.AUDIO_SERVICE)).isMusicActive()) {
            key(c, KeyEvent.KEYCODE_MEDIA_PAUSE);
        }
    }
}
