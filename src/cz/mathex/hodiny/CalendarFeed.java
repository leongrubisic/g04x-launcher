package cz.mathex.hodiny;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/** Minimal iCalendar (.ics) reader: upcoming events, including common recurring rules. */
final class CalendarFeed {
    static final class Event {
        long start, end;
        boolean allDay;
        String title = "", location = "";
        int cal; // which calendar (index in the list), for its colour
    }

    private CalendarFeed() {
    }

    private static final class Raw {
        String uid = "", title = "", location = "", rrule, status = "";
        long start, end, recurrenceId;
        boolean allDay;
        TimeZone tz;
        List<Long> exdates = new ArrayList<>();
    }

    /** Events overlapping [from, to), sorted by start. */
    static List<Event> parse(String ics, long from, long to) {
        List<Raw> raws = new ArrayList<>();
        Raw cur = null;
        String[] lines = ics.replace("\r\n ", "").replace("\r\n\t", "").replace("\n ", "").replace("\n\t", "")
                .split("\r?\n");
        for (String line : lines) {
            if (line.equals("BEGIN:VEVENT")) {
                cur = new Raw();
                continue;
            }
            if (cur == null) continue;
            if (line.equals("END:VEVENT")) {
                if (cur.start > 0) {
                    if (cur.end <= cur.start) cur.end = cur.start + (cur.allDay ? 86400000L : 3600000L);
                    raws.add(cur);
                }
                cur = null;
                continue;
            }
            int colon = line.indexOf(':');
            if (colon < 0) continue;
            String left = line.substring(0, colon), value = line.substring(colon + 1);
            String name = left, params = "";
            int semi = left.indexOf(';');
            if (semi >= 0) {
                name = left.substring(0, semi);
                params = left.substring(semi + 1);
            }
            switch (name) {
                case "UID": cur.uid = value; break;
                case "SUMMARY": cur.title = unescape(value); break;
                case "LOCATION": cur.location = unescape(value); break;
                case "STATUS": cur.status = value; break;
                case "RRULE": cur.rrule = value; break;
                case "DTSTART": {
                    cur.allDay = params.contains("VALUE=DATE") && !params.contains("VALUE=DATE-TIME") || value.length() == 8;
                    cur.tz = tzOf(params);
                    cur.start = time(value, params);
                    break;
                }
                case "DTEND": cur.end = time(value, params); break;
                case "RECURRENCE-ID": cur.recurrenceId = time(value, params); break;
                case "EXDATE":
                    for (String v : value.split(",")) cur.exdates.add(time(v, params));
                    break;
            }
        }

        // instances moved or cancelled by RECURRENCE-ID entries replace the generated ones
        Map<String, Set<Long>> overridden = new HashMap<>();
        for (Raw r : raws) {
            if (r.recurrenceId > 0) {
                Set<Long> s = overridden.get(r.uid);
                if (s == null) overridden.put(r.uid, s = new HashSet<>());
                s.add(r.recurrenceId);
            }
        }

        List<Event> out = new ArrayList<>();
        for (Raw r : raws) {
            if ("CANCELLED".equals(r.status)) continue;
            long dur = r.end - r.start;
            if (r.rrule == null || r.recurrenceId > 0) {
                if (r.end > from && r.start < to) out.add(event(r, r.start, dur));
                continue;
            }
            Set<Long> skip = new HashSet<>(r.exdates);
            Set<Long> ov = overridden.get(r.uid);
            if (ov != null) skip.addAll(ov);
            for (long s : expand(r, to)) {
                if (skip.contains(s)) continue;
                if (s + dur > from && s < to) out.add(event(r, s, dur));
            }
        }
        Collections.sort(out, new Comparator<Event>() {
            public int compare(Event a, Event b) {
                if (a.allDay != b.allDay && sameDay(a.start, b.start)) return a.allDay ? -1 : 1;
                return Long.compare(a.start, b.start);
            }
        });
        return out;
    }

    private static Event event(Raw r, long start, long dur) {
        Event e = new Event();
        e.start = start;
        e.end = start + dur;
        e.allDay = r.allDay;
        e.title = r.title.length() > 0 ? r.title : "(no title)";
        e.location = r.location;
        return e;
    }

