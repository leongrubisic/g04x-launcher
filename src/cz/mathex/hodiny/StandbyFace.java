package cz.mathex.hodiny;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Standby face when nothing plays. Drawn entirely by hand and every size is derived from the size of
 * the view – so the same class also serves as the small preview in settings.
 */
public class StandbyFace extends View {
    static final int CLASSIC = 0, ANALOG = 1, FLIP = 2, WORDS = 3, SUN = 4, DOTS = 5,
            EYES = 6, LAVA = 7, WATER = 8, ORBIT = 9, BAUHAUS = 10,
            MONDRIAN = 11, MEMPHIS = 12, SWISS = 13, POP = 14, KONSTRUKT = 15,
            SEA = 16, MOON = 17, WEATHER = 18, NIXIE = 19, TYPEWRITER = 20, AGENDA = 21;
    static final String[] NAMES = {"Classic", "Hands", "Flip", "Words", "Sun", "Dots",
            "Eyes", "Lava", "Water", "Planets", "Bauhaus",
            "Mondrian", "Memphis", "Swiss", "Pop art", "Konstrukt",
            "Sea", "Moon", "Weather", "Nixie", "Typewriter", "Agenda"};
    private static final int CORAL = 0xFFE8735E, VIOLET = 0xFF9A88F2;
    private static final int RED = 0xFFE5442E, BLUE = 0xFF2F62B5, YELLOW = 0xFFF2C230,
            PINK = 0xFFF29BB8, MINT = 0xFF7FD6C2, LILAC = 0xFFB49BF2;
    static final int COUNT = NAMES.length;
    /** Faces taken out of the picker and rotation (code kept for now). */
    private static final int[] HIDDEN = {WORDS, DOTS, EYES, ORBIT, BAUHAUS, MONDRIAN, MEMPHIS, SWISS, POP, KONSTRUKT};

    static boolean hidden(int i) {
        for (int h : HIDDEN) if (h == i) return true;
        return false;
    }

    private static final Locale CS = Locale.ENGLISH;
    // Sun position location: default Makarska, updated from the weather location
    private static volatile double LAT = 43.297, LON = 17.017;

    static double lat() {
        return LAT;
    }

    static double lon() {
        return LON;
    }

    static void setLocation(double lat, double lon) {
        if (lat < -90 || lat > 90 || lon < -180 || lon > 180) return;
        LAT = lat;
        LON = lon;
    }

    private int style;
    private String alarmTime, alarmLeft;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private Drawable alarmIcon;
    private int ambient; // ambient colour (0 = none)
    private int lastHour = -1;
    private long celebStart; // animation on the full hour
    private long pokeStart; // reaction of the eyes
    private int pokeKind;
    static final int POKE_WAVE = 0, POKE_CLAP = 1, POKE_TOUCH = 2;
    private int frameMs = 50; // animated faces ~20 fps (previews slower)
    private final android.graphics.Path path = new android.graphics.Path();
    private final java.util.Random rnd = new java.util.Random();

    // flipping
    private String flipShown = "", flipOld = "";
    private long flipStart;
    private static final long FLIP_MS = 520;

    // in words – cached so the layout isn't computed every second
    private String wordsKey = "";
    private StaticLayout wordsLayout;

    public StandbyFace(Context c) {
        super(c);
        Ui.loadFonts(c);
        alarmIcon = c.getResources().getDrawable(R.drawable.ic_alarm).mutate();
        alarmIcon.setTint(Ui.AMBER);
    }

    /** Favourite faces (bit mask); 0 = none selected → all. */
    static int favs(Context c) {
        return Prefs.get(c).getInt("standby_favs", 0);
    }

    static final int MAX_SELECTED = 3;

    /** Chosen faces (1–3), in the order picked. Older versions stored one face in "standby_style". */
    static int[] selected(Context c) {
        android.content.SharedPreferences sp = Prefs.get(c);
        String v = sp.getString("standby_sel", null);
        java.util.List<Integer> out = new java.util.ArrayList<>();
        if (v != null) {
            for (String x : v.split(",")) {
                try {
                    int i = Integer.parseInt(x.trim());
                    if (i >= 0 && i < COUNT && !hidden(i) && !out.contains(i)) out.add(i);
                } catch (Exception ignored) {
                }
            }
        } else {
            int s = sp.getInt("standby_style", CLASSIC);
            if (s >= 0 && s < COUNT && !hidden(s)) out.add(s);
        }
        if (out.isEmpty()) out.add(CLASSIC);
        int[] a = new int[Math.min(MAX_SELECTED, out.size())];
        for (int i = 0; i < a.length; i++) a[i] = out.get(i);
        return a;
    }

    static void setSelected(Context c, java.util.List<Integer> sel) {
        StringBuilder b = new StringBuilder();
        for (int i : sel) b.append(b.length() > 0 ? "," : "").append(i);
        Prefs.get(c).edit().putString("standby_sel", b.toString()).putInt("standby_offset", 0).apply();
    }

    /** Faces to switch between. */
    static int[] pool(Context c) {
        return selected(c);
    }

    /** Rotation: 0 = only by swiping, 1 = every day, 2 = every hour, 3 = every 15 minutes. */
    static int rotation(Context c) {
        return Prefs.get(c).getInt("standby_rotate", 0);
    }

    /** The face to show now: the rotation period plus how far you've swiped. */
    static int resolve(Context c) {
        int[] pool = pool(c);
        if (pool.length == 1) return pool[0];
        int rot = rotation(c);
        Calendar now = Calendar.getInstance();
        long k = 0;
        if (rot > 0) {
            k = now.get(Calendar.YEAR) * 366L + now.get(Calendar.DAY_OF_YEAR);
            if (rot >= 2) k = k * 24 + now.get(Calendar.HOUR_OF_DAY);
            if (rot == 3) k = k * 4 + now.get(Calendar.MINUTE) / 15;
        }
        long off = Prefs.get(c).getInt("standby_offset", 0);
        return pool[(int) (((k + off) % pool.length + pool.length) % pool.length)];
    }

    /** Swipe on standby: next (+1) or previous (-1) of the chosen faces. */
    static int step(Context c, int dir) {
        android.content.SharedPreferences sp = Prefs.get(c);
        sp.edit().putInt("standby_offset", sp.getInt("standby_offset", 0) + dir).apply();
        return resolve(c);
    }

    void setStyle(int s) {
        if (s == style) return;
        style = s;
        wordsKey = "";
        invalidate();
    }

    /** Small preview in settings – slower animation is enough. */
    void setPreview(boolean on) {
        frameMs = on ? 120 : 50;
    }

    /** Ambient colour for Lava, Bauhaus, Memphis, Pop art; 0 = own colours. */
    void setAmbient(int color) {
        if (color == ambient) return;
        ambient = color;
        invalidate();
    }

    /** Reaction to a wave / clap / touch – only the Eyes face for now. Returns true when the reaction is worth waiting for. */
    boolean poke(int kind) {
        if (style != EYES || getVisibility() != VISIBLE) return false;
        pokeKind = kind;
        pokeStart = SystemClock.uptimeMillis();
        if (kind == POKE_TOUCH) blinkAt = pokeStart;
        invalidate();
        return true;
    }

    int getStyle() {
        return style;
    }

    private String wxText;
    private int wxIcon, wxColor;

    /** Temperature for faces that draw it themselves (Flip); null hides it. */
    void setWeather(String text, int icon, int color) {
        boolean same = text == null ? wxText == null : text.equals(wxText) && icon == wxIcon && color == wxColor;
        wxText = text;
        wxIcon = icon;
        wxColor = color;
        if (!same) invalidate();
    }

    /** Faces that show the weather inside (the corner card is then hidden). */
    boolean drawsWeather() {
        return !hidden(style);
    }

    void setAlarm(String time, String left) {
        alarmTime = time;
        alarmLeft = left;
        invalidate();
    }

    // ------------------------------------------------------------------ obnova
    private final Runnable tick = new Runnable() {
        public void run() {
            invalidate();
            long ms = System.currentTimeMillis() % 1000;
            postDelayed(this, 1000 - ms + 5);
        }
    };

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        removeCallbacks(tick);
        post(tick);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    // ------------------------------------------------------------------ drawing
    private int topInset;

    /** Keeps a strip at the top free (for the weather/wind warning line): the face shrinks a little. */
    void setTopInset(int px) {
        if (px == topInset) return;
        topInset = px;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (getWidth() == 0 || getHeight() == 0) return;
        if (!isShown()) return;
        boolean inset = topInset > 0 && frameMs == 50; // not in the small previews
        if (inset) {
            float s = (getHeight() - topInset) / (float) getHeight();
            c.save();
            c.scale(s, s, getWidth() / 2f, getHeight());
        }
        drawFace(c);
        if (inset) c.restore();
    }

    private void drawFace(Canvas c) {
        Calendar now = Calendar.getInstance();
        switch (style) {
            case ANALOG: analog(c, now); break;
            case FLIP: flip(c, now); break;
            case WORDS: words(c, now); break;
            case SUN: sun(c, now); break;
            case DOTS: dots(c, now); break;
            case EYES: eyes(c, now); break;
            case LAVA: lava(c, now); break;
            case WATER: water(c, now); break;
            case ORBIT: orbit(c, now); break;
            case BAUHAUS: bauhaus(c, now); break;
            case MONDRIAN: mondrian(c, now); break;
            case MEMPHIS: memphis(c, now); break;
            case SWISS: swiss(c, now); break;
            case POP: pop(c, now); break;
            case KONSTRUKT: konstrukt(c, now); break;
            case SEA: seaFace(c, now); break;
            case MOON: moon(c, now); break;
            case WEATHER: weatherFace(c, now); break;
            case NIXIE: nixie(c, now); break;
            case TYPEWRITER: typewriter(c, now); break;
            case AGENDA: agenda(c, now); break;
            default: classic(c, now); break;
        }
        celebrate(c, now);
        if (style == EYES || style == LAVA || style == WATER || style == ORBIT || style == SEA || style == WEATHER)
            postInvalidateDelayed(frameMs);
        else if (style == NIXIE) postInvalidateDelayed(frameMs * 5); // gentle flicker
    }

