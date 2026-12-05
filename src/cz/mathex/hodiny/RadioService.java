package cz.mathex.hodiny;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.IBinder;
import android.os.PowerManager;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Internet radio playback. Own MediaSession → the station shows in the music card and on standby
 * and can be controlled like any player. During an alarm (temporary loss of audio focus) it pauses and then continues.
 */
public class RadioService extends Service {
    static final String PLAY = "cz.mathex.hodiny.radio.PLAY";
    static final String STOP = "cz.mathex.hodiny.radio.STOP";

    static String nowName, nowUrl; // for highlighting in the list

    private MediaPlayer player;
    private MediaSession session;
    private AudioManager audio;
    private boolean pausedByFocus;
    private String name, url, favicon;
    private android.graphics.Bitmap logo;

    static void play(Context c, String name, String url, String favicon) {
        c.startService(new Intent(c, RadioService.class).setAction(PLAY).putExtra("name", name).putExtra("url", url)
                .putExtra("favicon", favicon));
    }

    static void stop(Context c) {
        c.startService(new Intent(c, RadioService.class).setAction(STOP));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        session = new MediaSession(this, "Hodiny radio");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setSessionActivity(PendingIntent.getActivity(this, 5, new Intent(this, RadioActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT));
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onStop() { stopAll(); }
            @Override public void onSkipToNext() { skip(1); }
            @Override public void onSkipToPrevious() { skip(-1); }
        });
    }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        if (i != null && PLAY.equals(i.getAction())) {
            setFavicon(i.getStringExtra("favicon"));
            start(i.getStringExtra("name"), i.getStringExtra("url"));
        } else if (i != null && STOP.equals(i.getAction())) {
            stopAll();
        }
        return START_NOT_STICKY;
    }

    private final AudioManager.OnAudioFocusChangeListener focus = new AudioManager.OnAudioFocusChangeListener() {
        public void onAudioFocusChange(int change) {
            if (change == AudioManager.AUDIOFOCUS_LOSS) {
                pause();
            } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                // e.g. the voice assistant listening: just play quieter
                if (player != null) player.setVolume(0.15f, 0.15f);
            } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                if (player != null && player.isPlaying()) {
                    pausedByFocus = true;
                    player.pause();
                    state(PlaybackState.STATE_PAUSED);
                }
            } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
                if (player != null) player.setVolume(1f, 1f);
                if (pausedByFocus) {
                    pausedByFocus = false;
                    resume();
                }
            }
        }
    };

    private RadioStream stream;
    private int gen; // ignores results of an older start()
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());

    private void start(String n, final String u) {
        if (u == null) return;
        release();
        name = n;
        url = u;
        nowName = n;
        nowUrl = u;
        audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        session.setActive(true);
        publishMetadata();
        state(PlaybackState.STATE_BUFFERING);
        foreground();
        final int my = ++gen;
        // connect off the main thread with our own stream reader; fall back to MediaPlayer's own HTTP
        new Thread(new Runnable() {
            public void run() {
                RadioStream s = null;
                String direct = null;
                try {
                    s = RadioStream.open(u);
                } catch (RadioStream.Hls h) {
                    direct = h.url;
                } catch (Exception e) {
                    direct = u;
                }
                final RadioStream fs = s;
                final String fd = direct;
                ui.post(new Runnable() {
                    public void run() {
                        if (my != gen) { // stopped or another station meanwhile
                            if (fs != null) fs.close();
                            return;
                        }
                        play(fs, fd, my);
                    }
                });
            }
        }, "radio-connect").start();
    }

    private void play(RadioStream s, String direct, final int my) {
        stream = s;
        try {
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            if (s != null) player.setDataSource(s);
            else player.setDataSource(direct);
            player.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                public void onPrepared(MediaPlayer mp) {
                    if (my != gen) return;
                    ui.removeCallbacks(watchdog);
                    mp.start();
                    state(PlaybackState.STATE_PLAYING);
                }
            });
            player.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    if (my != gen) return true;
                    fail("can't be played (" + what + "/" + extra + ")");
                    return true;
                }
            });
            player.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                public void onCompletion(MediaPlayer mp) {
                    if (my == gen) fail("stream ended");
                }
            });
            player.prepareAsync();
            ui.removeCallbacks(watchdog);
            ui.postDelayed(watchdog, 25000);
        } catch (Exception e) {
            fail("can't be played (" + e.getMessage() + ")");
        }
    }

    /** Never sit silently "buffering": give up after 25 s and say why. */
    private final Runnable watchdog = new Runnable() {
        public void run() {
            if (player == null) return;
            RadioStream s = stream;
            fail(s != null && s.received() == 0 ? "isn't sending any audio" : "isn't responding");
        }
    };

    private void fail(String why) {
        Toast.makeText(this, "Station \"" + name + "\" " + why, Toast.LENGTH_LONG).show();
        stopAll();
    }

    private void publishMetadata() {
        MediaMetadata.Builder b = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, name)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "radio");
        if (logo != null) b.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, logo);
        session.setMetadata(b.build());
    }

    /** Station logo (favicon from radio-browser.info) → picture in the music card and on standby. */
    private void setFavicon(final String f) {
        if (f != null && f.equals(favicon)) return;
        favicon = f;
        logo = null;
        if (f == null || !f.startsWith("http")) return;
        new Thread(new Runnable() {
            public void run() {
                android.graphics.Bitmap b = null;
                try {
                    java.net.HttpURLConnection con = (java.net.HttpURLConnection) new java.net.URL(f).openConnection();
                    con.setConnectTimeout(8000);
                    con.setReadTimeout(15000);
                    con.setInstanceFollowRedirects(true);
                    b = android.graphics.BitmapFactory.decodeStream(con.getInputStream());
                    con.disconnect();
                    if (b != null && Math.max(b.getWidth(), b.getHeight()) > 512) {
                        float k = 512f / Math.max(b.getWidth(), b.getHeight());
                        b = android.graphics.Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * k), Math.round(b.getHeight() * k), true);
                    }
                } catch (Exception ignored) {
                }
                final android.graphics.Bitmap fb = b;
                new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                    public void run() {
                        if (f.equals(favicon) && fb != null) {
                            logo = fb;
                            publishMetadata();
                        }
                    }
                });
            }
        }).start();
    }

    private void resume() {
        if (player == null) {
            if (url != null) start(name, url);
            return;
        }
        audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        // reconnect a live stream after a pause (otherwise it plays delayed)
        start(name, url);
    }

    private void pause() {
        pausedByFocus = false;
        release(); // also cancels a connection still in progress
        state(PlaybackState.STATE_PAUSED);
    }

    /** Next / previous station from the favourites. */
    private void skip(int dir) {
        try {
            JSONArray fav = new JSONArray(getSharedPreferences("radio", MODE_PRIVATE).getString("fav", "[]"));
            if (fav.length() == 0) return;
            int idx = -1;
            for (int i = 0; i < fav.length(); i++) {
                if (fav.getJSONObject(i).optString("url").equals(url)) idx = i;
            }
            int next = ((idx < 0 ? 0 : idx + dir) % fav.length() + fav.length()) % fav.length();
            JSONObject s = fav.getJSONObject(next);
            setFavicon(s.optString("favicon", null));
            start(s.getString("name"), s.getString("url"));
        } catch (Exception ignored) {
        }
    }

    private void state(int st) {
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS;
        session.setPlaybackState(new PlaybackState.Builder().setActions(actions)
                .setState(st, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build());
    }

    @SuppressWarnings("deprecation")
    private void foreground() {
        Notification n = new Notification.Builder(this)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("📻 " + name)
                .setContentText("Hodiny – radio")
                .setContentIntent(PendingIntent.getActivity(this, 6, new Intent(this, RadioActivity.class),
                        PendingIntent.FLAG_UPDATE_CURRENT))
                .setOngoing(true)
                .build();
        startForeground(42, n);
    }

    private void release() {
        gen++;
        ui.removeCallbacks(watchdog);
        if (stream != null) stream.close();
        stream = null;
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
            }
            player.release();
            player = null;
        }
    }

    private void stopAll() {
        release();
        nowName = null;
        nowUrl = null;
        audio.abandonAudioFocus(focus);
        state(PlaybackState.STATE_STOPPED);
        session.setActive(false);
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        release();
        session.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
