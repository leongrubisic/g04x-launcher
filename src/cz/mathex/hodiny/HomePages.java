package cz.mathex.hodiny;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Extra home screen pages: calendar agenda and a 3-day forecast. */
final class HomePages {
    static final long CAL_EVERY = 30 * 60 * 1000L;
    private static final int DAYS = 14;

    private final MainActivity a;
    private final Handler h = new Handler(Looper.getMainLooper());
    private LinearLayout calList, wDays;
    private TextView calSub, wTitle, wSun;
    private boolean calLoading;
    private List<CalendarFeed.Event> events = new ArrayList<>();

    HomePages(MainActivity a) {
        this.a = a;
    }

    private int px(float f) {
        return Ui.px(a, f);
    }

    private SharedPreferences sp() {
        return Prefs.get(a);
    }

    private LinearLayout page(String title, TextView[] subOut) {
        LinearLayout p = Ui.box(a, true);
        p.setPadding(px(.0625f), px(.054f), px(.0625f), px(.07f));
        LinearLayout head = Ui.box(a, false);
        head.setGravity(Gravity.BOTTOM);
        TextView t = Ui.text(a, title, .085f, Ui.INK);
        t.setTypeface(Ui.medium());
        head.addView(t);
        TextView sub = Ui.text(a, "", .04f, Ui.DIM);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sl = Ui.lp(0, -2, 1f);
        sl.leftMargin = px(.03f);
        sl.bottomMargin = px(.012f);
        head.addView(sub, sl);
        p.addView(head);
        subOut[0] = sub;
        return p;
    }

    // ================================================================== calendar
    View calendarPage() {
        TextView[] sub = new TextView[1];
        LinearLayout p = page("Calendar", sub);
        calSub = sub[0];
        ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        calList = Ui.box(a, true);
        sv.addView(calList);
        p.addView(sv, Ui.top(a, .03f));
        ((LinearLayout.LayoutParams) sv.getLayoutParams()).height = 0;
        ((LinearLayout.LayoutParams) sv.getLayoutParams()).weight = 1;
        restoreCalendar();
        return p;
    }

    private String url() {
        String u = sp().getString("cal_url", "").trim();
        if (u.startsWith("webcal://")) u = "https://" + u.substring(9);
        return u;
    }

    void maybeLoadCalendar() {
        if (System.currentTimeMillis() - sp().getLong("cal_ts", 0) > CAL_EVERY) loadCalendar();
    }

    void loadCalendar() {
        final String u = url();
        if (u.length() == 0) {
            events = new ArrayList<>();
            renderCalendar(null);
            return;
        }
        if (calLoading) return;
        calLoading = true;
        new Thread(new Runnable() {
            public void run() {
                String err = null;
                JSONArray arr = new JSONArray();
                try {
                    String ics = Prefs.http(u);
                    if (!ics.contains("BEGIN:VCALENDAR")) throw new Exception("not an iCal file");
                    long from = startOfToday();
                    for (CalendarFeed.Event e : CalendarFeed.parse(ics, from, from + DAYS * 86400000L)) {
                        if (arr.length() >= 60) break;
                        arr.put(new JSONObject().put("s", e.start).put("e", e.end).put("a", e.allDay)
                                .put("t", e.title).put("l", e.location));
                    }
                } catch (Exception ex) {
                    err = "Couldn't load the calendar (" + ex.getMessage() + ")";
                }
                final String error = err;
                final String cache = arr.toString();
                h.post(new Runnable() {
                    public void run() {
                        calLoading = false;
                        if (error == null) {
                            sp().edit().putString("cal_cache", cache).putLong("cal_ts", System.currentTimeMillis()).apply();
                            restoreCalendar();
                        } else {
                            sp().edit().putLong("cal_ts", System.currentTimeMillis() - CAL_EVERY + 5 * 60 * 1000L).apply();
                            if (events.isEmpty()) renderCalendar(error);
                        }
                        a.calendarChanged();
                    }
                });
            }
        }).start();
    }

