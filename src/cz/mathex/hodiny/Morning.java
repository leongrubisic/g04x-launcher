package cz.mathex.hodiny;

import android.content.Context;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** The spoken morning summary: time, weather, warnings, sea and wind, holidays and today's calendar. */
final class Morning {
    private Morning() {
    }

    static boolean enabled(Context c) {
        return Prefs.get(c).getBoolean("morning_summary", true);
    }

    /** Call on the main thread (reads the live calendar). */
    static String text(Context c) {
        Calendar now = Calendar.getInstance();
        int hr = now.get(Calendar.HOUR_OF_DAY);
        StringBuilder s = new StringBuilder(hr < 12 ? "Good morning. " : hr < 18 ? "Good afternoon. " : "Good evening. ");
        s.append("It's ").append(now.get(Calendar.HOUR_OF_DAY)).append(":").append(now.get(Calendar.MINUTE) < 10 ? "0" : "")
                .append(now.get(Calendar.MINUTE)).append(", ")
                .append(new SimpleDateFormat("EEEE d MMMM", Locale.ENGLISH).format(new Date())).append(". ");
        String holiday = Holidays.name(now);
        if (holiday != null) s.append("Today is ").append(holiday).append(". ");
        try {
            JSONObject m = new JSONObject(Prefs.get(c).getString("wx_model", "{}"));
            if (m.has("temp")) {
                s.append("In ").append(m.optString("place")).append(" it's ").append(Math.round(m.getDouble("temp")))
                        .append(" degrees, ").append(m.optString("desc"));
                if (m.has("hi")) s.append(", today up to ").append(Math.round(m.getDouble("hi")));
                String rain = m.optString("rain");
                if (rain.length() > 0) s.append(", ").append(rain.replace("%", " percent"));
                s.append(". ");
            }
        } catch (Exception ignored) {
        }
        for (Warnings.Warning w : Warnings.active(c)) s.append("Warning: ").append(w.text()).append(". ");
        String sea = Sea.enabled(c) ? Sea.spoken(c) : null;
        if (sea != null) s.append(sea).append(" ");
        List<String> ev = MainActivity.todayEvents();
        if (ev.isEmpty()) s.append("Nothing on your calendar today.");
        else {
            s.append(ev.size() == 1 ? "On your calendar: " : "On your calendar today: ");
            for (int i = 0; i < ev.size() && i < 5; i++) {
                if (i > 0) s.append(i == ev.size() - 1 || i == 4 ? ", and " : ", ");
                s.append(ev.get(i));
            }
            s.append(".");
        }
        return s.toString().replace("°", " degrees");
    }
}
