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
 * Nastavení na celou obrazovku: vlevo sekce, vpravo jejich obsah. Ukládá se hned (bez tlačítka Uložit).
 */
public class SettingsActivity extends BaseActivity {
    private static final String[] SECTIONS = {"Look", "Alarm", "Spotify", "Weather", "Calendar", "Light", "Voice", "Microphone", "System"};
    private static final int[] ICONS = {R.drawable.w_moon, R.drawable.ic_alarm, R.drawable.ic_music, R.drawable.w_partly, R.drawable.ic_calendar, R.drawable.ic_bulb,
            R.drawable.ic_mic, R.drawable.ic_music, R.drawable.ic_settings};

    private final Handler h = new Handler(Looper.getMainLooper());
    private LinearLayout nav, content;
    private ScrollView sv;
    private int renderedSection = -1;
    private int section;
    private TextView live; // živé hodnoty (mikrofon, senzory)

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
        if (f != null) f.clearFocus(); // uložit rozepsané pole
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
            case 2: spotify(); break;
            case 3: weather(); break;
            case 4: calendar(); break;
            case 5: light(); break;
            case 6: voice(); break;
            case 7: mic(); break;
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

    /** Řada „pilulek“ s jednou vybranou volbou (zalomí se po 3). */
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
        for (int i = names.length % 3; i != 0 && i < 3; i++) { // dorovnat řádek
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
        note("Tap to pick, long-press to mark ★ favourites – it rotates between them.");
        final int rot = StandbyFace.rotation(this);
        final int sel = sp.getInt("standby_style", StandbyFace.CLASSIC);
        final int favs = StandbyFace.favs(this);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int sw = Math.max(dm.widthPixels, dm.heightPixels), sh = Math.min(dm.widthPixels, dm.heightPixels);
        int gap = px(.025f);
        int tileW = (sw - 2 * px(.0625f) - px(.46f) - px(.045f) - gap) / 2;
        int prevH = tileW * sh / sw;
        LinearLayout row = null;
        for (int i = 0; i < StandbyFace.COUNT; i++) {
            final int idx = i;
            if (i % 2 == 0) {
                row = Ui.box(this, false);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
                rl.topMargin = px(i == 0 ? .02f : .025f);
                content.addView(row, rl);
            }
            boolean on = rot == 0 && i == sel;
            boolean fav = (favs & (1 << i)) != 0;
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
            TextView name = Ui.text(this, (fav ? "★ " : "") + StandbyFace.NAMES[i], .036f,
                    on ? Ui.AMBER : fav ? Ui.INK : Ui.SOFT);
            if (on || fav) name.setTypeface(Ui.medium());
            name.setPadding(px(.01f), px(.012f), 0, 0);
            tile.addView(name);
            tile.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    sp.edit().putInt("standby_style", idx).putInt("standby_rotate", 0)
                            .putBoolean("standby_random", false).apply();
                    render();
                }
            });
            tile.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) {
                    sp.edit().putInt("standby_favs", StandbyFace.favs(SettingsActivity.this) ^ (1 << idx)).apply();
                    render();
                    return true;
                }
            });
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(tileW, -2);
            if (i % 2 == 1) tl.leftMargin = gap;
            row.addView(tile, tl);
        }

        heading("Rotate looks");
        choices(new String[]{"No", "Every day", "Every hour"}, rot, new Pick() {
            public void pick(int i) {
                sp.edit().putInt("standby_rotate", i).putBoolean("standby_random", false).apply();
                render();
            }
        });
        note(favs == 0 ? "All looks rotate (none is ★)." : "Only ★ favourites rotate.");

        heading("Colours");
        toggle("Colours follow the bulb", "standby_ambient", false, null);
        note("The standby background takes a tint from the bulb, and Lava, Bauhaus, Memphis and Pop art use its colour. When music plays, the album colour wins.");
        toggle("Standby in the album cover colour", "art_color", true, null);
        toggle("Weather on standby", "standby_weather", true, null);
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
        note("On standby: long-press opens the quick menu (look, light, alarm in 8 h, radio).");
    }

    // ------------------------------------------------------------------ budík
    private void alarm() {
        final android.content.SharedPreferences sp = Prefs.get(this);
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
            if (cur.length() == 0) { // výchozí = první oblíbená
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
            note("Plays right after you press Stop (and after the morning print). Snooze doesn't start the radio.");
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

    private void printer() {
        heading("Printer");
        field("thermoprint server address", Prefs.printerUrl(this), Prefs.DEFAULT_PRINTER,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, new Saver() {
                    public void save(String v) {
                        if (v.length() == 0) v = Prefs.DEFAULT_PRINTER;
                        if (!v.startsWith("http")) v = "http://" + v;
                        Prefs.get(SettingsActivity.this).edit().putString("printer", v).apply();
                    }
                });
        field("API token", Prefs.apiToken(this), "from thermoprint → Settings → API",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, new Saver() {
                    public void save(String v) {
                        Prefs.get(SettingsActivity.this).edit().putString("api_token", v).apply();
                    }
                });
        action("🖨  Test morning print", Ui.TILE, new Runnable() {
            public void run() {
                if (Prefs.printMorning(SettingsActivity.this, true)) {
                    Toast.makeText(SettingsActivity.this, "Sending…", Toast.LENGTH_SHORT).show();
                }
            }
        });
        note("The morning print on stop is set per alarm.");
    }

    private void light() {
        heading("Light");
        final EditText ip = field("Bulb IP (Yeelight / Mi LED)", Yeelight.ip(this), "found automatically",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, new Saver() {
                    public void save(String v) {
                        Prefs.get(SettingsActivity.this).edit().putString("bulb_ip", v).apply();
                        Alarms.schedule(SettingsActivity.this);
                    }
                });
        action("Find bulb on the network", Ui.TILE, new Runnable() {
            public void run() {
                Toast.makeText(SettingsActivity.this, "Searching…", Toast.LENGTH_SHORT).show();
                Yeelight.discover(SettingsActivity.this, new Yeelight.Done() {
                    public void done(boolean ok, JSONArray r) {
                        Toast.makeText(SettingsActivity.this, ok ? "Found: " + Yeelight.ip(SettingsActivity.this)
                                : "Not found – is LAN Control on?", Toast.LENGTH_SHORT).show();
                        if (ok) {
                            ip.setText(Yeelight.ip(SettingsActivity.this));
                            Alarms.schedule(SettingsActivity.this);
                        }
                    }
                });
            }
        });
        Runnable resched = new Runnable() {
            public void run() {
                Alarms.schedule(SettingsActivity.this);
            }
        };
        toggle("Sunrise 10 min before the alarm", "bulb_sunrise", true, resched);
        toggle("Full brightness after the alarm", "bulb_full_on_dismiss", true, null);
        action("Open light controls  ›", Ui.TILE, new Runnable() {
            public void run() {
                startActivity(new Intent(SettingsActivity.this, LightActivity.class));
            }
        });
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
            choices(ClapActions.LABELS, ClapActions.forCount(this, n), new Pick() {
                public void pick(int i) {
                    sp.edit().putInt("clap" + n, i).apply();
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
                        + "\nmic level: " + VoiceListener.level + (voiceTest != null ? "   (speak – a normal voice is 2000+)" : "")
                        + "\nlast heard (wake): " + (VoiceListener.heardWake.length() > 0 ? VoiceListener.heardWake : "–")
                        + "\nlast command: " + (VoiceListener.lastCommand.length() > 0 ? VoiceListener.lastCommand
                        + "  →  " + VoiceCommands.parse(VoiceListener.lastCommand).type : "–"));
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
        note("You can also start listening with claps: Microphone → set 2, 3 or 4 claps to \"Listen\".");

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
                + "\"Play the radio\"  ·  \"Stop\"  ·  \"Volume up\" / \"Volume five\"\n"
                + "\"Light on\" / \"Light off\"  ·  \"Show the weather\"  ·  \"What's on my calendar\"  ·  \"Good night\"");
        note("A timer uses the alarm's snooze slot, so it replaces a snoozed alarm.");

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

            public void onCommand(String text) {
                VoiceCommands.Command c = VoiceCommands.parse(text);
                android.widget.Toast.makeText(SettingsActivity.this, "\"" + text + "\" → " + c.type, android.widget.Toast.LENGTH_LONG).show();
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

    // ------------------------------------------------------------------ spotify connect
    private void spotify() {
        final android.content.SharedPreferences sp = Prefs.get(this);
        heading("Spotify Connect");
        if (!SpotifyService.available(this)) {
            note("This build has no Spotify Connect receiver.");
            return;
        }
        toggle("Clock as a Spotify speaker", "spotify_connect", false, new Runnable() {
            public void run() {
                SpotifyService.sync(SettingsActivity.this);
                render();
            }
        });
        note("Then play music from the Spotify app on your phone or PC: devices icon → \""
                + sp.getString("spotify_name", "Hodiny") + "\". Both must be on the same Wi-Fi and you need Spotify Premium. "
                + "After the first connection you can also start music from the clock – the ♪ dock button opens your playlists, albums and artists.");
        field("Device name", sp.getString("spotify_name", "Hodiny"), "Hodiny",
                android.text.InputType.TYPE_CLASS_TEXT, new Saver() {
                    public void save(String v) {
                        sp.edit().putString("spotify_name", v.trim().length() == 0 ? "Hodiny" : v.trim()).apply();
                        SpotifyService.restart(SettingsActivity.this);
                    }
                });
        TextView l = Ui.text(this, "Quality", .034f, Ui.DIM);
        l.setPadding(0, px(.03f), 0, 0);
        content.addView(l);
        final int[] rates = {96, 160, 320};
        int cur = sp.getInt("spotify_bitrate", 160), sel = 1;
        for (int i = 0; i < 3; i++) if (rates[i] == cur) sel = i;
        choices(new String[]{"Low", "Normal", "High"}, sel, new Pick() {
            public void pick(int i) {
                sp.edit().putInt("spotify_bitrate", rates[i]).apply();
                SpotifyService.restart(SettingsActivity.this);
                render();
            }
        });
        if (SpotifyService.enabled(this)) {
            action("Restart receiver", Ui.TILE, new Runnable() {
                public void run() {
                    SpotifyService.restart(SettingsActivity.this);
                    Toast.makeText(SettingsActivity.this, "Restarting…", Toast.LENGTH_SHORT).show();
                }
            });
            action("Sign out", Ui.TILE, new Runnable() {
                public void run() {
                    SpotifyService.logout(SettingsActivity.this);
                    Toast.makeText(SettingsActivity.this, "Signed out – reconnect from your phone", Toast.LENGTH_SHORT).show();
                }
            });
            liveText(new Runnable() {
                public void run() {
                    live.setText("status: " + SpotifyService.status + "\n\n" + SpotifyService.logTail(12));
                }
            });
        }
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
            String addr = RemoteServer.address(this);
            note(addr != null ? "Open " + addr + " on your phone or PC (same Wi-Fi)." : "Connect the clock to Wi-Fi to use the panel.");
        }
        note("Anyone on your Wi-Fi can open the panel.");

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
