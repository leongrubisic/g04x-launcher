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
    private List<CalendarFeed.Event> events = new ArrayList<>();      // upcoming (list view, chips, voice)
    private List<CalendarFeed.Event> allEvents = new ArrayList<>();   // whole loaded range (month view)
    private ScrollView calListScroll;
    private LinearLayout calMonth;
    private TextView calToggle;
    private int viewYear, viewMonth;
    private long selDay;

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
        LinearLayout head = (LinearLayout) p.getChildAt(0);
        calToggle = Ui.text(a, "", .036f, Ui.AMBER);
        calToggle.setTypeface(Ui.medium());
        calToggle.setBackground(Ui.round(Ui.TILE, px(.04f)));
        calToggle.setPadding(px(.035f), px(.012f), px(.035f), px(.012f));
        calToggle.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sp().edit().putString("cal_view", monthView() ? "list" : "month").apply();
                applyCalView();
            }
        });
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.bottomMargin = px(.006f);
        head.addView(calToggle, tl);

        android.widget.FrameLayout body = new android.widget.FrameLayout(a);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, 0, 1f);
        bl.topMargin = px(.025f);
        p.addView(body, bl);
        calListScroll = new ScrollView(a);
        calListScroll.setVerticalScrollBarEnabled(false);
        calListScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        calList = Ui.box(a, true);
        calListScroll.addView(calList);
        body.addView(calListScroll, new android.widget.FrameLayout.LayoutParams(-1, -1));
        calMonth = Ui.box(a, true);
        body.addView(calMonth, new android.widget.FrameLayout.LayoutParams(-1, -1));

        Calendar now = Calendar.getInstance();
        viewYear = now.get(Calendar.YEAR);
        viewMonth = now.get(Calendar.MONTH);
        selDay = startOfToday();
        restoreCalendar();
        applyCalView();
        return p;
    }

    private boolean monthView() {
        return !"list".equals(sp().getString("cal_view", "month"));
    }

    private void applyCalView() {
        boolean m = monthView();
        calMonth.setVisibility(m ? View.VISIBLE : View.GONE);
        calListScroll.setVisibility(m ? View.GONE : View.VISIBLE);
        calToggle.setText(m ? "☰  List" : "▦  Month");
        if (m) renderMonth();
    }

    /** Back to this month and today (when the page is left). */
    void resetCalendarView() {
        Calendar now = Calendar.getInstance();
        if (viewYear == now.get(Calendar.YEAR) && viewMonth == now.get(Calendar.MONTH) && selDay == startOfToday()) return;
        viewYear = now.get(Calendar.YEAR);
        viewMonth = now.get(Calendar.MONTH);
        selDay = startOfToday();
        if (monthView()) renderMonth();
    }

    // ------------------------------------------------------------------ month grid
    private static long dayStart(Calendar c) {
        Calendar d = (Calendar) c.clone();
        d.set(Calendar.HOUR_OF_DAY, 0);
        d.set(Calendar.MINUTE, 0);
        d.set(Calendar.SECOND, 0);
        d.set(Calendar.MILLISECOND, 0);
        return d.getTimeInMillis();
    }

    private List<CalendarFeed.Event> eventsOn(long start) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(start);
        c.add(Calendar.DAY_OF_YEAR, 1);
        long end = c.getTimeInMillis();
        List<CalendarFeed.Event> out = new ArrayList<>();
        for (CalendarFeed.Event e : allEvents) if (e.start < end && e.end > start) out.add(e);
        return out;
    }

    private void renderMonth() {
        if (calMonth == null || !monthView()) return;
        calMonth.removeAllViews();
        // navigation: ‹ December 2026 ›   Today
        LinearLayout nav = Ui.box(a, false);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        TextView prev = navButton("‹", -1), next = navButton("›", 1);
        Calendar first = Calendar.getInstance();
        first.clear();
        first.set(viewYear, viewMonth, 1);
        TextView title = Ui.text(a, new SimpleDateFormat("MMMM yyyy", Locale.ENGLISH).format(first.getTime()), .042f, Ui.INK);
        title.setTypeface(Ui.medium());
        title.setGravity(Gravity.CENTER);
        nav.addView(prev);
        nav.addView(title, new LinearLayout.LayoutParams(px(.38f), -2));
        nav.addView(next);
        Calendar now = Calendar.getInstance();
        if (viewYear != now.get(Calendar.YEAR) || viewMonth != now.get(Calendar.MONTH) || selDay != startOfToday()) {
            TextView today = Ui.text(a, "Today", .034f, Ui.AMBER);
            today.setPadding(px(.03f), px(.008f), px(.03f), px(.008f));
            today.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    resetCalendarView();
                }
            });
            nav.addView(today);
        }
        calMonth.addView(nav);

        LinearLayout body = Ui.box(a, false);
        LinearLayout.LayoutParams bodyl = new LinearLayout.LayoutParams(-1, 0, 1f);
        bodyl.topMargin = px(.012f);
        calMonth.addView(body, bodyl);

        // grid: weekday header + 6 weeks, Monday first
        LinearLayout grid = Ui.box(a, true);
        body.addView(grid, Ui.lp(0, -1, 1.5f));
        LinearLayout wk = Ui.box(a, false);
        String[] wd = {"Mo", "Tu", "We", "Th", "Fr", "Sa", "Su"};
        for (String w : wd) {
            TextView t = Ui.text(a, w, .028f, Ui.DIM);
            t.setGravity(Gravity.CENTER);
            wk.addView(t, Ui.lp(0, -2, 1f));
        }
        grid.addView(wk);
        Calendar cell = (Calendar) first.clone();
        cell.add(Calendar.DAY_OF_YEAR, -((first.get(Calendar.DAY_OF_WEEK) + 5) % 7));
        long today = startOfToday();
        for (int w = 0; w < 6; w++) {
            LinearLayout row = Ui.box(a, false);
            for (int d = 0; d < 7; d++) {
                final long ds = dayStart(cell);
                final int cy = cell.get(Calendar.YEAR), cm = cell.get(Calendar.MONTH);
                boolean inMonth = cm == viewMonth;
                LinearLayout box = Ui.box(a, true);
                box.setGravity(Gravity.CENTER_HORIZONTAL);
                box.setPadding(0, px(.006f), 0, px(.004f));
                if (ds == selDay) box.setBackground(Ui.round(Ui.TILE_PRESSED, px(.025f)));
                boolean holiday = Holidays.name(cell) != null;
                TextView num = Ui.text(a, String.valueOf(cell.get(Calendar.DAY_OF_MONTH)), .036f,
                        ds == today ? Ui.AMBER : !inMonth ? Ui.FAINT : holiday ? HOLIDAY : d >= 5 ? Ui.SOFT : Ui.INK);
                if (ds == today || (holiday && inMonth)) num.setTypeface(Ui.medium());
                if (holiday && inMonth && ds != selDay) {
                    // public holiday: a soft red tile behind the day
                    box.setBackground(Ui.round(0x33E0695A, px(.025f)));
                }
                box.addView(num);
                List<CalendarFeed.Event> on = eventsOn(ds);
                LinearLayout dots = Ui.box(a, false);
                dots.setGravity(Gravity.CENTER);
                for (int k = 0; k < on.size() && k < 3; k++) {
                    View dot = new View(a);
                    dot.setBackground(Ui.round(inMonth ? calColor(on.get(k).cal) : Ui.FAINT, px(.006f)));
                    LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(px(.012f), px(.012f));
                    dl.leftMargin = dl.rightMargin = px(.003f);
                    dots.addView(dot, dl);
                }
                if (on.size() > 3) dots.addView(Ui.text(a, "+", .022f, Ui.DIM));
                box.addView(dots, Ui.top(a, .004f));
                box.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        selDay = ds;
                        viewYear = cy;
                        viewMonth = cm;
                        renderMonth();
                    }
                });
                LinearLayout.LayoutParams cl = Ui.lp(0, -1, 1f);
                cl.leftMargin = cl.rightMargin = px(.002f);
                row.addView(box, cl);
                cell.add(Calendar.DAY_OF_YEAR, 1);
            }
            grid.addView(row, new LinearLayout.LayoutParams(-1, 0, 1f));
        }

        // the selected day
        LinearLayout panel = Ui.box(a, true);
        panel.setBackground(Ui.round(Ui.TILE, px(.04f)));
        panel.setPadding(px(.025f), px(.02f), px(.025f), px(.02f));
        LinearLayout.LayoutParams pl = Ui.lp(0, -1, 1f);
        pl.leftMargin = px(.025f);
        body.addView(panel, pl);
        Calendar sel = Calendar.getInstance();
        sel.setTimeInMillis(selDay);
        String head = selDay == today ? "Today" : new SimpleDateFormat("EEEE", Locale.ENGLISH).format(sel.getTime());
        TextView ph = Ui.text(a, head, .042f, selDay == today ? Ui.AMBER : Ui.INK);
        ph.setTypeface(Ui.medium());
        panel.addView(ph);
        panel.addView(Ui.text(a, new SimpleDateFormat("d MMMM yyyy", Locale.ENGLISH).format(sel.getTime()), .03f, Ui.DIM));
        String hol = Holidays.name(sel);
        if (hol != null) panel.addView(Ui.text(a, "🇭🇷 " + hol + " · public holiday", .03f, HOLIDAY), Ui.top(a, .006f));
        ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout list = Ui.box(a, true);
        sv.addView(list);
        LinearLayout.LayoutParams svl = new LinearLayout.LayoutParams(-1, 0, 1f);
        svl.topMargin = px(.012f);
        panel.addView(sv, svl);
        List<CalendarFeed.Event> on = eventsOn(selDay);
        SimpleDateFormat hm = new SimpleDateFormat("H:mm", Locale.ENGLISH);
        if (on.isEmpty()) {
            long loadedTo = sp().getLong("cal_to", 0), loadedFrom = sp().getLong("cal_from", 0);
            String msg = urls().isEmpty() ? "No calendar connected."
                    : (loadedTo > 0 && (selDay >= loadedTo || selDay < loadedFrom)) ? "Not loaded – events are loaded for about 4 months ahead."
                    : "No events.";
            list.addView(Ui.text(a, msg, .032f, Ui.DIM));
        }
        for (CalendarFeed.Event e : on) {
            LinearLayout r = Ui.box(a, false);
            View bar = new View(a);
            bar.setBackground(Ui.round(calColor(e.cal), px(.006f)));
            LinearLayout.LayoutParams barl = new LinearLayout.LayoutParams(px(.01f), -1);
            barl.rightMargin = px(.02f);
            r.addView(bar, barl);
            LinearLayout txt = Ui.box(a, true);
            String when;
            if (e.allDay) when = "all day";
            else if (e.start < selDay) when = "until " + hm.format(new Date(e.end));
            else when = hm.format(new Date(e.start)) + " – " + hm.format(new Date(e.end));
            txt.addView(Ui.text(a, when, .029f, calColor(e.cal)));
            TextView tt = Ui.text(a, e.title, .036f, Ui.INK);
            tt.setMaxLines(2);
            tt.setEllipsize(TextUtils.TruncateAt.END);
            txt.addView(tt);
            if (e.location.length() > 0) {
                TextView lo = Ui.text(a, e.location, .028f, Ui.DIM);
                lo.setSingleLine(true);
                lo.setEllipsize(TextUtils.TruncateAt.END);
                txt.addView(lo);
            }
            r.addView(txt, Ui.lp(0, -2, 1f));
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
            rl.topMargin = px(.014f);
            list.addView(r, rl);
        }
    }

    private TextView navButton(String label, final int delta) {
        TextView t = Ui.text(a, label, .06f, Ui.SOFT);
        t.setPadding(px(.03f), 0, px(.03f), 0);
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Calendar c = Calendar.getInstance();
                c.clear();
                c.set(viewYear, viewMonth, 1);
                c.add(Calendar.MONTH, delta);
                viewYear = c.get(Calendar.YEAR);
                viewMonth = c.get(Calendar.MONTH);
                Calendar now = Calendar.getInstance();
                selDay = viewYear == now.get(Calendar.YEAR) && viewMonth == now.get(Calendar.MONTH) ? startOfToday() : c.getTimeInMillis();
                renderMonth();
            }
        });
        return t;
    }

    private List<String> urls() {
        List<String> out = new ArrayList<>();
        for (String u : Prefs.calendarUrls(a)) out.add(u.startsWith("webcal://") ? "https://" + u.substring(9) : u);
        return out;
    }

    /** Public holidays in the month grid and list. */
    static final int HOLIDAY = 0xFFE0695A;

    /** One colour per calendar. */
    static int calColor(int i) {
        if (i < 0) return HOLIDAY;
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
                // from the 1st of last month to ~4 months ahead (month view)
                Calendar f = Calendar.getInstance();
                f.setTimeInMillis(startOfToday());
                f.set(Calendar.DAY_OF_MONTH, 1);
                f.add(Calendar.MONTH, -1);
                final long from = f.getTimeInMillis();
                f.add(Calendar.MONTH, 5);
                final long to = f.getTimeInMillis();
                for (int i = 0; i < us.size(); i++) {
                    try {
                        String ics = Prefs.http(us.get(i));
                        if (!ics.contains("BEGIN:VCALENDAR")) throw new Exception("not an iCal file");
                        for (CalendarFeed.Event e : CalendarFeed.parse(ics, from, to)) {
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
                        if (arr.length() >= 800) break;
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
                            sp().edit().putString("cal_cache", cache).putLong("cal_ts", System.currentTimeMillis())
                                    .putLong("cal_from", from).putLong("cal_to", to).apply();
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
        allEvents = new ArrayList<>();
        long horizon = System.currentTimeMillis() + DAYS * 86400000L;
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
                allEvents.add(e);
                if (e.end > now && e.start < horizon) events.add(e);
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
        renderMonth();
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
        // calendar events plus Croatian public holidays
        List<CalendarFeed.Event> list = new ArrayList<>(events);
        Calendar hd = Calendar.getInstance();
        hd.setTimeInMillis(startOfToday());
        for (int i = 0; i < DAYS; i++) {
            String name = Holidays.name(hd);
            if (name != null) {
                CalendarFeed.Event e = new CalendarFeed.Event();
                e.start = hd.getTimeInMillis();
                Calendar end = (Calendar) hd.clone();
                end.add(Calendar.DAY_OF_YEAR, 1);
                e.end = end.getTimeInMillis();
                e.allDay = true;
                e.title = "🇭🇷 " + name;
                e.location = "public holiday";
                e.cal = -1;
                list.add(e);
            }
            hd.add(Calendar.DAY_OF_YEAR, 1);
        }
        java.util.Collections.sort(list, new java.util.Comparator<CalendarFeed.Event>() {
            public int compare(CalendarFeed.Event x, CalendarFeed.Event y) {
                if (x.allDay != y.allDay && CalendarFeed.sameDay(x.start, y.start)) return x.allDay ? -1 : 1;
                return Long.compare(x.start, y.start);
            }
        });
        if (list.isEmpty()) {
            message(calLoading ? "Loading…" : "Nothing in the next " + DAYS + " days.");
            return;
        }
        SimpleDateFormat dayFmt = new SimpleDateFormat("EEEE, MMMM d", Locale.ENGLISH);
        SimpleDateFormat hm = new SimpleDateFormat("H:mm", Locale.ENGLISH);
        Calendar today = Calendar.getInstance();
        String lastDay = null;
        int shown = 0;
        for (CalendarFeed.Event e : list) {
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
    /** Events of today (0) or tomorrow (1) for the Agenda face: "9:30  Dentist"; today's finished ones left out. */
    List<String> eventsFor(int offset) {
        Calendar d = Calendar.getInstance();
        d.set(Calendar.HOUR_OF_DAY, 0);
        d.set(Calendar.MINUTE, 0);
        d.set(Calendar.SECOND, 0);
        d.set(Calendar.MILLISECOND, 0);
        d.add(Calendar.DAY_OF_YEAR, offset);
        List<String> out = new ArrayList<>();
        String hol = Holidays.name(d);
        if (hol != null) out.add(hol);
        long now = System.currentTimeMillis();
        for (CalendarFeed.Event e : eventsOn(d.getTimeInMillis())) {
            if (offset == 0 && e.end < now) continue;
            out.add(e.allDay ? e.title : new SimpleDateFormat("H:mm", Locale.ENGLISH).format(new Date(e.start)) + "  " + e.title);
        }
        return out;
    }

    /** Today's events as spoken phrases ("Dentist at 9:30"), for the morning summary. */
    List<String> todaySpoken() {
        Calendar d = Calendar.getInstance();
        d.set(Calendar.HOUR_OF_DAY, 0);
        d.set(Calendar.MINUTE, 0);
        d.set(Calendar.SECOND, 0);
        d.set(Calendar.MILLISECOND, 0);
        List<String> out = new ArrayList<>();
        for (CalendarFeed.Event e : eventsOn(d.getTimeInMillis())) {
            if (!e.allDay && e.end < System.currentTimeMillis()) continue;
            out.add(e.title + (e.allDay ? "" : " at " + new SimpleDateFormat("H:mm", Locale.ENGLISH).format(new Date(e.start))));
        }
        return out;
    }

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
        wNowDetails.setMaxLines(4);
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
            android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(TextUtils.join("  ·  ", det));
            String sea = Sea.line(a);
            if (sea != null) sb.append("\n🌊 ").append(sea);
            for (Warnings.Warning w : Warnings.active(a)) {
                sb.append("\n");
                int st = sb.length();
                sb.append("⚠ ").append(w.text());
                sb.setSpan(new android.text.style.ForegroundColorSpan(w.color()), st, sb.length(), 0);
            }
            wNowDetails.setText(sb);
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

    // ================================================================== alarms & timers page
    private LinearLayout alList;
    private TextView alSub;
    private final List<TextView> tCount = new ArrayList<>();
    private final List<Integer> tIds = new ArrayList<>();
    private String alShape = "";

    View alarmsPage() {
        TextView[] sub = new TextView[1];
        LinearLayout p = page("Alarms", sub);
        alSub = sub[0];
        ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        alList = Ui.box(a, true);
        sv.addView(alList);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, 0, 1f);
        bl.topMargin = px(.02f);
        p.addView(sv, bl);
        LinearLayout btns = Ui.box(a, false);
        btns.addView(pageButton("+  Alarm", Ui.AMBER, Ui.ON_AMBER, new View.OnClickListener() {
            public void onClick(View v) {
                a.startActivity(new android.content.Intent(a, AlarmEditActivity.class).putExtra("id", -1));
            }
        }), Ui.lp(0, -1, 1f));
        LinearLayout.LayoutParams tl = Ui.lp(0, -1, 1f);
        tl.leftMargin = px(.025f);
        btns.addView(pageButton("⏱  Timers", Ui.TILE, Ui.INK, new View.OnClickListener() {
            public void onClick(View v) {
                a.startActivity(new android.content.Intent(a, AlarmsActivity.class).putExtra("tab", "timers"));
            }
        }), tl);
        LinearLayout.LayoutParams bb = new LinearLayout.LayoutParams(-1, px(.11f));
        bb.topMargin = px(.02f);
        p.addView(btns, bb);
        refreshAlarms();
        return p;
    }

    private TextView pageButton(String label, int bg, int fg, View.OnClickListener l) {
        TextView t = Ui.text(a, label, .042f, fg);
        t.setTypeface(Ui.medium());
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.tile(a, bg, .04f));
        t.setOnClickListener(l);
        return t;
    }

    private String alarmShape() {
        StringBuilder b = new StringBuilder();
        for (Timers.Timer t : Timers.load(a)) b.append('t').append(t.id).append(t.running).append(t.total);
        b.append(a.getSharedPreferences("alarms", android.content.Context.MODE_PRIVATE).getString("list", ""));
        b.append(Calendar.getInstance().get(Calendar.MINUTE)); // "in 3 h 12 min" stays current
        return b.toString();
    }

    /** Every second: countdowns; rebuilt when alarms or timers change. */
    void tickAlarms() {
        if (alList == null) return;
        if (!alarmShape().equals(alShape)) {
            refreshAlarms();
            return;
        }
        List<Timers.Timer> all = Timers.load(a);
        long now = System.currentTimeMillis();
        for (int i = 0; i < tCount.size(); i++) {
            Timers.Timer t = Timers.find(all, tIds.get(i));
            if (t != null) tCount.get(i).setText(Timers.clock(t.remaining(now)));
        }
    }

    void refreshAlarms() {
        if (alList == null) return;
        alShape = alarmShape();
        alList.removeAllViews();
        tCount.clear();
        tIds.clear();
        long now = System.currentTimeMillis();
        for (final Timers.Timer t : Timers.load(a)) {
            LinearLayout row = Ui.box(a, false);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Ui.tile(a, t.running ? Ui.AMBER_BG : Ui.TILE, .035f));
            row.setPadding(px(.035f), px(.018f), px(.025f), px(.018f));
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    a.startActivity(new android.content.Intent(a, AlarmsActivity.class).putExtra("tab", "timers"));
                }
            });
            TextView ic = Ui.text(a, "⏱", .05f, Ui.AMBER);
            row.addView(ic);
            TextView cd = Ui.text(a, Timers.clock(t.remaining(now)), .07f, t.running ? Ui.AMBER : Ui.DIM);
            cd.setTypeface(Ui.medium());
            row.addView(cd, Ui.left(a, .025f));
            tCount.add(cd);
            tIds.add(t.id);
            TextView name = Ui.text(a, t.title() + (t.running ? "" : " · paused"), .04f, Ui.DIM);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nl = Ui.lp(0, -2, 1f);
            nl.leftMargin = px(.03f);
            row.addView(name, nl);
            TextView x = Ui.text(a, "✕", .045f, Ui.DIM);
            x.setGravity(Gravity.CENTER);
            x.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Timers.cancel(a, t.id);
                    refreshAlarms();
                }
            });
            row.addView(x, new LinearLayout.LayoutParams(px(.09f), px(.08f)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = px(.015f);
            alList.addView(row, lp);
        }
        List<Alarms.Alarm> alarms = Alarms.load(a);
        long next = Alarms.nextReal(a);
        alSub.setText(next > 0 ? "next " + inText(next - now) : alarms.isEmpty() ? "" : "all off");
        if (alarms.isEmpty()) {
            TextView t = Ui.text(a, "No alarms yet.", .045f, Ui.DIM);
            t.setPadding(0, px(.04f), 0, 0);
            alList.addView(t);
            return;
        }
        for (final Alarms.Alarm al : alarms) {
            LinearLayout row = Ui.box(a, false);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Ui.tile(a, Ui.TILE, .035f));
            row.setPadding(px(.035f), px(.012f), px(.02f), px(.012f));
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    a.startActivity(new android.content.Intent(a, AlarmEditActivity.class).putExtra("id", al.id));
                }
            });
            TextView time = Ui.text(a, al.timeText(), .075f, al.on ? Ui.INK : Ui.FAINT);
            time.setTypeface(Ui.light());
            row.addView(time, new LinearLayout.LayoutParams(px(.2f), -2));
            LinearLayout txt = Ui.box(a, true);
            TextView l1 = Ui.text(a, AlarmsActivity.details(a, al), .038f, al.on ? Ui.SOFT : Ui.FAINT);
            l1.setSingleLine(true);
            l1.setEllipsize(TextUtils.TruncateAt.END);
            txt.addView(l1);
            long nt = Alarms.nextTrigger(al, now);
            if (al.on && nt > 0) txt.addView(Ui.text(a, "rings " + inText(nt - now), .032f, Ui.AMBER_SOFT));
            LinearLayout.LayoutParams xl = Ui.lp(0, -2, 1f);
            xl.leftMargin = px(.02f);
            row.addView(txt, xl);
            TextView sw = Ui.text(a, al.on ? "ON" : "OFF", .036f, al.on ? Ui.ON_AMBER : Ui.DIM);
            sw.setTypeface(Ui.medium());
            sw.setGravity(Gravity.CENTER);
            sw.setBackground(Ui.round(al.on ? Ui.AMBER : Ui.TILE_PRESSED, px(.05f)));
            sw.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    AlarmsActivity.toggle(a, al.id);
                    refreshAlarms();
                    a.voiceRefresh();
                }
            });
            row.addView(sw, new LinearLayout.LayoutParams(px(.15f), px(.085f)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = px(.015f);
            alList.addView(row, lp);
        }
    }

    private static String inText(long ms) {
        long min = (ms + 59999) / 60000;
        if (min >= 48 * 60) return "in " + (min / (24 * 60)) + " days";
        if (min >= 60) return "in " + (min / 60) + " h" + (min % 60 > 0 ? " " + (min % 60) + " min" : "");
        return "in " + min + " min";
    }
}
