package cz.mathex.hodiny;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Home screen (the "Ember" design): clock, name day and birthdays, alarm, weather, now playing, dock with icons.
 * Standby after a while without touch. Brightness from the light sensor, a wave of the hand wakes it.
 */
public class MainActivity extends Activity {
    private static final Locale CS = Locale.ENGLISH;
    private static final long WEATHER_EVERY = 15 * 60 * 1000L;
    /** Idle time before standby (Settings → Look), 0 = never. */
    private long standbyIdle() {
        long idle = Prefs.get(this).getInt("standby_idle_sec", 15) * 1000L;
        return wokeAtNight && idle > 0 ? Math.min(idle, 10000) : idle; // at night: back to standby after 10 s
    }

    private final Handler h = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat dateFmt = new SimpleDateFormat("EEEE · MMMM d", CS);

    // home screen
    private TextView clock, date, alarmTime, alarmLeft, wTemp, wDesc, wRange;
    private ImageView wIcon;
    private LinearLayout alarmPill, chips, hours;
    private TextView mTitle, mSub;
    private ImageView mArtIcon;
    private LinearLayout bPrev, bPlay, bNext, mediaCard, dock;

    // standby
    private FrameLayout standby;
    private StandbyFace sbFace;
    private LinearLayout bOff, sbOff, bSleep, sbSleep;
    private View musicTile, radioTile; // hidden when the same thing plays in the now-playing card
    private String dismissedPkg; // player that was switched off – don't show it until it plays again
    private PatternView pattern;
    private int builtGen;
    private int artColor; // colour from the album art (0 = none)
    private FrameLayout quickMenu;
    private boolean longFired;
    private boolean downOnArt;
    private final Runnable longPress = new Runnable() {
        public void run() {
            longFired = true;
            if (downOnArt && mc != null) {
                swallowTouch = true;
                startParty();
            } else {
                showQuickMenu();
            }
        }
    };

    /** Secret party mode: hold the now-playing card. */
    private void startParty() {
        Sounds.play(this, Sounds.MENU);
        startActivity(new Intent(this, PartyActivity.class));
    }
    private LinearLayout sbCenter, sbMedia, sbAlarm, sbPrev, sbPlay, sbNext;
    private TextView sbDate, sbClock, sbAlarmTime, sbAlarmLeft, sbTitle, sbSub, sbHint;
    private ImageView sbAlarmIcon, sbMediaIcon, sbArtImg, mArtImg;
    private LinearLayout sbControls, sbArtBox;
    private TextView sbSmallClock, sbSmallDate, sbSmallAlarm;
    // picture of what plays (album art / station logo)
    private String artUri;
    private android.graphics.Bitmap artBitmap;
    private boolean standbyOn;

    // senzory
    private SensorManager sensors;
    private Sensor lightSensor, proxSensor;
    private float lux = -1, bright = -1;
    // night dimming: in a dark room, standby drops to minimum brightness after a delay; a tap restores it
    private long standbySince;
    private boolean nightDimmed, swallowDim;
    private boolean darkRoom;
    private long proxNearAt;
    private float luxBase = -1;
    private long luxDipAt;
    /** Live sensor values for settings (debugging). */
    static volatile String sensorInfo = "sensors: nothing yet";
    private static volatile float lastProx = -1;
    static volatile float luxNow = -1;
    private ClapDetector clap;

    // hudba
    private MediaSessionManager msm;
    private MediaController mc;
    private ComponentName listener;
    private boolean needMediaPermission;

    private VolumeOverlay volume;
    /** Last key pressed (to find the Mute button's code in settings). */
    static volatile String lastKey = "–";
    private long lastTouch = System.currentTimeMillis();
    private boolean swallowTouch;

    private int px(float f) {
        return Ui.px(this, f);
    }

