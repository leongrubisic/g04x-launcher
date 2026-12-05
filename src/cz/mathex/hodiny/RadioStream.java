package cz.mathex.hodiny;

import android.media.MediaDataSource;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Internet radio reader. Android's own HTTP layer often hangs or fails on radio servers (Shoutcast "ICY 200 OK",
 * slow starts, playlists), so this opens the stream itself and hands the bytes to MediaPlayer as a MediaDataSource.
 */
final class RadioStream extends MediaDataSource {
    /** HLS streams (.m3u8) are left to MediaPlayer, which plays them natively. */
    static final class Hls extends Exception {
        final String url;

        Hls(String url) {
            super("hls");
            this.url = url;
        }
    }

    private static final int HEAD = 512 * 1024;       // start of the stream, kept for format detection
    private static final int WINDOW = 4 * 1024 * 1024; // the most recent part, for playback
    private static final long WAIT_MS = 20000;

    private final InputStream in;
    private final Socket socket;
    private final byte[] head = new byte[HEAD];
    private final byte[] ring = new byte[WINDOW];
    private long written;          // total bytes received
    private volatile boolean closed, ended;
    final String contentType;

    private RadioStream(Socket s, InputStream in, String type) {
        socket = s;
        this.in = in;
        contentType = type;
        Thread t = new Thread(new Runnable() {
            public void run() {
                pump();
            }
        }, "radio-stream");
        t.setDaemon(true);
        t.start();
    }

    /** Opens the URL, following redirects and playlists (.pls / .m3u). */
    static RadioStream open(String url) throws Exception {
        for (int hop = 0; hop < 6; hop++) {
            if (url.toLowerCase(Locale.ROOT).contains(".m3u8")) throw new Hls(url);
            URL u = new URL(url);
            boolean tls = "https".equalsIgnoreCase(u.getProtocol());
            int port = u.getPort() > 0 ? u.getPort() : tls ? 443 : 80;
            Socket s;
            if (tls) {
                s = SSLSocketFactory.getDefault().createSocket(u.getHost(), port); // sets SNI
                ((SSLSocket) s).startHandshake();
            } else {
                s = new Socket();
                s.connect(new InetSocketAddress(u.getHost(), port), 10000);
            }
            s.setSoTimeout(15000);
            String path = u.getFile().length() > 0 ? u.getFile() : "/";
            OutputStream out = s.getOutputStream();
            out.write(("GET " + path + " HTTP/1.0\r\nHost: " + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "")
                    + "\r\nUser-Agent: Hodiny/3 (Android)\r\nAccept: */*\r\nIcy-MetaData: 0\r\nConnection: close\r\n\r\n")
                    .getBytes("ISO-8859-1"));
            out.flush();
            InputStream in = new BufferedInputStream(s.getInputStream(), 16384);
            String status = line(in);
            Map<String, String> h = new HashMap<>();
            for (String l = line(in); l.length() > 0; l = line(in)) {
                int c = l.indexOf(':');
                if (c > 0) h.put(l.substring(0, c).trim().toLowerCase(Locale.ROOT), l.substring(c + 1).trim());
            }
            String[] st = status.split(" ");
            int code = st.length > 1 ? Integer.parseInt(st[1].trim()) : 0; // "HTTP/1.1 200 OK" or "ICY 200 OK"
            if (code >= 300 && code < 400 && h.containsKey("location")) {
                s.close();
                url = new URL(u, h.get("location")).toString();
                continue;
            }
            if (code != 200) {
                s.close();
                throw new IOException("HTTP " + code);
            }
            String type = h.containsKey("content-type") ? h.get("content-type").toLowerCase(Locale.ROOT) : "";
            if (type.contains("mpegurl") && type.contains("apple")) {
                s.close();
                throw new Hls(url);
            }
            if (type.contains("mpegurl") || type.contains("scpls") || type.startsWith("text/")
                    || url.toLowerCase(Locale.ROOT).matches(".*\\.(m3u|pls)(\\?.*)?$")) {
                String body = readSmall(in);
                s.close();
                String next = playlistEntry(body);
                if (next == null) throw new IOException("empty playlist");
                url = new URL(u, next).toString();
                continue;
            }
            return new RadioStream(s, in, type);
        }
        throw new IOException("too many redirects");
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') {
            if (c != '\r') b.append((char) c);
            if (b.length() > 8192) throw new IOException("bad header");
        }
        if (c < 0 && b.length() == 0) throw new IOException("no response");
        return b.toString();
    }

    private static String readSmall(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while (b.size() < 65536 && (n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toString("UTF-8");
    }

    /** First stream address in an .m3u or .pls playlist. */
    static String playlistEntry(String body) {
        for (String l : body.split("\r?\n")) {
            String t = l.trim();
            if (t.length() == 0 || t.startsWith("#") || t.startsWith("[")) continue;
            if (t.toLowerCase(Locale.ROOT).startsWith("file") && t.contains("=")) t = t.substring(t.indexOf('=') + 1).trim();
            if (t.startsWith("http://") || t.startsWith("https://")) return t;
        }
        return null;
    }

    private void pump() {
        byte[] buf = new byte[8192];
        try {
            int n;
            while (!closed && (n = in.read(buf)) > 0) {
                synchronized (this) {
                    for (int i = 0; i < n; i++) {
                        long p = written + i;
                        if (p < HEAD) head[(int) p] = buf[i];
                        ring[(int) (p % WINDOW)] = buf[i];
                    }
                    written += n;
                    notifyAll();
                }
            }
        } catch (IOException ignored) {
        } finally {
            synchronized (this) {
                ended = true;
                notifyAll();
            }
        }
    }

    /** Bytes received so far (to tell "connected but silent" from "playing"). */
    synchronized long received() {
        return written;
    }

    @Override
    public synchronized int readAt(long pos, byte[] buf, int off, int size) throws IOException {
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (!closed && !ended && written <= pos) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) throw new IOException("stream stalled");
            try {
                wait(left);
            } catch (InterruptedException e) {
                throw new IOException("interrupted");
            }
        }
        if (closed) return -1;
        if (pos >= written) return -1; // stream ended
        int n = (int) Math.min(size, written - pos);
        for (int i = 0; i < n; i++) {
            long p = pos + i;
            if (p < HEAD) {
                buf[off + i] = head[(int) p];
            } else if (p >= written - WINDOW) {
                buf[off + i] = ring[(int) (p % WINDOW)];
            } else {
                buf[off + i] = 0; // long gone (the player never goes back this far on a live stream)
            }
        }
        return n;
    }

    @Override
    public long getSize() {
        return -1; // live stream, no end
    }

    @Override
    public void close() {
        closed = true;
        synchronized (this) {
            notifyAll();
        }
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