    /** On the full hour circles spread over the face (not in previews). */
    private void celebrate(Canvas c, Calendar now) {
        int hr = now.get(Calendar.HOUR_OF_DAY);
        if (lastHour != -1 && hr != lastHour && frameMs == 50) celebStart = SystemClock.uptimeMillis();
        lastHour = hr;
        long d = SystemClock.uptimeMillis() - celebStart;
        if (celebStart == 0 || d > 2200) return;
        float W = getWidth(), H = getHeight();
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < 3; i++) {
            float t = (d - i * 250) / 1600f;
            if (t <= 0 || t >= 1) continue;
            p.setStrokeWidth(H * .02f * (1 - t));
            int col = i == 1 ? Ui.TEAL : Ui.AMBER;
            p.setColor(((int) (0xC0 * (1 - t)) << 24) | (col & 0xFFFFFF));
            c.drawCircle(W / 2, H / 2, (float) Math.hypot(W, H) * .55f * t, p);
        }
        postInvalidateOnAnimation();
    }

    private static float secs() {
        return (SystemClock.uptimeMillis() % 3600000L) / 1000f;
    }

    private void bigTime(Canvas c, String t, float cx, float cy, float size, int color) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(Ui.display());
        p.setTextSize(size);
        p.setColor(color);
        p.setTextAlign(Paint.Align.CENTER);
        p.setLetterSpacing(-0.04f);
        Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(t, cx, cy - (fm.ascent + fm.descent) / 2, p);
        p.setLetterSpacing(0);
    }

    private static String two(int n) {
        return n < 10 ? "0" + n : String.valueOf(n);
    }

    private static String time(Calendar c) {
        return c.get(Calendar.HOUR_OF_DAY) + ":" + two(c.get(Calendar.MINUTE));
    }

    private static String dateLine(Calendar c) {
        return new SimpleDateFormat("EEEE, MMMM d", CS).format(c.getTime());
    }

    private void text(Canvas c, String s, float x, float cy, float size, int color,
                      android.graphics.Typeface tf, Paint.Align align) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(tf);
        p.setTextSize(size);
        p.setColor(color);
        p.setTextAlign(align);
        p.setLetterSpacing(0);
        Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(s, x, cy - (fm.ascent + fm.descent) / 2, p);
    }

    /** Font size so the text isn't wider than maxW. */
    private float fit(String s, float size, float maxW, android.graphics.Typeface tf, float spacing) {
        p.setTypeface(tf);
        p.setTextSize(size);
        p.setLetterSpacing(spacing);
        float w = p.measureText(s);
        p.setLetterSpacing(0);
        return w > maxW ? size * maxW / w : size;
    }

    /** Alarm row (icon + time + countdown) centred on cx; align LEFT/RIGHT/CENTER. */
    private void alarm(Canvas c, float x, float cy, float size, Paint.Align align) {
        if (alarmTime == null) return;
        p.setTypeface(Ui.medium());
        p.setTextSize(size);
        float wT = p.measureText(alarmTime);
        p.setTypeface(Ui.regular());
        float wL = alarmLeft == null ? 0 : p.measureText(" " + alarmLeft);
        float icon = size * 1.1f, gap = size * .4f;
        float total = icon + gap + wT + wL;
        float x0 = align == Paint.Align.CENTER ? x - total / 2 : align == Paint.Align.RIGHT ? x - total : x;
        alarmIcon.setBounds((int) x0, (int) (cy - icon / 2), (int) (x0 + icon), (int) (cy + icon / 2));
        alarmIcon.draw(c);
        text(c, alarmTime, x0 + icon + gap, cy, size, Ui.AMBER, Ui.medium(), Paint.Align.LEFT);
        if (alarmLeft != null) {
            text(c, " " + alarmLeft, x0 + icon + gap + wT, cy, size, Ui.AMBER_SOFT, Ui.regular(), Paint.Align.LEFT);
        }
    }

    // ------------------------------------------------------------------ 0 classic
    private void classic(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight();
        String t = time(now);
        loadData();
        boolean wx = tempText() != null;
        float size = fit(t, H * (wx ? .5f : .58f), W * .94f, Ui.display(), -0.045f);
        text(c, dateLine(now), W / 2, H * (wx ? .08f : .15f), H * .046f, Ui.DIM, Ui.regular(), Paint.Align.CENTER);
        if (wx) tempBadge(c, W / 2, H * .19f, H * .1f, Paint.Align.CENTER, Ui.SOFT);
        p.setTypeface(Ui.display());
        p.setTextSize(size);
        p.setColor(Ui.INK);
        p.setTextAlign(Paint.Align.CENTER);
        p.setLetterSpacing(-0.045f);
        Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(t, W / 2, H * (wx ? .55f : .5f) - (fm.ascent + fm.descent) / 2, p);
        p.setLetterSpacing(0);
        alarm(c, W / 2, H * (wx ? .9f : .86f), H * .05f, Paint.Align.CENTER);
    }

    // ------------------------------------------------------------------ 1 hands
    private void analog(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight();
        float R = Math.min(H * .42f, W * .26f);
        float cx = W * .06f + R, cy = H / 2f;

        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(Ui.TILE);
        c.drawCircle(cx, cy, R, p);
        // hour marks
        for (int i = 0; i < 60; i++) {
            double a = Math.PI * 2 * i / 60;
            float sx = (float) Math.sin(a), sy = (float) -Math.cos(a);
            if (i % 5 == 0) {
                boolean q = i % 15 == 0;
                p.setColor(q ? Ui.AMBER : Ui.SOFT);
                c.drawCircle(cx + sx * R * .84f, cy + sy * R * .84f, R * (q ? .045f : .028f), p);
            } else {
                p.setColor(Ui.LINE);
                c.drawCircle(cx + sx * R * .84f, cy + sy * R * .84f, R * .011f, p);
            }
        }
        float sec = now.get(Calendar.SECOND);
        float min = now.get(Calendar.MINUTE) + sec / 60f;
        float hr = now.get(Calendar.HOUR) + min / 60f;
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStyle(Paint.Style.STROKE);
        hand(c, cx, cy, hr / 12f, R * .5f, R * .075f, Ui.INK);
        hand(c, cx, cy, min / 60f, R * .72f, R * .05f, Ui.TEAL);
        hand(c, cx, cy, sec / 60f, R * .78f, R * .018f, Ui.AMBER);
        p.setStyle(Paint.Style.FILL);
        p.setColor(Ui.AMBER);
        c.drawCircle(cx, cy, R * .06f, p);
        p.setColor(Ui.TILE);
        c.drawCircle(cx, cy, R * .025f, p);

        // right column
        float x = cx + R + W * .07f;
        float colW = W - x - W * .04f;
        String day = new SimpleDateFormat("EEEE", CS).format(now.getTime());
        String date = new SimpleDateFormat("MMMM d", CS).format(now.getTime());
        tempBadge(c, x, H * .14f, Math.min(H * .1f, colW / 3.2f), Paint.Align.LEFT, Ui.SOFT);
        text(c, day, x, H * .30f, fit(day, H * .1f, colW, Ui.medium(), 0), Ui.INK, Ui.medium(), Paint.Align.LEFT);
        text(c, date, x, H * .42f, fit(date, H * .06f, colW, Ui.regular(), 0), Ui.DIM, Ui.regular(), Paint.Align.LEFT);
        String t = time(now);
        text(c, t, x, H * .60f, fit(t, H * .17f, colW, Ui.display(), 0), Ui.SOFT, Ui.display(), Paint.Align.LEFT);
        alarm(c, x, H * .76f, Math.min(H * .05f, colW / 9f), Paint.Align.LEFT);
    }

    private void hand(Canvas c, float cx, float cy, float frac, float len, float width, int color) {
        double a = Math.PI * 2 * frac;
        p.setStrokeWidth(width);
        p.setColor(color);
        float tx = (float) Math.sin(a), ty = (float) -Math.cos(a);
        c.drawLine(cx - tx * len * .14f, cy - ty * len * .14f, cx + tx * len, cy + ty * len, p);
    }

    // ------------------------------------------------------------------ 2 flip clock
    private void flip(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight();
        int hh = now.get(Calendar.HOUR_OF_DAY), mm = now.get(Calendar.MINUTE);
        String digits = two(hh) + two(mm);
        if (!digits.equals(flipShown)) {
            flipOld = flipShown.length() == 4 ? flipShown : digits;
            flipShown = digits;
            flipStart = SystemClock.uptimeMillis();
        }
        float prog = Math.min(1f, (SystemClock.uptimeMillis() - flipStart) / (float) FLIP_MS);

        loadData();
        boolean wx = tempText() != null;
        float ch = H * (wx ? .44f : .48f), cw = ch * .68f, gap = H * .035f, colon = H * .15f;
        float total = 4 * cw + 2 * gap + colon;
        if (total > W * .92f) {
            float k = W * .92f / total;
            ch *= k; cw *= k; gap *= k; colon *= k; total *= k;
        }
        float x = (W - total) / 2, top = H * (wx ? .55f : .53f) - ch / 2;
        for (int i = 0; i < 4; i++) {
            char nd = flipShown.charAt(i), od = flipOld.charAt(i);
            card(c, x, top, cw, ch, String.valueOf(od), String.valueOf(nd), nd == od ? 1f : prog);
            x += cw + (i == 1 ? colon : i == 3 ? 0 : gap);
            if (i == 1) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(Ui.AMBER);
                float dx = x - colon / 2;
                c.drawCircle(dx, top + ch * .36f, ch * .035f, p);
                c.drawCircle(dx, top + ch * .64f, ch * .035f, p);
            }
        }
        if (wx) {
            // date, then the temperature, then the cards
            text(c, dateLine(now), W / 2, H * .07f, H * .05f, Ui.DIM, Ui.regular(), Paint.Align.CENTER);
            tempBadge(c, W / 2, H * .18f, H * .11f, Paint.Align.CENTER, Ui.SOFT);
            alarm(c, W / 2, H * .925f, H * .05f, Paint.Align.CENTER);
        } else {
            text(c, dateLine(now), W / 2, H * .14f, H * .05f, Ui.DIM, Ui.regular(), Paint.Align.CENTER);
            alarm(c, W / 2, H * .9f, H * .05f, Paint.Align.CENTER);
        }
        if (prog < 1f) postInvalidateOnAnimation();
    }

    /** One card: top half the new digit, bottom half the old one, the leaf flips between them. */
    private void card(Canvas c, float x, float y, float w, float h, String oldD, String newD, float prog) {
        float mid = y + h / 2, r = w * .1f;
        drawHalf(c, x, y, w, h, newD, true, 1f, r);
        drawHalf(c, x, y, w, h, prog < 1f ? oldD : newD, false, 1f, r);
        if (prog < 1f) {
            if (prog < .5f) drawHalf(c, x, y, w, h, oldD, true, (float) Math.cos(prog * Math.PI), r);
            else drawHalf(c, x, y, w, h, newD, false, (float) -Math.cos(prog * Math.PI), r);
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(Ui.BG_STANDBY);
        c.drawRect(x, mid - h * .008f, x + w, mid + h * .008f, p);
    }

    private void drawHalf(Canvas c, float x, float y, float w, float h, String d, boolean upper, float scale, float r) {
        float mid = y + h / 2;
        c.save();
        if (upper) c.clipRect(x, y, x + w, mid);
        else c.clipRect(x, mid, x + w, y + h);
        c.scale(1f, Math.max(0.001f, scale), x + w / 2, mid);
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(scale < 1f ? 0xFF1E232B : Ui.TILE);
        rf.set(x, y, x + w, y + h);
        c.drawRoundRect(rf, r, r, p);
        p.setTypeface(Ui.display());
        p.setTextSize(h * .78f);
        p.setColor(Ui.INK);
        p.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(d, x + w / 2, mid - (fm.ascent + fm.descent) / 2, p);
        c.restore();
    }

    // ------------------------------------------------------------------ 3 words
    private static final String[] NUM = {"twelve", "one", "two", "three", "four", "five", "six", "seven",
            "eight", "nine", "ten", "eleven", "twelve"};

    /** E.g. "nearly quarter past ten", "just after half past nine"; [0] = phrase, [1] = hour word. */
    static String[] phrase(int hour24, int minute) {
        int q = (minute + 7) / 15; // 0..4 - nearest quarter hour
        int d = minute - q * 15;
        int h12 = hour24 % 12 == 0 ? 12 : hour24 % 12;
        int next = h12 % 12 + 1;
        String core, word;
        switch (q) {
            case 1: word = NUM[h12]; core = "quarter past " + word; break;
            case 2: word = NUM[h12]; core = "half past " + word; break;
            case 3: word = NUM[next]; core = "quarter to " + word; break;
            default: {
                word = NUM[q == 4 ? next : h12];
                core = word + " o'clock";
            }
        }
        if (d < 0) core = "nearly " + core;
        else if (d > 0) core = "just after " + core;
        return new String[]{core, word};
    }

    private static String daypart(int h) {
        if (h < 5) return "at night";
        if (h < 9) return "early morning";
        if (h < 12) return "morning";
        if (h < 13) return "noon";
        if (h < 18) return "afternoon";
        if (h < 22) return "evening";
        return "at night";
    }

    @SuppressWarnings("deprecation")
    private void words(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight();
        int hh = now.get(Calendar.HOUR_OF_DAY), mm = now.get(Calendar.MINUTE);
        String key = hh + ":" + mm + "/" + getWidth() + "x" + getHeight();
        if (!key.equals(wordsKey) || wordsLayout == null) {
            String[] ph = phrase(hh, mm);
            String s = "It's " + ph[0] + ".";
            SpannableString sp = new SpannableString(s);
            int i = s.lastIndexOf(ph[1]);
            if (i >= 0) sp.setSpan(new ForegroundColorSpan(Ui.AMBER), i, i + ph[1].length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            tp.setTypeface(Ui.medium());
            tp.setColor(Ui.INK);
            int width = (int) (W * .86f);
            float size = H * .19f;
            StaticLayout l;
            while (true) {
                tp.setTextSize(size);
                l = new StaticLayout(sp, tp, width, Layout.Alignment.ALIGN_CENTER, .95f, 0, false);
                if ((l.getHeight() <= H * .56f && l.getLineCount() <= 3) || size < H * .06f) break;
                size *= .93f;
            }
            wordsLayout = l;
            wordsKey = key;
        }
        String top = time(now) + "  ·  " + daypart(hh) + "  ·  " + dateLine(now);
        text(c, top, W / 2, H * .12f, fit(top, H * .042f, W * .9f, Ui.regular(), 0), Ui.DIM, Ui.regular(),
                Paint.Align.CENTER);
        c.save();
        c.translate((W - wordsLayout.getWidth()) / 2f, H * .52f - wordsLayout.getHeight() / 2f);
        wordsLayout.draw(c);
        c.restore();
        alarm(c, W / 2, H * .9f, H * .048f, Paint.Align.CENTER);
    }

    // ------------------------------------------------------------------ 4 sun
    /** Sunrise and sunset (hours as a decimal, local time) – simplified NOAA calculation. */
    static double[] sunTimes(Calendar day) {
        int doy = day.get(Calendar.DAY_OF_YEAR);
        double decl = Math.toRadians(23.44) * Math.sin(2 * Math.PI * (284 + doy) / 365.0);
        double lat = Math.toRadians(LAT);
        double cosW = (Math.cos(Math.toRadians(90.833)) - Math.sin(lat) * Math.sin(decl))
                / (Math.cos(lat) * Math.cos(decl));
        cosW = Math.max(-1, Math.min(1, cosW));
        double w0 = Math.toDegrees(Math.acos(cosW)) / 15.0; // hours from noon
        double b = 2 * Math.PI * (doy - 81) / 364.0;
        double eot = 9.87 * Math.sin(2 * b) - 7.53 * Math.cos(b) - 1.5 * Math.sin(b); // minuty
        double tz = TimeZone.getDefault().getOffset(day.getTimeInMillis()) / 3600000.0;
        double noon = 12 - LON / 15.0 + tz - eot / 60.0;
        return new double[]{noon - w0, noon + w0};
    }

    private static String hm(double h) {
        int m = (int) Math.round(h * 60);
        return (m / 60) + ":" + two(m % 60);
    }

    private void sun(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight();
        float hy = H * .58f, cx = W / 2;
        float rA = Math.min(W * .4f, H * .44f);
        double[] st = sunTimes(now);
        double t = now.get(Calendar.HOUR_OF_DAY) + now.get(Calendar.MINUTE) / 60.0 + now.get(Calendar.SECOND) / 3600.0;
        boolean day = t >= st[0] && t <= st[1];
        double f;
        if (day) f = (t - st[0]) / (st[1] - st[0]);
        else {
            double nightLen = 24 - (st[1] - st[0]);
            double since = t > st[1] ? t - st[1] : t + 24 - st[1];
            f = since / nightLen;
        }

        // path
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, H * .006f));
        p.setColor(Ui.LINE);
        float dash = H * .02f;
        p.setPathEffect(new DashPathEffect(new float[]{dash, dash}, 0));
        rf.set(cx - rA, hy - rA, cx + rA, hy + rA);
        c.drawArc(rf, 180, 180, false, p);
        p.setPathEffect(null);
        // travelled part of the path
        p.setColor(day ? 0x66F5B54A : 0x55C9D0D8);
        p.setStrokeWidth(Math.max(1.5f, H * .01f));
        p.setStrokeCap(Paint.Cap.ROUND);
        c.drawArc(rf, 180, (float) (180 * f), false, p);
        // obzor
        p.setColor(Ui.LINE);
        p.setStrokeWidth(Math.max(1f, H * .006f));
        c.drawLine(W * .05f, hy, W * .95f, hy, p);

        double a = Math.PI * f;
        float sx = cx - (float) (rA * Math.cos(a)), sy = hy - (float) (rA * Math.sin(a));
        float sr = H * .06f;
        p.setStyle(Paint.Style.FILL);
        if (day) {
            for (int i = 3; i >= 1; i--) {
                p.setColor((0x10 * (4 - i)) << 24 | 0xF5B54A);
                c.drawCircle(sx, sy, sr * (1 + i * .45f), p);
            }
            p.setColor(Ui.AMBER);
            c.drawCircle(sx, sy, sr, p);
        } else {
            p.setColor(0x14C9D0D8);
            c.drawCircle(sx, sy, sr * 1.6f, p);
            p.setColor(Ui.SOFT);
            c.drawCircle(sx, sy, sr, p);
            p.setColor(Ui.BG_STANDBY);
            c.drawCircle(sx + sr * .45f, sy - sr * .3f, sr * .85f, p);
            // a few stars
            p.setColor(Ui.FAINT);
            float[][] stars = {{.12f, .14f}, {.22f, .32f}, {.8f, .12f}, {.9f, .36f}, {.68f, .22f}, {.34f, .1f}};
            for (float[] s : stars) c.drawCircle(W * s[0], H * s[1], Math.max(1f, H * .006f), p);
        }

        String tm = time(now);
        text(c, tm, cx, H * .77f, fit(tm, H * .27f, W * .6f, Ui.display(), 0), Ui.INK, Ui.display(), Paint.Align.CENTER);
        text(c, (day ? "sunset " + hm(st[1]) : "sunrise " + hm(st[0] < t ? sunTimes(tomorrow(now))[0] : st[0])),
                W * .06f, H * .94f, H * .042f, day ? Ui.AMBER_SOFT : Ui.DIM, Ui.regular(), Paint.Align.LEFT);
        alarm(c, W * .94f, H * .94f, H * .042f, Paint.Align.RIGHT);
        text(c, dateLine(now), W * .06f, H * .08f, H * .042f, Ui.DIM, Ui.regular(), Paint.Align.LEFT);
        tempBadge(c, W * .94f, H * .09f, H * .08f, Paint.Align.RIGHT, Ui.SOFT);
    }

    private static Calendar tomorrow(Calendar c) {
        Calendar t = (Calendar) c.clone();
        t.add(Calendar.DAY_OF_YEAR, 1);
        return t;
    }

    // ------------------------------------------------------------------ 5 dots (LED matrix)
    private static final String[] FONT = {
            "01110100011001110101110011000101110", // 0
            "00100011000010000100001000010001110", // 1
            "01110100010000100010001000100011111", // 2
            "11111000100010000010000011000101110", // 3
            "00010001100101010010111110001000010", // 4
            "11111100001111000001000011000101110", // 5
            "00110010001000011110100011000101110", // 6
            "11111000010001000100010000100001000", // 7
            "01110100011000101110100011000101110", // 8
            "01110100011000101111000010001001100", // 9
    };

    private void dots(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight();
        int hh = now.get(Calendar.HOUR_OF_DAY), mm = now.get(Calendar.MINUTE), ss = now.get(Calendar.SECOND);
        int[] d = {hh / 10, hh % 10, mm / 10, mm % 10};
        int cols = 25;
        float cell = Math.min(W * .88f / cols, H * .5f / 7);
        float x0 = (W - cell * cols) / 2, y0 = H * .49f - cell * 3.5f;
        float r = cell * .38f;
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        int col = 0;
        for (int k = 0; k < 4; k++) {
            boolean blank = k == 0 && d[0] == 0;
            String g = FONT[d[k]];
            for (int cx = 0; cx < 5; cx++) {
                for (int ry = 0; ry < 7; ry++) {
                    boolean on = !blank && g.charAt(ry * 5 + cx) == '1';
                    p.setColor(on ? Ui.AMBER : 0x12FFFFFF);
                    c.drawCircle(x0 + (col + cx + .5f) * cell, y0 + (ry + .5f) * cell, r, p);
                }
            }
            col += 6;
            if (k == 1) {
                boolean blink = ss % 2 == 0;
                for (int ry = 0; ry < 7; ry++) {
                    boolean on = blink && (ry == 2 || ry == 4);
                    p.setColor(on ? Ui.TEAL : 0x12FFFFFF);
                    c.drawCircle(x0 + (col + .5f) * cell, y0 + (ry + .5f) * cell, r, p);
                }
                col += 2;
            }
        }
        // seconds: 60 dots
        float sw = W * .7f, sStep = sw / 60, sx0 = (W - sw) / 2 + sStep / 2, sy = y0 + 7 * cell + H * .08f;
        for (int i = 0; i < 60; i++) {
            p.setColor(i < ss ? Ui.TEAL : i == ss ? Ui.INK : 0x14FFFFFF);
            c.drawCircle(sx0 + i * sStep, sy, Math.max(1f, sStep * .26f), p);
        }
        text(c, dateLine(now), W / 2, H * .1f, H * .046f, Ui.DIM, Ui.regular(), Paint.Align.CENTER);
        alarm(c, W / 2, H * .92f, H * .046f, Paint.Align.CENTER);
    }

    // ------------------------------------------------------------------ 6 eyes
    private float lookX, lookY, lookTX, lookTY;
    private long nextLook, blinkAt;

    private void eyes(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight();
        long ms = SystemClock.uptimeMillis();
        if (ms > nextLook) {
            // now and then looks at the time below, otherwise anywhere
            if (rnd.nextInt(4) == 0) { lookTX = 0; lookTY = .9f; }
            else { lookTX = rnd.nextFloat() * 2 - 1; lookTY = rnd.nextFloat() * 1.6f - .8f; }
            nextLook = ms + 1500 + rnd.nextInt(3500);
        }
        long pd = ms - pokeStart;
        boolean poked = pokeStart > 0 && pd < 1100;
        float wide = 0, pupil = 1;
        if (poked) {
            float env = (float) Math.sin(Math.PI * Math.min(1f, pd / 1100f));
            if (pokeKind == POKE_WAVE) { // dart back and forth following movement
                lookTX = (float) Math.sin(pd / 90.0) * .9f;
                lookTY = -.2f;
                wide = .12f * env;
            } else if (pokeKind == POKE_CLAP) { // startled
                wide = .25f * env;
                pupil = 1 - .45f * env;
                lookTX = 0; lookTY = 0;
            } else { // touch – they squint
                lookTX = 0; lookTY = .3f;
            }
            nextLook = ms + 1200;
        }
        lookX += (lookTX - lookX) * (poked ? .45f : .18f);
        lookY += (lookTY - lookY) * (poked ? .45f : .18f);
        if (blinkAt == 0 || ms > blinkAt + 2000) blinkAt = ms + 2500 + rnd.nextInt(4500);
        float blink = 0;
        long bd = ms - blinkAt;
        if (bd >= 0 && bd < 220) blink = (float) Math.sin(Math.PI * bd / 220.0);
        int hr = now.get(Calendar.HOUR_OF_DAY);
        float sleepy = hr >= 22 || hr < 6 ? .42f : 0f; // sleepy eyelids at night
        if (poked && pokeKind != POKE_TOUCH) sleepy = 0; // woke up
        float lid = Math.max(blink, sleepy);
        if (poked && pokeKind == POKE_TOUCH) lid = Math.max(lid, .5f * (float) Math.sin(Math.PI * Math.min(1f, pd / 1100f)));

        float rx = Math.min(H * .2f, W * .15f) * (1 + wide), ry = rx * 1.18f, ey = H * .4f;
        for (int i = 0; i < 2; i++) {
            float ex = W / 2 + (i == 0 ? -1 : 1) * rx * 1.35f;
            rf.set(ex - rx, ey - ry, ex + rx, ey + ry);
            c.save();
            path.reset();
            path.addOval(rf, android.graphics.Path.Direction.CW);
            c.clipPath(path);
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Ui.INK);
            c.drawOval(rf, p);
            float px0 = ex + lookX * rx * .42f, py0 = ey + lookY * ry * .4f;
            p.setColor(Ui.TEAL);
            c.drawCircle(px0, py0, rx * .52f * pupil, p);
            p.setColor(Ui.BG_STANDBY);
            c.drawCircle(px0, py0, rx * .3f * pupil, p);
            p.setColor(Ui.INK);
            c.drawCircle(px0 - rx * .14f, py0 - rx * .16f, rx * .1f, p);
            if (lid > 0) {
                p.setColor(Ui.TILE);
                float ly = ey - ry + 2 * ry * lid;
                c.drawRect(ex - rx, ey - ry, ex + rx, ly, p);
                p.setColor(Ui.AMBER);
                c.drawRect(ex - rx, ly - H * .008f, ex + rx, ly, p);
            }
            c.restore();
        }
        bigTime(c, time(now), W / 2, H * .8f, H * .16f, Ui.SOFT);
        alarm(c, W / 2, H * .93f, H * .042f, Paint.Align.CENTER);
        if (sleepy > 0) {
            float t = secs() % 3f / 3f;
            text(c, "z", W / 2 + rx * 2.6f + t * H * .06f, ey - ry - t * H * .12f, H * (.04f + t * .03f),
                    (int) (0xFF * (1 - t)) << 24 | 0x9AA3AE, Ui.medium(), Paint.Align.CENTER);
        }
    }

    // ------------------------------------------------------------------ 7 lava
    private static final float[][] BLOBS = { // phase, speed, radius
            {0f, .11f, .55f}, {1.7f, .08f, .45f}, {3.1f, .13f, .38f}, {4.4f, .07f, .6f}, {5.6f, .1f, .34f},
            {2.4f, .09f, .42f}};
    private int[] lavaC() {
        if (ambient != 0) return new int[]{ambient, Ui.hue(ambient, 35), Ui.hue(ambient, -35), Ui.hue(ambient, 160),
                ambient, Ui.hue(ambient, -70)};
        return new int[]{Ui.AMBER, Ui.TEAL, CORAL, VIOLET, Ui.AMBER, CORAL};
    }

    private void lava(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight(), t = secs();
        int shift = now.get(Calendar.HOUR_OF_DAY); // colours swap every hour
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < BLOBS.length; i++) {
            float[] b = BLOBS[i];
            float x = W * (.5f + .42f * (float) Math.sin(t * b[1] + b[0]));
            float y = H * (.5f + .45f * (float) Math.sin(t * b[1] * .73f + b[0] * 1.3f));
            float r = H * b[2] * (1 + .12f * (float) Math.sin(t * .5f + i));
            int[] lc = lavaC();
            int col = lc[(i + shift) % lc.length];
            p.setShader(new android.graphics.RadialGradient(x, y, r,
                    new int[]{(0x70 << 24) | (col & 0xFFFFFF), (0x30 << 24) | (col & 0xFFFFFF), col & 0xFFFFFF},
                    new float[]{0f, .55f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, p);
        }
        p.setShader(null);
        String tm = time(now);
        loadData();
        boolean wx = tempText() != null;
        float size = fit(tm, H * (wx ? .44f : .5f), W * .9f, Ui.display(), -0.04f);
        float ty = H * (wx ? .56f : .5f);
        bigTime(c, tm, W / 2 + H * .006f, ty + H * .01f, size, 0x88000000);
        bigTime(c, tm, W / 2, ty, size, Ui.INK);
        text(c, dateLine(now), W / 2, H * (wx ? .08f : .12f), H * .046f, Ui.SOFT, Ui.regular(), Paint.Align.CENTER);
        if (wx) tempBadge(c, W / 2, H * .2f, H * .09f, Paint.Align.CENTER, Ui.INK);
        alarm(c, W / 2, H * .88f, H * .048f, Paint.Align.CENTER);
    }

    // ------------------------------------------------------------------ 8 water
    private void water(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight(), t = secs();
        float frac = (now.get(Calendar.MINUTE) + now.get(Calendar.SECOND) / 60f) / 60f; // the jar fills up over an hour
        float top = H * (.94f - .8f * frac);
        float amp = H * .018f;
        // back wave
        wave(top - amp * .6f, amp, .016f / (H / 480f), t * 1.3f + 2f, W, H);
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF173B3A);
        c.drawPath(path, p);
        // front wave
        wave(top, amp, .012f / (H / 480f), -t * 1.8f, W, H);
        p.setColor(0xFF2A7570);
        c.drawPath(path, p);

        String tm = time(now);
        float size = fit(tm, H * .46f, W * .86f, Ui.display(), -0.04f);
        bigTime(c, tm, W / 2, H * .5f, size, Ui.INK);
        c.save();
        c.clipPath(path);
        bigTime(c, tm, W / 2, H * .5f, size, Ui.BG_STANDBY);
        // bublinky
        p.setColor(0x55EEF1F4);
        for (int i = 0; i < 7; i++) {
            float bx = W * ((i * .137f + .07f) % 1f);
            float speed = H * (.05f + (i % 3) * .025f);
            float by = H - ((t * speed + i * H * .29f) % (H - top + H * .05f));
            c.drawCircle(bx + (float) Math.sin(t * 2 + i) * H * .01f, by, H * (.006f + (i % 3) * .003f), p);
        }
        c.restore();
        text(c, dateLine(now), W * .05f, H * .08f, H * .042f, Ui.DIM, Ui.regular(), Paint.Align.LEFT);
        alarm(c, W * .95f, H * .08f, H * .042f, Paint.Align.RIGHT);
        tempBadge(c, W / 2, H * .2f, H * .09f, Paint.Align.CENTER, Ui.SOFT);
    }

    private void wave(float top, float amp, float k, float ph, float W, float H) {
        path.reset();
        path.moveTo(0, H);
        float step = Math.max(4f, W / 100f);
        for (float x = 0; x <= W + step; x += step) {
            float y = top + amp * (float) Math.sin(x * k + ph) + amp * .4f * (float) Math.sin(x * k * 2.3f - ph * .7f);
            path.lineTo(x, y);
        }
        path.lineTo(W, H);
        path.close();
    }

    // ------------------------------------------------------------------ 9 planets
    private void orbit(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight();
        float ms = now.get(Calendar.MILLISECOND) / 1000f;
        float sec = now.get(Calendar.SECOND) + ms;
        float min = now.get(Calendar.MINUTE) + sec / 60f;
        float hr = now.get(Calendar.HOUR) + min / 60f;
        float R3 = H * .46f, R1 = H * .33f, R2 = H * .1f;
        float cx = W - W * .04f - R3, cy = H / 2;

        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, H * .004f));
        p.setColor(Ui.LINE);
        c.drawCircle(cx, cy, R1, p);
        c.drawCircle(cx, cy, R3, p);
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 12; i++) {
            double a = Math.PI * 2 * i / 12;
            p.setColor(i % 3 == 0 ? Ui.FAINT : Ui.LINE);
            c.drawCircle(cx + (float) Math.sin(a) * R1, cy - (float) Math.cos(a) * R1, H * (i % 3 == 0 ? .009f : .006f), p);
        }
        // slunce
        for (int i = 3; i >= 1; i--) {
            p.setColor((0x12 * (4 - i)) << 24 | 0xF5B54A);
            c.drawCircle(cx, cy, H * .06f * (1 + i * .5f), p);
        }
        p.setColor(Ui.AMBER);
        c.drawCircle(cx, cy, H * .06f, p);
        // hour planet + minute moon
        double ah = Math.PI * 2 * hr / 12;
        float hx = cx + (float) Math.sin(ah) * R1, hy = cy - (float) Math.cos(ah) * R1;
        p.setStyle(Paint.Style.STROKE);
        p.setColor(0x336CC6C0);
        c.drawCircle(hx, hy, R2, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(Ui.TEAL);
        c.drawCircle(hx, hy, H * .045f, p);
        double am = Math.PI * 2 * min / 60;
        p.setColor(Ui.INK);
        c.drawCircle(hx + (float) Math.sin(am) * R2, hy - (float) Math.cos(am) * R2, H * .02f, p);
        // second comet with a tail
        for (int i = 14; i >= 0; i--) {
            double as = Math.PI * 2 * (sec - i * .25f) / 60;
            int alpha = (int) (0xFF * (1 - i / 15f) * (i == 0 ? 1 : .5f));
            p.setColor(alpha << 24 | 0xF5B54A);
            c.drawCircle(cx + (float) Math.sin(as) * R3, cy - (float) Math.cos(as) * R3,
                    H * (.016f - i * .0008f), p);
        }
        // text vlevo
        float x = W * .06f, colW = cx - R3 - x - W * .03f;
        String tm = time(now);
        text(c, tm, x, H * .42f, fit(tm, H * .2f, colW, Ui.display(), 0), Ui.INK, Ui.display(), Paint.Align.LEFT);
        String day = new SimpleDateFormat("EEEE", CS).format(now.getTime());
        String date = new SimpleDateFormat("MMMM d", CS).format(now.getTime());
        text(c, day, x, H * .58f, fit(day, H * .055f, colW, Ui.medium(), 0), Ui.SOFT, Ui.medium(), Paint.Align.LEFT);
        text(c, date, x, H * .66f, fit(date, H * .045f, colW, Ui.regular(), 0), Ui.DIM, Ui.regular(), Paint.Align.LEFT);
        alarm(c, x, H * .8f, Math.min(H * .042f, colW / 9f), Paint.Align.LEFT);
    }

    // ------------------------------------------------------------------ 10 bauhaus
    private int[] bauC() {
        if (ambient != 0) return new int[]{ambient, Ui.hue(ambient, 150), Ui.hue(ambient, 40), Ui.hue(ambient, -60)};
        return new int[]{Ui.AMBER, Ui.TEAL, CORAL, VIOLET};
    }

    private void bauhaus(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight();
        int hh = now.get(Calendar.HOUR_OF_DAY), mm = now.get(Calendar.MINUTE);
        String d = two(hh) + two(mm);
        float ch = H * .56f, cw = ch * .72f, gap = H * .03f, colon = H * .12f;
        float total = 4 * cw + 2 * gap + colon;
        if (total > W * .94f) {
            float k = W * .94f / total;
            ch *= k; cw *= k; gap *= k; colon *= k; total *= k;
        }
        float x = (W - total) / 2, y = H * .5f - ch / 2;
        int[] BAU_C = bauC();
        for (int i = 0; i < 4; i++) {
            int v = d.charAt(i) - '0';
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Ui.TILE);
            c.drawRect(x, y, x + cw, y + ch, p);
            shape(v, i, x, y, cw, ch);
            int col = BAU_C[(v + i + hh) % BAU_C.length];
            p.setColor(col);
            c.drawPath(path, p);
            // digits: light outside the shape, dark inside it
            p.setTypeface(Ui.medium());
            p.setTextSize(ch * .78f);
            p.setTextAlign(Paint.Align.CENTER);
            Paint.FontMetrics fm = p.getFontMetrics();
            float by = y + ch / 2 - (fm.ascent + fm.descent) / 2;
            p.setColor(Ui.INK);
            c.drawText(String.valueOf(v), x + cw / 2, by, p);
            c.save();
            c.clipPath(path);
            p.setColor(Ui.BG_STANDBY);
            c.drawText(String.valueOf(v), x + cw / 2, by, p);
            c.restore();
            x += cw + (i == 1 ? colon : gap);
            if (i == 1) {
                float s = colon * .32f, mx = x - colon / 2;
                p.setColor(Ui.INK);
                c.drawRect(mx - s / 2, y + ch * .3f - s / 2, mx + s / 2, y + ch * .3f + s / 2, p);
                p.setColor(Ui.AMBER);
                c.drawCircle(mx, y + ch * .7f, s / 2, p);
            }
        }
        // seconds as a strip of coloured segments
        int ss = now.get(Calendar.SECOND);
        float bw = total / 60f, by = y + ch + H * .05f;
        for (int i = 0; i < 60; i++) {
            p.setColor(i <= ss ? BAU_C[(i / 15) % 4] : 0x14FFFFFF);
            c.drawRect((W - total) / 2 + i * bw, by, (W - total) / 2 + (i + 1) * bw - Math.max(1f, bw * .25f),
                    by + H * .018f, p);
        }
        text(c, dateLine(now).toUpperCase(CS), W / 2, H * .1f, H * .04f, Ui.DIM, Ui.medium(), Paint.Align.CENTER);
        alarm(c, W / 2, H * .92f, H * .044f, Paint.Align.CENTER);
    }

    /** Geometric tile shape for a digit (circle, half circle, quarter circle, triangle, diamond…). */
    private void shape(int v, int pos, float x, float y, float w, float h) {
        path.reset();
        float m = Math.min(w, h);
        switch ((v + pos * 3) % 6) {
            case 0: path.addCircle(x + w / 2, y + h / 2, m * .46f, android.graphics.Path.Direction.CW); break;
            case 1:
                rf.set(x, y + h - w / 2, x + w, y + h + w / 2);
                path.addArc(rf, 180, 180);
                path.close();
                break;
            case 2:
                rf.set(x - w, y - w, x + w, y + w);
                path.moveTo(x, y);
                path.arcTo(rf, 0, 90);
                path.close();
                break;
            case 3:
                path.moveTo(x, y + h);
                path.lineTo(x + w, y + h);
                path.lineTo(x + w / 2, y + h * .3f);
                path.close();
                break;
            case 4:
                path.moveTo(x + w / 2, y + h * .12f);
                path.lineTo(x + w, y + h / 2);
                path.lineTo(x + w / 2, y + h * .88f);
                path.lineTo(x, y + h / 2);
                path.close();
                break;
            default:
                path.addRect(x, y + h * .5f, x + w, y + h, android.graphics.Path.Direction.CW);
                break;
        }
    }

    // ------------------------------------------------------------------ shared
    private void fillRect(Canvas c, float l, float t, float r, float b, int color) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawRect(l, t, r, b, p);
    }

    private static int dayHourSeed(Calendar now) {
        return now.get(Calendar.YEAR) * 10000 + now.get(Calendar.DAY_OF_YEAR) * 24 + now.get(Calendar.HOUR_OF_DAY);
    }

    // ------------------------------------------------------------------ 11 mondrian
    private void mondrian(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight(), L = H * .022f, g = L / 2;
        java.util.Random rr = new java.util.Random(dayHourSeed(now)); // the layout changes every hour
        float x1 = W * .63f, hTop = H * .2f, hBot = H * .8f;
        float a = x1 * (.25f + .5f * rr.nextFloat());
        float b = x1 * (.35f + .4f * rr.nextFloat());
        float y1 = H * (.22f + .18f * rr.nextFloat()), y2 = H * (.55f + .2f * rr.nextFloat());
        int topBlue = rr.nextInt(2), redCell = rr.nextInt(3), yellowCell = (redCell + 1 + rr.nextInt(2)) % 3;

        fillRect(c, 0, 0, W, H, Ui.BG_STANDBY);
        // top band
        fillRect(c, g, g, a - g, hTop - g, topBlue == 0 ? BLUE : Ui.TILE);
        fillRect(c, a + g, g, x1 - g, hTop - g, topBlue == 1 ? BLUE : Ui.TILE);
        // time
        fillRect(c, g, hTop + g, x1 - g, hBot - g, Ui.TILE);
        // bottom band: date and alarm
        fillRect(c, g, hBot + g, b - g, H - g, Ui.TILE);
        fillRect(c, b + g, hBot + g, x1 - g, H - g, Ui.TILE);
        // right column
        float[] ys = {0, y1, y2, H};
        float frac = (now.get(Calendar.MINUTE) + now.get(Calendar.SECOND) / 60f) / 60f;
        for (int i = 0; i < 3; i++) {
            float t = ys[i] + g, bt = ys[i + 1] - g;
            if (i == redCell) fillRect(c, x1 + g, t, W - g, bt, RED);
            else if (i == yellowCell) {
                fillRect(c, x1 + g, t, W - g, bt, Ui.TILE);
                fillRect(c, x1 + g, bt - (bt - t) * frac, W - g, bt, YELLOW); // fills up during the hour
            } else fillRect(c, x1 + g, t, W - g, bt, Ui.TILE);
        }
        String tm = time(now);
        float size = fit(tm, H * .42f, x1 * .86f, Ui.medium(), -0.02f);
        p.setTypeface(Ui.medium());
        p.setTextSize(size);
        p.setColor(Ui.INK);
        p.setTextAlign(Paint.Align.CENTER);
        p.setLetterSpacing(-0.02f);
        Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(tm, x1 / 2, (hTop + hBot) / 2 - (fm.ascent + fm.descent) / 2, p);
        p.setLetterSpacing(0);
        String date = new SimpleDateFormat("EEE d/M", CS).format(now.getTime());
        text(c, date, L * 1.6f, (hBot + H) / 2, fit(date, H * .05f, b - L * 3, Ui.medium(), 0), Ui.SOFT,
                Ui.medium(), Paint.Align.LEFT);
        alarm(c, x1 - L * 1.6f, (hBot + H) / 2, Math.min(H * .045f, (x1 - b) / 9f), Paint.Align.RIGHT);
    }

    // ------------------------------------------------------------------ 12 memphis
    private int[] memphisC() {
        if (ambient != 0) return new int[]{ambient, Ui.hue(ambient, 60), Ui.hue(ambient, -60), Ui.hue(ambient, 180),
                PINK, Ui.hue(ambient, 120)};
        return new int[]{PINK, MINT, YELLOW, LILAC, CORAL, Ui.TEAL};
    }

    private void memphis(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight();
        String tm = time(now);
        float size = fit(tm, H * .42f, W * .62f, Ui.medium(), -0.02f);
        p.setTypeface(Ui.medium());
        p.setTextSize(size);
        float tw = p.measureText(tm);
        float exL = W / 2 - tw / 2 - H * .05f, exR = W / 2 + tw / 2 + H * .05f, exT = H * .22f, exB = H * .78f;
        // every minute the shapes rearrange (also protects the screen)
        java.util.Random rr = new java.util.Random(dayHourSeed(now) * 60L + now.get(Calendar.MINUTE));
        float sw = Math.max(2f, H * .012f);
        int[] MEMPHIS_C = memphisC();
        int placed = 0;
        for (int tries = 0; tries < 200 && placed < 18; tries++) {
            float sz = H * (.07f + .07f * rr.nextFloat());
            float x = W * (.04f + .92f * rr.nextFloat()), y = H * (.06f + .88f * rr.nextFloat());
            if (x + sz > exL && x - sz < exR && y + sz > exT && y - sz < exB) continue;
            if (y < H * .14f && Math.abs(x - W / 2) < W * .25f) continue; // room for the date
            if (y > H * .86f && Math.abs(x - W / 2) < W * .25f) continue; // room for the alarm
            placed++;
            int col = MEMPHIS_C[rr.nextInt(MEMPHIS_C.length)];
            c.save();
            c.rotate(rr.nextFloat() * 360, x, y);
            p.setShader(null);
            p.setColor(col);
            p.setStrokeWidth(sw);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            switch (rr.nextInt(8)) {
                case 0: { // squiggle
                    p.setStyle(Paint.Style.STROKE);
                    path.reset();
                    for (int i = 0; i <= 24; i++) {
                        float px1 = x - sz + 2 * sz * i / 24f;
                        float py1 = y + sz * .3f * (float) Math.sin(i / 24f * Math.PI * 4);
                        if (i == 0) path.moveTo(px1, py1); else path.lineTo(px1, py1);
                    }
                    c.drawPath(path, p);
                    break;
                }
                case 1: { // cikcak
                    p.setStyle(Paint.Style.STROKE);
                    path.reset();
                    for (int i = 0; i <= 6; i++) {
                        float px1 = x - sz + 2 * sz * i / 6f, py1 = y + (i % 2 == 0 ? -1 : 1) * sz * .25f;
                        if (i == 0) path.moveTo(px1, py1); else path.lineTo(px1, py1);
                    }
                    c.drawPath(path, p);
                    break;
                }
                case 2:
                    p.setStyle(Paint.Style.FILL);
                    c.drawCircle(x, y, sz * .45f, p);
                    break;
                case 3:
                    p.setStyle(Paint.Style.STROKE);
                    c.drawCircle(x, y, sz * .5f, p);
                    break;
                case 4:
                    p.setStyle(Paint.Style.STROKE);
                    path.reset();
                    path.moveTo(x, y - sz * .55f);
                    path.lineTo(x + sz * .55f, y + sz * .4f);
                    path.lineTo(x - sz * .55f, y + sz * .4f);
                    path.close();
                    c.drawPath(path, p);
                    break;
                case 5:
                    p.setStyle(Paint.Style.FILL);
                    for (int i = 0; i < 3; i++)
                        for (int j = 0; j < 3; j++)
                            c.drawCircle(x + (i - 1) * sz * .4f, y + (j - 1) * sz * .4f, sw * .7f, p);
                    break;
                case 6:
                    p.setStyle(Paint.Style.STROKE);
                    c.drawLine(x - sz * .4f, y, x + sz * .4f, y, p);
                    c.drawLine(x, y - sz * .4f, x, y + sz * .4f, p);
                    break;
                default:
                    p.setStyle(Paint.Style.FILL);
                    rf.set(x - sz * .5f, y - sz * .5f, x + sz * .5f, y + sz * .5f);
                    c.drawArc(rf, 0, 180, true, p);
                    break;
            }
            c.restore();
        }
        p.setStrokeJoin(Paint.Join.MITER);
        float off = H * .018f;
        float base = H * .5f;
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(Ui.medium());
        p.setTextSize(size);
        p.setTextAlign(Paint.Align.CENTER);
        p.setLetterSpacing(-0.02f);
        Paint.FontMetrics fm = p.getFontMetrics();
        float by = base - (fm.ascent + fm.descent) / 2;
        p.setColor(PINK);
        c.drawText(tm, W / 2 + off, by + off, p);
        p.setColor(Ui.INK);
        c.drawText(tm, W / 2, by, p);
        p.setLetterSpacing(0);
        text(c, dateLine(now), W / 2, H * .08f, H * .042f, Ui.SOFT, Ui.medium(), Paint.Align.CENTER);
        alarm(c, W / 2, H * .92f, H * .042f, Paint.Align.CENTER);
    }

    // ------------------------------------------------------------------ 13 Swiss
    private void swiss(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight();
        int hh = now.get(Calendar.HOUR_OF_DAY), mm = now.get(Calendar.MINUTE), ss = now.get(Calendar.SECOND);
        float colX = W * .6f, rightX = W * .95f;
        // fine grid
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x10FFFFFF);
        for (int i = 1; i < 6; i++) c.drawRect(W * i / 6f, 0, W * i / 6f + 1, H, p);
        // hour: huge, bottom left
        String hs = two(hh);
        p.setTypeface(Ui.medium());
        float hSize = fit(hs, H * 1.05f, colX - W * .07f, Ui.medium(), -0.05f);
        p.setTextSize(hSize);
        p.setLetterSpacing(-0.05f);
        p.setTextAlign(Paint.Align.LEFT);
        p.setColor(Ui.INK);
        c.drawText(hs, W * .035f, H * .95f, p);
        // minutes on the right, in red
        String ms = two(mm);
        float mSize = fit(ms, H * .5f, rightX - colX, Ui.medium(), -0.05f);
        p.setTextSize(mSize);
        p.setColor(RED);
        c.drawText(ms, colX - mSize * .03f, H * .95f, p);
        p.setLetterSpacing(0);
        // seconds as a thin line under the minutes
        fillRect(c, colX, H * .965f, colX + (rightX - colX) * ss / 59f, H * .975f, RED);
        // texts in the right column
        String day = new SimpleDateFormat("EEEE", CS).format(now.getTime()).toLowerCase(CS);
        String date = new SimpleDateFormat("d/M/yyyy", CS).format(now.getTime());
        float tw = rightX - colX;
        text(c, day, colX, H * .1f, fit(day, H * .07f, tw, Ui.medium(), 0), Ui.INK, Ui.medium(), Paint.Align.LEFT);
        text(c, date, colX, H * .19f, fit(date, H * .05f, tw, Ui.regular(), 0), Ui.DIM, Ui.regular(), Paint.Align.LEFT);
        fillRect(c, colX, H * .26f, rightX, H * .268f, RED);
        if (alarmTime != null) {
            text(c, "alarm", colX, H * .33f, H * .036f, Ui.DIM, Ui.regular(), Paint.Align.LEFT);
            text(c, alarmTime, colX, H * .41f, H * .07f, Ui.INK, Ui.medium(), Paint.Align.LEFT);
            if (alarmLeft != null) {
                String l = alarmLeft.replace("· ", "");
                text(c, l, colX, H * .48f, fit(l, H * .036f, tw, Ui.regular(), 0), Ui.DIM, Ui.regular(), Paint.Align.LEFT);
            }
        }
    }

    // ------------------------------------------------------------------ 14 pop art
    private void pop(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight();
        // halftone dots
        float step = H * .045f;
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x40000000 | ((ambient != 0 ? Ui.hue(ambient, -40) : CORAL) & 0xFFFFFF));
        for (float y = step / 2; y < H; y += step) {
            boolean odd = ((int) (y / step)) % 2 == 1;
            for (float x = odd ? step : step / 2; x < W; x += step) {
                float k = (x / W + (H - y) / H) / 2f;
                float rad = step * .46f * k * k;
                if (rad > .6f) c.drawCircle(x, y, rad, p);
            }
        }
        // burst behind the time (rotated a little every minute)
        float cx = W / 2, cy = H * .52f;
        float ro = H * .44f, ri = H * .3f;
        int n = 16;
        float rot = now.get(Calendar.MINUTE) * 6f;
        path.reset();
        for (int i = 0; i < n * 2; i++) {
            double a = Math.toRadians(rot + i * 180.0 / n);
            float rad = i % 2 == 0 ? ro : ri;
            float x = cx + (float) Math.cos(a) * rad * 1.35f, y = cy + (float) Math.sin(a) * rad;
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        path.close();
        p.setColor(ambient != 0 ? ambient : RED);
        c.drawPath(path, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(H * .012f);
        p.setStrokeJoin(Paint.Join.MITER);
        p.setColor(Ui.BG_STANDBY);
        c.drawPath(path, p);
        // time: yellow with a thick outline and shadow
        String tm = time(now);
        float size = fit(tm, H * .34f, W * .62f, Ui.medium(), 0);
        p.setTypeface(Ui.medium());
        p.setTextSize(size);
        p.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = p.getFontMetrics();
        float by = cy - (fm.ascent + fm.descent) / 2;
        float off = H * .02f;
        p.setStyle(Paint.Style.FILL);
        p.setColor(Ui.BG_STANDBY);
        c.drawText(tm, cx + off, by + off, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(H * .022f);
        p.setStrokeJoin(Paint.Join.ROUND);
        c.drawText(tm, cx, by, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(ambient != 0 ? Ui.hue(ambient, 50) : YELLOW);
        c.drawText(tm, cx, by, p);
        p.setStrokeJoin(Paint.Join.MITER);
        // bublina s dnem
        String day = new SimpleDateFormat("EEEE", CS).format(now.getTime()) + "!";
        bubble(c, day, W * .05f, H * .05f, H * .055f, false);
        if (alarmTime != null) {
            String a = "alarm " + alarmTime;
            p.setTypeface(Ui.medium());
            p.setTextSize(H * .045f);
            float w = p.measureText(a) + H * .08f;
            bubble(c, a, W * .95f - w, H * .8f, H * .045f, true);
        }
    }

    /** Comic speech bubble with a tail; x,y = top-left corner. */
    private void bubble(Canvas c, String s, float x, float y, float size, boolean tailUp) {
        p.setTypeface(Ui.medium());
        p.setTextSize(size);
        float w = p.measureText(s) + size * 1.6f, h = size * 1.9f;
        rf.set(x, y, x + w, y + h);
        path.reset();
        path.addRoundRect(rf, h / 2, h / 2, android.graphics.Path.Direction.CW);
        float tx = x + w * .25f;
        if (tailUp) {
            path.moveTo(tx, y + 1);
            path.lineTo(tx - size * .3f, y - size * .7f);
            path.lineTo(tx + size * .6f, y + 1);
        } else {
            path.moveTo(tx, y + h - 1);
            path.lineTo(tx - size * .2f, y + h + size * .7f);
            path.lineTo(tx + size * .7f, y + h - 1);
        }
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(Ui.INK);
        c.drawPath(path, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(2f, size * .12f));
        p.setColor(Ui.BG_STANDBY);
        c.drawPath(path, p);
        text(c, s, x + w / 2, y + h / 2, size, Ui.BG_STANDBY, Ui.medium(), Paint.Align.CENTER);
    }

    // ------------------------------------------------------------------ 15 constructivism
    private void konstrukt(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight();
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        // red wedge top right
        path.reset();
        path.moveTo(W, 0);
        path.lineTo(W, H * .62f);
        path.lineTo(W * .58f, 0);
        path.close();
        p.setColor(RED);
        c.drawPath(path, p);
        // circle with a seconds ray
        float ccx = W * .3f, ccy = H * .46f, cr = H * .36f;
        p.setColor(Ui.TILE);
        c.drawCircle(ccx, ccy, cr, p);
        float sec = now.get(Calendar.SECOND) + now.get(Calendar.MILLISECOND) / 1000f;
        double a = Math.PI * 2 * sec / 60;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(H * .012f);
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setColor(RED);
        c.drawLine(ccx, ccy, ccx + (float) Math.sin(a) * cr, ccy - (float) Math.cos(a) * cr, p);
        // thin diagonals
        p.setStrokeWidth(Math.max(1f, H * .004f));
        p.setColor(Ui.FAINT);
        c.drawLine(W * .05f, H * .95f, W * .7f, H * .02f, p);
        c.drawLine(W * .12f, H * .98f, W * .78f, H * .05f, p);
        // time
        String tm = time(now);
        float size = fit(tm, H * .4f, W * .62f, Ui.medium(), -0.03f);
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(Ui.medium());
        p.setTextSize(size);
        p.setLetterSpacing(-0.03f);
        p.setTextAlign(Paint.Align.LEFT);
        p.setColor(Ui.INK);
        Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(tm, W * .2f, H * .5f - (fm.ascent + fm.descent) / 2, p);
        p.setLetterSpacing(0);
        // slanted band with the date
        c.save();
        c.rotate(-14f, W / 2, H * .8f);
        fillRect(c, -W * .1f, H * .74f, W * 1.1f, H * .86f, Ui.INK);
        String d = dateLine(now).toUpperCase(CS);
        text(c, d, W * .52f, H * .8f, fit(d, H * .06f, W * .8f, Ui.medium(), 0), Ui.BG_STANDBY, Ui.medium(),
                Paint.Align.CENTER);
        c.restore();
        alarm(c, W * .95f, H * .94f, H * .042f, Paint.Align.RIGHT);
    }

    // ================================================================== shared data for the newer faces
    private long dataAt;
    private org.json.JSONObject wxM, seaM;

    /** Weather and sea models from the app's cache, re-read at most every 30 s. */
    private void loadData() {
        long now = SystemClock.uptimeMillis();
        if (dataAt != 0 && now - dataAt < 30000) return;
        dataAt = now;
        try {
            wxM = new org.json.JSONObject(Prefs.get(getContext()).getString("wx_model", "{}"));
        } catch (Exception e) {
            wxM = null;
        }
        seaM = Sea.model(getContext());
        showTemp = Prefs.get(getContext()).getBoolean("standby_weather", true);
    }

    private boolean showTemp = true;

    private String tempText() {
        return showTemp && wxM != null && wxM.has("temp") ? Math.round(wxM.optDouble("temp")) + "°" : null;
    }

    /** Weather icon + temperature; size = text height. Returns false when there's no temperature. */
    private boolean tempBadge(Canvas c, float x, float cy, float size, Paint.Align align, int color) {
        loadData();
        String t = tempText();
        if (t == null) return false;
        p.setTypeface(Ui.display());
        p.setTextSize(size);
        p.setLetterSpacing(0);
        float tw = p.measureText(t), is = size * 1.05f, gap = size * .22f, total = is + gap + tw;
        float x0 = align == Paint.Align.CENTER ? x - total / 2 : align == Paint.Align.RIGHT ? x - total : x;
        Drawable d = getContext().getDrawable(Weather.icon(wxM.optInt("cat", Weather.CLOUDY), wxM.optBoolean("day", true)));
        if (d != null) {
            d = d.mutate();
            d.setTint(color);
            d.setBounds((int) x0, (int) (cy - is / 2), (int) (x0 + is), (int) (cy + is / 2));
            d.draw(c);
        }
        text(c, t, x0 + is + gap, cy, size, color, Ui.display(), Paint.Align.LEFT);
        return true;
    }

    private java.util.List<String> agendaToday = new java.util.ArrayList<>(), agendaTomorrow = new java.util.ArrayList<>();

    /** Events for the Agenda face ("9:30  Dentist"). */
    void setAgenda(java.util.List<String> today, java.util.List<String> tomorrow) {
        if (today.equals(agendaToday) && tomorrow.equals(agendaTomorrow)) return;
        agendaToday = today;
        agendaTomorrow = tomorrow;
        if (style == AGENDA) invalidate();
    }

    private static int lerpColor(int a, int b, float t) {
        return Ui.mix(a, b, Math.max(0f, Math.min(1f, t)));
    }

    /** 0 = night, 1 = full day, with dawn/dusk in between; dusk 0..1 peaks at sunrise and sunset. */
    private float[] daylight(Calendar now) {
        double[] st = sunTimes(now);
        double t = now.get(Calendar.HOUR_OF_DAY) + now.get(Calendar.MINUTE) / 60.0;
        float day = (float) Math.max(0, Math.min(1, Math.min(t - st[0] + .5, st[1] - t + .5)));
        float dusk = (float) Math.max(0, 1 - Math.min(Math.abs(t - st[0]), Math.abs(t - st[1])) / .9);
        return new float[]{day, dusk, (float) st[0], (float) st[1], (float) t};
    }

    // ------------------------------------------------------------------ 16 sea (Makarska and Biokovo)
    private static final float[] BIOKOVO = { // x, y as fractions: the ridge seen from the sea
            0f, .40f, .06f, .36f, .12f, .30f, .17f, .26f, .22f, .21f, .26f, .17f, .30f, .14f, .33f, .155f,
            .37f, .12f, .41f, .145f, .46f, .175f, .52f, .20f, .58f, .23f, .63f, .22f, .68f, .25f, .74f, .29f,
            .80f, .31f, .86f, .35f, .92f, .37f, 1f, .40f};

    private void seaFace(Canvas c, Calendar now) {
        loadData();
        float W = getWidth(), H = getHeight(), t = secs();
        float[] dl = daylight(now);
        float day = dl[0], dusk = dl[1];
        float horizon = H * .64f;
        // sky
        int skyTop = lerpColor(0xFF070B16, 0xFF3D6E9E, day), skyLow = lerpColor(0xFF121A2C, 0xFF8DB7D8, day);
        skyLow = lerpColor(skyLow, 0xFFE58A55, dusk * .85f);
        skyTop = lerpColor(skyTop, 0xFF4A3A6A, dusk * .5f);
        p.setStyle(Paint.Style.FILL);
        p.setShader(new android.graphics.LinearGradient(0, 0, 0, horizon, skyTop, skyLow, android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, horizon, p);
        p.setShader(null);
        // stars at night
        if (day < .5f) {
            java.util.Random r = new java.util.Random(7);
            for (int i = 0; i < 60; i++) {
                float a = (1 - day * 2) * (.4f + .6f * (float) Math.abs(Math.sin(t * .7 + i)));
                p.setColor(((int) (a * 200) << 24) | 0xFFFFFF);
                c.drawCircle(r.nextFloat() * W, r.nextFloat() * H * .45f, H * .003f, p);
            }
        }
        // sun or moon on an arc behind the mountain
        double rise = dl[2], set = dl[3], hrs = dl[4];
        boolean sunUp = hrs > rise - .3 && hrs < set + .3;
        double prog = sunUp ? (hrs - rise) / (set - rise) : ((hrs < rise ? hrs + 24 : hrs) - set) / (24 - (set - rise));
        float bx = W * (.08f + .84f * (float) prog), by = H * (.42f - .32f * (float) Math.sin(Math.PI * prog));
        p.setColor(sunUp ? lerpColor(0xFFFFE6A8, 0xFFFFA45C, dusk) : 0xFFE8E2CF);
        c.drawCircle(bx, by, H * (sunUp ? .05f : .035f), p);
        // Biokovo
        path.reset();
        path.moveTo(0, horizon);
        for (int i = 0; i < BIOKOVO.length; i += 2) path.lineTo(W * BIOKOVO[i], H * (BIOKOVO[i + 1] + .14f));
        path.lineTo(W, horizon);
        path.close();
        p.setColor(lerpColor(0xFF0C1018, 0xFF4F5E6E, day * .9f + dusk * .1f));
        c.drawPath(path, p);
        // town lights along the coast at night
        if (day < .6f) {
            java.util.Random r = new java.util.Random(3);
            for (int i = 0; i < 45; i++) {
                float a = 1 - day / .6f;
                p.setColor(((int) (a * 230) << 24) | 0xFFD08A);
                c.drawCircle(W * (.15f + .7f * r.nextFloat()), horizon - H * (.005f + .05f * r.nextFloat() * r.nextFloat()), H * .0035f, p);
            }
        }
        // sea: waves follow the real wave height, the speed follows the wind
        double wave = seaM != null ? seaM.optDouble("wave", .3) : .3, wind = seaM != null ? seaM.optDouble("wind", 8) : 8;
        float amp = H * (.004f + (float) Math.min(wave, 3) * .012f), sp = .6f + (float) Math.min(wind, 60) / 25f;
        int seaTop = lerpColor(0xFF0B1A2A, 0xFF2D6E92, day), seaBot = lerpColor(0xFF050C16, 0xFF15405E, day);
        seaTop = lerpColor(seaTop, 0xFF7A5A6A, dusk * .4f);
        p.setShader(new android.graphics.LinearGradient(0, horizon, 0, H, seaTop, seaBot, android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(0, horizon, W, H, p);
        p.setShader(null);
        for (int k = 0; k < 4; k++) {
            float y = horizon + (H - horizon) * (.12f + k * .26f);
            wave(y, amp * (.5f + k * .35f), (.03f - k * .005f) / (H / 480f), t * sp * (1 + k * .3f) + k * 1.7f, W, H);
            p.setColor(lerpColor(seaTop, seaBot, .25f + k * .22f) & 0x00FFFFFF | 0xB0000000);
            c.drawPath(path, p);
        }
        // sun/moon glitter on the water
        p.setColor(sunUp ? 0x55FFE0A0 : 0x33E8E2CF);
        for (int i = 0; i < 14; i++) {
            float gy = horizon + (H - horizon) * (i / 14f) + H * .01f;
            float gw = W * (.01f + .004f * i) * (1 + .5f * (float) Math.sin(t * 3 + i * 1.3f));
            c.drawRect(bx - gw, gy, bx + gw, gy + H * .004f, p);
        }
        // text
        String tm = time(now);
        float size = fit(tm, H * .30f, W * .5f, Ui.display(), -0.04f);
        p.setShadowLayer(H * .02f, 0, 0, 0x99000000);
        bigTime(c, tm, W * .5f, H * .3f, size, 0xFFF4F1EA);
        p.clearShadowLayer();
        p.setShadowLayer(H * .015f, 0, 0, 0x99000000);
        tempBadge(c, W * .05f, H * .1f, H * .09f, Paint.Align.LEFT, 0xFFF4F1EA);
        p.clearShadowLayer();
        text(c, dateLine(now), W * .05f, H * .8f, H * .045f, 0xDDF4F1EA, Ui.medium(), Paint.Align.LEFT);
        String sl = Sea.line(getContext());
        if (sl != null) text(c, sl, W * .05f, H * .89f, H * .038f, 0xAAF4F1EA, Ui.regular(), Paint.Align.LEFT);
        alarm(c, W * .95f, H * .8f, H * .045f, Paint.Align.RIGHT);
    }

    // ------------------------------------------------------------------ 17 moon
    static final double SYNODIC = 29.530588853;
    private static final long NEW_MOON_REF = 947182440000L; // 6 Jan 2000 18:14 UTC

    static double moonAge(long ms) {
        double a = ((ms - NEW_MOON_REF) / 86400000.0) % SYNODIC;
        return a < 0 ? a + SYNODIC : a;
    }

    static String moonName(double age) {
        String[] n = {"New moon", "Waxing crescent", "First quarter", "Waxing gibbous", "Full moon",
                "Waning gibbous", "Last quarter", "Waning crescent"};
        return n[(int) Math.floor((age / SYNODIC * 8 + .5)) % 8];
    }

    private void moon(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight(), t = secs();
        java.util.Random r = new java.util.Random(11);
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 70; i++) {
            float a = .25f + .5f * (float) Math.abs(Math.sin(t * .5 + i * 1.7));
            p.setColor(((int) (a * 255) << 24) | 0xFFFFFF);
            c.drawCircle(r.nextFloat() * W, r.nextFloat() * H, H * (.002f + .002f * r.nextFloat()), p);
        }
        double age = moonAge(System.currentTimeMillis()), f = age / SYNODIC;
        float cx = W * .29f, cy = H * .5f, R = H * .31f;
        // glow
        p.setShader(new android.graphics.RadialGradient(cx, cy, R * 1.6f, 0x33E8E2CF, 0x00E8E2CF, android.graphics.Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, R * 1.6f, p);
        p.setShader(null);
        p.setColor(0xFF1A1D24);
        c.drawCircle(cx, cy, R, p);
        // lit part: a half disc on the lit side plus an ellipse that adds (gibbous) or removes (crescent)
        boolean waxing = f < .5;
        double k = Math.cos(2 * Math.PI * f); // 1 new, -1 full
        float ex = (float) Math.abs(k) * R;
        c.save();
        path.reset();
        path.addCircle(cx, cy, R, android.graphics.Path.Direction.CW);
        c.clipPath(path);
        p.setColor(0xFFE9E3D0);
        rf.set(cx - R, cy - R, cx + R, cy + R);
        c.drawArc(rf, waxing ? -90 : 90, 180, true, p);
        rf.set(cx - ex, cy - R, cx + ex, cy + R);
        p.setColor(k > 0 ? 0xFF1A1D24 : 0xFFE9E3D0);
        c.drawOval(rf, p);
        // maria (darker patches), only where lit
        p.setColor(0x22000000);
        float[][] mare = {{-.3f, -.25f, .22f}, {.15f, -.35f, .16f}, {.25f, .05f, .2f}, {-.1f, .3f, .14f}, {-.4f, .15f, .1f}};
        for (float[] m : mare) c.drawCircle(cx + m[0] * R, cy + m[1] * R, m[2] * R, p);
        c.restore();
        // text
        float tx = W * .69f;
        String tm = time(now);
        tempBadge(c, tx, H * .11f, H * .085f, Paint.Align.CENTER, Ui.SOFT);
        bigTime(c, tm, tx, H * .33f, fit(tm, H * .24f, W * .5f, Ui.display(), -0.04f), Ui.INK);
        text(c, dateLine(now), tx, H * .5f, H * .045f, Ui.DIM, Ui.regular(), Paint.Align.CENTER);
        int pct = (int) Math.round((1 - k) / 2 * 100);
        text(c, moonName(age) + " · " + pct + " %", tx, H * .62f, H * .048f, 0xFFE9E3D0, Ui.medium(), Paint.Align.CENTER);
        double toFull = (SYNODIC / 2 - age + SYNODIC) % SYNODIC, toNew = SYNODIC - age;
        String next = toFull < toNew
                ? (toFull < 1 ? "Full moon tonight" : "Full moon in " + Math.round(toFull) + (Math.round(toFull) == 1 ? " day" : " days"))
                : (toNew < 1 ? "New moon today" : "New moon in " + Math.round(toNew) + (Math.round(toNew) == 1 ? " day" : " days"));
        text(c, next, tx, H * .71f, H * .04f, Ui.DIM, Ui.regular(), Paint.Align.CENTER);
        alarm(c, tx, H * .86f, H * .045f, Paint.Align.CENTER);
    }

    // ------------------------------------------------------------------ 18 live weather
    private void weatherFace(Canvas c, Calendar now) {
        loadData();
        float W = getWidth(), H = getHeight(), t = secs();
        int cat = wxM != null ? wxM.optInt("cat", Weather.CLOUDY) : Weather.CLOUDY;
        float[] dl = daylight(now);
        float day = dl[0];
        boolean wet = cat >= Weather.DRIZZLE && cat != Weather.SNOW;
        int top = lerpColor(0xFF070B14, wet || cat >= Weather.CLOUDY ? 0xFF3E4A58 : 0xFF2F6FA8, day);
        int bot = lerpColor(0xFF141A26, wet || cat >= Weather.CLOUDY ? 0xFF6B7684 : 0xFF86B8DE, day);
        bot = lerpColor(bot, 0xFFD9895A, dl[1] * (cat <= Weather.PARTLY ? .6f : .25f));
        p.setStyle(Paint.Style.FILL);
        p.setShader(new android.graphics.LinearGradient(0, 0, 0, H, top, bot, android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);
        float sx = W * .8f, sy = H * .22f;
        if (cat <= Weather.PARTLY) {
            if (day > .3f) { // sun with turning rays
                p.setColor(0x55FFD27A);
                c.save();
                c.rotate(t * 6, sx, sy);
                for (int i = 0; i < 12; i++) {
                    c.rotate(30, sx, sy);
                    c.drawRect(sx - H * .006f, sy - H * .2f, sx + H * .006f, sy - H * .12f, p);
                }
                c.restore();
                p.setColor(0xFFFFD27A);
                c.drawCircle(sx, sy, H * .09f, p);
            } else {
                java.util.Random r = new java.util.Random(5);
                for (int i = 0; i < 50; i++) {
                    p.setColor(((int) ((.3f + .5f * Math.abs(Math.sin(t + i))) * 255) << 24) | 0xFFFFFF);
                    c.drawCircle(r.nextFloat() * W, r.nextFloat() * H * .6f, H * .003f, p);
                }
                p.setColor(0xFFE9E3D0);
                c.drawCircle(sx, sy, H * .07f, p);
                p.setColor(top);
                c.drawCircle(sx + H * .035f, sy - H * .015f, H * .065f, p);
            }
        }
        if (cat >= Weather.PARTLY && cat != Weather.FOG) { // drifting clouds
            int n = cat == Weather.PARTLY ? 3 : 6;
            int cc = lerpColor(0xFF2A303A, cat >= Weather.OVERCAST ? 0xFFB8C0CA : 0xFFE8ECF0, day);
            for (int i = 0; i < n; i++) {
                float w = W * (.22f + .08f * (i % 3));
                float x = ((t * W * (.006f + .003f * (i % 2)) + i * W * .37f) % (W + w * 2)) - w;
                float y = H * (.12f + .09f * (i % 3));
                p.setColor(cc & 0x00FFFFFF | ((cat >= Weather.OVERCAST ? 0xE0 : 0xC0) << 24));
                c.drawCircle(x, y, w * .22f, p);
                c.drawCircle(x + w * .25f, y - w * .1f, w * .28f, p);
                c.drawCircle(x + w * .55f, y, w * .22f, p);
                rf.set(x, y, x + w * .55f, y + w * .2f);
                c.drawRect(rf, p);
            }
        }
        if (cat == Weather.FOG) {
            for (int i = 0; i < 6; i++) {
                float y = H * (.2f + i * .13f), x = (float) Math.sin(t * .2 + i) * W * .1f;
                p.setColor(0x30E8ECF0);
                rf.set(x - W * .1f, y, x + W * 1.1f, y + H * .07f);
                c.drawRoundRect(rf, H * .035f, H * .035f, p);
            }
        }
        if (wet || cat == Weather.SNOW) { // rain or snow
            boolean snow = cat == Weather.SNOW || cat == Weather.SLEET;
            int n = cat == Weather.DRIZZLE ? 40 : cat == Weather.HEAVY_RAIN || cat == Weather.STORM ? 130 : 80;
            java.util.Random r = new java.util.Random(9);
            p.setStrokeWidth(H * .004f);
            for (int i = 0; i < n; i++) {
                float x0 = r.nextFloat() * W, sp = H * (snow ? .06f + .04f * r.nextFloat() : .9f + .5f * r.nextFloat());
                float y = (r.nextFloat() * H + t * sp) % (H * 1.1f) - H * .05f;
                if (snow) {
                    p.setColor(0xCCFFFFFF);
                    c.drawCircle(x0 + (float) Math.sin(t + i) * H * .02f, y, H * .006f, p);
                } else {
                    p.setColor(0x88C8DCEC);
                    c.drawLine(x0 - y * .08f, y, x0 - y * .08f - H * .012f, y + H * .045f, p);
                }
            }
        }
        if (cat == Weather.STORM && (t % 7f) < .15f) { // lightning flash
            p.setColor(0x66FFFFFF);
            c.drawRect(0, 0, W, H, p);
        }
        // bura: leaves flying from the north-east
        if (seaM != null && "Bura".equals(seaM.optString("name")) && seaM.optDouble("wind") >= 20) {
            java.util.Random r = new java.util.Random(4);
            int n = (int) Math.min(18, seaM.optDouble("wind") / 3);
            for (int i = 0; i < n; i++) {
                float sp = W * (.25f + .2f * r.nextFloat());
                float x = W - ((t * sp + r.nextFloat() * W * 2) % (W * 1.3f));
                float y = (r.nextFloat() * H + (W - x) * .35f) % H;
                c.save();
                c.rotate(t * 200 + i * 40, x, y);
                p.setColor(i % 2 == 0 ? 0xCCB8862E : 0xCC7A9A3A);
                rf.set(x - H * .018f, y - H * .008f, x + H * .018f, y + H * .008f);
                c.drawOval(rf, p);
                c.restore();
            }
        }
        // text
        p.setShadowLayer(H * .015f, 0, 0, 0x88000000);
        String tx = tempText();
        if (tx != null) bigTime(c, tx, W * .27f, H * .48f, H * .34f, 0xFFF4F1EA);
        String desc = wxM != null ? wxM.optString("desc") : "";
        if (wxM != null && wxM.has("hi"))
            desc += "  ·  " + Math.round(wxM.optDouble("lo")) + "° / " + Math.round(wxM.optDouble("hi")) + "°";
        text(c, desc, W * .27f, H * .72f, H * .045f, 0xEEF4F1EA, Ui.medium(), Paint.Align.CENTER);
        String tm = time(now);
        bigTime(c, tm, W * .72f, H * .58f, fit(tm, H * .26f, W * .42f, Ui.display(), -0.04f), 0xFFF4F1EA);
        text(c, dateLine(now), W * .72f, H * .76f, H * .04f, 0xCCF4F1EA, Ui.regular(), Paint.Align.CENTER);
        p.clearShadowLayer();
        alarm(c, W / 2, H * .91f, H * .045f, Paint.Align.CENTER);
    }

    // ------------------------------------------------------------------ 19 nixie tubes
    private void nixie(Canvas c, Calendar now) {
        float W = getWidth(), H = getHeight(), t = secs();
        String d = two(now.get(Calendar.HOUR_OF_DAY)) + two(now.get(Calendar.MINUTE));
        float tw = W * .17f, th = H * .56f, gap = W * .025f, colon = W * .06f;
        float total = 4 * tw + 2 * gap + colon, x = (W - total) / 2, y = H * .19f;
        th = H * .54f;
        tempBadge(c, W / 2, H * .09f, H * .08f, Paint.Align.CENTER, 0xFFFF9A50);
        float flicker = .93f + .07f * (float) Math.sin(t * 37) * (float) Math.sin(t * 13);
        for (int i = 0; i < 4; i++) {
            // glass tube
            rf.set(x, y, x + tw, y + th);
            p.setShader(new android.graphics.LinearGradient(x, 0, x + tw, 0,
                    new int[]{0xFF15110E, 0xFF231B15, 0xFF15110E}, null, android.graphics.Shader.TileMode.CLAMP));
            p.setStyle(Paint.Style.FILL);
            c.drawRoundRect(rf, tw * .45f, tw * .45f, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(H * .004f);
            p.setColor(0xFF3A3028);
            c.drawRoundRect(rf, tw * .45f, tw * .45f, p);
            // mesh
            p.setStrokeWidth(1);
            p.setColor(0x1AFFB070);
            for (float gx = x + tw * .12f; gx < x + tw * .9f; gx += tw * .08f) c.drawLine(gx, y + th * .1f, gx, y + th * .9f, p);
            for (float gy = y + th * .1f; gy < y + th * .9f; gy += tw * .08f) c.drawLine(x + tw * .1f, gy, x + tw * .9f, gy, p);
            p.setStyle(Paint.Style.FILL);
            // ghosts of the unlit cathodes
            float cx = x + tw / 2, cy = y + th / 2, ts = th * .72f;
            for (String g : new String[]{"8", "0", "3"}) text(c, g, cx, cy, ts, 0x14FF9A3C, Ui.regular(), Paint.Align.CENTER);
            // the lit digit with its glow
            String dg = String.valueOf(d.charAt(i));
            int glow = (int) (0xFF * flicker);
            p.setShadowLayer(H * .05f, 0, 0, (glow << 24) | 0xFF6A10);
            text(c, dg, cx, cy, ts, 0xFFFF8A2A, Ui.regular(), Paint.Align.CENTER);
            p.setShadowLayer(H * .015f, 0, 0, 0xFFFFB060);
            text(c, dg, cx, cy, ts, 0xFFFFC27A, Ui.regular(), Paint.Align.CENTER);
            p.clearShadowLayer();
            x += tw + (i == 1 ? colon : i == 3 ? 0 : gap);
            if (i == 1) { // neon dots, blinking each second
                boolean on = now.get(Calendar.SECOND) % 2 == 0;
                p.setColor(on ? 0xFFFF8A2A : 0x33FF8A2A);
                if (on) p.setShadowLayer(H * .02f, 0, 0, 0xFFFF6A10);
                c.drawCircle(x - colon / 2, y + th * .38f, H * .014f, p);
                c.drawCircle(x - colon / 2, y + th * .62f, H * .014f, p);
                p.clearShadowLayer();
            }
        }
        text(c, dateLine(now), W / 2, H * .82f, H * .045f, 0xAAFF9A50, Ui.regular(), Paint.Align.CENTER);
        alarm(c, W / 2, H * .92f, H * .042f, Paint.Align.CENTER);
    }

    // ------------------------------------------------------------------ 20 typewriter
    private int typedMinute = -1;
    private long typedStart;
    private static final long TYPE_MS = 85;

    private void typewriter(Canvas c, Calendar now) {
        loadData();
        float W = getWidth(), H = getHeight();
        int minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        if (minute != typedMinute) {
            typedMinute = minute;
            typedStart = SystemClock.uptimeMillis();
        }
        // paper
        p.setShader(new android.graphics.LinearGradient(0, 0, 0, H, 0xFFEAE2CE, 0xFFD9CFB6, android.graphics.Shader.TileMode.CLAMP));
        p.setStyle(Paint.Style.FILL);
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);
        p.setColor(0x14806040);
        java.util.Random fib = new java.util.Random(2);
        for (int i = 0; i < 120; i++) {
            float fx = fib.nextFloat() * W, fy = fib.nextFloat() * H;
            c.drawRect(fx, fy, fx + H * .004f, fy + H * .004f, p);
        }
        p.setColor(0x10804020);
        c.drawLine(W * .08f, 0, W * .08f, H, p);

        String tx = tempText();
        String[] lines = {
                "It's " + time(now) + ".",
                new SimpleDateFormat("EEEE, d MMMM yyyy", CS).format(now.getTime()),
                (tx != null && wxM != null ? tx + ", " + wxM.optString("desc") + " in " + wxM.optString("place") + "." : ""),
                alarmTime != null ? "Alarm at " + alarmTime + (alarmLeft != null ? " (" + alarmLeft + ")" : "") + "." : ""};
        float[] sizes = {H * .15f, H * .055f, H * .05f, H * .05f};
        float[] ys = {H * .3f, H * .5f, H * .62f, H * .74f};
        android.graphics.Typeface mono = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        int typed = (int) ((SystemClock.uptimeMillis() - typedStart) / TYPE_MS);
        if (frameMs != 50) typed = 9999; // previews: already typed
        int done = 0;
        float caretX = W * .12f, caretY = ys[0];
        float caretS = sizes[0];
        for (int li = 0; li < lines.length; li++) {
            String s = lines[li];
            if (s.length() == 0) continue;
            p.setTypeface(mono);
            p.setTextSize(sizes[li]);
            float cw = p.measureText("M");
            if (W * .12f + cw * s.length() > W * .94f) {
                sizes[li] *= (W * .82f) / (cw * s.length());
                p.setTextSize(sizes[li]);
                cw = p.measureText("M");
            }
            float x = W * .12f;
            for (int k = 0; k < s.length() && done < typed; k++, done++) {
                java.util.Random jr = new java.util.Random(li * 131 + k * 7 + typedMinute);
                int ink = 0xFF000000 | Ui.mix(0x2A2622, 0x5A524A, jr.nextFloat() * .6f);
                text(c, String.valueOf(s.charAt(k)), x + cw / 2, ys[li] + (jr.nextFloat() - .5f) * sizes[li] * .05f,
                        sizes[li], ink, mono, Paint.Align.CENTER);
                x += cw;
                caretX = x;
                caretY = ys[li];
                caretS = sizes[li];
            }
            if (done >= typed) break;
        }
        int total = 0;
        for (String s : lines) total += s.length();
        if (done < total && typed < total) postInvalidateDelayed(TYPE_MS);
        // caret
        if ((SystemClock.uptimeMillis() / 500) % 2 == 0 || typed < total) {
            p.setColor(0xCC2A2622);
            c.drawRect(caretX + caretS * .05f, caretY - caretS * .4f, caretX + caretS * .12f, caretY + caretS * .4f, p);
        }
    }

    // ------------------------------------------------------------------ 21 agenda (readable across the room)
    private void agenda(Canvas c, Calendar now) {
        loadData();
        float W = getWidth(), H = getHeight();
        String tm = time(now);
        bigTime(c, tm, W * .2f, H * .17f, fit(tm, H * .24f, W * .36f, Ui.display(), -0.04f), Ui.INK);
        String tx = tempText();
        text(c, dateLine(now), W * .43f, H * .12f, H * .05f, Ui.DIM, Ui.medium(), Paint.Align.LEFT);
        String sub = (tx != null && wxM != null ? wxM.optString("desc") : "");
        text(c, sub, W * .43f, H * .22f, H * .045f, Ui.DIM, Ui.regular(), Paint.Align.LEFT);
        tempBadge(c, W * .95f, H * .17f, H * .09f, Paint.Align.RIGHT, Ui.SOFT);
        p.setColor(Ui.LINE);
        c.drawRect(W * .05f, H * .32f, W * .95f, H * .32f + Math.max(1, H * .003f), p);
        column(c, "TODAY", agendaToday, W * .05f, W * .44f, H, true);
        column(c, "TOMORROW", agendaTomorrow, W * .53f, W * .42f, H, false);
        alarm(c, W * .95f, H * .93f, H * .042f, Paint.Align.RIGHT);
    }

    private void column(Canvas c, String title, java.util.List<String> items, float x, float w, float H, boolean today) {
        text(c, title, x, H * .40f, H * .04f, today ? Ui.AMBER : Ui.TEAL, Ui.medium(), Paint.Align.LEFT);
        if (items.isEmpty()) {
            text(c, "Nothing planned", x, H * .5f, H * .055f, Ui.FAINT, Ui.regular(), Paint.Align.LEFT);
            return;
        }
        float y = H * .5f;
        for (int i = 0; i < items.size() && i < 4; i++) {
            String s = items.get(i);
            if (i == 3 && items.size() > 4) s = "+ " + (items.size() - 3) + " more";
            float size = fit(s, H * .058f, w, Ui.regular(), 0);
            text(c, s, x, y, size, i == 0 && today ? Ui.INK : Ui.SOFT, Ui.regular(), Paint.Align.LEFT);
            y += H * .1f;
        }
    }
}
