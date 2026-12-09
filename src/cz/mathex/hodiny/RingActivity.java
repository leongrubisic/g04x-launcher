package cz.mathex.hodiny;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Calendar;

/**
 * Screen of a ringing alarm – controls only. The sound is played by RingService (even if this screen
 * didn't open). Tap anywhere or any button on the clock = snooze, hold the screen = stop.
 */
public class RingActivity extends Activity {
    private int alarmId;
    private boolean sent;
    private TextView titleView;

    /** A second alarm or timer went off while this one rings. */
    void refreshTitle() {
        runOnUiThread(new Runnable() {
            public void run() {
                if (titleView != null) titleView.setText(RingService.title);
            }
        });
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        alarmId = getIntent().getIntExtra("alarm_id", RingService.alarmId);
        RingService.ui = new java.lang.ref.WeakReference<Activity>(this);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = 1f;
        getWindow().setAttributes(lp);

        Ui.loadFonts(this);
        // full screen: a slowly breathing warm light, the time, and two big buttons
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.setBackgroundColor(0xFF120C08);
        frame.addView(new Glow(this), new android.widget.FrameLayout.LayoutParams(-1, -1));
        LinearLayout root = Ui.box(this, true);
        root.setPadding(Ui.px(this, .05f), Ui.px(this, .04f), Ui.px(this, .05f), Ui.px(this, .05f));
        frame.addView(root, new android.widget.FrameLayout.LayoutParams(-1, -1));

        LinearLayout center = Ui.box(this, true);
        center.setGravity(Gravity.CENTER);
        root.addView(center, Ui.lp(-1, 0, 1f));

        LinearLayout chip = Ui.box(this, false);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.ImageView bell = Ui.icon(this, R.drawable.ic_alarm, Ui.AMBER, .06f);
        chip.addView(bell);
        android.animation.ObjectAnimator wob = android.animation.ObjectAnimator.ofFloat(bell, "rotation",
                0, -18, 16, -12, 8, 0, 0, 0);
        wob.setDuration(1100);
        wob.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        wob.start();
        TextView cl = Ui.text(this, RingService.title, .05f, Ui.AMBER);
        cl.setSingleLine(true);
        cl.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleView = cl;
        cl.setTypeface(Ui.medium());
        chip.addView(cl, Ui.left(this, .025f));
        center.addView(chip, new LinearLayout.LayoutParams(-2, -2));

        Calendar c = Calendar.getInstance();
        TextView time = Ui.text(this, c.get(Calendar.HOUR_OF_DAY) + ":"
                + (c.get(Calendar.MINUTE) < 10 ? "0" : "") + c.get(Calendar.MINUTE), .36f, 0xFFFFF4E6);
        time.setTypeface(Ui.display());
        time.setLetterSpacing(-0.04f);
        time.setGravity(Gravity.CENTER);
        center.addView(time, new LinearLayout.LayoutParams(-1, -2));

        // two large buttons: Snooze (big, amber) and Stop
        LinearLayout buttons = Ui.box(this, false);
        TextView snoozeB = bigButton(RingService.snoozeLabel(this), Ui.AMBER, 0xFF1B1206);
        TextView stopB = bigButton("Stop", 0xFF2A2520, 0xFFFFF4E6);
        snoozeB.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                snooze();
            }
        });
        stopB.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dismiss();
            }
        });
        buttons.addView(snoozeB, Ui.lp(0, -1, 1.25f));
        LinearLayout.LayoutParams sl = Ui.lp(0, -1, 1f);
        sl.leftMargin = Ui.px(this, .04f);
        buttons.addView(stopB, sl);
        root.addView(buttons, new LinearLayout.LayoutParams(-1, Ui.px(this, .36f)));

        setContentView(frame);
    }

    private TextView bigButton(String label, int bg, int fg) {
        TextView b = Ui.text(this, label, .085f, fg);
        b.setTypeface(Ui.medium());
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.round(bg, Ui.px(this, .06f)));
        b.setLineSpacing(0, .9f);
        return b;
    }

    /** A warm light that slowly swells and fades behind everything. */
    private static final class Glow extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final long t0 = android.os.SystemClock.uptimeMillis();

        Glow(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas c) {
            float t = (android.os.SystemClock.uptimeMillis() - t0) / 1000f;
            float breath = .5f + .5f * (float) Math.sin(t * 2 * Math.PI / 3.2);
            float w = getWidth(), h = getHeight();
            float r = Math.max(w, h) * (.55f + .15f * breath);
            int core = Ui.mix(0x66FF9A3C, 0xAAFFB45C, breath);
            p.setShader(new android.graphics.RadialGradient(w / 2, h * .42f, r, new int[]{core, 0x33FF6A20, 0x00120C08},
                    new float[]{0f, .55f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            postInvalidateDelayed(40);
        }
    }

    private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean held;

    private ClapDetector clap;

    @Override
    protected void onResume() {
        super.onResume();
        Ui.immersive(this);
        if (Prefs.clapEnabled(this) && ClapActions.alarmEnabled(this)
                && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            clap = new ClapDetector(new ClapDetector.Listener() {
                public void onClaps(int count) {
                    int a = ClapActions.alarmForCount(RingActivity.this, count);
                    if (a == ClapActions.A_SNOOZE) snooze();
                    else if (a == ClapActions.A_STOP) dismiss();
                }
            }, true);
            clap.start();
        }
        // the service starts asynchronously → wait a moment before checking that the alarm still rings
        h.postDelayed(new Runnable() {
            public void run() {
                if (!RingService.ringing && !isFinishing()) finish();
            }
        }, 3000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacksAndMessages(null);
        if (clap != null) clap.stop();
        clap = null;
    }

    private void snooze() {
        if (sent) return;
        sent = true;
        RingService.send(this, RingService.SNOOZE);
        finish();
    }

    private void dismiss() {
        if (sent) return;
        sent = true;
        RingService.send(this, RingService.DISMISS);
        finish();
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        snooze(); // volume / mute on the clock = snooze
        return true;
    }

    @Override
    public void onBackPressed() {
        snooze();
    }

    /** Circles that spread from the centre in the rhythm of the ringing. */
    static final class Pulse extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final long start = android.os.SystemClock.uptimeMillis();

        Pulse(android.content.Context c) {
            super(c);
            p.setStyle(android.graphics.Paint.Style.FILL);
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), h = getHeight();
            long d = android.os.SystemClock.uptimeMillis() - start;
            float maxR = Math.max(w, h) * .6f;
            for (int i = 0; i < 3; i++) {
                float t = ((d + i * 733) % 2200) / 2200f;
                p.setColor(((int) (0x38 * (1 - t)) << 24) | (Ui.AMBER & 0xFFFFFF));
                c.drawCircle(w / 2, h / 2, h * .15f + maxR * t, p);
            }
            postInvalidateDelayed(40);
        }
    }
}
