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

    private List<String> urls() {
        List<String> out = new ArrayList<>();
        for (String u : Prefs.calendarUrls(a)) out.add(u.startsWith("webcal://") ? "https://" + u.substring(9) : u);
        return out;
    }

    /** One colour per calendar. */
    static int calColor(int i) {
        int[] c = {Ui.AMBER, Ui.TEAL, 0xFFE58FB4, 0xFFA99BF0, 0xFF9CCB6A, 0xFF7FB8E8};
        return c[Math.abs(i) % c.length];
    }

    void maybeLoadCalendar() {
        if (System.currentTimeMillis() - sp().getLong("cal_ts", 0) > CAL_EVERY) loadCalendar();
    }

    void loadCalendar() {
        final List<String> us = urls();
        if (us.isEmpty()) {
            events = new ArrayList<>();
            renderCalendar(null);
            return;
        }
        if (calLoading) return;
        calLoading = true;
        new Thread(new Runnable() {
            public void run() {
                List<CalendarFeed.Event> all = new ArrayList<>();
                List<String> failed = new ArrayList<>();
                long from = startOfToday();
                for (int i = 0; i < us.size(); i++) {
                    try {
                        String ics = Prefs.http(us.get(i));
                        if (!ics.contains("BEGIN:VCALENDAR")) throw new Exception("not an iCal file");
                        for (CalendarFeed.Event e : CalendarFeed.parse(ics, from, from + DAYS * 86400000L)) {
                            e.cal = i;
                            all.add(e);
                        }
                    } catch (Exception ex) {
                        failed.add("calendar " + (i + 1) + " (" + ex.getMessage() + ")");
                    }
                }
                java.util.Collections.sort(all, new java.util.Comparator<CalendarFeed.Event>() {
                    public int compare(CalendarFeed.Event x, CalendarFeed.Event y) {
                        if (x.allDay != y.allDay && CalendarFeed.sameDay(x.start, y.start)) return x.allDay ? -1 : 1;
                        return Long.compare(x.start, y.start);
                    }
                });
                JSONArray arr = new JSONArray();
                try {
                    for (CalendarFeed.Event e : all) {
                        if (arr.length() >= 80) break;
                        arr.put(new JSONObject().put("s", e.start).put("e", e.end).put("a", e.allDay)
                                .put("t", e.title).put("l", e.location).put("c", e.cal));
                    }
                } catch (Exception ignored) {
                }
                final boolean allFailed = failed.size() == us.size();
                final String error = failed.isEmpty() ? null : "Couldn't load " + TextUtils.join(", ", failed);
                final String cache = arr.toString();
                h.post(new Runnable() {
                    public void run() {
                        calLoading = false;
                        calError = allFailed ? null : error;
                        if (!allFailed) {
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

    private String calError; // some (not all) calendars failed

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
                e.cal = o.optInt("c", 0);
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
        calSub.setText(new SimpleDateFormat("EEEE, MMMM d", Locale.ENGLISH).format(new Date())
                + (calError != null ? "  ·  " + calError : ""));
        if (urls().isEmpty()) {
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
            View dot = new View(a);
            dot.setBackground(Ui.round(calColor(e.cal), px(.008f)));
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(px(.012f), px(.05f));
            dl.rightMargin = px(.025f);
            row.addView(dot, dl);
            TextView time = Ui.text(a, e.allDay ? "all day" : hm.format(new Date(e.start)), .04f, calColor(e.cal));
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

    /** "Dentist, tomorrow at 14:00" for the next upcoming event, or null. */
    String nextEventText() {
        long now = System.currentTimeMillis();
        for (CalendarFeed.Event e : events) {
            if (e.end <= now) continue;
            Calendar today = Calendar.getInstance();
            String day = dayLabel(e.start, today, new SimpleDateFormat("EEEE", Locale.ENGLISH));
            if (e.start < now) return e.title + ", happening now";
            return e.title + ", " + day.toLowerCase(Locale.ENGLISH)
                    + (e.allDay ? "" : " at " + new SimpleDateFormat("H:mm", Locale.ENGLISH).format(new Date(e.start)));
        }
        return null;
    }

    // ================================================================== weather page (from the shared weather model)
    private ImageView wNowIcon;
    private TextView wNowTemp, wNowDesc, wNowDetails;
    private JSONObject wModel;
    private String wOpenDay; // date shown hour by hour, or null for the week

    View weatherPage() {
        TextView[] sub = new TextView[1];
        LinearLayout p = page("Weather", sub);
        wTitle = sub[0];

        // now: icon, temperature, description and details
        LinearLayout now = Ui.box(a, false);
        now.setGravity(Gravity.CENTER_VERTICAL);
        wNowIcon = Ui.icon(a, R.drawable.w_partly, Ui.SOFT, .11f);
        now.addView(wNowIcon);
        wNowTemp = Ui.text(a, "–°", .12f, Ui.INK);
        wNowTemp.setTypeface(Ui.display());
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.leftMargin = px(.025f);
        now.addView(wNowTemp, tl);
        LinearLayout txt = Ui.box(a, true);
        wNowDesc = Ui.text(a, "loading weather…", .046f, Ui.INK);
        wNowDesc.setTypeface(Ui.medium());
        wNowDesc.setSingleLine(true);
        wNowDesc.setEllipsize(TextUtils.TruncateAt.END);
        txt.addView(wNowDesc);
        wNowDetails = Ui.text(a, "", .033f, Ui.SOFT);
        wNowDetails.setMaxLines(2);
        wNowDetails.setEllipsize(TextUtils.TruncateAt.END);
        txt.addView(wNowDetails, Ui.top(a, .006f));
        LinearLayout.LayoutParams xl = Ui.lp(0, -2, 1f);
        xl.leftMargin = px(.035f);
        now.addView(txt, xl);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
        nl.topMargin = px(.02f);
        p.addView(now, nl);

        wDays = Ui.box(a, false);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, 0, 1f);
        dl.topMargin = px(.025f);
        p.addView(wDays, dl);
        wSun = Ui.text(a, "", .031f, Ui.DIM);
        wSun.setGravity(Gravity.CENTER_HORIZONTAL);
        wSun.setSingleLine(true);
        wSun.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.topMargin = px(.018f);
        p.addView(wSun, sl);
        return p;
    }

    void showWeather(JSONObject m) {
        if (wDays == null) return;
        wModel = m;
        try {
            String station = m.optString("station", "");
            wTitle.setText(m.optString("place") + (station.length() > 0 && !Weather.norm(station).equals(Weather.norm(m.optString("place")))
                    ? "  ·  station " + station : ""));
            wNowIcon.setImageResource(Weather.icon(m.getInt("cat"), m.optBoolean("day", true)));
            Ui.tint(wNowIcon, Ui.SOFT);
            wNowTemp.setText(Math.round(m.getDouble("temp")) + "°");
            String desc = m.optString("desc");
            if (desc.length() > 0) desc = Character.toUpperCase(desc.charAt(0)) + desc.substring(1);
            if (m.has("hi")) desc += "   ↑ " + Math.round(m.getDouble("hi")) + "°  ↓ " + Math.round(m.getDouble("lo")) + "°";
            wNowDesc.setText(desc);
            List<String> det = new ArrayList<>();
            if (m.has("feels")) det.add("feels like " + Math.round(m.getDouble("feels")) + "°");
            if (m.has("humidity")) det.add("humidity " + m.getLong("humidity") + " %");
            if (m.optString("wind").length() > 0) det.add("wind " + m.getString("wind"));
            if (m.has("pressure")) det.add(m.getLong("pressure") + " hPa");
            if (m.has("uv")) det.add("UV " + m.getLong("uv"));
            if (m.optString("rain").length() > 0) det.add(m.getString("rain"));
            det.add("sunrise " + m.optString("sunrise") + " · sunset " + m.optString("sunset"));
            wNowDetails.setText(TextUtils.join("  ·  ", det));
        } catch (Exception ignored) {
        }
        if (wOpenDay != null && (m.optJSONObject("byDay") == null || !m.optJSONObject("byDay").has(wOpenDay))) wOpenDay = null;
        renderDays();
    }

    private void renderDays() {
        JSONObject m = wModel;
        if (m == null) return;
        try {
            wDays.removeAllViews();
            String foot = "source: " + m.optString("srcLabel") + "  ·  " + (wOpenDay == null ? "tap a day for hour by hour" : "tap to go back to the week");
            if (m.has("note")) foot = m.getString("note") + "  ·  " + foot;
            wSun.setText(foot);
            if (wOpenDay != null) {
                renderDayHours(m, wOpenDay);
                return;
            }
            JSONArray days = m.getJSONArray("days");
            SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            SimpleDateFormat dn = new SimpleDateFormat("EEE", Locale.ENGLISH);
            String today = in.format(new Date());
            JSONObject per = m.optJSONObject("byDay");
            int n = Math.min(7, days.length());
            SimpleDateFormat dd = new SimpleDateFormat("d MMM", Locale.ENGLISH);
            for (int i = 0; i < n; i++) {
                JSONObject d = days.getJSONObject(i);
                final String date = d.getString("date");
                boolean isToday = date.equals(today);
                LinearLayout col = Ui.box(a, true);
                col.setGravity(Gravity.CENTER_HORIZONTAL);
                col.setBackground(Ui.round(isToday ? Ui.TILE_PRESSED : Ui.TILE, px(.04f)));
                col.setPadding(px(.006f), px(.016f), px(.006f), px(.014f));
                TextView nm = Ui.text(a, isToday ? "Today" : dn.format(in.parse(date)), .034f, isToday ? Ui.AMBER : Ui.SOFT);
                nm.setTypeface(Ui.medium());
                nm.setSingleLine(true);
                col.addView(nm);
                col.addView(small(dd.format(in.parse(date)), Ui.DIM));
                col.addView(Ui.icon(a, Weather.icon(d.getInt("cat"), true), Ui.SOFT, .068f), Ui.top(a, .01f));
                LinearLayout temps = Ui.box(a, false);
                temps.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                TextView hi = Ui.text(a, Math.round(d.getDouble("max")) + "°", .05f, Ui.INK);
                hi.setTypeface(Ui.display());
                temps.addView(hi);
                TextView lo = Ui.text(a, " " + Math.round(d.getDouble("min")) + "°", .034f, Ui.DIM);
                temps.addView(lo);
                col.addView(temps, Ui.top(a, .006f));
                TextView desc = Ui.text(a, Weather.describe(d.getInt("cat")), .027f, Ui.SOFT);
                desc.setGravity(Gravity.CENTER_HORIZONTAL);
                desc.setMaxLines(2);
                desc.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(desc, Ui.top(a, .004f));

                // morning / afternoon / evening from the day's hourly forecast
                JSONArray hs = per != null ? per.optJSONArray(date) : null;
                LinearLayout parts = Ui.box(a, true);
                parts.setGravity(Gravity.CENTER);
                String[] labels = {"morn", "aft", "eve"};
                int[] at = {8, 14, 20};
                for (int k = 0; k < 3 && hs != null; k++) {
                    JSONObject best = null;
                    int bd = 99;
                    for (int j = 0; j < hs.length(); j++) {
                        JSONObject hh = hs.getJSONObject(j);
                        int dist = Math.abs(hh.getInt("h") - at[k]);
                        if (dist < bd) {
                            bd = dist;
                            best = hh;
                        }
                    }
                    if (best == null || bd > 2) continue;
                    LinearLayout row = Ui.box(a, false);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    TextView lb = Ui.text(a, labels[k], .025f, Ui.DIM);
                    lb.setSingleLine(true);
                    row.addView(lb, new LinearLayout.LayoutParams(px(.045f), -2));
                    row.addView(Ui.icon(a, Weather.icon(best.getInt("cat"), best.optBoolean("day", true)), Ui.SOFT, .032f));
                    TextView tv = Ui.text(a, " " + Math.round(best.getDouble("t")) + "°", .03f, Ui.INK);
                    tv.setSingleLine(true);
                    row.addView(tv);
                    parts.addView(row, Ui.top(a, k == 0 ? 0 : .006f));
                }
                LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-1, 0, 1f);
                pl.topMargin = px(.008f);
                col.addView(parts, pl);

                col.addView(small(d.optString("rain"), Ui.TEAL));
                col.addView(small(shortWind(d.optString("wind")), Ui.DIM));
                col.addView(small(d.has("uv") ? "UV " + d.getLong("uv") : "", d.optLong("uv") >= 6 ? 0xFFE58F5A : Ui.AMBER));
                if (per != null && per.has(date)) {
                    col.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            wOpenDay = date;
                            renderDays();
                        }
                    });
                }
                LinearLayout.LayoutParams cl = Ui.lp(0, -1, 1f);
                if (i > 0) cl.leftMargin = px(.01f);
                wDays.addView(col, cl);
            }
        } catch (Exception ignored) {
        }
    }

    /** One day, every 3 hours (DHMZ: as forecast). */
    private void renderDayHours(JSONObject m, String date) throws Exception {
        JSONArray hs = m.getJSONObject("byDay").getJSONArray(date);
        SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        LinearLayout box = Ui.box(a, true);
        box.setBackground(Ui.round(Ui.TILE, px(.04f)));
        box.setPadding(px(.025f), px(.018f), px(.025f), px(.018f));
        TextView head = Ui.text(a, "‹  " + new SimpleDateFormat("EEEE, MMMM d", Locale.ENGLISH).format(in.parse(date)), .04f, Ui.AMBER);
        head.setTypeface(Ui.medium());
        box.addView(head);
        LinearLayout row = Ui.box(a, false);
        int n = Math.min(8, hs.length());
        int start = Math.max(0, hs.length() - 8); // a full day has 8 three-hour steps; keep the latest 8
        for (int i = start; i < start + n; i++) {
            JSONObject h = hs.getJSONObject(i);
            LinearLayout col = Ui.box(a, true);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.addView(Ui.text(a, h.getInt("h") + ":00", .032f, Ui.DIM));
            col.addView(Ui.icon(a, Weather.icon(h.getInt("cat"), h.optBoolean("day", true)), Ui.SOFT, .07f), Ui.top(a, .012f));
            TextView t = Ui.text(a, Math.round(h.getDouble("t")) + "°", .05f, Ui.INK);
            t.setTypeface(Ui.display());
            col.addView(t, Ui.top(a, .01f));
            View gap = new View(a);
            col.addView(gap, Ui.lp(-1, 0, 1f));
            col.addView(small(h.optString("rain"), Ui.TEAL));
            col.addView(small(shortWind(h.optString("wind")), Ui.DIM));
            row.addView(col, Ui.lp(0, -1, 1f));
        }
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, 0, 1f);
        rl.topMargin = px(.015f);
        box.addView(row, rl);
        box.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                wOpenDay = null;
                renderDays();
            }
        });
        wDays.addView(box, new LinearLayout.LayoutParams(-1, -1));
    }

    /** Back to the week view (called when the page is left). */
    void closeWeatherDay() {
        if (wOpenDay != null) {
            wOpenDay = null;
            renderDays();
        }
    }

    private TextView small(String s, int color) {
        TextView t = Ui.text(a, s.length() > 0 ? s : " ", .026f, color);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        return t;
    }

    /** "NE 25 km/h" → "NE 25", "moderate wind" → "moderate". */
    private static String shortWind(String w) {
        if (w == null) return "";
        return w.replace(" km/h", "").replace(" wind", "");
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
