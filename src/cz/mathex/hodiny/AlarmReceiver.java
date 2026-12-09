package cz.mathex.hodiny;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.List;

/** Rings the alarm + re-plans after a reboot / time change / app update. */
public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (App.CHECK.equals(i.getAction())) {
            Alarms.schedule(c);
            Prefs.get(c).edit().putString("last_check",
                    new java.text.SimpleDateFormat("d/M HH:mm", java.util.Locale.US).format(new java.util.Date())).apply();
            return;
        }
        if ("cz.mathex.hodiny.SUNRISE".equals(i.getAction())) return; // light removed
        if (Timers.FIRE.equals(i.getAction())) {
            Timers.Timer t = Timers.finish(c, i.getIntExtra("timer", 0));
            if (t != null) RingService.startTimer(c, t.title());
            return;
        }
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())) {
            Alarms.schedule(c);
            Timers.reschedule(c);
            // after an update Android leaves you in the app switcher: open the home screen again
            // (allowed from the background because Hodiny may draw over other apps)
            try {
                c.startActivity(new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) {
            }
            return;
        }
        if (!"cz.mathex.hodiny.FIRE".equals(i.getAction())) {
            Alarms.schedule(c);
            if (Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) Timers.reschedule(c);
            return;
        }
        int id = i.getIntExtra("id", 0);
        if (id == Alarms.SNOOZE_ID) {
            id = Alarms.snoozeOf(c);
            Alarms.clearSnooze(c);
        } else {
            Prefs.get(c).edit().putInt("auto_snoozes", 0).apply(); // a new alarm, not a snooze
            List<Alarms.Alarm> list = Alarms.load(c);
            Alarms.Alarm a = Alarms.find(list, id);
            if (a != null && a.days == 0) a.on = false; // a one-time alarm switches itself off after ringing
            Alarms.save(c, list); // also schedules the next one
        }
        Alarms.schedule(c);
        RingService.start(c, id); // sound – independent of the screen
        try {
            c.startActivity(new Intent(c, RingActivity.class).putExtra("alarm_id", id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NO_USER_ACTION));
        } catch (Exception ignored) {
            // the screen can also be opened from the notification; it rings either way
        }
    }
}