    // ================================================================== layout
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.loadFonts(this);
        getWindow().getDecorView().setBackgroundColor(Ui.BG);
        FrameLayout root = new FrameLayout(this);
        rootView = root;
        current = new java.lang.ref.WeakReference<>(this);
        builtGen = Ui.paletteGen;
        pattern = new PatternView(this);
        pattern.setKind(Prefs.get(this).getInt("home_pattern", 0));
        root.addView(pattern, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout main = Ui.box(this, true);
        main.setPadding(px(.0625f), px(.054f), px(.0625f), px(.05f));
        pages = new HomePages(this);
        pager = new HomePager(this);
        pager.setListener(new HomePager.Listener() {
            public void onPage(int page) {
                lastTouch = System.currentTimeMillis();
                if (page != 2) pages.closeWeatherDay();
                if (page != 1) pages.resetCalendarView();
                if (pager.touched()) Sounds.play(MainActivity.this, Sounds.TAP); // not when the clock turns the page itself
            }
        });
        pager.addView(main);
        pager.addView(pages.calendarPage());
        pager.addView(pages.weatherPage());
        pager.addView(pages.alarmsPage());
        root.addView(pager, new FrameLayout.LayoutParams(-1, -1));

        // --- top row: clock left, weather right
        LinearLayout topRow = Ui.box(this, false);
        main.addView(topRow, Ui.lp(-1, 0, 1f));

        LinearLayout left = Ui.box(this, true);
        left.setGravity(Gravity.CENTER_VERTICAL);
        topRow.addView(left, Ui.lp(0, -1, 1f));

        date = Ui.text(this, "", .044f, Ui.DIM);
        left.addView(date);

        clock = Ui.text(this, "--:--", .325f, Ui.INK);
        clock.setTypeface(Ui.display());
        clock.setLetterSpacing(-0.04f);
        clock.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                setStandby(true);
            }
        });
        left.addView(clock, Ui.top(this, .02f));

        chips = Ui.box(this, false);
        left.addView(chips, Ui.top(this, .03f));

        alarmPill = Ui.box(this, false);
        alarmPill.setGravity(Gravity.CENTER_VERTICAL);
        alarmPill.setBackground(Ui.tile(this, Ui.AMBER_BG, .033f));
        alarmPill.setPadding(px(.025f), px(.021f), px(.033f), px(.021f));
        alarmPill.addView(Ui.icon(this, R.drawable.ic_alarm, Ui.AMBER, .052f));
        alarmTime = Ui.text(this, "", .04f, Ui.AMBER);
        alarmTime.setTypeface(Ui.medium());
        alarmPill.addView(alarmTime, Ui.left(this, .02f));
        alarmLeft = Ui.text(this, "", .04f, Ui.AMBER_SOFT);
        alarmLeft.setSingleLine(true);
        alarmLeft.setEllipsize(TextUtils.TruncateAt.END);
        alarmPill.addView(alarmLeft, Ui.left(this, .012f));
        alarmPill.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showAlarms();
            }
        });
        left.addView(alarmPill, Ui.top(this, .025f));

        // running timer: countdown under the alarm, tap → Timers
        timerPill = Ui.text(this, "", .04f, Ui.AMBER);
        timerPill.setTypeface(Ui.medium());
        timerPill.setSingleLine(true);
        timerPill.setEllipsize(TextUtils.TruncateAt.END);
        timerPill.setBackground(Ui.tile(this, Ui.AMBER_BG, .033f));
        timerPill.setPadding(px(.03f), px(.018f), px(.033f), px(.018f));
        timerPill.setVisibility(View.GONE);
        timerPill.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, AlarmsActivity.class).putExtra("tab", "timers"));
            }
        });
        left.addView(timerPill, Ui.top(this, .015f));

        // weather card
        LinearLayout wCard = Ui.box(this, true);
        wCard.setBackground(Ui.round(Ui.TILE, px(.054f)));
        wCard.setPadding(px(.046f), px(.042f), px(.046f), px(.038f));
        wCard.setGravity(Gravity.CENTER_VERTICAL);
        wCard.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                wDesc.setText("updating…");
                loadWeather();
            }
        });
        wCard.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                openSettings();
                return true;
            }
        });
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(px(.546f), -1);
        wl.leftMargin = px(.046f);
        topRow.addView(wCard, wl);

        LinearLayout wRow = Ui.box(this, false);
        wRow.setGravity(Gravity.CENTER_VERTICAL);
        wIcon = Ui.icon(this, R.drawable.w_cloud, Ui.TEAL, .112f);
        wRow.addView(wIcon);
        wTemp = Ui.text(this, "--°", .13f, Ui.INK);
        wTemp.setTypeface(Ui.display());
        wTemp.setLetterSpacing(-0.03f);
        wRow.addView(wTemp, Ui.left(this, .025f));
        wCard.addView(wRow);
        wDesc = Ui.text(this, "loading weather…", .037f, Ui.INK);
        wDesc.setSingleLine(true);
        wDesc.setEllipsize(TextUtils.TruncateAt.END);
        wCard.addView(wDesc, Ui.top(this, .02f));
        wRange = Ui.text(this, "", .033f, Ui.DIM);
        wCard.addView(wRange, Ui.top(this, .012f));
        View line = new View(this);
        line.setBackgroundColor(Ui.LINE);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, Math.max(1, px(.002f)));
        ll.topMargin = px(.025f);
        ll.bottomMargin = px(.02f);
        wCard.addView(line, ll);
        hours = Ui.box(this, false);
        wCard.addView(hours, new LinearLayout.LayoutParams(-1, -2));

        // --- bottom row: now playing + dock
        LinearLayout bottom = Ui.box(this, false);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, px(.183f));
        bl.topMargin = px(.0375f);
        main.addView(bottom, bl);

        LinearLayout media = Ui.box(this, false);
        mediaCard = media;
        media.setGravity(Gravity.CENTER_VERTICAL);
        media.setBackground(Ui.tile(this));
        media.setPadding(px(.025f), 0, px(.02f), 0);
        media.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                if (mc == null) return false;
                startParty();
                return true;
            }
        });
        media.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openPlayer();
            }
        });
        bottom.addView(media, Ui.lp(0, -1, 1f));

        LinearLayout art = Ui.box(this, false);
        art.setGravity(Gravity.CENTER);
        art.setBackground(Ui.round(Ui.TEAL_BG, px(.031f)));
        mArtIcon = Ui.icon(this, R.drawable.ic_radio, Ui.TEAL, .066f);
        art.addView(mArtIcon);
        art.setClipToOutline(true);
        mArtImg = new ImageView(this);
        mArtImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mArtImg.setVisibility(View.GONE);
        art.addView(mArtImg, new LinearLayout.LayoutParams(-1, -1));
        media.addView(art, new LinearLayout.LayoutParams(px(.125f), px(.125f)));

        LinearLayout mt = Ui.box(this, true);
        mTitle = Ui.text(this, "Nothing playing", .038f, Ui.INK);
        mTitle.setTypeface(Ui.medium());
        mTitle.setSingleLine(true);
        mTitle.setEllipsize(TextUtils.TruncateAt.END);
        mSub = Ui.text(this, "tap for radio", .031f, Ui.DIM);
        mSub.setSingleLine(true);
        mSub.setEllipsize(TextUtils.TruncateAt.END);
        mt.addView(mTitle);
        mt.addView(mSub, Ui.top(this, .008f));
        LinearLayout.LayoutParams mtl = Ui.lp(0, -2, 1f);
        mtl.leftMargin = px(.025f);
        media.addView(mt, mtl);

        bPrev = Ui.roundButton(this, R.drawable.ic_prev, Ui.SOFT, 0, .092f, .052f);
        bPlay = Ui.roundButton(this, R.drawable.ic_play, Ui.ON_AMBER, Ui.AMBER, .117f, .052f);
        bNext = Ui.roundButton(this, R.drawable.ic_next, Ui.SOFT, 0, .092f, .052f);
        bSleep = Ui.roundButton(this, R.drawable.w_moon, Ui.DIM, 0, .092f, .046f);
        bOff = Ui.roundButton(this, R.drawable.ic_power, Ui.DIM, 0, .092f, .046f);
        bPrev.setVisibility(View.GONE); // on the home screen "off" instead of "previous" (previous is in standby)
        media.addView(bPrev);
        media.addView(bPlay);
        media.addView(bNext);
        media.addView(bSleep);
        media.addView(bOff);

        dock = Ui.box(this, false);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(px(.833f), -1);
        dl.leftMargin = px(.025f);
        bottom.addView(dock, dl);
        dockTile(dock, R.drawable.ic_alarm, Ui.AMBER, new Runnable() {
            public void run() {
                showAlarms();
            }
        });
        android.widget.ImageView musicIcon = dockTile(dock, R.drawable.ic_music, Ui.INK, new Runnable() {
            public void run() {
                Music.open(MainActivity.this);
            }
        });
        musicTile = (View) musicIcon.getParent();
        musicTile.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class).putExtra("section", 2)); // pick the music app
                return true;
            }
        });
        radioTile = (View) dockTile(dock, R.drawable.ic_radio, Ui.TEAL, new Runnable() {
            public void run() {
                startActivity(new Intent(MainActivity.this, RadioActivity.class));
            }
        }).getParent();
        dockTile(dock, R.drawable.ic_grid, Ui.INK, new Runnable() {
            public void run() {
                startActivity(new Intent(MainActivity.this, AppsActivity.class));
            }
        });
        dockTile(dock, R.drawable.ic_settings, Ui.INK, new Runnable() {
            public void run() {
                openSettings();
            }
        });

        buildStandby(root);
        setContentView(root);

        View.OnClickListener prev = new View.OnClickListener() {
            public void onClick(View v) {
                if (mc != null) mc.getTransportControls().skipToPrevious();
            }
        };
        View.OnClickListener play = new View.OnClickListener() {
            public void onClick(View v) {
                if (mc == null) return;
                if (isPlaying(mc)) mc.getTransportControls().pause();
                else mc.getTransportControls().play();
            }
        };
        View.OnClickListener next = new View.OnClickListener() {
            public void onClick(View v) {
                if (mc != null) mc.getTransportControls().skipToNext();
            }
        };
        bPrev.setOnClickListener(prev);
        sbPrev.setOnClickListener(prev);
        bPlay.setOnClickListener(play);
        sbPlay.setOnClickListener(play);
        bNext.setOnClickListener(next);
        sbNext.setOnClickListener(next);
        View.OnClickListener off = new View.OnClickListener() {
            public void onClick(View v) {
                stopMedia();
            }
        };
        bOff.setOnClickListener(off);
        sbOff.setOnClickListener(off);
        View.OnClickListener sleep = new View.OnClickListener() {
            public void onClick(View v) {
                SleepTimer.set(MainActivity.this, SleepTimer.nextStep());
                android.widget.Toast.makeText(MainActivity.this, SleepTimer.active()
                        ? "Music turns off in " + SleepTimer.minutesLeft() + " min" : "Sleep timer off", android.widget.Toast.LENGTH_SHORT).show();
                updateMedia();
            }
        };
        bSleep.setOnClickListener(sleep);
        sbSleep.setOnClickListener(sleep);
        View.OnLongClickListener offLong = new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                stopMedia();
                return true;
            }
        };
        bPlay.setOnLongClickListener(offLong);
        sbPlay.setOnLongClickListener(offLong);

        msm = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
        listener = new ComponentName(this, MediaListener.class);
        showCachedWeather();
        Alarms.schedule(this);
    }

    private android.widget.ImageView dockTile(LinearLayout dock, int icon, int color, final Runnable action) {
        LinearLayout t = Ui.box(this, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.tile(this));
        android.widget.ImageView iv = Ui.icon(this, icon, color, .07f);
        t.addView(iv);
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                action.run();
            }
        });
        LinearLayout.LayoutParams p = Ui.lp(0, -1, 1f);
        if (dock.getChildCount() > 0) p.leftMargin = px(.017f);
        dock.addView(t, p);
        return iv;
    }

    private void buildStandby(FrameLayout root) {
        standby = new FrameLayout(this);
        standby.setBackgroundColor(Ui.BG_STANDBY);
        standby.setClickable(true); // touches in standby never fall through to the home screen below

        sbCenter = Ui.box(this, true);
        sbCenter.setGravity(Gravity.CENTER);
        sbDate = Ui.text(this, "", .044f, Ui.DIM);
        sbDate.setGravity(Gravity.CENTER_HORIZONTAL);
        sbCenter.addView(sbDate, new LinearLayout.LayoutParams(-2, -2));
        sbClock = Ui.text(this, "", .42f, Ui.INK);
        sbClock.setTypeface(Ui.display());
        sbClock.setLetterSpacing(-0.045f);
        sbCenter.addView(sbClock, Ui.top(this, .02f));
        sbAlarm = Ui.box(this, false);
        sbAlarm.setGravity(Gravity.CENTER_VERTICAL);
        sbAlarmIcon = Ui.icon(this, R.drawable.ic_alarm, Ui.AMBER, .054f);
        sbAlarm.addView(sbAlarmIcon);
        sbAlarmTime = Ui.text(this, "", .048f, Ui.AMBER);
        sbAlarmTime.setTypeface(Ui.medium());
        sbAlarm.addView(sbAlarmTime, Ui.left(this, .02f));
        sbAlarmLeft = Ui.text(this, "", .048f, Ui.AMBER_SOFT);
        sbAlarm.addView(sbAlarmLeft, Ui.left(this, .012f));
        sbCenter.addView(sbAlarm, Ui.top(this, .045f));
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-1, -1);
        standby.addView(sbCenter, cp);
        sbCenter.setVisibility(View.GONE); // replaced by the faces in StandbyFace (the original = "Classic")
        sbFace = new StandbyFace(this);
        sbFace.setStyle(StandbyFace.resolve(this));
        updateSbWeather();
        standby.addView(sbFace, new FrameLayout.LayoutParams(-1, -1));

        // current weather in the top-right corner of standby
        sbWeather = Ui.box(this, false);
        sbWeather.setGravity(Gravity.CENTER_VERTICAL);
        sbWeatherIcon = Ui.icon(this, R.drawable.w_sun, Ui.DIM, .07f);
        sbWeather.addView(sbWeatherIcon);
        sbWeatherTemp = Ui.text(this, "", .06f, Ui.DIM);
        sbWeatherTemp.setTypeface(Ui.display());
        sbWeather.addView(sbWeatherTemp, Ui.left(this, .015f));
        FrameLayout.LayoutParams wl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        wl.topMargin = px(.04f);
        wl.leftMargin = px(.05f);
        standby.addView(sbWeather, wl);
        sbWeather.setVisibility(View.GONE);

        // official weather warning under it (DHMZ via MeteoAlarm)
        // a line at the very top; the face shrinks a little to make room, so it never covers the time or temperature
        sbWarn = Ui.text(this, "", .036f, Ui.AMBER);
        sbWarn.setTypeface(Ui.medium());
        sbWarn.setSingleLine(true);
        sbWarn.setEllipsize(TextUtils.TruncateAt.END);
        sbWarn.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams wnl = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        wnl.topMargin = px(.02f);
        wnl.leftMargin = px(.06f);
        wnl.rightMargin = px(.06f);
        standby.addView(sbWarn, wnl);
        sbWarn.setVisibility(View.GONE);

        // when something plays: the main element is the player (picture + title + big buttons), time and alarm small at the top
        sbMedia = Ui.box(this, false);
        sbMedia.setGravity(Gravity.CENTER_VERTICAL);
        sbMedia.setPadding(px(.067f), px(.067f), px(.067f), px(.067f));

        sbArtBox = Ui.box(this, false);
        sbArtBox.setGravity(Gravity.CENTER);
        sbArtBox.setBackground(Ui.round(Ui.TEAL_BG, px(.054f)));
        sbArtBox.setClipToOutline(true);
        sbMediaIcon = Ui.icon(this, R.drawable.ic_radio, Ui.TEAL, .2f);
        sbArtBox.addView(sbMediaIcon);
        sbArtImg = new ImageView(this);
        sbArtImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        sbArtImg.setVisibility(View.GONE);
        sbArtBox.addView(sbArtImg, new LinearLayout.LayoutParams(-1, -1));
        sbMedia.addView(sbArtBox, new LinearLayout.LayoutParams(px(.73f), px(.73f)));

        LinearLayout info = Ui.box(this, true);
        LinearLayout.LayoutParams il = Ui.lp(0, -1, 1f);
        il.leftMargin = px(.058f);
        sbMedia.addView(info, il);

        LinearLayout topLine = Ui.box(this, false);
        topLine.setGravity(Gravity.BOTTOM);
        sbSmallClock = Ui.text(this, "", .1f, Ui.INK);
        sbSmallClock.setTypeface(Ui.display());
        sbSmallClock.setLetterSpacing(-0.03f);
        topLine.addView(sbSmallClock);
        LinearLayout meta = Ui.box(this, true);
        sbSmallDate = Ui.text(this, "", .033f, Ui.DIM);
        sbSmallDate.setSingleLine(true);
        meta.addView(sbSmallDate);
        sbSmallAlarm = Ui.text(this, "", .033f, Ui.AMBER);
        sbSmallAlarm.setSingleLine(true);
        meta.addView(sbSmallAlarm, Ui.top(this, .008f));
        LinearLayout.LayoutParams ml = Ui.lp(0, -2, 1f);
        ml.leftMargin = px(.03f);
        ml.bottomMargin = px(.012f);
        topLine.addView(meta, ml);
        info.addView(topLine);

        View gap = new View(this);
        info.addView(gap, Ui.lp(-1, 0, 1f));

        sbTitle = Ui.text(this, "", .068f, Ui.INK);
        sbTitle.setTypeface(Ui.medium());
        sbTitle.setMaxLines(2);
        sbTitle.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(sbTitle);
        sbSub = Ui.text(this, "", .045f, Ui.DIM);
        sbSub.setSingleLine(true);
        sbSub.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(sbSub, Ui.top(this, .015f));

        View gap2 = new View(this);
        info.addView(gap2, Ui.lp(-1, 0, 1f));

        sbControls = Ui.box(this, false);
        sbControls.setGravity(Gravity.CENTER_VERTICAL);
        sbPrev = Ui.roundButton(this, R.drawable.ic_prev, Ui.SOFT, 0, .15f, .07f);
        sbPlay = Ui.roundButton(this, R.drawable.ic_pause, Ui.ON_AMBER, Ui.AMBER, .19f, .075f);
        sbNext = Ui.roundButton(this, R.drawable.ic_next, Ui.SOFT, 0, .15f, .07f);
        sbControls.addView(sbPrev);
        LinearLayout.LayoutParams ppl = new LinearLayout.LayoutParams(px(.19f), px(.19f));
        ppl.leftMargin = ppl.rightMargin = px(.04f);
        sbControls.addView(sbPlay, ppl);
        sbControls.addView(sbNext);
        sbSleep = Ui.roundButton(this, R.drawable.w_moon, Ui.DIM, 0, .11f, .055f);
        LinearLayout.LayoutParams sll = new LinearLayout.LayoutParams(px(.11f), px(.11f));
        sll.leftMargin = px(.03f);
        sbControls.addView(sbSleep, sll);
        sbOff = Ui.roundButton(this, R.drawable.ic_power, Ui.DIM, 0, .11f, .055f);
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(px(.11f), px(.11f));
        ol.leftMargin = px(.03f);
        sbControls.addView(sbOff, ol);
        info.addView(sbControls);

        standby.addView(sbMedia, new FrameLayout.LayoutParams(-1, -1));
        sbMedia.setVisibility(View.GONE);

        sbHint = Ui.text(this, "", .027f, Ui.DIM);
        sbHint.setVisibility(View.GONE);

        standby.setVisibility(View.GONE);
        root.addView(standby, new FrameLayout.LayoutParams(-1, -1));
    }

    // ================================================================== lifecycle
    @Override
    protected void onStart() {
        super.onStart();
        registerReceiver(alarmChanged, new IntentFilter(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED));
        try {
            msm.addOnActiveSessionsChangedListener(sessions, listener, h);
        } catch (SecurityException ignored) {
            // no permission yet – bindMedia shows a prompt
        }
        bindMedia();
        updateAlarm();
        h.post(tick);
        startSensors();
        startClap();
        loadToday(false);
    }

    private VoiceListener voice;

    /** Microphone: the voice assistant (which also hears claps), or claps alone, as set in Settings. */
    private void startClap() {
        if (clap != null) clap.stop();
        clap = null;
        if (voice != null) voice.stop();
        voice = null;
        boolean mic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (!mic) {
            VoiceListener.state = "microphone permission missing";
            return;
        }
        boolean voiceOn = Voice.enabled(this) && !MemoryGuard.voicePaused;
        if (!Voice.enabled(this)) VoiceListener.state = "off";
        else if (MemoryGuard.voicePaused) VoiceListener.state = "paused – low memory (comes back by itself)";
        else if (!VoiceModel.ready(this) && !CloudVoice.enabled(this)) VoiceListener.state = "speech model not downloaded (or turn on online voice)";
        ClapDetector.Listener cl = new ClapDetector.Listener() {
            public void onClaps(int count) {
                if (standbyOn && sbFace.poke(StandbyFace.POKE_CLAP)) { /* the Eyes face flinches but doesn't wake */ }
                clapAction(count);
            }
        };
        if (voiceOn && (VoiceModel.ready(this) || CloudVoice.enabled(this))) {
            voice = new VoiceListener(this, voiceListener, Prefs.clapEnabled(this) ? new ClapDetector(cl) : null,
                    VoiceListener.wakePhrase(this));
            voice.start();
        } else if (Prefs.clapEnabled(this)) {
            clap = new ClapDetector(cl);
            clap.start();
        }
    }

    /** Restart the microphone users (after the memory guard paused or resumed the voice assistant). */
    static void restartMic() {
        remote(new Remote() {
            public void run(MainActivity a) {
                if (a.resumed) a.startClap();
            }
        });
    }

    private void clapAction(int count) {
        int action = ClapActions.forCount(this, count);
        String claps = count == 2 ? "👏👏" : count == 3 ? "👏👏👏" : "👏×4";
        String msg = null;
        switch (action) {
            case ClapActions.PLAY_PAUSE:
                if (mc != null) {
                    if (isPlaying(mc)) mc.getTransportControls().pause();
                    else mc.getTransportControls().play();
                }
                msg = mc == null ? "nothing playing" : isPlaying(mc) ? "paused" : "playing";
                break;
            case ClapActions.WAKE:
                lastTouch = System.currentTimeMillis();
                if (nightDimmed) {
                    nightDimmed = false;
                    applyBrightness();
                }
                if (standbyOn) setStandby(false);
                break;
            case ClapActions.LISTEN:
                if (voice != null) voice.listenNow();
                else msg = "voice assistant is off";
                break;
            case ClapActions.SAY:
                lastTouch = System.currentTimeMillis();
                if (nightDimmed) { // so you can also read it
                    nightDimmed = false;
                    standbySince = System.currentTimeMillis();
                    applyBrightness();
                }
                RemoteServer.speak(this, ClapActions.timeAndWeather(this));
                break;
            default:
                return;
        }
        if (msg != null) android.widget.Toast.makeText(this, claps + "  " + msg, android.widget.Toast.LENGTH_SHORT).show();
    }

    // ================================================================== voice assistant
    private LinearLayout voiceCard;
    private TextView voiceText, voiceHint;
    private final Runnable hideVoice = new Runnable() {
        public void run() {
            if (voiceCard != null) voiceCard.setVisibility(View.GONE);
        }
    };

    private void showVoice(String text, String hint, int color, long hideAfter) {
        if (voiceCard == null) {
            voiceCard = Ui.box(this, true);
            voiceCard.setGravity(Gravity.CENTER_HORIZONTAL);
            voiceCard.setBackground(Ui.round(Ui.TILE_PRESSED, px(.05f)));
            voiceCard.setPadding(px(.05f), px(.03f), px(.05f), px(.03f));
            voiceText = Ui.text(this, "", .06f, Ui.INK);
            voiceText.setTypeface(Ui.medium());
            voiceText.setGravity(Gravity.CENTER);
            voiceText.setMaxLines(3);
            voiceCard.addView(voiceText);
            voiceHint = Ui.text(this, "", .034f, Ui.DIM);
            voiceHint.setGravity(Gravity.CENTER);
            voiceHint.setSingleLine(true);
            voiceHint.setEllipsize(android.text.TextUtils.TruncateAt.END);
            voiceCard.addView(voiceHint, Ui.top(this, .01f));
            voiceCard.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    hideVoice.run();
                }
            });
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
            lp.leftMargin = lp.rightMargin = px(.08f);
            lp.bottomMargin = px(.06f);
            rootView.addView(voiceCard, lp);
        }
        voiceText.setText(text);
        voiceText.setTextColor(color);
        voiceHint.setText(hint);
        voiceHint.setVisibility(hint.length() > 0 ? View.VISIBLE : View.GONE);
        voiceCard.setVisibility(View.VISIBLE);
        voiceCard.bringToFront();
        h.removeCallbacks(hideVoice);
        if (hideAfter > 0) h.postDelayed(hideVoice, hideAfter);
    }

    /** Lowers music while listening (players that honour audio focus duck or pause). */
    @SuppressWarnings("deprecation")
    private void duck(boolean on) {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (on) am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
        else am.abandonAudioFocus(null);
    }

    private final VoiceListener.Listener voiceListener = new VoiceListener.Listener() {
        public void onWake() {
            lastTouch = System.currentTimeMillis();
            if (nightDimmed) {
                nightDimmed = false;
                standbySince = System.currentTimeMillis();
                applyBrightness();
            }
            duck(true);
            Sounds.play(MainActivity.this, Sounds.TAP);
            showVoice("Listening…", "e.g. \"what's the weather\" or \"set an alarm for seven\"", Ui.AMBER, 9000);
        }

        public void onPartial(String text) {
            lastTouch = System.currentTimeMillis();
            showVoice(text, "", Ui.SOFT, 9000);
        }

        public void onCommand(String text, final String free) {
            duck(false);
            lastTouch = System.currentTimeMillis();
            VoiceCommands.Command c = VoiceCommands.parse(text);
            if (c.type == VoiceCommands.Type.UNKNOWN && free.trim().length() > 0 && Ai.enabled(MainActivity.this)) {
                askAi(free.trim());
                return;
            }
            runCommand(c);
        }

        public void onAudio(final short[] pcm, final int n, final String offline) {
            lastTouch = System.currentTimeMillis();
            showVoice("…", "", Ui.AMBER, 20000);
            new Thread(new Runnable() {
                public void run() {
                    final String said = CloudVoice.transcribe(MainActivity.this, pcm, n);
                    if (said == null) { // no internet: the offline recogniser's guess
                        runOnUiThread(new Runnable() {
                            public void run() {
                                onCommand(offline, "");
                            }
                        });
                        return;
                    }
                    VoiceListener.lastCommand = said;
                    runOnUiThread(new Runnable() {
                        public void run() {
                            showVoice("\u201c" + said + "\u201d", "thinking…", Ui.SOFT, 20000);
                        }
                    });
                    final CloudVoice.Result r = said.length() == 0 ? new CloudVoice.Result() : CloudVoice.interpret(MainActivity.this, said);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            duck(false);
                            if (r == null) { // AI unreachable: fixed phrases on Whisper's text
                                onCommand(said, "");
                            } else if (r.command != null) {
                                runCommand(r.command);
                            } else if (r.answer != null && r.answer.length() > 0) {
                                showVoice(r.answer, "you: " + said, Ui.INK, Math.max(8000, r.answer.length() * 80));
                                if (Prefs.get(MainActivity.this).getBoolean("voice_speak", true))
                                    RemoteServer.speak(MainActivity.this, r.answer);
                            } else {
                                hideVoice.run();
                            }
                        }
                    });
                }
            }).start();
        }

        public void onTimeout() {
            duck(false);
            hideVoice.run();
        }

        public void onFailed(String why) {
            showVoice("Voice assistant unavailable", why, Ui.DIM, 6000);
        }
    };

    private void runCommand(VoiceCommands.Command c) {
        String[] reply = Voice.run(this, c);
        showVoice(reply[0], "heard: " + c.heard, Ui.INK, 7000);
        if (reply.length > 1 && Prefs.get(this).getBoolean("voice_speak", true)) RemoteServer.speak(this, reply[1]);
    }

    /** A question the commands don't cover → Groq; the answer is shown and spoken. */
    private void askAi(final String q) {
        showVoice("Thinking…", "\u201c" + q + "\u201d", Ui.AMBER, 30000);
        new Thread(new Runnable() {
            public void run() {
                final String a = Ai.ask(MainActivity.this, q);
                runOnUiThread(new Runnable() {
                    public void run() {
                        showVoice(a, "you: " + q, Ui.INK, Math.max(8000, a.length() * 80));
                        if (Prefs.get(MainActivity.this).getBoolean("voice_speak", true)) RemoteServer.speak(MainActivity.this, a);
                    }
                });
            }
        }).start();
    }

    /** Voice commands that act on the home screen itself; true if handled here. */
    boolean voiceUi(VoiceCommands.Type t) {
        switch (t) {
            case STANDBY:
                h.postDelayed(new Runnable() {
                    public void run() {
                        setStandby(true);
                    }
                }, 2500);
                return true;
            case SHOW_HOME:
                if (standbyOn) setStandby(false);
                pager.setPage(0, true);
                return true;
            case SHOW_CALENDAR:
                if (standbyOn) setStandby(false);
                pager.setPage(1, true);
                return true;
            case SHOW_WEATHER:
                if (standbyOn) setStandby(false);
                pager.setPage(2, true);
                return true;
            case SHOW_ALARMS:
                if (standbyOn) setStandby(false);
                pager.setPage(3, true);
                return true;
            case STOP:
                if (mc != null && isPlaying(mc)) mc.getTransportControls().pause();
                return true;
            default:
                return false;
        }
    }

    /** After a voice command changed alarms. */
    void voiceRefresh() {
        updateAlarm();
        updateMedia();
    }

    /** Events for the Agenda standby face. */
    void updateAgenda() {
        if (sbFace != null && pages != null) sbFace.setAgenda(pages.eventsFor(0), pages.eventsFor(1));
    }

    /** Today's calendar from the live home screen (empty when it isn't running). */
    static java.util.List<String> todayEvents() {
        MainActivity a = current != null ? current.get() : null;
        if (a == null || a.pages == null) return new java.util.ArrayList<>();
        return a.pages.todaySpoken();
    }

    String nextEventText() {
        return pages != null ? pages.nextEventText() : null;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        startClap();
    }

    private boolean resumed;

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        Ui.loadFonts(this);
        if (builtGen != Ui.paletteGen) { // the palette changed → build again
            recreate();
            return;
        }
        pattern.setKind(Prefs.get(this).getInt("home_pattern", 0));
        sbFace.setStyle(StandbyFace.resolve(this));
        updateSbWeather();
        lastAmbient = 0; // after coming back from settings load the colour at once
        updateAmbient();
        Ui.immersive(this);
        lastTouch = System.currentTimeMillis();
        if (System.currentTimeMillis() - Prefs.get(this).getLong("weather_ts", 0) > WEATHER_EVERY) loadWeather();
        pages.maybeLoadCalendar();
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) {
            Ui.immersive(this);
            lastTouch = System.currentTimeMillis();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        h.removeCallbacks(tick);
        try {
            unregisterReceiver(alarmChanged);
        } catch (IllegalArgumentException ignored) {
        }
        msm.removeOnActiveSessionsChangedListener(sessions);
        setController(null);
        if (sensors != null) sensors.unregisterListener(sensorListener);
        if (clap != null) clap.stop();
        clap = null;
        if (voice != null) voice.stop();
        voice = null;
        duck(false); // never leave music lowered
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        // from a side screen after a while idle go straight to standby, otherwise the Home button = home screen
        setStandby(i != null && i.getBooleanExtra("standby", false));
    }

    // ================================================================== web control panel hooks
    interface Remote {
        void run(MainActivity a);
    }

    private static volatile java.lang.ref.WeakReference<MainActivity> current;
    private static final Handler REMOTE_UI = new Handler(android.os.Looper.getMainLooper());
    private FrameLayout rootView;
    private HomePager pager;
    private HomePages pages;
    private int sbWeatherCode = -1;
    private boolean sbWeatherDay = true;
    private LinearLayout sbWeather;
    private ImageView sbWeatherIcon;
    private TextView sbWeatherTemp, sbWarn;
    private String sbWeatherText;
    private TextView remoteMsg;
    private final Runnable hideRemoteMsg = new Runnable() {
        public void run() {
            if (remoteMsg != null) remoteMsg.setVisibility(View.GONE);
        }
    };

    /** Runs on the UI thread with the live home screen, if there is one. */
    static void remote(final Remote r) {
        REMOTE_UI.post(new Runnable() {
            public void run() {
                MainActivity a = current != null ? current.get() : null;
                if (a != null && !a.isDestroyed()) r.run(a);
            }
        });
    }

    void showRemoteMessage(String text, int seconds) {
        if (text == null || text.trim().length() == 0) {
            hideRemoteMsg.run();
            return;
        }
        if (remoteMsg == null) {
            remoteMsg = Ui.text(this, "", .1f, Ui.INK);
            remoteMsg.setTypeface(Ui.medium());
            remoteMsg.setGravity(Gravity.CENTER);
            remoteMsg.setBackgroundColor(Ui.BG);
            remoteMsg.setPadding(px(.06f), px(.04f), px(.06f), px(.04f));
            remoteMsg.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    hideRemoteMsg.run();
                }
            });
            rootView.addView(remoteMsg, new FrameLayout.LayoutParams(-1, -1));
        }
        String t = text.trim();
        remoteMsg.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                Ui.base(this) * (t.length() < 20 ? .16f : t.length() < 60 ? .1f : .07f));
        remoteMsg.setText(t);
        remoteMsg.setVisibility(View.VISIBLE);
        remoteMsg.bringToFront();
        lastTouch = System.currentTimeMillis();
        h.removeCallbacks(hideRemoteMsg);
        h.postDelayed(hideRemoteMsg, seconds * 1000L);
        Sounds.play(this, Sounds.WAKE);
    }

    void remoteStandby(boolean on) {
        lastTouch = System.currentTimeMillis();
        setStandby(on);
    }

    /** Weather corner on standby: hidden while music shows, dimmer in a dark room. */
    private void updateSbWeather() {
        if (sbWeather == null) return;
        java.util.List<Warnings.Warning> warn = Warnings.active(this);
        String wind = Sea.strongText(this);
        if (mc != null) { // the music player fills standby; the warning is on the home screen
            sbWarn.setVisibility(View.GONE);
        } else if (warn.isEmpty() && wind != null) {
            sbWarn.setText("💨 " + wind);
            sbWarn.setTextColor(isDark() ? Ui.FAINT : Ui.SOFT);
            sbWarn.setVisibility(View.VISIBLE);
        } else if (warn.isEmpty()) {
            sbWarn.setVisibility(View.GONE);
        } else {
            Warnings.Warning w = warn.get(0);
            sbWarn.setText("⚠ " + w.text() + (warn.size() > 1 ? "  +" + (warn.size() - 1) : ""));
            sbWarn.setTextColor(isDark() ? Ui.mix(w.color(), 0xFF000000, .45f) : w.color());
            sbWarn.setVisibility(View.VISIBLE);
        }
        boolean show = sbWeatherText != null && mc == null && Prefs.get(this).getBoolean("standby_weather", true);
        sbFace.setTopInset(sbWarn.getVisibility() == View.VISIBLE ? px(.085f) : 0);
        boolean inFace = show && sbFace.drawsWeather(); // Flip shows it big between the date and the time
        sbWeather.setVisibility(show && !inFace ? View.VISIBLE : View.GONE);
        int hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        int col = isDark() ? Ui.FAINT : Ui.SOFT;
        sbFace.setWeather(inFace ? sbWeatherText : null, Weather.icon(sbWeatherCode, sbWeatherDay && hr >= 6 && hr < 19),
                isDark() ? Ui.FAINT : Ui.DIM);
        if (!show || inFace) return;
        sbWeatherIcon.setImageResource(Weather.icon(sbWeatherCode, sbWeatherDay && hr >= 6 && hr < 19));
        Ui.tint(sbWeatherIcon, col);
        sbWeatherTemp.setText(sbWeatherText);
        sbWeatherTemp.setTextColor(col);
    }

    void calendarChanged() {
        loadToday(true);
        updateAgenda();
    }

    void remoteRefresh() {
        updateAlarm();
        pages.maybeLoadCalendar();
        loadToday(true);
        if (Prefs.get(this).getLong("weather_ts", 0) == 0) loadWeather(); // location changed
    }

    @Override
    public void onBackPressed() {
        setStandby(false); // the launcher doesn't close on Back
    }

    @Override
    public boolean onKeyDown(int code, android.view.KeyEvent e) {
        lastKey = android.view.KeyEvent.keyCodeToString(code) + " (" + code + ")";
        if (volume == null) volume = new VolumeOverlay(this);
        if (volume.onKeyDown(code)) return true;
        return super.onKeyDown(code, e);
    }

    private static boolean inside(View v, MotionEvent e) {
        if (!v.isShown()) return false; // also when a parent is hidden (player in standby)
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        float x = e.getRawX(), y = e.getRawY();
        return x >= loc[0] && x < loc[0] + v.getWidth() && y >= loc[1] && y < loc[1] + v.getHeight();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        lastTouch = System.currentTimeMillis();
        if (nightDimmed && standbyOn && e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            // first tap only brings the brightness back; standby stays
            nightDimmed = false;
            standbySince = System.currentTimeMillis();
            swallowDim = true;
            applyBrightness();
            return true;
        }
        if (swallowDim) {
            int ac = e.getActionMasked();
            if (ac == MotionEvent.ACTION_UP || ac == MotionEvent.ACTION_CANCEL) swallowDim = false;
            return true;
        }
        if (quickMenu != null) { // quick menu on standby: touches belong to it
            if (swallowTouch) {
                if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL)
                    swallowTouch = false;
                return true;
            }
            Sounds.touch(this, e);
            return super.dispatchTouchEvent(e);
        }
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && standbyOn) {
            if (!inside(sbControls, e)) {
                // short tap = wake, hold = quick menu
                swallowTouch = true;
                longFired = false;
                swipeX = e.getRawX();
                swipeY = e.getRawY();
                downOnArt = inside(sbArtBox, e) || inside(sbTitle, e);
                h.postDelayed(longPress, downOnArt ? 800 : 550);
            }
            // a touch on the music controls passes through and standby stays
        }
        if (swallowTouch) {
            int a = e.getActionMasked();
            float dx = e.getRawX() - swipeX, dy = e.getRawY() - swipeY;
            if (a == MotionEvent.ACTION_MOVE && Math.hypot(dx, dy) > px(.04f)) h.removeCallbacks(longPress);
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                h.removeCallbacks(longPress);
                swallowTouch = false;
                boolean swipe = Math.abs(dx) > px(.2f) && Math.abs(dx) > Math.abs(dy) * 1.5f;
                if (swipe && !longFired && a == MotionEvent.ACTION_UP) nextFace(dx < 0 ? 1 : -1); // standby stays
                else if (!longFired && a == MotionEvent.ACTION_UP) wakeUp(StandbyFace.POKE_TOUCH);
            }
            return true;
        }
        Sounds.touch(this, e);
        return super.dispatchTouchEvent(e);
    }

    // ================================================================== hodiny a standby
    private final Runnable tick = new Runnable() {
        public void run() {
            long now = System.currentTimeMillis();
            Calendar c = Calendar.getInstance();
            String t = c.get(Calendar.HOUR_OF_DAY) + ":" + two(c.get(Calendar.MINUTE));
            if (!t.contentEquals(clock.getText())) {
                clock.setText(t);
                sbClock.setText(t);
                String d = dateFmt.format(c.getTime());
                date.setText(d);
                sbDate.setText(d.replace(" · ", " "));
                sbSmallClock.setText(t);
                sbSmallDate.setText(d.replace(" · ", " "));
                updateAlarm(); // countdown to the alarm
                updateAgenda();
                if (mc != null) updateMedia(); // sleep timer minutes
                if (standbyOn) {
                    styleStandby();
                    shiftStandby();
                }
                if (c.get(Calendar.HOUR_OF_DAY) == 0 && c.get(Calendar.MINUTE) == 1) loadToday(true);
                pages.tickCalendar();
                pages.maybeLoadCalendar();
                if (c.get(Calendar.MINUTE) % 5 == 0) loadToday(true); // next calendar event chip
            }
            if (now - Prefs.get(MainActivity.this).getLong("weather_ts", 0) > WEATHER_EVERY) loadWeather();
            if (!standbyOn && hasWindowFocus() && standbyIdle() > 0 && now - lastTouch > standbyIdle()
                        && (pager == null || pager.page() == 0)) setStandby(true); // calendar/weather pages stay until swiped back
            pages.tickAlarms();
            updateTimerPill(now);
            updateSunrise(now);
            if (standbyOn) {
                long dimAfter = Prefs.get(MainActivity.this).getInt("night_dim_sec", 30) * 1000L;
                boolean dark = isDark() || (wokeAtNight && nightLow());
                if (wokeAtNight && dimAfter > 0) dimAfter = Math.min(dimAfter, 4000); // back to sleep quickly after a night look
                if (!nightDimmed && dimAfter > 0 && dark && now - standbySince > dimAfter) {
                    nightDimmed = true;
                    wokeAtNight = false;
                    applyBrightness();
                } else if (nightDimmed && !dark) { // lights came on
                    nightDimmed = false;
                    applyBrightness();
                }
                updateAmbient(); // limits itself to once every 8 s
                if (c.get(Calendar.SECOND) % 3 == 0) checkArt();
            }
            h.postDelayed(this, 1000);
        }
    };

    // ------------------------------------------------------------------ sunrise before an alarm
    private float sunrise; // 0 = off, up to 1 when the alarm rings
    private long sunriseCheck, sunriseAlarm;

    /** Standby screen slowly turns warm and bright in the minutes before an alarm. */
    private void updateSunrise(long now) {
        int min = Prefs.get(this).getInt("sunrise_min", 15);
        if (now - sunriseCheck > 30000 || now - sunriseCheck < -120000) { // also after a clock change
            sunriseCheck = now;
            sunriseAlarm = min > 0 ? Alarms.nextReal(this) : -1;
        }
        float p = 0f;
        if (min > 0 && sunriseAlarm > 0 && standbyOn) {
            long start = sunriseAlarm - min * 60000L;
            if (now >= start) p = Math.min(1f, (now - start) / (float) (min * 60000L));
        }
        if (Math.abs(p - sunrise) > 0.004f || (p == 0f) != (sunrise == 0f)) {
            sunrise = p;
            standbyBg();
            applyBrightness();
        }
    }

    /** Test from Settings: a short sunrise starting now. */
    static void testSunrise() {
        remote(new Remote() {
            public void run(MainActivity a) {
                long now = System.currentTimeMillis();
                a.sunriseCheck = now + 60000; // keep the fake alarm for a minute
                int min = Math.max(1, Prefs.get(a).getInt("sunrise_min", 15));
                a.sunriseAlarm = now + min * 60000L / 10; // starts at 90 %
                a.setStandby(true);
            }
        });
    }

    private void paintSunrise(float p) {
        int horizon = p < .6f ? Ui.mix(0xFF4A0E04, 0xFFFF7A1F, p / .6f) : Ui.mix(0xFFFF7A1F, 0xFFFFC36B, (p - .6f) / .4f);
        int sky = Ui.mix(0xFF2A0A12, 0xFFFFA45C, p);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{Ui.mix(Ui.BG_STANDBY, horizon, Math.min(1f, p * 1.3f)), Ui.mix(Ui.BG_STANDBY, sky, .55f * p),
                        Ui.mix(Ui.BG_STANDBY, sky, .2f * p)});
        standby.setBackground(g);
    }

    private static String two(int n) {
        return n < 10 ? "0" + n : String.valueOf(n);
    }

    private static boolean isNightHours(Calendar c) {
        int hr = c.get(Calendar.HOUR_OF_DAY);
        return hr >= 22 || hr < 7;
    }

    /** Dark: from the light sensor (when there is one), otherwise by the clock 22–7. */
    private boolean isDark() {
        return lightSensor != null && lux >= 0 ? darkRoom : isNightHours(Calendar.getInstance());
    }

    private void setStandby(boolean on) {
        if (on && pager != null && pager.page() != 0) pager.setPage(0, false);
        if (on && !standbyOn) standbySince = System.currentTimeMillis();
        if (!on && nightDimmed) {
            nightDimmed = false;
            applyBrightness();
        }
        boolean was = standbyOn;
        standbyOn = on;
        standby.animate().cancel();
        if (on) {
            hideQuickMenu();
            shiftStandby();
            styleStandby();
            if (!was) {
                standby.setAlpha(0f);
                standby.setVisibility(View.VISIBLE);
                standby.animate().alpha(1f).setDuration(700).start();
            } else {
                standby.setAlpha(1f);
                standby.setVisibility(View.VISIBLE);
            }
        } else {
            hideQuickMenu();
            lastTouch = System.currentTimeMillis();
            applyBrightness();
            if (was) {
                Sounds.play(this, Sounds.WAKE);
                standby.animate().alpha(0f).setDuration(280).withEndAction(new Runnable() {
                    public void run() {
                        if (!standbyOn) standby.setVisibility(View.GONE);
                        standby.setAlpha(1f);
                    }
                }).start();
            } else {
                standby.setVisibility(View.GONE);
            }
        }
    }

    /** Screen protection: the standby content moves a few pixels every minute. */
    private void shiftStandby() {
        // a slow circle of a few pixels around the centre (one turn per hour) – enough against
        // image retention on this LCD, too small to look off-centre
        Calendar c = Calendar.getInstance();
        double a = 2 * Math.PI * c.get(Calendar.MINUTE) / 60.0;
        float rad = px(.008f);
        sbFace.setTranslationX((float) (Math.cos(a) * rad));
        sbFace.setTranslationY((float) (Math.sin(a) * rad));
        sbMedia.setTranslationX((float) (Math.cos(a) * rad));
        sbMedia.setTranslationY((float) (Math.sin(a) * rad));
    }

    /** Standby always looks the same (the red night mode was switched off on request). */
    private void styleStandby() {
        standbyBg();
        updateSbWeather();
        sbFace.setStyle(StandbyFace.resolve(this)); // change in settings / rotation
        updateSbWeather();
        updateAmbient();
        applyBrightness();
    }

    /**
     * Brightness from lux (logarithmic), smooth: dark ~12 %, room in the evening ~45 %, day ~75 %, sun 100 %.
     * Standby has the same brightness as the home screen.
     */
    private boolean wokeAtNight;

    /** Night and a dark room. The screen lights the sensor a bit, so night hours get a higher lux limit. */
    private boolean nightLow() {
        if (isDark()) return true;
        return isNightHours(Calendar.getInstance()) && (lightSensor == null || lux < 0 || lux < 25);
    }

    private void applyBrightness() {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        if (nightDimmed && standbyOn) {
            lp.screenBrightness = 0.01f; // lowest the panel goes without switching off
        } else if (lightSensor == null || bright < 0) {
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        } else {
            lp.screenBrightness = Math.max(0.12f, bright);
        }
        if (!standbyOn) wokeAtNight = nightLow();
        if (wokeAtNight && !standbyOn) lp.screenBrightness = 0.05f; // woken at night: readable, not a flashlight
        if (sunrise > 0f && standbyOn) {
            float sb = 0.01f + 0.99f * (float) Math.pow(sunrise, 1.6);
            lp.screenBrightness = Math.max(lp.screenBrightness < 0 ? 0.01f : lp.screenBrightness, sb);
        }
        getWindow().setAttributes(lp);
    }

    private void startSensors() {
        if (sensors == null) {
            sensors = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
            lightSensor = sensors.getDefaultSensor(Sensor.TYPE_LIGHT);
            proxSensor = sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        }
        if (lightSensor != null) sensors.registerListener(sensorListener, lightSensor, SensorManager.SENSOR_DELAY_GAME);
        if (proxSensor != null) sensors.registerListener(sensorListener, proxSensor, SensorManager.SENSOR_DELAY_GAME);
        sensorInfo = "light: " + (lightSensor != null ? lightSensor.getName() : "none")
                + "\nproximity: " + (proxSensor != null ? proxSensor.getName() + " (max " + proxSensor.getMaximumRange() + ")" : "none");
    }

    private final SensorEventListener sensorListener = new SensorEventListener() {
        public void onSensorChanged(SensorEvent e) {
            long now = System.currentTimeMillis();
            if (e.sensor.getType() == Sensor.TYPE_LIGHT) {
                lux = e.values[0];
                // a wave over the light sensor: a quick drop below 40 % and back within 1.5 s
                if (luxBase < 0) luxBase = lux;
                if (luxDipAt == 0 && luxBase > 4 && lux < luxBase * 0.4f) {
                    luxDipAt = now;
                } else if (luxDipAt > 0) {
                    if (lux > luxBase * 0.65f) {
                        if (now - luxDipAt < 1500) wave();
                        luxDipAt = 0;
                    } else if (now - luxDipAt > 3000) {
                        luxDipAt = 0; // the light went off for good, it wasn't a wave
                        luxBase = lux;
                    }
                }
                if (luxDipAt == 0) luxBase = luxBase + (lux - luxBase) * 0.15f;
                float target = (float) Math.min(1.0, 0.12 + Math.log10(lux + 1) / 2.8 * 0.88);
                bright = bright < 0 ? target : bright + (target - bright) * 0.35f;
                boolean wasDark = darkRoom;
                luxNow = lux;
                if (lux < 3) darkRoom = true;
                else if (lux > 8) darkRoom = false; // hysteresis, so it doesn't flicker
                Sounds.darkRoom = darkRoom;
                if (standbyOn && wasDark != darkRoom) styleStandby();
                else applyBrightness();
            } else if (e.sensor.getType() == Sensor.TYPE_PROXIMITY) {
                lastProx = e.values[0];
                boolean near = e.values[0] < e.sensor.getMaximumRange();
                if (near) {
                    proxNearAt = now;
                    wave(); // bringing a hand close is enough
                } else {
                    proxNearAt = 0;
                }
            }
        }

        public void onAccuracyChanged(Sensor s, int a) {
        }
    };

    private long lastWave;

    private void wave() {
        if (!Prefs.get(this).getBoolean("wave_wake", false)) return; // off by default: walking past woke it
        long now = System.currentTimeMillis();
        lastTouch = now;
        if (now - lastWave < 1000) return;
        lastWave = now;
        if (standbyOn && quickMenu == null) wakeUp(StandbyFace.POKE_WAVE);
    }

    /** Wake from standby; the Eyes face reacts first (wave, clap, touch). */
    private void wakeUp(int poke) {
        if (sbFace.poke(poke)) {
            h.postDelayed(new Runnable() {
                public void run() {
                    if (standbyOn && quickMenu == null) setStandby(false);
                }
            }, poke == StandbyFace.POKE_TOUCH ? 550 : 950);
        } else {
            setStandby(false);
        }
    }

    /** Live values for settings. */
    static String sensorDebug() {
        return sensorInfo + "\nlast button: " + lastKey + "\nnow: proximity " + lastProx + " · mic peak " + ClapDetector.lastPeak
                + " / background " + ClapDetector.lastBg;
    }

    // ================================================================== alarm
    private final BroadcastReceiver alarmChanged = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            updateAlarm();
        }
    };

    private static String countdown(long ms) {
        long min = (ms + 59999) / 60000;
        if (min >= 48 * 60) return "in " + (min / (24 * 60)) + " days";
        if (min >= 60) return "in " + (min / 60) + " h" + (min % 60 > 0 ? " " + (min % 60) + " min" : "");
        return "in " + min + " min";
    }

    private TextView timerPill;

    /** Countdown of the nearest timer on the home screen and the small standby line. */
    private void updateTimerPill(long now) {
        if (timerPill == null) return;
        java.util.List<Timers.Timer> all = Timers.load(this);
        Timers.Timer t = null;
        for (Timers.Timer x : all) if (x.running && (t == null || x.end < t.end)) t = x;
        if (t == null && !all.isEmpty()) t = all.get(0);
        if (t == null) {
            if (timerPill.getVisibility() != View.GONE) {
                timerPill.setVisibility(View.GONE);
                updateAlarm();
            }
            return;
        }
        String txt = "⏱  " + Timers.clock(t.remaining(now)) + "  " + t.title() + (t.running ? "" : " (paused)")
                + (all.size() > 1 ? "  +" + (all.size() - 1) : "");
        timerPill.setText(txt);
        timerPill.setVisibility(View.VISIBLE);
        if (standbyOn && sbSmallAlarm != null) {
            sbSmallAlarm.setText(txt.replace("  ", " "));
            sbSmallAlarm.setVisibility(View.VISIBLE);
        }
    }

    private void updateAlarm() {
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        AlarmManager.AlarmClockInfo ai = am.getNextAlarmClock();
        if (ai == null && Alarms.expectedNext(this) > 0) {
            // the alarm is on but the system doesn't have it → schedule again at once and show a warning
            Alarms.schedule(this);
            alarmTime.setText("⚠ alarm not scheduled – fixing");
            alarmTime.setTextColor(Ui.BAD);
            alarmLeft.setText("");
            return;
        }
        if (ai == null) {
            alarmTime.setText("no alarm");
            alarmLeft.setText("");
            alarmTime.setTextColor(Ui.DIM);
            alarmPill.setBackground(Ui.tile(this, Ui.TILE, .033f));
            Ui.tint((ImageView) alarmPill.getChildAt(0), Ui.DIM);
            sbAlarm.setVisibility(View.GONE);
            sbSmallAlarm.setVisibility(View.GONE);
            sbFace.setAlarm(null, null);
            return;
        }
        Calendar a = Calendar.getInstance();
        a.setTimeInMillis(ai.getTriggerTime());
        int diff = dayDiff(Calendar.getInstance(), a);
        String day;
        if (diff == 0) day = "today";
        else if (diff == 1) day = "tomorrow";
        else if (diff < 7) day = new SimpleDateFormat("EEEE", CS).format(a.getTime());
        else day = new SimpleDateFormat("d/M", CS).format(a.getTime());
        String time = a.get(Calendar.HOUR_OF_DAY) + ":" + two(a.get(Calendar.MINUTE));
        String left = "· " + countdown(ai.getTriggerTime() - System.currentTimeMillis());
        // check: does the system really have the ring scheduled for the time we expect?
        long expected = Alarms.expectedNext(this);
        boolean confirmed = expected > 0 && Math.abs(ai.getTriggerTime() - expected) < 60000;
        alarmTime.setText(day + " " + time + (confirmed ? " ✓" : ""));
        alarmTime.setTextColor(Ui.AMBER);
        alarmLeft.setText(left);
        alarmPill.setBackground(Ui.tile(this, Ui.AMBER_BG, .033f));
        Ui.tint((ImageView) alarmPill.getChildAt(0), Ui.AMBER);
        sbAlarmTime.setText(time);
        sbAlarmLeft.setText(left);
        sbAlarm.setVisibility(View.VISIBLE);
        sbFace.setAlarm(time, left);
        sbSmallAlarm.setText("⏰ " + time + " " + left);
        sbSmallAlarm.setVisibility(View.VISIBLE);
    }

    private static int dayDiff(Calendar from, Calendar to) {
        Calendar f = (Calendar) from.clone();
        Calendar t = (Calendar) to.clone();
        for (Calendar c : new Calendar[]{f, t}) {
            c.set(Calendar.HOUR_OF_DAY, 12);
            c.set(Calendar.MINUTE, 0);
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
        }
        return (int) Math.round((t.getTimeInMillis() - f.getTimeInMillis()) / 86400000.0);
    }

    private void showAlarms() {
        startActivity(new Intent(this, AlarmsActivity.class));
    }

    // ================================================================== weather
    private boolean weatherLoading;

    private void loadWeather() {
        if (weatherLoading) return;
        weatherLoading = true;
        new Thread(new Runnable() {
            public void run() {
                String js = null;
                try {
                    js = Weather.fetch(MainActivity.this).toString();
                } catch (Exception e) {
                    js = null;
                }
                Warnings.refresh(MainActivity.this, false); // DHMZ warnings, at most every 30 min
                Sea.refresh(MainActivity.this, false); // waves and wind, at most hourly
                final String result = js;
                runOnUiThread(new Runnable() {
                    public void run() {
                        weatherLoading = false;
                        long now = System.currentTimeMillis();
                        if (result != null) {
                            Prefs.get(MainActivity.this).edit().putString("wx_model", result).putLong("weather_ts", now).apply();
                            showWeather(result);
                        } else {
                            // try again in 2 minutes
                            Prefs.get(MainActivity.this).edit().putLong("weather_ts", now - WEATHER_EVERY + 120000).apply();
                            String cached = Prefs.get(MainActivity.this).getString("wx_model", null);
                            if (cached == null) wDesc.setText("weather unavailable");
                            else showWeather(cached);
                        }
                    }
                });
            }
        }).start();
    }

    private void showCachedWeather() {
        Prefs.get(this).edit().remove("weather").remove("weather_wttr").remove("om_cache").apply(); // older formats
        String js = Prefs.get(this).getString("wx_model", null);
        if (js != null) showWeather(js);
        else Prefs.get(this).edit().putLong("weather_ts", 0).apply();
    }

    private static String deg(double t) {
        return Math.round(t) + "°";
    }

    private void showWeather(String js) {
        try {
            JSONObject m = new JSONObject(js);
            StandbyFace.setLocation(m.getDouble("lat"), m.getDouble("lon"));
            int cat = m.getInt("cat");
            boolean day = m.optBoolean("day", true);
            wIcon.setImageResource(Weather.icon(cat, day));
            wTemp.setText(deg(m.getDouble("temp")));
            sbWeatherCode = cat;
            sbWeatherDay = day;
            sbWeatherText = deg(m.getDouble("temp"));
            updateSbWeather();
            android.text.SpannableStringBuilder wd = new android.text.SpannableStringBuilder(m.optString("place") + " · " + m.optString("desc"));
            java.util.List<Warnings.Warning> warn = Warnings.active(this);
            if (!warn.isEmpty()) {
                int st = wd.length();
                wd.append("  ⚠ ").append(warn.get(0).hazard);
                wd.setSpan(new android.text.style.ForegroundColorSpan(warn.get(0).color()), st, wd.length(), 0);
            }
            wDesc.setText(wd);
            String range = m.has("hi") ? "↑ " + deg(m.getDouble("hi")) + "   ↓ " + deg(m.getDouble("lo")) : "";
            String rain = m.optString("rain");
            if (rain.length() > 0) range += (range.length() > 0 ? "   ·   " : "") + rain;
            wRange.setText(range);

            hours.removeAllViews();
            JSONArray hs = m.optJSONArray("hours");
            for (int i = 0; hs != null && i < hs.length() && i < 4; i++) {
                JSONObject h = hs.getJSONObject(i);
                LinearLayout col = Ui.box(this, true);
                col.setGravity(Gravity.CENTER_HORIZONTAL);
                col.addView(Ui.text(this, h.getInt("h") + "h", .031f, Ui.DIM));
                ImageView ic = Ui.icon(this, Weather.icon(h.getInt("cat"), h.optBoolean("day", true)), Ui.SOFT, .052f);
                LinearLayout.LayoutParams il = (LinearLayout.LayoutParams) ic.getLayoutParams();
                il.topMargin = il.bottomMargin = px(.012f);
                col.addView(ic);
                col.addView(Ui.text(this, deg(h.getDouble("t")), .036f, Ui.INK));
                hours.addView(col, Ui.lp(0, -2, 1f));
            }
            pages.showWeather(m);
        } catch (Exception e) {
            wDesc.setText("weather: data error, tap to refresh");
            Prefs.get(this).edit().remove("wx_model").putLong("weather_ts", 0).apply();
        }
    }

    /** World Weather Online weather codes (used by wttr.in) → icons. */
    static int weatherIcon(int c, boolean day) {
        switch (c) {
            case 113: return day ? R.drawable.w_sun : R.drawable.w_moon;
            case 116: return day ? R.drawable.w_partly : R.drawable.w_cloud;
            case 119: case 122: return R.drawable.w_cloud;
            case 143: case 248: case 260: return R.drawable.w_fog;
            case 200: case 386: case 389: case 392: case 395: return R.drawable.w_storm;
            case 227: case 230: case 323: case 326: case 329: case 332: case 335: case 338: case 368: case 371:
                return R.drawable.w_snow;
            default: return R.drawable.w_rain;
        }
    }

    private static String describe(int c) {
        switch (c) {
            case 113: return "clear";
            case 116: return "partly cloudy";
            case 119: return "cloudy";
            case 122: return "overcast";
            case 143: case 248: case 260: return "fog";
            case 176: case 263: case 266: case 293: case 296: case 353: return "light rain";
            case 299: case 302: case 356: return "rain";
            case 305: case 308: case 359: return "heavy rain";
            case 323: case 326: case 368: return "light snow";
            case 329: case 332: case 335: case 338: case 371: case 227: case 230: return "snow";
            case 200: case 386: case 389: case 392: case 395: return "thunderstorm";
            default: return "precipitation";
        }
    }

    private void openSettings() {
        startActivity(new Intent(this, SettingsActivity.class));
    }

    // ================================================================== hudba
    private final MediaSessionManager.OnActiveSessionsChangedListener sessions =
            new MediaSessionManager.OnActiveSessionsChangedListener() {
                public void onActiveSessionsChanged(List<MediaController> list) {
                    bindMedia();
                }
            };

    private final MediaController.Callback mediaCb = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState s) {
            updateMedia();
        }

        @Override
        public void onMetadataChanged(MediaMetadata m) {
            updateMedia();
        }

        @Override
        public void onSessionDestroyed() {
            bindMedia();
        }
    };

    private void bindMedia() {
        List<MediaController> list;
        try {
            list = msm.getActiveSessions(listener);
            needMediaPermission = false;
        } catch (SecurityException e) {
            needMediaPermission = true;
            setController(null);
            return;
        }
        MediaController best = null;
        for (MediaController m : list) {
            if (m.getPackageName().equals(dismissedPkg)) {
                if (!isPlaying(m)) continue; // switched off and still stopped → hide
                dismissedPkg = null; // plays again → show it again
            }
            if (best == null) best = m;
            if (isPlaying(m)) {
                best = m;
                break;
            }
        }
        setController(best);
    }

    private void setController(MediaController m) {
        boolean same = mc != null && m != null && mc.getSessionToken().equals(m.getSessionToken());
        if (!same) {
            if (mc != null) mc.unregisterCallback(mediaCb);
            if (m != null) m.registerCallback(mediaCb, h);
            mc = m;
        }
        updateMedia();
    }

    /** Stop playback completely: stop, hide the card and (if possible) end the player app. */
    private void stopMedia() {
        if (mc == null) return;
        final String pkg = mc.getPackageName();
        SleepTimer.set(this, 0);
        if (getPackageName().equals(pkg)) {
            RadioService.stop(this);
        } else {
            MediaController.TransportControls tc = mc.getTransportControls();
            tc.pause();
            tc.stop();
            dismissedPkg = pkg;
            // once the player drops to the background after stopping, end it so it doesn't hang around in memory
            h.postDelayed(new Runnable() {
                public void run() {
                    try {
                        ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).killBackgroundProcesses(pkg);
                    } catch (Exception ignored) {
                    }
                }
            }, 2500);
        }
        setController(null);
        Sounds.play(this, Sounds.BACK);
        android.widget.Toast.makeText(this, "Music stopped", android.widget.Toast.LENGTH_SHORT).show();
    }

    private static boolean isPlaying(MediaController m) {
        PlaybackState s = m.getPlaybackState();
        return s != null && (s.getState() == PlaybackState.STATE_PLAYING || s.getState() == PlaybackState.STATE_BUFFERING);
    }

    private void updateMedia() {
        if (mc != null && mc.getPackageName().equals(dismissedPkg) && !isPlaying(mc)) {
            setController(null);
            return;
        }
        int vis = mc != null ? View.VISIBLE : View.GONE;
        standbyBg();
        bPlay.setVisibility(vis);
        bNext.setVisibility(vis);
        bOff.setVisibility(vis);
        bSleep.setVisibility(vis);
        sbMedia.setVisibility(vis);
        // home screen: when nothing plays, the now-playing card disappears and the dock stretches across the whole width (bigger icons)
        mediaCard.setVisibility(vis);
        // what plays → the same dock tile is redundant (it opens from the now-playing card)
        boolean musicPlays = mc != null && mc.getPackageName().equals(Music.pkg(this));
        boolean radioPlays = mc != null && getPackageName().equals(mc.getPackageName());
        musicTile.setVisibility(musicPlays ? View.GONE : View.VISIBLE);
        radioTile.setVisibility(radioPlays ? View.GONE : View.VISIBLE);
        int hidden = (musicPlays ? 1 : 0) + (radioPlays ? 1 : 0);
        LinearLayout.LayoutParams dl = (LinearLayout.LayoutParams) dock.getLayoutParams();
        if (mc != null) {
            dl.width = px(.833f) - hidden * (px(.833f) + px(.017f)) / dock.getChildCount();
            dl.weight = 0;
            dl.leftMargin = px(.025f);
        } else {
            dl.width = 0;
            dl.weight = 1;
            dl.leftMargin = 0;
        }
        dock.setLayoutParams(dl);
        // standby: when something plays the player is the main element; otherwise a big time in the middle
        sbFace.setVisibility(mc != null ? View.GONE : View.VISIBLE);
        updateSbWeather();
        sbClock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.base(this) * .58f);
        if (mc == null) {
            showArt(null);
            mArtIcon.setImageResource(R.drawable.ic_radio);
            if (needMediaPermission) {
                mTitle.setText("Allow music control");
                mSub.setText("tap here → Hodiny → Allow");
            } else {
                mTitle.setText("Nothing playing");
                mSub.setText("tap for radio");
            }
            return;
        }
        boolean radio = getPackageName().equals(mc.getPackageName());
        int artRes = radio ? R.drawable.ic_radio : R.drawable.ic_music;
        mArtIcon.setImageResource(artRes);
        sbMediaIcon.setImageResource(artRes);
        MediaMetadata md = mc.getMetadata();
        String title = md != null ? md.getString(MediaMetadata.METADATA_KEY_TITLE) : null;
        String artist = md != null ? md.getString(MediaMetadata.METADATA_KEY_ARTIST) : null;
        String app = appLabel(mc.getPackageName());
        String t = title != null && title.length() > 0 ? title : app;
        String sub = radio ? "radio · live" : (artist != null && artist.length() > 0 ? artist : app);
        if (SleepTimer.active()) sub = "☾ " + SleepTimer.minutesLeft() + " min · " + sub;
        int moon = SleepTimer.active() ? Ui.AMBER : Ui.DIM;
        Ui.setIcon(bSleep, R.drawable.w_moon, moon);
        Ui.setIcon(sbSleep, R.drawable.w_moon, moon);
        mTitle.setText(t);
        mSub.setText(sub);
        sbTitle.setText(t);
        sbSub.setText(sub);
        boolean playing = isPlaying(mc);
        Ui.setIcon(bPlay, playing ? R.drawable.ic_pause : R.drawable.ic_play);
        Ui.setIcon(sbPlay, playing ? R.drawable.ic_pause : R.drawable.ic_play);
        loadArt(md);
    }

    /** Picture from the metadata: a bitmap (most apps send the album art), otherwise an http(s) address loaded in the background. */
    private void loadArt(MediaMetadata md) {
        if (md == null) {
            showArt(null);
            return;
        }
        android.graphics.Bitmap bmp = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (bmp == null) bmp = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (bmp == null) bmp = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        if (bmp != null) {
            artUri = null;
            showArt(bmp);
            return;
        }
        String uri = md.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI);
        if (uri == null) uri = md.getString(MediaMetadata.METADATA_KEY_ART_URI);
        if (uri == null) uri = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI);
        if (uri == null || !uri.startsWith("http")) {
            showArt(null);
            return;
        }
        if (uri.equals(artUri)) {
            showArt(artBitmap);
            return;
        }
        artUri = uri;
        final String u = uri;
        new Thread(new Runnable() {
            public void run() {
                android.graphics.Bitmap b = null;
                try {
                    java.net.HttpURLConnection con = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
                    con.setConnectTimeout(8000);
                    con.setReadTimeout(15000);
                    b = android.graphics.BitmapFactory.decodeStream(con.getInputStream());
                    con.disconnect();
                } catch (Exception ignored) {
                }
                final android.graphics.Bitmap fb = b;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (!u.equals(artUri)) return; // something else plays by now
                        artBitmap = fb;
                        showArt(fb);
                    }
                });
            }
        }).start();
    }

    private void showArt(android.graphics.Bitmap b) {
        for (ImageView v : new ImageView[]{sbArtImg, mArtImg}) {
            v.setImageBitmap(b);
            v.setVisibility(b != null ? View.VISIBLE : View.GONE);
        }
        sbMediaIcon.setVisibility(b != null ? View.GONE : View.VISIBLE);
        mArtIcon.setVisibility(b != null ? View.GONE : View.VISIBLE);
        artColor = Prefs.get(this).getBoolean("art_color", true) ? Ui.dominant(b) : 0;
        standbyBg();
    }

    private int ambientColor; // ambient colour (0 = none; it used to follow a smart bulb)
    private int bgShown = 0; // colour the background is currently drawn in
    private android.animation.ValueAnimator bgAnim;

    /**
     * Standby background: music with album art playing → a soft gradient in the art's colour (and the play button in it),
     * otherwise plain. Changes fade smoothly.
     */
    private void standbyBg() {
        if (sunrise > 0f) {
            if (bgAnim != null) bgAnim.cancel();
            bgShown = 1; // forces a repaint when the sunrise ends
            paintSunrise(sunrise);
            return;
        }
        boolean art = artColor != 0 && mc != null;
        int target = art ? artColor : ambientColor;
        if (target != bgShown) {
            final int from = bgShown, to = target;
            if (bgAnim != null) bgAnim.cancel();
            bgAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
            bgAnim.setDuration(900);
            bgAnim.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                public void onAnimationUpdate(android.animation.ValueAnimator va) {
                    float t = (Float) va.getAnimatedValue();
                    paintBg(from == 0 && to == 0 ? 0 : Ui.mix(from == 0 ? Ui.BG_STANDBY : from,
                            to == 0 ? Ui.BG_STANDBY : to, t), from == 0 ? t : to == 0 ? 1 - t : 1);
                }
            });
            bgShown = target;
            bgAnim.start();
        } else {
            paintBg(target, target == 0 ? 0 : 1);
        }
        int playBg = art ? artColor : Ui.AMBER;
        int playFg = art ? (Ui.light(artColor) ? 0xFF111111 : Ui.INK) : Ui.ON_AMBER;
        android.graphics.drawable.StateListDrawable st = new android.graphics.drawable.StateListDrawable();
        st.addState(new int[]{android.R.attr.state_pressed}, Ui.circle(Ui.mix(playBg, 0xFFFFFFFF, .2f)));
        st.addState(new int[]{}, Ui.circle(playBg));
        sbPlay.setBackground(st);
        Ui.tint((ImageView) sbPlay.getChildAt(0), playFg);
    }

    /** strength 0..1 = how visible the colour is (for fading from / to pure dark). */
    private void paintBg(int color, float strength) {
        if (color == 0 || strength <= 0) {
            standby.setBackgroundColor(Ui.BG_STANDBY);
            return;
        }
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                new int[]{Ui.mix(Ui.BG_STANDBY, color, .32f * strength), Ui.mix(Ui.BG_STANDBY, color, .1f * strength),
                        Ui.BG_STANDBY});
        standby.setBackground(g);
    }

    /** Safety net: the art may change without a message from the player → compare with the current metadata now and then. */
    private Object lastArtKey;

    private void checkArt() {
        if (mc == null) return;
        MediaMetadata md = mc.getMetadata();
        Object key = null;
        if (md != null) {
            key = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (key == null) key = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (key == null) key = md.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI);
            if (key == null) key = md.getString(MediaMetadata.METADATA_KEY_ART_URI);
            if (key == null) key = md.getString(MediaMetadata.METADATA_KEY_TITLE);
        }
        if (key == lastArtKey || (key != null && key.equals(lastArtKey))) return;
        lastArtKey = key;
        updateMedia();
    }

    // ================================================================== ambient colour (smart bulb removed)
    private long lastAmbient;

    private void updateAmbient() {
        // colours used to follow a smart bulb; that feature was removed
        sbFace.setAmbient(0);
        if (ambientColor != 0) {
            ambientColor = 0;
            standbyBg();
        }
    }

    // ================================================================== quick menu (hold on standby)
    private void showQuickMenu() {
        if (quickMenu != null || !standbyOn) return;
        Sounds.play(this, Sounds.MENU);
        quickMenu = new FrameLayout(this);
        quickMenu.setBackgroundColor(0xD9000000 | (Ui.BG_STANDBY & 0xFFFFFF));
        quickMenu.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                hideQuickMenu();
            }
        });
        LinearLayout row = Ui.box(this, false);
        row.setGravity(Gravity.CENTER);
        boolean radioOn = mc != null;
        quickItem(row, R.drawable.w_moon, "Look", new Runnable() {
            public void run() {
                nextFace();
            }
        }, false);
        quickItem(row, R.drawable.ic_alarm, "Alarm in 8 h", new Runnable() {
            public void run() {
                quickAlarm(8 * 60);
                hideQuickMenu();
            }
        }, true);
        quickItem(row, radioOn ? R.drawable.ic_power : R.drawable.ic_radio, radioOn ? "Stop music" : "Radio",
                new Runnable() {
                    public void run() {
                        quickRadio();
                        hideQuickMenu();
                    }
                }, true);
        quickMenu.addView(row, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        TextView hint = Ui.text(this, "tap outside to close", .03f, Ui.DIM);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hl.bottomMargin = px(.06f);
        quickMenu.addView(hint, hl);
        quickMenu.setAlpha(0f);
        standby.addView(quickMenu, new FrameLayout.LayoutParams(-1, -1));
        quickMenu.animate().alpha(1f).setDuration(180).start();
        h.removeCallbacks(hideMenu);
        h.postDelayed(hideMenu, 8000);
    }

    private final Runnable hideMenu = new Runnable() {
        public void run() {
            hideQuickMenu();
        }
    };

    private void hideQuickMenu() {
        h.removeCallbacks(hideMenu);
        if (quickMenu == null) return;
        final View m = quickMenu;
        quickMenu = null;
        m.animate().alpha(0f).setDuration(150).withEndAction(new Runnable() {
            public void run() {
                if (m.getParent() != null) ((android.view.ViewGroup) m.getParent()).removeView(m);
            }
        }).start();
    }

    private void quickItem(LinearLayout row, int icon, String label, final Runnable r, boolean accent) {
        LinearLayout col = Ui.box(this, true);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout b = Ui.roundButton(this, icon, accent ? Ui.INK : Ui.ON_AMBER, accent ? Ui.TILE_PRESSED : Ui.AMBER,
                .2f, .085f);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                h.removeCallbacks(hideMenu);
                h.postDelayed(hideMenu, 8000);
                r.run();
            }
        });
        col.addView(b);
        TextView t = Ui.text(this, label, .036f, Ui.SOFT);
        col.addView(t, Ui.top(this, .02f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(.36f), -2);
        row.addView(col, lp);
    }

    /** Next face from the favourites (or from all); switches automatic rotation off. */
    private float swipeX, swipeY;

    private void nextFace() {
        nextFace(1);
    }

    private void nextFace(int dir) {
        if (StandbyFace.pool(this).length < 2) return;
        int next = StandbyFace.step(this, dir);
        sbFace.setStyle(next);
        updateAgenda();
        updateSbWeather();
        android.widget.Toast.makeText(this, StandbyFace.NAMES[next], android.widget.Toast.LENGTH_SHORT).show();
    }

    /** One-time alarm in the given number of minutes (rounded to 5 min). */
    private void quickAlarm(int minutes) {
        Calendar c = Calendar.getInstance();
        c.add(Calendar.MINUTE, minutes);
        int m = (c.get(Calendar.MINUTE) + 2) / 5 * 5;
        c.set(Calendar.MINUTE, 0);
        c.add(Calendar.MINUTE, m);
        java.util.List<Alarms.Alarm> list = Alarms.load(this);
        Alarms.Alarm a = new Alarms.Alarm();
        a.id = Alarms.newId(this);
        a.hour = c.get(Calendar.HOUR_OF_DAY);
        a.minute = c.get(Calendar.MINUTE);
        a.days = 0;
        a.on = true;
        list.add(a);
        Alarms.save(this, list);
        Alarms.schedule(this);
        updateAlarm();
        android.widget.Toast.makeText(this, "Alarm at " + a.timeText(), android.widget.Toast.LENGTH_LONG).show();
    }

    /** Radio: playing → stop; otherwise the station from the alarm settings, or the first favourite. */
    private void quickRadio() {
        if (mc != null) {
            stopMedia();
            return;
        }
        android.content.SharedPreferences sp = Prefs.get(this);
        String url = sp.getString("alarm_radio_url", ""), name = sp.getString("alarm_radio_name", ""),
                fav = sp.getString("alarm_radio_favicon", "");
        if (url.length() == 0) {
            try {
                org.json.JSONArray f = new org.json.JSONArray(getSharedPreferences("radio", MODE_PRIVATE)
                        .getString("fav", "[]"));
                if (f.length() > 0) {
                    org.json.JSONObject o = f.getJSONObject(0);
                    url = o.optString("url");
                    name = o.optString("name");
                    fav = o.optString("favicon", "");
                }
            } catch (Exception ignored) {
            }
        }
        if (url.length() == 0) {
            startActivity(new Intent(this, RadioActivity.class));
            return;
        }
        RadioService.play(this, name, url, fav);
    }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            return String.valueOf(pm.getApplicationLabel(ai));
        } catch (Exception e) {
            return pkg;
        }
    }

    private void openPlayer() {
        if (needMediaPermission) {
            try {
                startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
            } catch (ActivityNotFoundException ignored) {
            }
            return;
        }
        if (mc != null && getPackageName().equals(mc.getPackageName())) { // radio
            startActivity(new Intent(this, RadioActivity.class));
            return;
        }
        if (mc != null) {
            PendingIntent pi = mc.getSessionActivity();
            if (pi != null) {
                try {
                    pi.send();
                    return;
                } catch (PendingIntent.CanceledException ignored) {
                }
            }
            Ui.launch(this, mc.getPackageName(), appLabel(mc.getPackageName()));
            return;
        }
        startActivity(new Intent(this, RadioActivity.class));
    }

    // ================================================================== name day and birthdays

    /** Croatian public holidays, computed locally (no network). */
    private void loadToday(boolean force) {
        chips.removeAllViews();
        String next = pages != null ? pages.nextToday() : null;
        if (next != null) addChip(R.drawable.ic_calendar, Ui.TEAL, next);
        for (String h : Holidays.upcoming(Calendar.getInstance())) {
            if (chips.getChildCount() >= 2) break;
            addChip(R.drawable.ic_nameday, Ui.AMBER, h);
        }
        chips.setVisibility(chips.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private void addChip(int icon, int iconColor, String text) {
        LinearLayout c = Ui.chip(this, icon, iconColor, text, Ui.SOFT, Ui.TILE, .035f);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        if (chips.getChildCount() > 0) p.leftMargin = px(.017f);
        chips.addView(c, p);
    }
}
