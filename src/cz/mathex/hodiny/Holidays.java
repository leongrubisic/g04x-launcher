package cz.mathex.hodiny;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** Croatian public holidays (Zakon o blagdanima, from 2020), names in English. */
final class Holidays {
    private Holidays() {
    }

    /** Easter Sunday (Gregorian, anonymous algorithm). */
    static Calendar easter(int year) {
        int a = year % 19, b = year / 100, c = year % 100, d = b / 4, e = b % 4;
        int f = (b + 8) / 25, g = (b - f + 1) / 3, h = (19 * a + b - d - g + 15) % 30;
        int i = c / 4, k = c % 4, l = (32 + 2 * e + 2 * i - h - k) % 7;
        int m = (a + 11 * h + 22 * l) / 451;
        int month = (h + l - 7 * m + 114) / 31, day = (h + l - 7 * m + 114) % 31 + 1;
        Calendar cal = Calendar.getInstance();
        cal.clear();
        cal.set(year, month - 1, day);
        return cal;
    }

    /** Holiday name for that date, or null. */
    static String name(Calendar date) {
        int y = date.get(Calendar.YEAR), mo = date.get(Calendar.MONTH) + 1, d = date.get(Calendar.DAY_OF_MONTH);
        int md = mo * 100 + d;
        switch (md) {
            case 101: return "New Year's Day";
            case 106: return "Epiphany";
            case 501: return "Labour Day";
            case 530: return "Statehood Day";
            case 622: return "Anti-Fascist Struggle Day";
            case 805: return "Victory Day";
            case 815: return "Assumption Day";
            case 1101: return "All Saints' Day";
            case 1118: return "Remembrance Day";
            case 1225: return "Christmas";
            case 1226: return "St Stephen's Day";
        }
        Calendar e = easter(y);
        int doy = date.get(Calendar.DAY_OF_YEAR), edoy = e.get(Calendar.DAY_OF_YEAR);
        if (doy == edoy) return "Easter";
        if (doy == edoy + 1) return "Easter Monday";
        if (doy == edoy + 60) return "Corpus Christi";
        return null;
    }

    /** Chips for today .. day after tomorrow, e.g. "today: Statehood Day". */
    static List<String> upcoming(Calendar from) {
        List<String> out = new ArrayList<>();
        String[] when = {"today", "tomorrow", "in 2 days"};
        for (int i = 0; i < 3; i++) {
            Calendar c = (Calendar) from.clone();
            c.add(Calendar.DAY_OF_YEAR, i);
            String n = name(c);
            if (n != null) out.add(when[i] + ": " + n);
        }
        return out;
    }
}
