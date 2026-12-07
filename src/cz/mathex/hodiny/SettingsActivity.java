package cz.mathex.hodiny;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;

/**
 * Full-screen settings: sections on the left, their content on the right. Saved at once (no Save button).
 */
public class SettingsActivity extends BaseActivity {
    /** Never jumps back to standby while you're changing things here. */
    @Override
    protected boolean keepAwake() {
        return true;
    }

    private static final String[] SECTIONS = {"Look", "Alarm", "Music", "Weather", "Calendar", "Voice", "Microphone", "System"};
    private static final int[] ICONS = {R.drawable.w_moon, R.drawable.ic_alarm, R.drawable.ic_music, R.drawable.w_partly, R.drawable.ic_calendar,
            R.drawable.ic_mic, R.drawable.ic_music, R.drawable.ic_settings};

    private final Handler h = new Handler(Looper.getMainLooper());
    private LinearLayout nav, content;
    private ScrollView sv;
    private int renderedSection = -1;
    private int section;
    private TextView live; // live values (microphone, sensors)

    private int px(float f) {
        return Ui.px(this, f);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.loadFonts(this);
        LinearLayout root = Ui.box(this, true);
        root.setBackgroundColor(Ui.BG);
        root.addView(Ui.bar(this, "Settings", "v" + Updater.currentVersion(this), null));

        LinearLayout panes = Ui.box(this, false);
        panes.setPadding(px(.0625f), px(.02f), px(.0625f), px(.04f));
        root.addView(panes, Ui.lp(-1, 0, 1f));

        nav = Ui.box(this, true);
        panes.addView(nav, new LinearLayout.LayoutParams(px(.46f), -1));

        sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        content = Ui.box(this, true);
        sv.addView(content);
        LinearLayout.LayoutParams cl = Ui.lp(0, -1, 1f);
        cl.leftMargin = px(.045f);
        panes.addView(sv, cl);

        setContentView(root);
        section = getIntent().getIntExtra("section", 0);
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacksAndMessages(null);
        stopPreview.run();
        stopVoiceTest();
        View f = getCurrentFocus();
        if (f != null) f.clearFocus(); // save the field being typed in
    }

