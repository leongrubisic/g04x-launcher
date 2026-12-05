package cz.mathex.hodiny;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** The English speech model (~40 MB), downloaded once onto the clock. */
final class VoiceModel {
    static final String URL_EN = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip";

    /** -1 idle, 0..100 downloading/unpacking. */
    static volatile int progress = -1;
    static volatile String error;

    private VoiceModel() {
    }

    static File dir(Context c) {
        return new File(c.getFilesDir(), "vosk-model");
    }

    static boolean ready(Context c) {
        return new File(dir(c), "ready").exists();
    }

    static String status(Context c) {
        if (progress >= 0) return progress < 100 ? "downloading speech model… " + progress + " %" : "unpacking speech model…";
        if (ready(c)) return "speech model ready";
        if (error != null) return "download failed: " + error;
        return "speech model not downloaded (~40 MB)";
    }

    static synchronized void download(final Context ctx, final Runnable done) {
        if (progress >= 0 || ready(ctx)) return;
        progress = 0;
        error = null;
        final Context c = ctx.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                File zip = new File(c.getFilesDir(), "vosk-model.zip");
                File tmp = new File(c.getFilesDir(), "vosk-model.tmp");
                try {
                    HttpURLConnection con = (HttpURLConnection) new URL(URL_EN).openConnection();
                    con.setConnectTimeout(15000);
                    con.setReadTimeout(30000);
                    con.setRequestProperty("User-Agent", "Hodiny/3");
                    if (con.getResponseCode() != 200) throw new Exception("HTTP " + con.getResponseCode());
                    long total = con.getContentLength();
                    InputStream in = new BufferedInputStream(con.getInputStream());
                    OutputStream out = new FileOutputStream(zip);
                    byte[] buf = new byte[65536];
                    long got = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        got += n;
                        if (total > 0) progress = (int) Math.min(99, got * 100 / total);
                    }
                    out.close();
                    in.close();
                    con.disconnect();
                    progress = 100;
                    deleteAll(tmp);
                    unzip(zip, tmp);
                    deleteAll(dir(c));
                    if (!tmp.renameTo(dir(c))) throw new Exception("could not move model");
                    new FileOutputStream(new File(dir(c), "ready")).close();
                } catch (Exception e) {
                    error = String.valueOf(e.getMessage());
                    deleteAll(tmp);
                } finally {
                    zip.delete();
                    progress = -1;
                    if (done != null) new android.os.Handler(android.os.Looper.getMainLooper()).post(done);
                }
            }
        }, "voice-model").start();
    }

    /** Unzips, dropping the archive's top folder (vosk-model-small-en-us-0.15/…). */
    private static void unzip(File zip, File into) throws Exception {
        into.mkdirs();
        ZipInputStream z = new ZipInputStream(new BufferedInputStream(new java.io.FileInputStream(zip)));
        ZipEntry e;
        byte[] buf = new byte[65536];
        String root = into.getCanonicalPath() + File.separator;
        while ((e = z.getNextEntry()) != null) {
            String name = e.getName();
            int slash = name.indexOf('/');
            if (slash < 0) continue;
            name = name.substring(slash + 1);
            if (name.length() == 0) continue;
            File f = new File(into, name);
            if (!f.getCanonicalPath().startsWith(root)) continue; // no paths outside the folder
            if (e.isDirectory()) {
                f.mkdirs();
                continue;
            }
            f.getParentFile().mkdirs();
            OutputStream out = new FileOutputStream(f);
            int n;
            while ((n = z.read(buf)) > 0) out.write(buf, 0, n);
            out.close();
        }
        z.close();
    }

    static void delete(Context c) {
        deleteAll(dir(c));
    }

    private static void deleteAll(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteAll(k);
        f.delete();
    }
}
