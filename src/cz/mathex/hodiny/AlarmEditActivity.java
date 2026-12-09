package cz.mathex.hodiny;

import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * New / edited alarm in two steps:
 * 1) time on spinning wheels (hours, minutes), 2) once / repeat on days,
 * 3) options: title, sound, volume, snooze length, gentle start.
 */
public class AlarmEditActivity extends BaseActivity {
    /** Never jumps back to standby while you're changing things here. */
    @Override
    protected boolean keepAwake() {
        return true;
    }

    private int id = -1;
    private int days;
    private WheelView hours, minutes;
    private TextView when1, when2;
    private LinearLayout step1, step2, step3, daysBox, opts;
    private TextView when3;
    private android.widget.EditText titleEdit;
    private String sound = "";
    private int volume = -1, snooze = 0, fade = -1;
    private TextView onceBtn, repeatBtn;
    private final TextView[] dayViews = new TextView[7];

    private int px(float f) {
        return Ui.px(this, f);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.loadFonts(this);
        id = getIntent().getIntExtra("id", -1);
        Alarms.Alarm a = id >= 0 ? Alarms.find(Alarms.load(this), id) : null;
        if (a == null) id = -1;
        int h0 = a != null ? a.hour : Prefs.get(this).getInt("last_h", 7);
        int m0 = a != null ? a.minute : Prefs.get(this).getInt("last_m", 0);
        days = a != null ? a.days : 0;
        if (a != null) {
            sound = a.sound;
            volume = a.volume;
            snooze = a.snooze;
            fade = a.fade;
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);

        // ---------- step 1: time
        step1 = Ui.box(this, true);
        step1.setPadding(px(.0625f), px(.04f), px(.0625f), px(.04f));
        when1 = Ui.text(this, "", .042f, Ui.AMBER);
        when1.setGravity(Gravity.CENTER_HORIZONTAL);
        step1.addView(when1, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout wheels = Ui.box(this, false);
        wheels.setGravity(Gravity.CENTER);
        hours = new WheelView(this, 24, h0);
        minutes = new WheelView(this, 60, m0);
        WheelView.Listener l = new WheelView.Listener() {
            public void onValue(int v) {
                updateWhen();
            }
        };
        hours.setListener(l);
        minutes.setListener(l);
        wheels.addView(hours, new LinearLayout.LayoutParams(px(.42f), -1));
        TextView colon = Ui.text(this, ":", .15f, Ui.INK);
        colon.setTypeface(Ui.display());
        colon.setPadding(px(.04f), 0, px(.04f), px(.03f));
        wheels.addView(colon);
        wheels.addView(minutes, new LinearLayout.LayoutParams(px(.42f), -1));
        LinearLayout.LayoutParams wl = Ui.lp(-1, 0, 1f);
        wl.topMargin = px(.015f);
        wl.bottomMargin = px(.02f);
        step1.addView(wheels, wl);

        LinearLayout b1 = Ui.box(this, false);
        b1.addView(button("Cancel", Ui.TILE, Ui.INK, new Runnable() {
            public void run() {
                finish();
            }
        }), Ui.lp(0, -1, 1f));
        LinearLayout.LayoutParams nl = Ui.lp(0, -1, 1.6f);
        nl.leftMargin = px(.03f);
        b1.addView(button("Next  ›", Ui.AMBER, Ui.ON_AMBER, new Runnable() {
            public void run() {
                showStep(2);
            }
        }), nl);
        step1.addView(b1, new LinearLayout.LayoutParams(-1, px(.15f)));
        root.addView(step1, new FrameLayout.LayoutParams(-1, -1));

        // ---------- step 2: once / days
        step2 = Ui.box(this, true);
        step2.setPadding(px(.0625f), px(.04f), px(.0625f), px(.04f));
        when2 = Ui.text(this, "", .042f, Ui.AMBER);
        when2.setGravity(Gravity.CENTER_HORIZONTAL);
        step2.addView(when2, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout seg = Ui.box(this, false);
        onceBtn = segment("Once", new Runnable() {
            public void run() {
                days = 0;
                render2();
            }
        });
        repeatBtn = segment("Repeat", new Runnable() {
            public void run() {
                if (days == 0) days = 0x1F; // default Mon–Fri
                render2();
            }
        });
        seg.addView(onceBtn, Ui.lp(0, -1, 1f));
        LinearLayout.LayoutParams rl = Ui.lp(0, -1, 1f);
        rl.leftMargin = px(.025f);
        seg.addView(repeatBtn, rl);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, px(.13f));
        sl.topMargin = px(.03f);
        step2.addView(seg, sl);

        daysBox = Ui.box(this, true);
        LinearLayout dayRow = Ui.box(this, false);
        for (int i = 0; i < 7; i++) {
            final int bit = 1 << i;
            TextView d = Ui.text(this, Alarms.DAY_NAMES[i], .042f, Ui.INK);
            d.setTypeface(Ui.medium());
            d.setGravity(Gravity.CENTER);
            d.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    days ^= bit;
                    render2();
                }
            });
            dayViews[i] = d;
            LinearLayout.LayoutParams dl = Ui.lp(0, -1, 1f);
            if (i > 0) dl.leftMargin = px(.017f);
            dayRow.addView(d, dl);
        }
        daysBox.addView(dayRow, new LinearLayout.LayoutParams(-1, px(.115f)));
        LinearLayout quick = Ui.box(this, false);
        quick.addView(chip("Mon – Fri", 0x1F), Ui.lp(0, -1, 1f));
        quick.addView(chip("Weekend", 0x60), marginLeft(Ui.lp(0, -1, 1f)));
        quick.addView(chip("Every day", 0x7F), marginLeft(Ui.lp(0, -1, 1f)));
        LinearLayout.LayoutParams ql = new LinearLayout.LayoutParams(-1, px(.09f));
        ql.topMargin = px(.017f);
        daysBox.addView(quick, ql);
        LinearLayout.LayoutParams dbl = new LinearLayout.LayoutParams(-1, -2);
        dbl.topMargin = px(.025f);
        step2.addView(daysBox, dbl);


        step2.addView(new View(this), Ui.lp(-1, 0, 1f));

        LinearLayout b2 = Ui.box(this, false);
        b2.addView(button("‹  Time", Ui.TILE, Ui.INK, new Runnable() {
            public void run() {
                showStep(1);
            }
        }), Ui.lp(0, -1, 1f));
        LinearLayout.LayoutParams ol = Ui.lp(0, -1, 1f);
        ol.leftMargin = px(.025f);
        b2.addView(button("Options  ›", Ui.TILE, Ui.AMBER, new Runnable() {
            public void run() {
                showStep(3);
            }
        }), ol);
        LinearLayout.LayoutParams svl = Ui.lp(0, -1, 1.2f);
        svl.leftMargin = px(.025f);
        b2.addView(button("Save", Ui.AMBER, Ui.ON_AMBER, new Runnable() {
            public void run() {
                save();
            }
        }), svl);
        step2.addView(b2, new LinearLayout.LayoutParams(-1, px(.15f)));
        root.addView(step2, new FrameLayout.LayoutParams(-1, -1));

        // ---------- step 3: options
        step3 = Ui.box(this, true);
        step3.setPadding(px(.0625f), px(.04f), px(.0625f), px(.04f));
        when3 = Ui.text(this, "", .042f, Ui.AMBER);
        when3.setGravity(Gravity.CENTER_HORIZONTAL);
        step3.addView(when3, new LinearLayout.LayoutParams(-1, -2));
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout body = Ui.box(this, true);
        sv.addView(body);
        LinearLayout.LayoutParams svp = Ui.lp(-1, 0, 1f);
        svp.topMargin = px(.02f);
        svp.bottomMargin = px(.025f);
        step3.addView(sv, svp);

        body.addView(label("Title"));
        titleEdit = new android.widget.EditText(this);
        titleEdit.setSingleLine(true);
        titleEdit.setText(a != null ? a.label : "");
        titleEdit.setHint("Alarm");
        titleEdit.setTypeface(Ui.regular());
        titleEdit.setTextColor(Ui.INK);
        titleEdit.setHintTextColor(Ui.FAINT);
        titleEdit.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.base(this) * .045f);
        titleEdit.setBackground(Ui.round(Ui.TILE, px(.03f)));
        titleEdit.setPadding(px(.035f), px(.025f), px(.035f), px(.025f));
        titleEdit.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        titleEdit.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(30)});
        titleEdit.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int aid, android.view.KeyEvent ev) {
                hideKeyboard();
                return true;
            }
        });
        body.addView(titleEdit, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout presets = Ui.box(this, false);
        for (final String t : new String[]{"Wake up", "Work", "School", "Gym", "Nap"}) {
            TextView ch = Ui.text(this, t, .034f, Ui.SOFT);
            ch.setGravity(Gravity.CENTER);
            ch.setSingleLine(true);
            ch.setBackground(Ui.tile(this, Ui.TILE, .035f));
            ch.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    titleEdit.setText(t);
                    hideKeyboard();
                }
            });
            LinearLayout.LayoutParams cl = Ui.lp(0, -1, 1f);
            if (presets.getChildCount() > 0) cl.leftMargin = px(.012f);
            presets.addView(ch, cl);
        }
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-1, px(.085f));
        pl.topMargin = px(.015f);
        body.addView(presets, pl);
        opts = Ui.box(this, true);
        body.addView(opts, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout b3 = Ui.box(this, false);
        b3.addView(button("‹  Days", Ui.TILE, Ui.INK, new Runnable() {
            public void run() {
                showStep(2);
            }
        }), Ui.lp(0, -1, 1f));
        if (id >= 0) {
            LinearLayout.LayoutParams dl = Ui.lp(0, -1, 1f);
            dl.leftMargin = px(.025f);
            b3.addView(button("Delete", Ui.TILE, Ui.BAD, new Runnable() {
                public void run() {
                    delete();
                }
            }), dl);
        }
        LinearLayout.LayoutParams s3 = Ui.lp(0, -1, 1.2f);
        s3.leftMargin = px(.025f);
        b3.addView(button("Save", Ui.AMBER, Ui.ON_AMBER, new Runnable() {
            public void run() {
                save();
            }
        }), s3);
        step3.addView(b3, new LinearLayout.LayoutParams(-1, px(.15f)));
        root.addView(step3, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);
        showStep(1);
        updateWhen();
    }

    private LinearLayout.LayoutParams marginLeft(LinearLayout.LayoutParams p) {
        p.leftMargin = px(.017f);
        return p;
    }

    private TextView button(String text, int bg, int fg, final Runnable r) {
        TextView t = Ui.text(this, text, .048f, fg);
        t.setTypeface(Ui.medium());
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.tile(this, bg, .046f));
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                r.run();
            }
        });
        return t;
    }

    private TextView segment(String text, final Runnable r) {
        TextView t = Ui.text(this, text, .046f, Ui.INK);
        t.setTypeface(Ui.medium());
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                r.run();
            }
        });
        return t;
    }

    private TextView chip(String text, final int mask) {
        TextView t = Ui.text(this, text, .036f, Ui.SOFT);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.tile(this, Ui.TILE, .04f));
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                days = mask;
                render2();
            }
        });
        return t;
    }

    private void showStep(int n) {
        step1.setVisibility(n == 1 ? View.VISIBLE : View.GONE);
        step2.setVisibility(n == 2 ? View.VISIBLE : View.GONE);
        step3.setVisibility(n == 3 ? View.VISIBLE : View.GONE);
        if (n != 3) {
            hideKeyboard();
            AlarmSounds.stopPreview();
        }
        if (n == 2) render2();
        if (n == 3) render3();
    }

    private Alarms.Alarm current() {
        hours.finish();
        minutes.finish();
        Alarms.Alarm a = new Alarms.Alarm();
        a.hour = hours.getValue();
        a.minute = minutes.getValue();
        a.days = days;
        a.on = true;
        return a;
    }

    private void updateWhen() {
        Alarms.Alarm a = current();
        String w = "rings " + whenText(Alarms.nextTrigger(a, System.currentTimeMillis()));
        when1.setText(w);
        when2.setText(a.timeText() + "  ·  " + w.replace("rings ", ""));
        if (when3 != null) when3.setText(a.timeText() + "  ·  " + a.daysText());
    }

    private void render2() {
        boolean repeat = days != 0;
        onceBtn.setBackground(Ui.round(repeat ? Ui.TILE : Ui.AMBER, px(.046f)));
        onceBtn.setTextColor(repeat ? Ui.INK : Ui.ON_AMBER);
        repeatBtn.setBackground(Ui.round(repeat ? Ui.AMBER : Ui.TILE, px(.046f)));
        repeatBtn.setTextColor(repeat ? Ui.ON_AMBER : Ui.INK);
        daysBox.setVisibility(repeat ? View.VISIBLE : View.INVISIBLE);
        for (int i = 0; i < 7; i++) {
            boolean on = (days & (1 << i)) != 0;
            dayViews[i].setBackground(Ui.round(on ? Ui.AMBER : Ui.TILE, px(.035f)));
            dayViews[i].setTextColor(on ? Ui.ON_AMBER : Ui.INK);
        }
        updateWhen();
    }

    private static String whenText(long t) {
        if (t < 0) return "–";
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        Calendar today = Calendar.getInstance();
        int diff = c.get(Calendar.DAY_OF_YEAR) - today.get(Calendar.DAY_OF_YEAR);
        if (c.get(Calendar.YEAR) != today.get(Calendar.YEAR)) diff = 1;
        String day = diff == 0 ? "today" : diff == 1 ? "tomorrow"
                : new java.text.SimpleDateFormat("EEEE", Locale.ENGLISH).format(c.getTime());
        int m = c.get(Calendar.MINUTE);
        return day + " at " + c.get(Calendar.HOUR_OF_DAY) + ":" + (m < 10 ? "0" : "") + m;
    }

    private void save() {
        List<Alarms.Alarm> all = Alarms.load(this);
        Alarms.Alarm a = id >= 0 ? Alarms.find(all, id) : null;
        if (a == null) {
            a = new Alarms.Alarm();
            a.id = Alarms.newId(this);
            all.add(a);
        }
        Alarms.Alarm c = current();
        a.hour = c.hour;
        a.minute = c.minute;
        a.days = c.days;
        a.on = true;
        a.label = titleEdit.getText().toString().trim();
        a.sound = sound;
        a.volume = volume;
        a.snooze = snooze;
        a.fade = fade;
        AlarmSounds.stopPreview();
        Prefs.get(this).edit().putInt("last_h", a.hour).putInt("last_m", a.minute).apply();
        Alarms.save(this, all);
        long t = Alarms.nextTrigger(a, System.currentTimeMillis());
        if (t > 0) {
            long min = (t - System.currentTimeMillis()) / 60000 + 1;
            String s = min >= 60 ? (min / 60) + " h " + (min % 60) + " min" : min + " min";
            Toast.makeText(this, "Alarm rings in " + s, Toast.LENGTH_SHORT).show();
        }
        finish();
    }

    @Override
    protected void onPause() {
        super.onPause();
        AlarmSounds.stopPreview();
    }

    private TextView label(String s) {
        TextView l = Ui.text(this, s, .034f, Ui.DIM);
        l.setPadding(0, px(.028f), 0, px(.012f));
        return l;
    }

    private void hideKeyboard() {
        if (titleEdit == null) return;
        titleEdit.clearFocus();
        ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(titleEdit.getWindowToken(), 0);
    }

    private interface Pick {
        void pick(int i);
    }

    /** One row of choice chips. */
    private void choices(String[] names, int sel, final Pick pick) {
        LinearLayout row = Ui.box(this, false);
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            boolean on = i == sel;
            TextView t = Ui.text(this, names[i], .034f, on ? Ui.ON_AMBER : Ui.SOFT);
            if (on) t.setTypeface(Ui.medium());
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setBackground(Ui.tile(this, on ? Ui.AMBER : Ui.TILE, .035f));
            t.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    pick.pick(idx);
                    render3();
                }
            });
            LinearLayout.LayoutParams lp = Ui.lp(0, -1, 1f);
            if (i > 0) lp.leftMargin = px(.012f);
            row.addView(t, lp);
        }
        opts.addView(row, new LinearLayout.LayoutParams(-1, px(.085f)));
    }

    private static int index(int[] vals, int v) {
        for (int i = 0; i < vals.length; i++) if (vals[i] == v) return i;
        return 0;
    }

    private void render3() {
        opts.removeAllViews();
        final int[] vols = {-1, 40, 60, 80, 100};
        opts.addView(label("Volume"));
        choices(new String[]{"Default", "Quiet", "Medium", "Loud", "Max"}, index(vols, volume), new Pick() {
            public void pick(int i) {
                volume = vols[i];
            }
        });
        final int[] snoozes = {0, 5, 10, 15, 20};
        opts.addView(label("Snooze length"));
        choices(new String[]{"9 min", "5 min", "10 min", "15 min", "20 min"}, index(snoozes, snooze), new Pick() {
            public void pick(int i) {
                snooze = snoozes[i];
            }
        });
        final int[] fades = {-1, 0, 30, 60, 120};
        opts.addView(label("Gentle start (volume rises)"));
        choices(new String[]{"Default", "Off", "30 s", "1 min", "2 min"}, index(fades, fade), new Pick() {
            public void pick(int i) {
                fade = fades[i];
            }
        });
        opts.addView(label("Sound  (tap to hear it)"));
        soundRow("Default  (Settings → Alarm)", "");
        for (AlarmSounds.Sound snd : AlarmSounds.list(this)) soundRow((snd.uploaded ? "♪  " : "") + snd.name, snd.id);
        TextView n = Ui.text(this, "Add your own sounds from the web panel (Alarms → Sounds).", .032f, Ui.FAINT);
        n.setPadding(0, px(.02f), 0, 0);
        opts.addView(n);
    }

    private void soundRow(String title, final String sid) {
        boolean sel = sid.equals(sound);
        TextView t = Ui.text(this, (sel ? "●  " : "○  ") + title, .04f, sel ? Ui.AMBER : Ui.INK);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setBackground(Ui.tile(this, Ui.TILE, .03f));
        t.setPadding(px(.035f), px(.022f), px(.035f), px(.022f));
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sound = sid;
                AlarmSounds.preview(AlarmEditActivity.this, sid);
                render3();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = px(.01f);
        opts.addView(t, lp);
    }

    private void delete() {
        List<Alarms.Alarm> all = Alarms.load(this);
        Alarms.Alarm a = Alarms.find(all, id);
        if (a != null) all.remove(a);
        Alarms.save(this, all);
        finish();
    }
}