    // ------------------------------------------------------------------ kostra
    private void render() {
        h.removeCallbacksAndMessages(null);
        live = null;
        nav.removeAllViews();
        for (int i = 0; i < SECTIONS.length; i++) {
            final int idx = i;
            boolean sel = i == section;
            LinearLayout item = Ui.box(this, false);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(px(.035f), 0, px(.02f), 0);
            item.setBackground(sel ? Ui.round(Ui.TILE, px(.035f)) : Ui.press(this));
            item.addView(Ui.icon(this, ICONS[i], sel ? Ui.AMBER : Ui.DIM, .05f));
            TextView t = Ui.text(this, SECTIONS[i], .042f, sel ? Ui.INK : Ui.SOFT);
            if (sel) t.setTypeface(Ui.medium());
            item.addView(t, Ui.left(this, .03f));
            item.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    View f = getCurrentFocus();
                    if (f != null) f.clearFocus();
                    section = idx;
                    render();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, px(.084f));
            if (i > 0) lp.topMargin = px(.005f);
            nav.addView(item, lp);
        }
        final int keepY = section == renderedSection ? sv.getScrollY() : 0;
        renderedSection = section;
        content.removeAllViews();
        sv.post(new Runnable() {
            public void run() {
                sv.scrollTo(0, keepY);
            }
        });
        switch (section) {
            case 0: standby(); break;
            case 1: alarm(); break;
            case 2: music(); break;
            case 3: weather(); break;
            case 4: calendar(); break;
            case 5: voice(); break;
            case 6: mic(); break;
            default: system(); break;
        }
    }

    // ------------------------------------------------------------------ prvky
    interface Saver {
        void save(String v);
    }

    private void heading(String s) {
        TextView t = Ui.text(this, s, .05f, Ui.INK);
        t.setTypeface(Ui.medium());
        t.setPadding(0, content.getChildCount() == 0 ? px(.015f) : px(.04f), 0, px(.012f));
        content.addView(t);
    }

    private void note(String s) {
        TextView t = Ui.text(this, s, .033f, Ui.DIM);
        t.setPadding(0, px(.012f), 0, 0);
        content.addView(t);
    }

    private EditText field(String label, String value, String hint, int inputType, final Saver saver) {
        TextView l = Ui.text(this, label, .034f, Ui.DIM);
        l.setPadding(0, px(.025f), 0, px(.01f));
        content.addView(l);
        final EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setText(value);
        e.setHint(hint);
        e.setInputType(inputType);
        e.setTypeface(Ui.regular());
        e.setTextColor(Ui.INK);
        e.setHintTextColor(Ui.FAINT);
        e.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.base(this) * .042f);
        e.setBackground(Ui.round(Ui.TILE, px(.03f)));
        e.setPadding(px(.035f), px(.025f), px(.035f), px(.025f));
        e.setImeOptions(EditorInfo.IME_ACTION_DONE);
        final String[] last = {value};
        Runnable commit = new Runnable() {
            public void run() {
                String v = e.getText().toString().trim();
                if (!v.equals(last[0])) {
                    last[0] = v;
                    saver.save(v);
                    Toast.makeText(SettingsActivity.this, "Saved", Toast.LENGTH_SHORT).show();
                }
            }
        };
        final Runnable fc = commit;
        e.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            public void onFocusChange(View v, boolean has) {
                if (!has) fc.run();
            }
        });
        e.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int id, android.view.KeyEvent ev) {
                fc.run();
                e.clearFocus();
                android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
                im.hideSoftInputFromWindow(e.getWindowToken(), 0);
                return true;
            }
        });
        content.addView(e, new LinearLayout.LayoutParams(-1, -2));
        return e;
    }

    private void toggle(String label, final String key, boolean def, final Runnable after) {
        LinearLayout row = Ui.box(this, false);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Ui.tile(this, Ui.TILE, .035f));
        row.setPadding(px(.035f), 0, px(.02f), 0);
        TextView t = Ui.text(this, label, .038f, Ui.INK);
        row.addView(t, Ui.lp(0, -2, 1f));
        final TextView pill = Ui.text(this, "", .034f, Ui.INK);
        pill.setTypeface(Ui.medium());
        pill.setGravity(Gravity.CENTER);
        row.addView(pill, new LinearLayout.LayoutParams(px(.15f), px(.075f)));
        final Runnable paint = new Runnable() {
            public void run() {
                boolean on = Prefs.get(SettingsActivity.this).getBoolean(key, false);
                pill.setText(on ? "ON" : "OFF");
                pill.setTextColor(on ? Ui.ON_AMBER : Ui.DIM);
                pill.setBackground(Ui.round(on ? Ui.AMBER : Ui.TILE_PRESSED, px(.04f)));
            }
        };
        if (!Prefs.get(this).contains(key)) Prefs.get(this).edit().putBoolean(key, def).apply();
        paint.run();
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Prefs.get(SettingsActivity.this).edit()
                        .putBoolean(key, !Prefs.get(SettingsActivity.this).getBoolean(key, false)).apply();
                paint.run();
                if (after != null) after.run();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, px(.12f));
        lp.topMargin = px(.02f);
        content.addView(row, lp);
    }

    private void action(String label, int color, final Runnable r) {
        TextView t = Ui.text(this, label, .04f, color == Ui.AMBER ? Ui.ON_AMBER : Ui.INK);
        t.setTypeface(Ui.medium());
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.tile(this, color, .035f));
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                View f = getCurrentFocus();
                if (f != null) f.clearFocus();
                r.run();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, px(.11f));
        lp.topMargin = px(.025f);
        content.addView(t, lp);
    }

    private void liveText(final Runnable update) {
        live = Ui.text(this, "", .03f, Ui.DIM);
        live.setPadding(0, px(.03f), 0, 0);
        content.addView(live);
        h.post(new Runnable() {
            public void run() {
                if (live == null) return;
                update.run();
                h.postDelayed(this, 400);
            }
        });
    }

    // ------------------------------------------------------------------ sekce
    // ------------------------------------------------------------------ vzhled
    interface Pick {
        void pick(int i);
    }

    /** A row of "pills" with one selected option (wraps after 3). */
    private void choices(String[] names, int sel, final Pick pick) {
        LinearLayout row = null;
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            if (i % 3 == 0) {
                row = Ui.box(this, false);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, px(.1f));
                rl.topMargin = px(.015f);
                content.addView(row, rl);
            }
            boolean on = i == sel;
            TextView t = Ui.text(this, names[i], .036f, on ? Ui.ON_AMBER : Ui.SOFT);
            if (on) t.setTypeface(Ui.medium());
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setBackground(Ui.tile(this, on ? Ui.AMBER : Ui.TILE, .035f));
            t.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    pick.pick(idx);
                }
            });
            LinearLayout.LayoutParams lp = Ui.lp(0, -1, 1f);
            if (i % 3 != 0) lp.leftMargin = px(.015f);
            row.addView(t, lp);
        }
        for (int i = names.length % 3; i != 0 && i < 3; i++) { // fill up the row
            LinearLayout.LayoutParams lp = Ui.lp(0, -1, 1f);
            lp.leftMargin = px(.015f);
            row.addView(new View(this), lp);
        }
    }

    private void standby() {
        final android.content.SharedPreferences sp = Prefs.get(this);
        heading("Colour palette");
        choices(Ui.PALETTES, sp.getInt("palette", 0), new Pick() {
            public void pick(int i) {
                sp.edit().putInt("palette", i).apply();
                Ui.loadFonts(SettingsActivity.this);
                recreate();
            }
        });

        heading("Standby look");
        note("Tap to choose up to " + StandbyFace.MAX_SELECTED + " looks. With more than one, swipe left or right on standby to switch.");
        final int rot = StandbyFace.rotation(this);
        final java.util.List<Integer> chosen = new java.util.ArrayList<>();
        for (int x : StandbyFace.selected(this)) chosen.add(x);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int sw = Math.max(dm.widthPixels, dm.heightPixels), sh = Math.min(dm.widthPixels, dm.heightPixels);
        int gap = px(.025f);
        int tileW = (sw - 2 * px(.0625f) - px(.46f) - px(.045f) - gap) / 2;
        int prevH = tileW * sh / sw;
        LinearLayout row = null;
        int shown = 0;
        for (int i = 0; i < StandbyFace.COUNT; i++) {
            if (StandbyFace.hidden(i)) continue;
            final int idx = i;
            if (shown++ % 2 == 0) {
                row = Ui.box(this, false);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
                rl.topMargin = px(shown == 1 ? .02f : .025f);
                content.addView(row, rl);
            }
            boolean on = chosen.contains(i);
            int order = chosen.indexOf(i) + 1;
            LinearLayout tile = Ui.box(this, true);
            android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(Ui.BG_STANDBY);
            bg.setCornerRadius(px(.03f));
            bg.setStroke(Math.max(2, px(on ? .008f : .003f)), on ? Ui.AMBER : Ui.LINE);
            frame.setBackground(bg);
            frame.setClipToOutline(true);
            int pad = px(.008f);
            frame.setPadding(pad, pad, pad, pad);
            StandbyFace face = new StandbyFace(this);
            face.setStyle(i);
            face.setPreview(true);
            face.setAlarm("6:30", "· in 7 h");
            frame.addView(face, new android.widget.FrameLayout.LayoutParams(-1, -1));
            tile.addView(frame, new LinearLayout.LayoutParams(tileW, prevH));
            TextView name = Ui.text(this, (on && chosen.size() > 1 ? order + " · " : on ? "✓ " : "") + StandbyFace.NAMES[i], .036f,
                    on ? Ui.AMBER : Ui.SOFT);
            if (on) name.setTypeface(Ui.medium());
            name.setPadding(px(.01f), px(.012f), 0, 0);
            tile.addView(name);
            tile.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (chosen.contains(idx)) {
                        if (chosen.size() == 1) return; // at least one
                        chosen.remove(Integer.valueOf(idx));
                    } else if (chosen.size() >= StandbyFace.MAX_SELECTED) {
                        Toast.makeText(SettingsActivity.this, "Up to " + StandbyFace.MAX_SELECTED + " – tap a chosen one to remove it",
                                Toast.LENGTH_SHORT).show();
                        return;
                    } else {
                        chosen.add(idx);
                    }
                    StandbyFace.setSelected(SettingsActivity.this, chosen);
                    render();
                }
            });
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(tileW, -2);
            if (shown % 2 == 0) tl.leftMargin = gap;
            row.addView(tile, tl);
        }

        if (chosen.size() > 1) {
            heading("Switch looks");
            choices(new String[]{"Only by swiping", "Every 15 min", "Every hour", "Every day"},
                    rot == 3 ? 1 : rot == 2 ? 2 : rot == 1 ? 3 : 0, new Pick() {
                public void pick(int i) {
                    sp.edit().putInt("standby_rotate", i == 1 ? 3 : i == 2 ? 2 : i == 3 ? 1 : 0).apply();
                    render();
                }
            });
            note("Swiping on standby always works too.");
        }

        heading("Colours");
        note("When music plays, the standby background takes the album cover colour.");
        toggle("Standby in the album cover colour", "art_color", true, null);
        toggle("Temperature on standby faces", "standby_weather", true, null);
        heading("Waking up");
        toggle("Wake with a hand wave", "wave_wake", false, null);
        note("Uses the light/proximity sensor on top. Off by default – it also wakes when someone walks past.");
        heading("Dim to minimum at night");
        final int[] dims = {0, 30, 60, 300};
        int ds = 1;
        for (int i = 0; i < dims.length; i++) if (dims[i] == sp.getInt("night_dim_sec", 30)) ds = i;
        choices(new String[]{"Off", "after 30 s", "after 1 min", "after 5 min"}, ds, new Pick() {
            public void pick(int i) {
                sp.edit().putInt("night_dim_sec", dims[i]).apply();
                render();
            }
        });
        note("When the room is dark (light sensor), standby drops to the lowest brightness. Tap once to bring it back.");
        heading("Standby starts after");
        final int[] idle = {15, 30, 60, 120, 300, 0};
        int is = 0;
        for (int i = 0; i < idle.length; i++) if (idle[i] == sp.getInt("standby_idle_sec", 15)) is = i;
        choices(new String[]{"15 s", "30 s", "1 min", "2 min", "5 min", "Never"}, is, new Pick() {
            public void pick(int i) {
                sp.edit().putInt("standby_idle_sec", idle[i]).apply();
                render();
            }
        });

        heading("Home background");
        choices(PatternView.NAMES, sp.getInt("home_pattern", 0), new Pick() {
            public void pick(int i) {
                sp.edit().putInt("home_pattern", i).apply();
                render();
            }
        });

        heading("Interface sounds");
        toggle("Soft tap sounds", "ui_sounds", true, null);
        toggle("Sounds at night too (22–7)", "ui_sounds_night", false, null);

        action("Show standby now", Ui.AMBER, new Runnable() {
            public void run() {
                startActivity(new Intent(SettingsActivity.this, MainActivity.class)
                        .putExtra("standby", true)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                finish();
            }
        });
        note("On standby: long-press opens the quick menu (look, alarm in 8 h, radio).");
    }

    // ------------------------------------------------------------------ alarm
    private void alarm() {
        final android.content.SharedPreferences sp = Prefs.get(this);
        heading("Sunrise");
        final int[] suns = {0, 10, 15, 20, 30};
        int ss = 2;
        for (int i = 0; i < suns.length; i++) if (suns[i] == sp.getInt("sunrise_min", 15)) ss = i;
        choices(new String[]{"Off", "10 min", "15 min", "20 min", "30 min"}, ss, new Pick() {
            public void pick(int i) {
                sp.edit().putInt("sunrise_min", suns[i]).apply();
                render();
            }
        });
        note("Before each alarm the standby screen slowly turns warm and bright, like a sunrise.");
        if (sp.getInt("sunrise_min", 15) > 0) {
            action("Show me", Ui.TILE, new Runnable() {
                public void run() {
                    MainActivity.testSunrise();
                    startActivity(new Intent(SettingsActivity.this, MainActivity.class));
                }
            });
        }
        heading("Morning summary");
        toggle("Read a summary when you stop the alarm", "morning_summary", true, null);
        note("Time, weather, warnings, sea and wind, and today's calendar – then the radio, if one is set. "
                + "Say \"good morning\" to hear it any time.");
        action("Hear it now", Ui.TILE, new Runnable() {
            public void run() {
                RemoteServer.speak(SettingsActivity.this, Morning.text(SettingsActivity.this));
            }
        });
        heading("Alarm sound");
        final int[] fades = {0, 30, 60, 120};
        int fs = 2;
        for (int i = 0; i < fades.length; i++) if (fades[i] == sp.getInt("alarm_fade_sec", 60)) fs = i;
        TextView fl = Ui.text(this, "Fade in", .034f, Ui.DIM);
        fl.setPadding(0, px(.012f), 0, px(.01f));
        content.addView(fl);
        choices(new String[]{"Off", "30 s", "1 min", "2 min"}, fs, new Pick() {
            public void pick(int i) {
                sp.edit().putInt("alarm_fade_sec", fades[i]).apply();
                render();
            }
        });
        final int[] vols = {40, 60, 80, 100};
        int vs = 2;
        for (int i = 0; i < vols.length; i++) if (vols[i] == sp.getInt("alarm_volume", 80)) vs = i;
        TextView vl = Ui.text(this, "Volume", .034f, Ui.DIM);
        vl.setPadding(0, px(.025f), 0, px(.01f));
        content.addView(vl);
        choices(new String[]{"Quiet", "Medium", "Loud", "Max"}, vs, new Pick() {
            public void pick(int i) {
                sp.edit().putInt("alarm_volume", vols[i]).apply();
                render();
            }
        });
        TextView sl = Ui.text(this, "Sound (tap to hear it)", .034f, Ui.DIM);
        sl.setPadding(0, px(.025f), 0, px(.01f));
        content.addView(sl);
        final String curSound = sp.getString("alarm_sound", "");
        soundRow("System default", "", curSound);
        try {
            android.media.RingtoneManager rm = new android.media.RingtoneManager(this);
            rm.setType(android.media.RingtoneManager.TYPE_ALARM);
            android.database.Cursor c = rm.getCursor();
            int n = 0;
            while (c.moveToNext() && n < 40) {
                soundRow(c.getString(android.media.RingtoneManager.TITLE_COLUMN_INDEX),
                        rm.getRingtoneUri(c.getPosition()).toString(), curSound);
                n++;
            }
        } catch (Exception ignored) {
        }

        heading("After stopping the alarm");
        toggle("Play radio", "alarm_radio", false, new Runnable() {
            public void run() {
                render();
            }
        });
        org.json.JSONArray fav;
        try {
            fav = new JSONArray(getSharedPreferences("radio", MODE_PRIVATE).getString("fav", "[]"));
        } catch (Exception e) {
            fav = new JSONArray();
        }
        if (fav.length() == 0) {
            note("First mark ★ favourite stations in Radio – then pick here which one plays after the alarm.");
            action("Open radio", Ui.TILE, new Runnable() {
                public void run() {
                    startActivity(new Intent(SettingsActivity.this, RadioActivity.class));
                }
            });
        } else {
            String cur = sp.getString("alarm_radio_url", "");
            if (cur.length() == 0) { // default = the first favourite
                org.json.JSONObject o = fav.optJSONObject(0);
                sp.edit().putString("alarm_radio_url", o.optString("url")).putString("alarm_radio_name", o.optString("name"))
                        .putString("alarm_radio_favicon", o.optString("favicon", "")).apply();
                cur = o.optString("url");
            }
            TextView l = Ui.text(this, "Station", .034f, Ui.DIM);
            l.setPadding(0, px(.03f), 0, 0);
            content.addView(l);
            String[] names = new String[fav.length()];
            int sel = -1;
            for (int i = 0; i < fav.length(); i++) {
                org.json.JSONObject o = fav.optJSONObject(i);
                names[i] = o.optString("name").trim();
                if (o.optString("url").equals(cur)) sel = i;
            }
            final JSONArray ff = fav;
            choices(names, sel, new Pick() {
                public void pick(int i) {
                    org.json.JSONObject o = ff.optJSONObject(i);
                    sp.edit().putString("alarm_radio_url", o.optString("url")).putString("alarm_radio_name", o.optString("name"))
                            .putString("alarm_radio_favicon", o.optString("favicon", "")).putBoolean("alarm_radio", true).apply();
                    render();
                }
            });
            note("Plays right after you press Stop. Snooze doesn't start the radio.");
        }
        heading("Test");
        action("Test alarm in 1 minute", Ui.AMBER, new Runnable() {
            public void run() {
                Alarms.test(SettingsActivity.this, 60);
                Toast.makeText(SettingsActivity.this, "Alarm rings in a minute", Toast.LENGTH_LONG).show();
            }
        });
        action("Set alarms", Ui.TILE, new Runnable() {
            public void run() {
                startActivity(new Intent(SettingsActivity.this, AlarmsActivity.class));
            }
        });
    }

    private void weather() {
        final android.content.SharedPreferences sp = Prefs.get(this);
        heading("Weather");
        field("Location", Prefs.weatherName(this), "Makarska", InputType.TYPE_CLASS_TEXT, new Saver() {
            public void save(String v) {
                if (v.length() == 0) return;
                sp.edit().putString("w_name", v).putString("w_query", v).putLong("weather_ts", 0).apply();
            }
        });
        note("Town, city or \"lat,lon\" coordinates (e.g. 43.297,17.017). Refreshed every 15 min.");
        heading("Weather source");
        String src = Weather.source(this);
        int sel = 0;
        for (int i = 0; i < Weather.SOURCES.length; i++) if (Weather.SOURCES[i].equals(src)) sel = i;
        choices(Weather.LABELS, sel, new Pick() {
            public void pick(int i) {
                sp.edit().putString("weather_src", Weather.SOURCES[i]).putLong("weather_ts", 0).apply();
                render();
            }
        });
        note("DHMZ: official Croatian service – current conditions from the nearest station (within 60 km) "
                + "and its 7-day city forecast. Outside Croatia it falls back to Open-Meteo. "
                + "Open-Meteo: 7 days, worldwide. wttr.in: 3 days, worldwide.");

        heading("Sea and wind");
        toggle("Show sea and wind", "sea_on", true, new Runnable() {
            public void run() {
                sp.edit().putLong("sea_ts", 0).apply();
                render();
            }
        });
        String seaLine = Sea.line(this);
        note((seaLine != null ? "Now: " + seaLine + ". " : "Not loaded yet. ")
                + "Wave height and sea temperature (Open-Meteo Marine) and wind with its Adriatic name – bura, jugo, maestral… "
                + "Gusts over " + Sea.STRONG_GUST + " km/h in the next 12 h show on standby. Updated hourly."
                + (sp.getString("sea_error", null) != null ? "\nLast error: " + sp.getString("sea_error", "") : ""));

        heading("Weather warnings");
        toggle("Show DHMZ warnings", "warn_on", true, new Runnable() {
            public void run() {
                sp.edit().putLong("warn_ts", 0).apply();
                render();
            }
        });
        if (Warnings.enabled(this)) {
            field("Region", Warnings.region(this), "Split", InputType.TYPE_CLASS_TEXT, new Saver() {
                public void save(String v) {
                    sp.edit().putString("warn_region", v).apply();
                }
            });
            java.util.List<String> areas = Warnings.areas(this);
            if (!areas.isEmpty()) {
                final String[] names = areas.toArray(new String[0]);
                int cur = -1;
                for (int i = 0; i < names.length; i++)
                    if (names[i].toLowerCase(java.util.Locale.ROOT).contains(Warnings.region(this).toLowerCase(java.util.Locale.ROOT))) cur = i;
                choices(names, cur, new Pick() {
                    public void pick(int i) {
                        sp.edit().putString("warn_region", names[i]).apply();
                        render();
                    }
                });
            }
            note("Yellow, orange and red warnings (wind, storms, heat…) appear on standby, the home screen and the weather page. "
                    + "Makarska is in the Split region. Source: DHMZ via MeteoAlarm, checked every 30 min.");
            java.util.List<Warnings.Warning> now = Warnings.active(this);
            note("Last check: " + Warnings.status(this) + (now.isEmpty() ? " · none here now" : ""));
            for (Warnings.Warning w : now) {
                TextView t = Ui.text(this, "⚠ " + w.text(), .04f, w.color());
                t.setPadding(0, px(.01f), 0, 0);
                content.addView(t);
            }
            action("Check now", Ui.TILE, new Runnable() {
                public void run() {
                    new Thread(new Runnable() {
                        public void run() {
                            Warnings.refresh(SettingsActivity.this, true);
                            h.post(new Runnable() {
                                public void run() {
                                    render();
                                }
                            });
                        }
                    }).start();
                }
            });
        }
    }

    private android.media.MediaPlayer preview;
    private final Runnable stopPreview = new Runnable() {
        public void run() {
            if (preview != null) {
                try {
                    preview.stop();
                } catch (Exception ignored) {
                }
                preview.release();
                preview = null;
            }
        }
    };

    private void soundRow(String title, final String uri, String cur) {
        boolean sel = uri.equals(cur);
        TextView t = Ui.text(this, (sel ? "●  " : "○  ") + title, .04f, sel ? Ui.AMBER : Ui.INK);
        t.setBackground(Ui.tile(this, Ui.TILE, .03f));
        t.setPadding(px(.035f), px(.022f), px(.035f), px(.022f));
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Prefs.get(SettingsActivity.this).edit().putString("alarm_sound", uri).apply();
                h.removeCallbacks(stopPreview);
                stopPreview.run();
                try {
                    android.net.Uri u = uri.length() > 0 ? android.net.Uri.parse(uri)
                            : android.media.RingtoneManager.getActualDefaultRingtoneUri(SettingsActivity.this,
                            android.media.RingtoneManager.TYPE_ALARM);
                    if (u != null) {
                        preview = new android.media.MediaPlayer();
                        preview.setAudioAttributes(new android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_ALARM).build());
                        preview.setDataSource(SettingsActivity.this, u);
                        preview.prepare();
                        preview.start();
                        h.postDelayed(stopPreview, 4000);
                    }
                } catch (Exception ignored) {
                }
                render();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = px(.01f);
        content.addView(t, lp);
    }

    private void calendar() {
        heading("Calendars");
        final java.util.List<String> urls = Prefs.calendarUrls(this);
        for (int i = 0; i <= urls.size(); i++) {
            final int idx = i;
            boolean add = i == urls.size();
            field(add ? (urls.isEmpty() ? "iCal link" : "Add another iCal link") : "Calendar " + (i + 1),
                    add ? "" : urls.get(i), "https://…/basic.ics",
                    InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, new Saver() {
                public void save(String v) {
                    java.util.List<String> cur = Prefs.calendarUrls(SettingsActivity.this);
                    if (idx < cur.size()) {
                        if (v.trim().length() == 0) cur.remove(idx); // empty = remove
                        else cur.set(idx, v.trim());
                    } else if (v.trim().length() > 0) {
                        cur.add(v.trim());
                    } else {
                        return;
                    }
                    Prefs.setCalendarUrls(SettingsActivity.this, cur);
                    h.post(new Runnable() {
                        public void run() {
                            render();
                        }
                    });
                }
            });
            if (!add) {
                TextView dot = Ui.text(this, "●  shown in this colour", .03f, HomePages.calColor(i));
                content.addView(dot);
            }
        }
        note("To remove a calendar, clear its link. Each calendar gets its own colour on the calendar page.");
        note("Google Calendar: calendar.google.com on a computer → ⚙ Settings → your calendar → \"Secret address in iCal format\". "
                + "Easier to paste from the web panel on your phone. Swipe left on the home screen to see it.");
        String addr = RemoteServer.address(this);
        if (addr != null && RemoteServer.enabled(this)) note("Web panel: " + addr);
    }

    private void mic() {
        final android.content.SharedPreferences sp = Prefs.get(this);
        heading("Clap control");
        toggle("Listen for claps", "clap", false, new Runnable() {
            public void run() {
                if (Prefs.clapEnabled(SettingsActivity.this) && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 7);
                }
                render();
            }
        });
        note("Audio is never stored or sent – the clock only tracks loudness. Works on the home screen and in standby.");
        if (!Prefs.clapEnabled(this)) return;
        for (final int n : new int[]{2, 3, 4}) {
            TextView l = Ui.text(this, n + " claps", .034f, Ui.DIM);
            l.setPadding(0, px(.025f), 0, 0);
            content.addView(l);
            choices(ClapActions.LABELS, ClapActions.choiceIndex(ClapActions.forCount(this, n)), new Pick() {
                public void pick(int i) {
                    sp.edit().putInt("clap" + n, ClapActions.CHOICES[i]).apply();
                    render();
                }
            });
        }
        note("Wake screen: leaves standby (or brightens it at night). Say time: speaks the time and weather out loud.");

        heading("While an alarm rings");
        toggle("Claps control the alarm", "alarm_clap", true, new Runnable() {
            public void run() {
                render();
            }
        });
        if (ClapActions.alarmEnabled(this)) {
            for (final int n : new int[]{2, 3}) {
                TextView l = Ui.text(this, n == 2 ? "2 claps" : "3 or more claps", .034f, Ui.DIM);
                l.setPadding(0, px(.025f), 0, 0);
                content.addView(l);
                choices(ClapActions.ALARM_LABELS, ClapActions.alarmForCount(this, n), new Pick() {
                    public void pick(int i) {
                        sp.edit().putInt("alarm_clap" + n, i).apply();
                        render();
                    }
                });
            }
            note("Claps must be louder while the alarm rings, so the alarm sound isn't mistaken for one. "
                    + "Short, beeping alarm sounds can still occasionally trigger it – pick a melody if that happens. "
                    + "Try it with Settings → Alarm → Test alarm.");
        }

        heading("Microphone level");
        liveText(new Runnable() {
            public void run() {
                live.setText("mic now: peak " + ClapDetector.lastPeak + " · background " + ClapDetector.lastBg
                        + "\n(a clap needs a peak above 5500, during an alarm above 12000)");
            }
        });
    }

    // ------------------------------------------------------------------ voice assistant
    private void voice() {
        final android.content.SharedPreferences sp = Prefs.get(this);
        heading("Voice assistant");
        toggle("Voice assistant", "voice", false, new Runnable() {
            public void run() {
                if (Voice.enabled(SettingsActivity.this)) {
                    if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                        requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 7);
                    if (!VoiceModel.ready(SettingsActivity.this)) VoiceModel.download(SettingsActivity.this, new Runnable() {
                        public void run() {
                            render();
                        }
                    });
                } else {
                    VoiceListener.release();
                }
                render();
            }
        });
        note("Works offline: speech is recognised on the clock and never sent anywhere. English only.");
        liveText(new Runnable() {
            public void run() {
                String perm = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        ? "" : "\nmicrophone permission missing";
                live.setText(VoiceModel.status(SettingsActivity.this) + perm
                        + "\nassistant: " + VoiceListener.state
                        + "\nmic level: " + VoiceListener.level + "  ·  gain ×" + String.format(java.util.Locale.US, "%.1f", VoiceListener.gainNow)
                        + "  ·  " + VoiceListener.micSource + (voiceTest != null ? "   (speak normally from where you sit)" : "")
                        + "\nlast heard (wake): " + (VoiceListener.heardWake.length() > 0 ? VoiceListener.heardWake : "–")
                        + "\nlast command: " + (VoiceListener.lastCommand.length() > 0 ? VoiceListener.lastCommand
                        + "  →  " + VoiceCommands.parse(VoiceListener.lastCommand).type : "–")
                        + "\n\nrecently heard (newest first):\n" + (VoiceListener.wakeLog().isEmpty() ? "–"
                        : android.text.TextUtils.join("\n", VoiceListener.wakeLog().subList(0, Math.min(6, VoiceListener.wakeLog().size())))));
            }
        });
        if (Voice.enabled(this) && VoiceModel.ready(this)) {
            action(voiceTest == null ? "🎙  Test here: say \"" + VoiceListener.wakePhrase(this) + "\", then a command"
                    : "■  Stop the test", Ui.TEAL, new Runnable() {
                public void run() {
                    if (voiceTest == null) startVoiceTest();
                    else stopVoiceTest();
                    render();
                }
            });
        }
        if (Voice.enabled(this) && !VoiceModel.ready(this) && VoiceModel.progress < 0) {
            action("⬇  Download speech model (~40 MB)", Ui.AMBER, new Runnable() {
                public void run() {
                    VoiceModel.download(SettingsActivity.this, new Runnable() {
                        public void run() {
                            render();
                        }
                    });
                    render();
                }
            });
        }

        heading("Wake phrase");
        String[] names = new String[VoiceListener.WAKE_PHRASES.length];
        for (int i = 0; i < names.length; i++) {
            String w = VoiceListener.WAKE_PHRASES[i];
            names[i] = Character.toUpperCase(w.charAt(0)) + w.substring(1);
        }
        choices(names, sp.getInt("voice_wake", 0), new Pick() {
            public void pick(int i) {
                sp.edit().putInt("voice_wake", i).apply();
                render();
            }
        });
        heading("Wake sensitivity");
        choices(new String[]{"Strict", "Normal", "Sensitive"}, sp.getInt("voice_sens", 1), new Pick() {
            public void pick(int i) {
                sp.edit().putInt("voice_sens", i).apply();
                render();
            }
        });
        note("The wake phrase is heard by a small keyword-spotting model (offline). If it wakes up by itself, use Strict; "
                + "if it misses you, use Sensitive. \"Hey Jarvis\" is the most distinctive phrase if \"hey clock\" is unreliable.");
        if (Wake.lastError != null) note("Keyword spotter: " + Wake.lastError + " – using the speech model instead.");
        note("The big offline speech model below is only needed without online voice.");
        note("You can also start listening with claps: Microphone → set 2, 3 or 4 claps to \"Listen\".");

        toggle("Plain microphone (if voice recognition mode sounds worse)", "mic_raw", false, null);
        heading("Answers");
        toggle("Answer out loud", "voice_speak", true, null);
        boolean tts = !getPackageManager().queryIntentServices(new android.content.Intent("android.intent.action.TTS_SERVICE"), 0).isEmpty();
        note(tts ? "Answers are spoken with the system's text-to-speech voice and also shown on screen."
                : "No text-to-speech voice is installed, so answers are only shown on screen. "
                + "Install \"eSpeak NG\" or \"RHVoice\" from F-Droid to hear them.");

        heading("Things you can say");
        note("\"What time is it\"  ·  \"What's the weather\"  ·  \"Weather tomorrow\"\n"
                + "\"Set an alarm for seven thirty\"  ·  \"…every day\" / \"…on weekdays\"\n"
                + "\"When is my alarm\"  ·  \"Cancel the alarm\"  ·  \"Set a timer for ten minutes\"\n"
                + "\"Play the radio\"  ·  \"Play music\"  ·  \"Next song\"  ·  \"Pause\"  ·  \"Stop\"\n"
                + "\"Volume up\" / \"Volume five\"  ·  \"Sleep timer thirty minutes\"\n"
                + "\"How is the sea\"  ·  \"How windy is it\"  ·  \"Good morning\" (the morning summary)\n"
                + "\"Show the weather\"  ·  \"What's on my calendar\"  ·  \"Good night\"");
        note("A timer uses the alarm's snooze slot, so it replaces a snoozed alarm.");

        heading("Online voice and AI (Groq)");
        toggle("Ask an AI when it's not a command", "ai_on", false, new Runnable() {
            public void run() {
                render(); // the home screen restarts listening (with the free-speech recogniser) when you go back
            }
        });
        note("Any other question (\"how far is the Moon\", \"what can I cook with rice and eggs\") goes to a free AI at Groq. "
                + "Only the recognised text is sent, never audio. Get a free key: console.groq.com → API Keys "
                + "(easiest to paste from the web panel on your phone).");
        if (sp.getBoolean("ai_on", false)) {
            field("Groq API key", Ai.key(this), "gsk_…", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, new Saver() {
                public void save(String v) {
                    sp.edit().putString("ai_key", v.trim()).apply();
                }
            });
            toggle("Understand commands online (Groq Whisper)", "cloud_voice", true, null);
            note("After the wake word (or a clap / tap), what you say is recorded and sent to Groq: Whisper turns it into text "
                    + "and the AI picks what to do – no fixed phrases needed. Without internet it falls back to offline recognition.");
            field("Model", Ai.model(this), Ai.DEFAULT_MODEL, InputType.TYPE_CLASS_TEXT, new Saver() {
                public void save(String v) {
                    sp.edit().putString("ai_model", v.trim()).apply();
                }
            });
            if (Ai.enabled(this)) {
                action("Test: ask \"What is the tallest mountain in Croatia?\"", Ui.TILE, new Runnable() {
                    public void run() {
                        Toast.makeText(SettingsActivity.this, "Asking…", Toast.LENGTH_SHORT).show();
                        new Thread(new Runnable() {
                            public void run() {
                                final String a = Ai.ask(SettingsActivity.this, "What is the tallest mountain in Croatia?");
                                h.post(new Runnable() {
                                    public void run() {
                                        Toast.makeText(SettingsActivity.this, a, Toast.LENGTH_LONG).show();
                                        RemoteServer.speak(SettingsActivity.this, a);
                                    }
                                });
                            }
                        }).start();
                    }
                });
            }
            note("Recognition of free questions is rougher than of commands (small offline model) – speak clearly.");
        }

        if (VoiceModel.ready(this) && !Voice.enabled(this)) {
            action("Delete speech model", Ui.SOFT, new Runnable() {
                public void run() {
                    VoiceListener.release();
                    VoiceModel.delete(SettingsActivity.this);
                    render();
                }
            });
        }
    }

    private VoiceListener voiceTest;

    private void startVoiceTest() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 7);
            return;
        }
        VoiceListener.heardWake = "";
        VoiceListener.lastCommand = "";
        voiceTest = new VoiceListener(this, new VoiceListener.Listener() {
            public void onWake() {
                android.widget.Toast.makeText(SettingsActivity.this, "✓ wake phrase heard – now say a command", android.widget.Toast.LENGTH_SHORT).show();
            }

            public void onPartial(String text) {
            }

            public void onAudio(final short[] pcm, final int n, final String offline) {
                Toast.makeText(SettingsActivity.this, "Recorded " + (n / 16) + " ms – sending to Whisper…", Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    public void run() {
                        final String said = CloudVoice.transcribe(SettingsActivity.this, pcm, n);
                        final CloudVoice.Result r = said != null && said.length() > 0 ? CloudVoice.interpret(SettingsActivity.this, said) : null;
                        h.post(new Runnable() {
                            public void run() {
                                String msg = said == null ? "Whisper failed (" + CloudVoice.lastError + "). Offline heard: \"" + offline + "\""
                                        : "Whisper heard: \"" + said + "\"\n→ " + (r == null ? "AI failed (" + Ai.lastError + ")"
                                        : r.command != null ? r.command.toString() : r.answer != null ? "answer: " + r.answer : "nothing to do");
                                VoiceListener.lastCommand = said != null ? said : offline;
                                Toast.makeText(SettingsActivity.this, msg, Toast.LENGTH_LONG).show();
                            }
                        });
                    }
                }).start();
            }

            public void onCommand(String text, String free) {
                VoiceCommands.Command c = VoiceCommands.parse(text);
                String msg = "\"" + text + "\" → " + c.type;
                if (c.type == VoiceCommands.Type.UNKNOWN && free.length() > 0) msg += "\nAI would get: \"" + free + "\"";
                android.widget.Toast.makeText(SettingsActivity.this, msg, android.widget.Toast.LENGTH_LONG).show();
            }

            public void onTimeout() {
                android.widget.Toast.makeText(SettingsActivity.this, "no command heard", android.widget.Toast.LENGTH_SHORT).show();
            }

            public void onFailed(String why) {
                android.widget.Toast.makeText(SettingsActivity.this, why, android.widget.Toast.LENGTH_LONG).show();
            }
        }, null, VoiceListener.wakePhrase(this));
        voiceTest.start();
    }

    private void stopVoiceTest() {
        if (voiceTest != null) voiceTest.stop();
        voiceTest = null;
    }

    // ------------------------------------------------------------------ music
    private void music() {
        final android.content.SharedPreferences sp = Prefs.get(this);
        heading("Music app");
        final java.util.List<String> pkgs = new java.util.ArrayList<>();
        for (String k : Music.KNOWN) if (Music.installed(this, k)) pkgs.add(k);
        String chosen = sp.getString("music_app", "");
        if (Music.installed(this, chosen) && !pkgs.contains(chosen)) pkgs.add(0, chosen);
        if (pkgs.isEmpty()) {
            note("No music app found. Install OpenTune (YouTube Music) or Spotube from F-Droid, then come back here.");
        } else {
            String[] names = new String[pkgs.size()];
            for (int i = 0; i < names.length; i++) names[i] = Music.label(this, pkgs.get(i));
            choices(names, pkgs.indexOf(Music.pkg(this)), new Pick() {
                public void pick(int i) {
                    sp.edit().putString("music_app", pkgs.get(i)).apply();
                    render();
                }
            });
            note("The ♪ tile on the home screen opens it. Hold the ♪ tile to come back here.");
        }
        heading("Music control");
        boolean allowed = Music.sessions(this) != null;
        note(allowed ? "✓ Allowed – the home screen shows what plays, with play/pause/next."
                : "Not allowed yet – the home screen can't show or control the music app.");
        if (!allowed) {
            action("Allow music control  ›", Ui.AMBER, new Runnable() {
                public void run() {
                    try {
                        startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
                    } catch (Exception e) {
                        Toast.makeText(SettingsActivity.this, "Use the adb command below", Toast.LENGTH_LONG).show();
                    }
                }
            });
            note("Or from the PC: adb shell cmd notification allow_listener cz.mathex.hodiny/cz.mathex.hodiny.MediaListener");
        }
        heading("Sleep timer");
        note("Tap ☾ next to the music controls (home screen, standby or Radio) to stop the music after 15–90 minutes. "
                + "The volume fades out over the last 30 seconds.");
        if (SleepTimer.active()) {
            action("Cancel sleep timer (" + SleepTimer.minutesLeft() + " min left)", Ui.TILE, new Runnable() {
                public void run() {
                    SleepTimer.set(SettingsActivity.this, 0);
                    render();
                }
            });
        }
        note("Voice: \"play music\", \"pause\", \"next song\", \"play the radio\", \"sleep timer thirty minutes\".");
    }

    private void system() {
        heading("Remote control");
        toggle("Web control panel", "remote_on", true, new Runnable() {
            public void run() {
                RemoteServer.sync(SettingsActivity.this);
                render();
            }
        });
        if (RemoteServer.enabled(this)) {
            String addr = RemoteServer.address(this), ts = RemoteServer.tailscaleAddress();
            note(addr != null ? "At home: " + addr : "Connect the clock to Wi-Fi to use the panel.");
            note(ts != null ? "Anywhere (Tailscale): " + ts
                    : "Anywhere: install Tailscale on the clock (see docs/INSTALL.md) – this then shows its 100.x address.");
            note("On the phone: open the address → browser menu → \"Add to Home screen\" for an app icon.");
        }
        if (RemoteServer.enabled(this)) {
            field("Panel password", RemoteServer.pin(this), "none", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                    new Saver() {
                public void save(String v) {
                    Prefs.get(SettingsActivity.this).edit().putString("remote_pin", v.trim()).apply();
                    render();
                }
            });
            String pw = RemoteServer.pin(this);
            note(pw.length() == 0 ? "No password: anyone on your network can control the clock."
                    : pw.length() < 8 ? "Asked once per phone/browser; 5 wrong tries lock it for a minute. "
                    + "Use 8+ characters (letters too) if the panel is reachable from outside."
                    : "Asked once per phone/browser; 5 wrong tries lock it for a minute.");
            note("Backup: the panel's Backup section downloads all settings, alarms and radio favourites as one file, "
                    + "and restores them after a reinstall.");
        }

        heading("Memory");
        note(MemoryGuard.summary(this));
        note("When free memory drops below " + MemoryGuard.LOW_MB + " MB, the voice assistant (the biggest part, ~80 MB) pauses "
                + "and comes back by itself once there's room. Alarms, clock, radio and the panel keep running.");
        for (String l : MemoryGuard.log()) note(l);

        heading("System");
        field("Update source (GitHub owner/repo)", Updater.repo(this), "e.g. leon/g04x-launcher",
                InputType.TYPE_CLASS_TEXT, new Saver() {
            public void save(String v) {
                Prefs.get(SettingsActivity.this).edit().putString("update_repo", v.trim()).apply();
            }
        });
        note("New versions are taken from that repo's latest GitHub release. The APK must be signed with the same key.");
        action("⟳  Check for updates", Ui.AMBER, new Runnable() {
            public void run() {
                Updater.check(SettingsActivity.this);
            }
        });
        action("Android settings  ›", Ui.TILE, new Runnable() {
            public void run() {
                startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
            }
        });
        liveText(new Runnable() {
            public void run() {
                live.setText(App.status(SettingsActivity.this) + "\n\n" + MainActivity.sensorDebug()
                        + "\nlight now: " + MainActivity.luxNow + " lx");
            }
        });
    }
}
