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
        LinearLayout.LayoutParams svl = new LinearLayout.LayoutParams(-1, 0, 1f);
        svl.topMargin = px(.03f);
        p.addView(sv, svl);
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
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
            rl.topMargin = px(.012f);
            calList.addView(row, rl);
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

    // ================================================================== weather (7 days, Open-Meteo)
    private static final long WEEK_EVERY = 60 * 60 * 1000L;
    private boolean weekLoading;

    View weatherPage() {
        TextView[] sub = new TextView[1];
        LinearLayout p = page("Weather", sub);
        wTitle = sub[0];
        wDays = Ui.box(a, false);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, 0, 1f);
        dl.topMargin = px(.035f);
        p.addView(wDays, dl);
        wSun = Ui.text(a, "", .036f, Ui.DIM);
        wSun.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.topMargin = px(.025f);
        p.addView(wSun, sl);
        wDays.addView(Ui.text(a, "loading weather…", .042f, Ui.DIM));
        try {
            String cached = sp().getString("om_cache", null);
            if (cached != null) renderWeek(new JSONObject(cached));
        } catch (Exception ignored) {
        }
        return p;
    }

    /** Called after the home weather (wttr.in) loads; that also fixes the location used here. */
    void showWeather(JSONObject wttr) {
        if (wTitle != null) wTitle.setText(Prefs.weatherName(a));
        if (System.currentTimeMillis() - sp().getLong("om_ts", 0) > WEEK_EVERY
                || !Prefs.weatherQuery(a).equals(sp().getString("om_q", ""))) loadWeek();
    }

    private void loadWeek() {
        if (weekLoading) return;
        weekLoading = true;
        final double lat = StandbyFace.lat(), lon = StandbyFace.lon();
        final String q = Prefs.weatherQuery(a);
        new Thread(new Runnable() {
            public void run() {
                String js = null;
                try {
                    js = Prefs.http(String.format(Locale.US, "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                            + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset"
                            + "&timezone=auto&forecast_days=7", lat, lon));
                    new JSONObject(js).getJSONObject("daily");
                } catch (Exception e) {
                    js = null;
                }
                final String res = js;
                h.post(new Runnable() {
                    public void run() {
                        weekLoading = false;
                        if (res == null) return;
                        sp().edit().putString("om_cache", res).putLong("om_ts", System.currentTimeMillis()).putString("om_q", q).apply();
                        try {
                            renderWeek(new JSONObject(res));
                        } catch (Exception ignored) {
                        }
                    }
                });
            }
        }).start();
    }

    private void renderWeek(JSONObject o) throws Exception {
        if (wDays == null) return;
        wTitle.setText(Prefs.weatherName(a));
        JSONObject d = o.getJSONObject("daily");
        JSONArray time = d.getJSONArray("time"), code = d.getJSONArray("weather_code"),
                max = d.getJSONArray("temperature_2m_max"), min = d.getJSONArray("temperature_2m_min"),
                rain = d.optJSONArray("precipitation_probability_max");
        wDays.removeAllViews();
        SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        SimpleDateFormat dn = new SimpleDateFormat("EEE", Locale.ENGLISH);
        String today = in.format(new Date());
        int n = Math.min(7, time.length());
        for (int i = 0; i < n; i++) {
            String date = time.getString(i);
            boolean isToday = date.equals(today);
            LinearLayout col = Ui.box(a, true);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setBackground(Ui.round(isToday ? Ui.TILE_PRESSED : Ui.TILE, px(.04f)));
            col.setPadding(px(.008f), px(.03f), px(.008f), px(.025f));
            TextView nm = Ui.text(a, isToday ? "Today" : dn.format(in.parse(date)), .036f, isToday ? Ui.AMBER : Ui.SOFT);
            nm.setTypeface(Ui.medium());
            nm.setSingleLine(true);
            col.addView(nm);
            col.addView(Ui.icon(a, wmoIcon(code.optInt(i)), Ui.SOFT, .095f), Ui.top(a, .025f));
            TextView hi = Ui.text(a, Math.round(max.optDouble(i)) + "°", .062f, Ui.INK);
            hi.setTypeface(Ui.display());
            col.addView(hi, Ui.top(a, .02f));
            col.addView(Ui.text(a, Math.round(min.optDouble(i)) + "°", .04f, Ui.DIM), Ui.top(a, .004f));
            View gap = new View(a);
            col.addView(gap, Ui.lp(-1, 0, 1f));
            int r = rain != null ? rain.optInt(i, 0) : 0;
            TextView rt = Ui.text(a, r >= 10 ? r + "%" : " ", .032f, Ui.TEAL);
            col.addView(rt);
            LinearLayout.LayoutParams cl = Ui.lp(0, -1, 1f);
            if (i > 0) cl.leftMargin = px(.012f);
            wDays.addView(col, cl);
        }
        try {
            String sr = d.getJSONArray("sunrise").getString(0), ss = d.getJSONArray("sunset").getString(0);
            wSun.setText(describeWmo(code.optInt(0)) + " today   ·   sunrise " + hm(sr) + "   ·   sunset " + hm(ss)
                   );
        } catch (Exception ignored) {
        }
    }

    /** "2026-12-05T07:02" → "7:02". */
    private static String hm(String iso) {
        int t = iso.indexOf('T');
        String s = t >= 0 ? iso.substring(t + 1) : iso;
        return s.startsWith("0") ? s.substring(1) : s;
    }

    static int wmoIcon(int c) {
        if (c == 0) return R.drawable.w_sun;
        if (c <= 2) return R.drawable.w_partly;
        if (c == 3) return R.drawable.w_cloud;
        if (c == 45 || c == 48) return R.drawable.w_fog;
        if ((c >= 71 && c <= 77) || c == 85 || c == 86) return R.drawable.w_snow;
        if (c >= 95) return R.drawable.w_storm;
        return R.drawable.w_rain;
    }

    static String describeWmo(int c) {
        if (c == 0) return "Clear";
        if (c <= 2) return "Partly cloudy";
        if (c == 3) return "Overcast";
        if (c == 45 || c == 48) return "Fog";
        if (c >= 51 && c <= 57) return "Drizzle";
        if ((c >= 61 && c <= 67) || (c >= 80 && c <= 82)) return "Rain";
        if ((c >= 71 && c <= 77) || c == 85 || c == 86) return "Snow";
        if (c >= 95) return "Thunderstorm";
        return "Mixed";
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
