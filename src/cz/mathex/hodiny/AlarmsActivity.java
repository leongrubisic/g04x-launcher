package cz.mathex.hodiny;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Alarms and timers, two tabs.
 * Alarms: tap = edit, ON/OFF on the right, "+ New" at the top.
 * Timers: running timers (pause, +1 min, cancel), quick starts and a custom time.
 */
public class AlarmsActivity extends BaseActivity {
    private LinearLayout list;
    private TextView tabAlarms, tabTimers, newBtn;
    private boolean timersTab;
    private int custom = 5 * 60; // seconds on the custom timer
    private TextView customView;
    private final List<TextView> countdowns = new ArrayList<TextView>();
    private final List<Integer> countdownIds = new ArrayList<Integer>();
    private final Handler h = new Handler(Looper.getMainLooper());
    private String timerShape = "";

    private final Runnable tick = new Runnable() {
        public void run() {
            if (timersTab) {
                List<Timers.Timer> all = Timers.load(AlarmsActivity.this);
                if (!shape(all).equals(timerShape)) render(); // one ended or was added (voice, web)
                else {
                    long now = System.currentTimeMillis();
                    for (int i = 0; i < countdowns.size(); i++) {
                        Timers.Timer t = Timers.find(all, countdownIds.get(i));
                        if (t != null) countdowns.get(i).setText(Timers.clock(t.remaining(now)));
                    }
                }
            }
            h.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        timersTab = "timers".equals(getIntent().getStringExtra("tab"));
        LinearLayout root = Ui.box(this, true);
        root.setBackgroundColor(Ui.BG);
        LinearLayout bar = Ui.bar(this, "", "+  New", new View.OnClickListener() {
            public void onClick(View v) {
                edit(null);
            }
        });
        newBtn = (TextView) bar.getChildAt(2);
        bar.removeViewAt(1);
        LinearLayout tabs = Ui.box(this, false);
        tabs.setGravity(Gravity.CENTER);
        tabAlarms = tab("Alarms", false);
        tabTimers = tab("Timers", true);
        tabs.addView(tabAlarms, new LinearLayout.LayoutParams(Ui.px(this, .2f), Ui.px(this, .085f)));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(Ui.px(this, .2f), Ui.px(this, .085f));
        tl.leftMargin = Ui.px(this, .015f);
        tabs.addView(tabTimers, tl);
        bar.addView(tabs, 1, Ui.lp(0, -2, 1f));
        root.addView(bar);
        ScrollView sv = new ScrollView(this);
        list = Ui.box(this, true);
        int pad = Ui.px(this, .04f);
        list.setPadding(pad, 0, pad, pad);
        sv.addView(list);
        root.addView(sv, Ui.lp(-1, 0, 1f));
        setContentView(root);
        Alarms.schedule(this);
    }

    private TextView tab(String name, final boolean timers) {
        TextView t = Ui.text(this, name, .04f, Ui.INK);
        t.setTypeface(Ui.medium());
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                timersTab = timers;
                render();
            }
        });
        return t;
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (i.hasExtra("tab")) timersTab = "timers".equals(i.getStringExtra("tab"));
    }

    @Override
    protected void onResume() {
        super.onResume();
        Ui.immersive(this);
        render();
        h.removeCallbacks(tick);
        h.postDelayed(tick, 500);
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacks(tick);
    }

    private void render() {
        list.removeAllViews();
        countdowns.clear();
        countdownIds.clear();
        int r = Ui.px(this, .04f);
        tabAlarms.setBackground(Ui.round(timersTab ? Ui.TILE : Ui.AMBER, r));
        tabAlarms.setTextColor(timersTab ? Ui.INK : Ui.ON_AMBER);
        tabTimers.setBackground(Ui.round(timersTab ? Ui.AMBER : Ui.TILE, r));
        tabTimers.setTextColor(timersTab ? Ui.ON_AMBER : Ui.INK);
        newBtn.setVisibility(timersTab ? View.INVISIBLE : View.VISIBLE);
        if (timersTab) renderTimers();
        else renderAlarms();
    }

    // ================================================================== alarms
    private void renderAlarms() {
        List<Alarms.Alarm> alarms = Alarms.load(this);
        if (alarms.isEmpty()) {
            TextView t = Ui.text(this, "No alarms yet.\nAdd one with \"+ New\" in the top right.", .05f, Ui.DIM);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Ui.px(this, .15f), 0, 0);
            list.addView(t, new LinearLayout.LayoutParams(-1, -2));
            return;
        }
        long sn = Alarms.snoozeAt(this);
        if (sn > System.currentTimeMillis()) {
            TextView t = Ui.text(this, "😴  snoozed until " + fmt(sn) + "  · tap to cancel", .045f, Ui.AMBER);
            t.setPadding(0, Ui.px(this, .02f), 0, Ui.px(this, .02f));
            t.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Alarms.clearSnooze(AlarmsActivity.this);
                    Alarms.schedule(AlarmsActivity.this);
                    render();
                }
            });
            list.addView(t);
        }
        for (final Alarms.Alarm a : alarms) {
            LinearLayout row = Ui.box(this, false);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Ui.tile(this));
            int p = Ui.px(this, .04f);
            row.setPadding(p, p / 2, p / 2, p / 2);
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    edit(a);
                }
            });

            LinearLayout txt = Ui.box(this, true);
            TextView time = Ui.text(this, a.timeText(), .13f, a.on ? Ui.INK : Ui.DIM);
            time.setTypeface(Ui.light());
            txt.addView(time);
            TextView sub = Ui.text(this, details(this, a), .045f, Ui.DIM);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            txt.addView(sub, Ui.top(this, .01f));
            row.addView(txt, Ui.lp(0, -2, 1f));

            TextView sw = Ui.text(this, a.on ? "ON" : "OFF", .05f, a.on ? Ui.ON_AMBER : Ui.DIM);
            sw.setTypeface(Ui.medium());
            sw.setGravity(Gravity.CENTER);
            sw.setBackground(Ui.round(a.on ? Ui.AMBER : Ui.TILE_PRESSED, Ui.px(this, .06f)));
            sw.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    toggle(AlarmsActivity.this, a.id);
                    render();
                }
            });
            row.addView(sw, new LinearLayout.LayoutParams(Ui.px(this, .22f), Ui.px(this, .12f)));

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = Ui.px(this, .03f);
            list.addView(row, lp);
        }
    }

    /** "Work · Mon – Fri · Helium" */
    static String details(android.content.Context c, Alarms.Alarm a) {
        StringBuilder b = new StringBuilder();
        if (a.label != null && a.label.trim().length() > 0) b.append(a.label.trim()).append("  ·  ");
        b.append(a.daysText());
        if (a.sound != null && a.sound.length() > 0) b.append("  ·  ♪ ").append(AlarmSounds.name(c, a.sound));
        return b.toString();
    }

    static void toggle(android.content.Context c, int id) {
        List<Alarms.Alarm> all = Alarms.load(c);
        Alarms.Alarm x = Alarms.find(all, id);
        if (x == null) return;
        x.on = !x.on;
        Alarms.save(c, all);
        if (x.on) {
            long t = Alarms.nextTrigger(x, System.currentTimeMillis());
            if (t > 0) {
                long min = (t - System.currentTimeMillis()) / 60000 + 1;
                String s = min >= 60 ? (min / 60) + " h " + (min % 60) + " min" : min + " min";
                Toast.makeText(c, "Alarm rings in " + s, Toast.LENGTH_SHORT).show();
            }
        }
    }

    private static String fmt(long t) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(t);
        int m = c.get(java.util.Calendar.MINUTE);
        return c.get(java.util.Calendar.HOUR_OF_DAY) + ":" + (m < 10 ? "0" : "") + m;
    }

    /** New (a == null) or existing alarm – its own screen with wheels. */
    private void edit(final Alarms.Alarm existing) {
        startActivity(new Intent(this, AlarmEditActivity.class)
                .putExtra("id", existing != null ? existing.id : -1));
    }

    // ================================================================== timers
    private static String shape(List<Timers.Timer> all) {
        StringBuilder b = new StringBuilder();
        for (Timers.Timer t : all) b.append(t.id).append(t.running ? 'r' : 'p').append(t.total).append(',');
        return b.toString();
    }

    private void renderTimers() {
        List<Timers.Timer> all = Timers.load(this);
        timerShape = shape(all);
        long now = System.currentTimeMillis();
        for (final Timers.Timer t : all) {
            LinearLayout row = Ui.box(this, false);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Ui.round(t.running ? Ui.AMBER_BG : Ui.TILE, Ui.px(this, .04f)));
            int p = Ui.px(this, .035f);
            row.setPadding(p, p / 2, p / 2, p / 2);
            LinearLayout txt = Ui.box(this, true);
            TextView cd = Ui.text(this, Timers.clock(t.remaining(now)), .11f, t.running ? Ui.AMBER : Ui.DIM);
            cd.setTypeface(Ui.light());
            txt.addView(cd);
            countdowns.add(cd);
            countdownIds.add(t.id);
            TextView sub = Ui.text(this, t.title() + "  ·  " + Timers.clock(t.total) + (t.running ? "" : "  ·  paused"),
                    .04f, Ui.DIM);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            txt.addView(sub);
            row.addView(txt, Ui.lp(0, -2, 1f));
            row.addView(small(t.running ? "❚❚" : "▶", Ui.INK, new Runnable() {
                public void run() {
                    if (t.running) Timers.pause(AlarmsActivity.this, t.id);
                    else Timers.resume(AlarmsActivity.this, t.id);
                }
            }), sq());
            row.addView(small("+1", Ui.INK, new Runnable() {
                public void run() {
                    Timers.addTime(AlarmsActivity.this, t.id, 60);
                }
            }), sq());
            row.addView(small("✕", Ui.BAD, new Runnable() {
                public void run() {
                    Timers.cancel(AlarmsActivity.this, t.id);
                }
            }), sq());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = Ui.px(this, .025f);
            list.addView(row, lp);
        }

        TextView q = Ui.text(this, all.isEmpty() ? "Start a timer" : "Another timer", .036f, Ui.DIM);
        q.setPadding(0, Ui.px(this, .035f), 0, Ui.px(this, .005f));
        list.addView(q);
        final int[] mins = {1, 3, 5, 10, 15, 20, 30, 45, 60};
        LinearLayout row = null;
        for (int i = 0; i < mins.length; i++) {
            if (i % 3 == 0) {
                row = Ui.box(this, false);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, Ui.px(this, .11f));
                rl.topMargin = Ui.px(this, .015f);
                list.addView(row, rl);
            }
            final int m = mins[i];
            TextView b = Ui.text(this, m == 60 ? "1 h" : m + " min", .045f, Ui.INK);
            b.setTypeface(Ui.medium());
            b.setGravity(Gravity.CENTER);
            b.setBackground(Ui.tile(this, Ui.TILE, .035f));
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    start(m * 60);
                }
            });
            LinearLayout.LayoutParams lp = Ui.lp(0, -1, 1f);
            if (i % 3 != 0) lp.leftMargin = Ui.px(this, .015f);
            row.addView(b, lp);
        }

        TextView ct = Ui.text(this, "Custom", .036f, Ui.DIM);
        ct.setPadding(0, Ui.px(this, .035f), 0, Ui.px(this, .01f));
        list.addView(ct);
        LinearLayout cr = Ui.box(this, false);
        cr.setGravity(Gravity.CENTER_VERTICAL);
        customView = Ui.text(this, Timers.clock(custom * 1000L), .1f, Ui.INK);
        customView.setTypeface(Ui.light());
        cr.addView(customView, Ui.lp(0, -2, 1f));
        TextView go = Ui.text(this, "Start", .048f, Ui.ON_AMBER);
        go.setTypeface(Ui.medium());
        go.setGravity(Gravity.CENTER);
        go.setBackground(Ui.tile(this, Ui.AMBER, .04f));
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                start(custom);
            }
        });
        cr.addView(go, new LinearLayout.LayoutParams(Ui.px(this, .3f), Ui.px(this, .12f)));
        list.addView(cr);
        LinearLayout adj = Ui.box(this, false);
        final int[] steps = {3600, 600, 60, 10, -60, 0};
        final String[] names = {"+1 h", "+10 min", "+1 min", "+10 s", "−1 min", "Clear"};
        for (int i = 0; i < steps.length; i++) {
            final int st = steps[i];
            TextView b = Ui.text(this, names[i], .034f, st == 0 ? Ui.DIM : Ui.SOFT);
            b.setGravity(Gravity.CENTER);
            b.setSingleLine(true);
            b.setBackground(Ui.tile(this, Ui.TILE, .035f));
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    custom = st == 0 ? 0 : Math.max(0, Math.min(24 * 3600 - 1, custom + st));
                    customView.setText(Timers.clock(custom * 1000L));
                }
            });
            LinearLayout.LayoutParams lp = Ui.lp(0, -1, 1f);
            if (i > 0) lp.leftMargin = Ui.px(this, .012f);
            adj.addView(b, lp);
        }
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, Ui.px(this, .09f));
        al.topMargin = Ui.px(this, .015f);
        list.addView(adj, al);
        TextView note = Ui.text(this, "Or say \"set a timer for ten minutes\". Name timers from the web panel.",
                .032f, Ui.FAINT);
        note.setPadding(0, Ui.px(this, .03f), 0, 0);
        list.addView(note);
    }

    private void start(int seconds) {
        if (seconds <= 0) return;
        if (Timers.add(this, seconds, null) == null) {
            Toast.makeText(this, "Up to " + Timers.MAX + " timers at once", Toast.LENGTH_SHORT).show();
            return;
        }
        Sounds.play(this, Sounds.TAP);
        render();
    }

    private LinearLayout.LayoutParams sq() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.px(this, .11f), Ui.px(this, .11f));
        lp.leftMargin = Ui.px(this, .015f);
        return lp;
    }

    private TextView small(String label, int color, final Runnable r) {
        TextView b = Ui.text(this, label, .042f, color);
        b.setTypeface(Ui.medium());
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.tile(this, Ui.TILE_PRESSED, .03f));
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                r.run();
                render();
            }
        });
        return b;
    }
}