    static boolean sameDay(long a, long b) {
        Calendar x = Calendar.getInstance(), y = Calendar.getInstance();
        x.setTimeInMillis(a);
        y.setTimeInMillis(b);
        return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR);
    }

    // ------------------------------------------------------------------ recurrence
    private static final String[] WD = {"SU", "MO", "TU", "WE", "TH", "FR", "SA"};

    /** Occurrence start times up to `to` (FREQ DAILY/WEEKLY/MONTHLY/YEARLY, INTERVAL, COUNT, UNTIL, BYDAY). */
    static List<Long> expand(Raw r, long to) {
        Map<String, String> rule = new HashMap<>();
        for (String part : r.rrule.split(";")) {
            int e = part.indexOf('=');
            if (e > 0) rule.put(part.substring(0, e), part.substring(e + 1));
        }
        String freq = rule.containsKey("FREQ") ? rule.get("FREQ") : "";
        int interval = 1, count = Integer.MAX_VALUE;
        try {
            if (rule.containsKey("INTERVAL")) interval = Math.max(1, Integer.parseInt(rule.get("INTERVAL")));
            if (rule.containsKey("COUNT")) count = Integer.parseInt(rule.get("COUNT"));
        } catch (Exception ignored) {
        }
        long until = rule.containsKey("UNTIL") ? time(rule.get("UNTIL"), "") : Long.MAX_VALUE;
        if (rule.containsKey("UNTIL") && rule.get("UNTIL").length() == 8) until += 86399999L; // date-only UNTIL is inclusive
        String byday = rule.get("BYDAY");

        TimeZone tz = r.tz != null ? r.tz : (r.allDay ? TimeZone.getDefault() : TimeZone.getDefault());
        Calendar base = Calendar.getInstance(tz);
        base.setTimeInMillis(r.start);
        List<Long> out = new ArrayList<>();
        int n = 0, guard = 0;
        long limit = Math.min(until, to);

        if (freq.equals("WEEKLY") && byday != null) {
            List<Integer> days = new ArrayList<>();
            for (String d : byday.split(",")) {
                for (int i = 0; i < 7; i++) if (d.endsWith(WD[i])) days.add(i + 1);
            }
            Calendar week = (Calendar) base.clone();
            week.setFirstDayOfWeek(Calendar.MONDAY);
            week.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY);
            if (week.getTimeInMillis() > base.getTimeInMillis()) week.add(Calendar.DAY_OF_YEAR, -7);
            while (guard++ < 3000) {
                for (int i = 0; i < 7; i++) {
                    Calendar d = (Calendar) week.clone();
                    d.add(Calendar.DAY_OF_YEAR, i);
                    if (!days.contains(d.get(Calendar.DAY_OF_WEEK))) continue;
                    long t = d.getTimeInMillis();
                    if (t < r.start) continue;
                    if (t > limit || n >= count) return out;
                    out.add(t);
                    n++;
                }
                week.add(Calendar.WEEK_OF_YEAR, interval);
                if (week.getTimeInMillis() > limit) return out;
            }
            return out;
        }

        if (freq.equals("MONTHLY") && byday != null && byday.matches("-?\\d[A-Z]{2}")) {
            int ord = Integer.parseInt(byday.substring(0, byday.length() - 2));
            int wd = 0;
            for (int i = 0; i < 7; i++) if (byday.endsWith(WD[i])) wd = i + 1;
            Calendar m = (Calendar) base.clone();
            m.set(Calendar.DAY_OF_MONTH, 1);
            while (guard++ < 3000) {
                Calendar d = (Calendar) m.clone();
                d.set(Calendar.DAY_OF_WEEK, wd);
                d.set(Calendar.DAY_OF_WEEK_IN_MONTH, ord);
                long t = d.getTimeInMillis();
                if (t >= r.start) {
                    if (t > limit || n >= count) return out;
                    out.add(t);
                    n++;
                }
                m.add(Calendar.MONTH, interval);
                if (m.getTimeInMillis() > limit) return out;
            }
            return out;
        }

        int field;
        switch (freq) {
            case "DAILY": field = Calendar.DAY_OF_YEAR; break;
            case "WEEKLY": field = Calendar.WEEK_OF_YEAR; break;
            case "MONTHLY": field = Calendar.MONTH; break;
            case "YEARLY": field = Calendar.YEAR; break;
            default:
                out.add(r.start);
                return out;
        }
        int k = 0;
        while (guard++ < 5000) {
            Calendar d = (Calendar) base.clone();
            d.add(field, k * interval); // from the base each time, so the 31st doesn't drift
            long t = d.getTimeInMillis();
            if (t > limit || n >= count) break;
            if (field != Calendar.MONTH || d.get(Calendar.DAY_OF_MONTH) == base.get(Calendar.DAY_OF_MONTH)) {
                out.add(t);
                n++;
            }
            k++;
        }
        return out;
    }

    // ------------------------------------------------------------------ values
    private static TimeZone tzOf(String params) {
        for (String p : params.split(";")) {
            if (p.startsWith("TZID=")) return zone(p.substring(5).replace("\"", "").trim());
        }
        return null;
    }

    /** Windows / Outlook zone names → IANA (Outlook and Exchange calendars use these). */
    private static final String[][] WINDOWS = {
            {"Central Europe Standard Time", "Europe/Budapest"}, {"Central European Standard Time", "Europe/Warsaw"},
            {"W. Europe Standard Time", "Europe/Berlin"}, {"Romance Standard Time", "Europe/Paris"},
            {"GMT Standard Time", "Europe/London"}, {"Greenwich Standard Time", "Atlantic/Reykjavik"},
            {"E. Europe Standard Time", "Europe/Chisinau"}, {"FLE Standard Time", "Europe/Kiev"},
            {"GTB Standard Time", "Europe/Bucharest"}, {"Russian Standard Time", "Europe/Moscow"},
            {"Turkey Standard Time", "Europe/Istanbul"}, {"UTC", "UTC"}, {"Coordinated Universal Time", "UTC"},
            {"Eastern Standard Time", "America/New_York"}, {"Central Standard Time", "America/Chicago"},
            {"Mountain Standard Time", "America/Denver"}, {"Pacific Standard Time", "America/Los_Angeles"},
            {"China Standard Time", "Asia/Shanghai"}, {"Tokyo Standard Time", "Asia/Tokyo"},
            {"India Standard Time", "Asia/Kolkata"}, {"AUS Eastern Standard Time", "Australia/Sydney"},
    };

    /** A zone for a TZID. Unknown names fall back to the clock's own zone, never to UTC (that put events 1 h off). */
    static TimeZone zone(String id) {
        if (id.startsWith("/")) id = id.replaceFirst("^/[^/]+/[^/]+/", ""); // "/mozilla.org/20050126_1/Europe/Zagreb"
        for (String known : TimeZone.getAvailableIDs()) if (known.equals(id)) return TimeZone.getTimeZone(id);
        for (String[] w : WINDOWS) if (w[0].equalsIgnoreCase(id)) return TimeZone.getTimeZone(w[1]);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:UTC|GMT)\\s*([+-])(\\d{1,2}):?(\\d{2})?").matcher(id);
        if (m.find()) { // "(UTC+01:00) Amsterdam, Berlin, …": the local zone if it has that standard offset
            int off = (m.group(1).equals("-") ? -1 : 1)
                    * (Integer.parseInt(m.group(2)) * 3600000 + (m.group(3) != null ? Integer.parseInt(m.group(3)) * 60000 : 0));
            if (TimeZone.getDefault().getRawOffset() == off) return TimeZone.getDefault();
            String[] ids = TimeZone.getAvailableIDs(off);
            for (String x : ids) if (x.startsWith("Europe/")) return TimeZone.getTimeZone(x);
            if (ids.length > 0) return TimeZone.getTimeZone(ids[0]);
        }
        return TimeZone.getDefault();
    }

    /** 20261205, 20261205T093000, 20261205T093000Z, with optional TZID param. */
    static long time(String v, String params) {
        try {
            v = v.trim();
            int y = Integer.parseInt(v.substring(0, 4)), mo = Integer.parseInt(v.substring(4, 6)), d = Integer.parseInt(v.substring(6, 8));
            int h = 0, mi = 0, s = 0;
            boolean utc = v.endsWith("Z");
            if (v.length() >= 15) {
                h = Integer.parseInt(v.substring(9, 11));
                mi = Integer.parseInt(v.substring(11, 13));
                s = Integer.parseInt(v.substring(13, 15));
            }
            TimeZone tz = utc ? TimeZone.getTimeZone("UTC") : tzOf(params);
            Calendar c = Calendar.getInstance(tz != null ? tz : TimeZone.getDefault());
            c.clear();
            c.set(y, mo - 1, d, h, mi, s);
            return c.getTimeInMillis();
        } catch (Exception e) {
            return 0;
        }
    }

    static String unescape(String s) {
        return s.replace("\\n", " ").replace("\\N", " ").replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\").trim();
    }
}
