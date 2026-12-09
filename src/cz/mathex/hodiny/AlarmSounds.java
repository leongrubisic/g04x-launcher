package cz.mathex.hodiny;

import android.content.Context;
import android.database.Cursor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Sounds an alarm or timer can ring with: the system alarm sounds plus files uploaded from the web panel.
 * An id is "" (default), a content:// uri (system sound) or "file:<name>" (uploaded, in files/sounds).
 */
final class AlarmSounds {
    static final class Sound {
        final String id, name;
        final boolean uploaded;

        Sound(String id, String name, boolean uploaded) {
            this.id = id;
            this.name = name;
            this.uploaded = uploaded;
        }
    }

    private static List<Sound> system;
    private static MediaPlayer preview;
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final Runnable STOP = new Runnable() {
        public void run() {
            stopPreview();
        }
    };

    private AlarmSounds() {}

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "sounds");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    private static synchronized List<Sound> systemSounds(Context c) {
        if (system != null) return system;
        List<Sound> out = new ArrayList<Sound>();
        try {
            RingtoneManager rm = new RingtoneManager(c.getApplicationContext());
            rm.setType(RingtoneManager.TYPE_ALARM);
            Cursor cur = rm.getCursor();
            while (cur.moveToNext() && out.size() < 60) {
                out.add(new Sound(rm.getRingtoneUri(cur.getPosition()).toString(),
                        cur.getString(RingtoneManager.TITLE_COLUMN_INDEX), false));
            }
        } catch (Exception ignored) {
        }
        system = out;
        return out;
    }

    /** Uploaded first (they're the ones you chose on purpose), then the system alarm sounds. */
    static List<Sound> list(Context c) {
        List<Sound> out = new ArrayList<Sound>();
        File[] files = dir(c).listFiles();
        if (files != null) {
            java.util.Arrays.sort(files);
            for (File f : files) out.add(new Sound("file:" + f.getName(), pretty(f.getName()), true));
        }
        out.addAll(systemSounds(c));
        return out;
    }

    private static String pretty(String file) {
        int dot = file.lastIndexOf('.');
        return (dot > 0 ? file.substring(0, dot) : file).replace('_', ' ');
    }

    static String name(Context c, String id) {
        if (id == null || id.length() == 0) return "Default";
        for (Sound s : list(c)) if (s.id.equals(id)) return s.name;
        return "Missing sound";
    }

    /** Playable uri, or null (then the caller falls back to the default). */
    static Uri uri(Context c, String id) {
        if (id == null || id.length() == 0) return null;
        if (id.startsWith("file:")) {
            File f = new File(dir(c), id.substring(5));
            return f.isFile() ? Uri.fromFile(f) : null;
        }
        return Uri.parse(id);
    }

    /** The sound alarms use when they don't pick one (Settings → Alarm). */
    static Uri fallback(Context c) {
        Uri u = uri(c, Prefs.get(c).getString("alarm_sound", ""));
        if (u != null) return u;
        u = RingtoneManager.getActualDefaultRingtoneUri(c, RingtoneManager.TYPE_ALARM);
        return u != null ? u : RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
    }

    /** Plays a few seconds of a sound so you can choose. */
    static void preview(Context c, String id) {
        stopPreview();
        Uri u = uri(c, id);
        if (u == null) u = fallback(c);
        if (u == null) return;
        try {
            MediaPlayer p = new MediaPlayer();
            p.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            p.setDataSource(c.getApplicationContext(), u);
            p.prepare();
            p.start();
            preview = p;
            H.postDelayed(STOP, 6000);
        } catch (Exception ignored) {
        }
    }

    static void stopPreview() {
        H.removeCallbacks(STOP);
        if (preview != null) {
            try {
                preview.stop();
            } catch (Exception ignored) {
            }
            preview.release();
            preview = null;
        }
    }

    /** Stores an uploaded sound; returns its id. */
    static String save(Context c, String fileName, byte[] data, int len) throws Exception {
        if (len < 1000) throw new Exception("file is empty");
        String n = fileName == null ? "" : fileName.replaceAll("[^A-Za-z0-9 ._-]", "").trim();
        int dot = n.lastIndexOf('.');
        String ext = dot > 0 ? n.substring(dot).toLowerCase(java.util.Locale.US) : "";
        if (!ext.matches("\\.(mp3|m4a|aac|ogg|oga|opus|wav|flac)")) throw new Exception("use an mp3, m4a, ogg, wav or flac file");
        String base = n.substring(0, dot).trim();
        if (base.length() == 0) base = "sound";
        if (base.length() > 40) base = base.substring(0, 40);
        File f = new File(dir(c), base + ext);
        for (int i = 2; f.exists(); i++) f = new File(dir(c), base + " " + i + ext);
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(data, 0, len);
        } finally {
            out.close();
        }
        return "file:" + f.getName();
    }

    static boolean delete(Context c, String id) {
        if (id == null || !id.startsWith("file:")) return false;
        String name = new File(id.substring(5)).getName(); // no paths
        return new File(dir(c), name).delete();
    }
}