    private static long startOfToday() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private void restoreCalendar() {
        events = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sp().getString("cal_cache", "[]"));
            long now = System.currentTimeMillis();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                CalendarFeed.Event e = new CalendarFeed.Event();
                e.start = o.getLong("s");
                e.end = o.getLong("e");
                e.allDay = o.getBoolean("a");
                e.title = o.optString("t");
                e.location = o.optString("l");
                if (e.end > now) events.add(e);
            }
        } catch (Exception ignored) {
        }
        renderCalendar(null);
    }

    /** Re-filter past events (called every minute). */
    void tickCalendar() {
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (int i = events.size() - 1; i >= 0; i--) {
            if (events.get(i).end <= now) {
                events.remove(i);
                changed = true;
            }
        }
        if (changed) renderCalendar(null);
    }

    private void renderCalendar(String error) {
        if (calList == null) return;
        calList.removeAllViews();
        calSub.setText(new SimpleDateFormat("EEEE, MMMM d", Locale.ENGLISH).format(new Date()));
        if (url().length() == 0) {
            message("No calendar connected.\nPaste your calendar's secret iCal link in the web panel"
                    + (RemoteServer.address(a) != null ? " (" + RemoteServer.address(a) + ")" : "")
                    + " or Settings → Calendar.");
            return;
        }
        if (error != null) {
            message(error);
            return;
        }
        if (events.isEmpty()) {
            message(calLoading ? "Loading…" : "Nothing in the next " + DAYS + " days.");
            return;
        }
        SimpleDateFormat dayFmt = new SimpleDateFormat("EEEE, MMMM d", Locale.ENGLISH);
        SimpleDateFormat hm = new SimpleDateFormat("H:mm", Locale.ENGLISH);
        Calendar today = Calendar.getInstance();
        String lastDay = null;
        int shown = 0;
        for (CalendarFeed.Event e : events) {
            if (shown >= 30) break;
            long dayStart = Math.max(e.start, startOfToday());
            String day = dayLabel(dayStart, today, dayFmt);
            if (!day.equals(lastDay)) {
                TextView d = Ui.text(a, day.toUpperCase(Locale.ENGLISH), .032f, day.equals("TODAY") || day.equals("Today") ? Ui.AMBER : Ui.DIM);
                d.setTypeface(Ui.medium());
                d.setLetterSpacing(.06f);
                calList.addView(d, Ui.top(a, lastDay == null ? 0 : .035f));
                lastDay = day;
            }
            LinearLayout row = Ui.box(a, false);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Ui.round(Ui.TILE, px(.035f)));
            row.setPadding(px(.035f), px(.022f), px(.035f), px(.022f));
            TextView time = Ui.text(a, e.allDay ? "all day" : hm.format(new Date(e.start)), .04f, e.allDay ? Ui.TEAL : Ui.AMBER);
            time.setTypeface(Ui.medium());
            row.addView(time, new LinearLayout.LayoutParams(px(.17f), -2));
            LinearLayout txt = Ui.box(a, true);
            TextView title = Ui.text(a, e.title, .045f, Ui.INK);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            txt.addView(title);
            String meta = e.allDay ? "" : hm.format(new Date(e.start)) + " – " + hm.format(new Date(e.end));
            if (e.location.length() > 0) meta += (meta.length() > 0 ? "  ·  " : "") + e.location;
            if (meta.length() > 0) {
                TextView m = Ui.text(a, meta, .032f, Ui.DIM);
                m.setSingleLine(true);
                m.setEllipsize(TextUtils.TruncateAt.END);
                txt.addView(m, Ui.top(a, .004f));
            }
            row.addView(txt, Ui.lp(0, -2, 1f));
            calList.addView(row, Ui.top(a, .012f));
            shown++;
        }
    }

    private static String dayLabel(long t, Calendar today, SimpleDateFormat fmt) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        Calendar tm = (Calendar) today.clone();
        tm.add(Calendar.DAY_OF_YEAR, 1);
        if (CalendarFeed.sameDay(t, today.getTimeInMillis())) return "Today";
        if (CalendarFeed.sameDay(t, tm.getTimeInMillis())) return "Tomorrow";
        return fmt.format(c.getTime());
    }

    private void message(String s) {
        TextView t = Ui.text(a, s, .042f, Ui.DIM);
        calList.addView(t, Ui.top(a, .02f));
    }

    /** "14:00 Dentist" for the next timed event later today, or null. */
    String nextToday() {
        long now = System.currentTimeMillis();
        for (CalendarFeed.Event e : events) {
            if (e.allDay || e.start < now) continue;
            if (!CalendarFeed.sameDay(e.start, now)) return null;
            return new SimpleDateFormat("H:mm", Locale.ENGLISH).format(new Date(e.start)) + " " + e.title;
        }
        return null;
    }

    // ================================================================== weather
    View weatherPage() {
        TextView[] sub = new TextView[1];
        LinearLayout p = page("Weather", sub);
        wTitle = sub[0];
        wDays = Ui.box(a, false);
        p.addView(wDays, Ui.top(a, .035f));
        ((LinearLayout.LayoutParams) wDays.getLayoutParams()).height = 0;
        ((LinearLayout.LayoutParams) wDays.getLayoutParams()).weight = 1;
        wSun = Ui.text(a, "", .036f, Ui.DIM);
        wSun.setGravity(Gravity.CENTER_HORIZONTAL);
        p.addView(wSun, Ui.top(a, .025f));
        TextView loading = Ui.text(a, "loading weather…", .042f, Ui.DIM);
        wDays.addView(loading);
        return p;
    }

    void showWeather(JSONObject o) {
        if (wDays == null) return;
        try {
            wTitle.setText(Prefs.weatherName(a));
            JSONArray days = o.getJSONArray("weather");
            wDays.removeAllViews();
            SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            SimpleDateFormat out = new SimpleDateFormat("EEEE", Locale.ENGLISH);
            for (int i = 0; i < days.length() && i < 3; i++) {
                JSONObject d = days.getJSONObject(i);
                JSONArray hourly = d.getJSONArray("hourly");
                JSONObject noon = hourly.getJSONObject(Math.min(4, hourly.length() - 1));
                int rain = 0;
                for (int k = 0; k < hourly.length(); k++) rain = Math.max(rain, hourly.getJSONObject(k).optInt("chanceofrain"));
                String name = i == 0 ? "Today" : i == 1 ? "Tomorrow" : out.format(in.parse(d.getString("date")));

                LinearLayout col = Ui.box(a, true);
                col.setGravity(Gravity.CENTER_HORIZONTAL);
                col.setBackground(Ui.round(Ui.TILE, px(.05f)));
                col.setPadding(px(.02f), px(.035f), px(.02f), px(.03f));
                TextView n = Ui.text(a, name, .042f, i == 0 ? Ui.AMBER : Ui.SOFT);
                n.setTypeface(Ui.medium());
                col.addView(n);
                ImageView ic = Ui.icon(a, MainActivity.weatherIcon(noon.optInt("weatherCode"), true), Ui.SOFT, .13f);
                col.addView(ic, Ui.top(a, .025f));
                TextView t = Ui.text(a, d.optString("maxtempC") + "°", .1f, Ui.INK);
                t.setTypeface(Ui.display());
                col.addView(t, Ui.top(a, .015f));
                col.addView(Ui.text(a, "low " + d.optString("mintempC") + "°", .036f, Ui.DIM));
                String desc = "";
                try {
                    desc = noon.getJSONArray("weatherDesc").getJSONObject(0).getString("value").trim();
                } catch (Exception ignored) {
                }
                TextView ds = Ui.text(a, desc.toLowerCase(Locale.ENGLISH), .033f, Ui.SOFT);
                ds.setGravity(Gravity.CENTER_HORIZONTAL);
                ds.setMaxLines(2);
                ds.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(ds, Ui.top(a, .015f));
                if (rain >= 20) col.addView(Ui.text(a, "rain " + rain + " %", .033f, Ui.TEAL), Ui.top(a, .008f));
                LinearLayout.LayoutParams cl = Ui.lp(0, -1, 1f);
                if (i > 0) cl.leftMargin = px(.02f);
                wDays.addView(col, cl);
            }
            JSONObject astro = days.getJSONObject(0).getJSONArray("astronomy").getJSONObject(0);
            wSun.setText("sunrise " + to24(astro.optString("sunrise")) + "   ·   sunset " + to24(astro.optString("sunset")));
        } catch (Exception ignored) {
        }
    }

    /** "06:58 AM" → "6:58". */
    static String to24(String s) {
        try {
            Date d = new SimpleDateFormat("hh:mm a", Locale.ENGLISH).parse(s.trim());
            return new SimpleDateFormat("H:mm", Locale.ENGLISH).format(d);
        } catch (Exception e) {
            return s;
        }
    }
}
