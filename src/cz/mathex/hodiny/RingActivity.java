package cz.mathex.hodiny;

import android.app.Activity;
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
        LinearLayout root = Ui.box(this, true);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.px(this, .067f), Ui.px(this, .0625f), Ui.px(this, .067f), Ui.px(this, .058f));

        LinearLayout center = Ui.box(this, true);
        center.setGravity(Gravity.CENTER);
        root.addView(center, Ui.lp(-1, 0, 1f));

        LinearLayout chip = Ui.box(this, false);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setBackground(Ui.round(Ui.AMBER_BG, Ui.px(this, .5f)));
        chip.setPadding(Ui.px(this, .033f), Ui.px(this, .015f), Ui.px(this, .033f), Ui.px(this, .015f));
        android.widget.ImageView bell = Ui.icon(this, R.drawable.ic_alarm, Ui.AMBER, .042f);
        chip.addView(bell);
        // the bell shakes
        android.animation.ObjectAnimator wob = android.animation.ObjectAnimator.ofFloat(bell, "rotation",
                0, -18, 16, -12, 8, 0, 0, 0);
        wob.setDuration(1100);
        wob.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        wob.start();
        TextView cl = Ui.text(this, "Alarm", .035f, Ui.AMBER);
        cl.setTypeface(Ui.medium());
        chip.addView(cl, Ui.left(this, .02f));
        center.addView(chip, new LinearLayout.LayoutParams(-2, -2));

        Calendar c = Calendar.getInstance();
        TextView time = Ui.text(this, c.get(Calendar.HOUR_OF_DAY) + ":"
                + (c.get(Calendar.MINUTE) < 10 ? "0" : "") + c.get(Calendar.MINUTE), .41f, Ui.INK);
        time.setTypeface(Ui.display());
        time.setLetterSpacing(-0.04f);
        // circles pulse behind the time
        android.widget.FrameLayout tf = new android.widget.FrameLayout(this);
        tf.addView(new Pulse(this), new android.widget.FrameLayout.LayoutParams(-1, -1));
        time.setGravity(Gravity.CENTER);
        tf.addView(time, new android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        center.addView(tf, new LinearLayout.LayoutParams(-1, -2));
        android.animation.ObjectAnimator sx = android.animation.ObjectAnimator.ofFloat(time, "scaleX", 1f, 1.035f, 1f);
        android.animation.ObjectAnimator sy = android.animation.ObjectAnimator.ofFloat(time, "scaleY", 1f, 1.035f, 1f);
        for (android.animation.ObjectAnimator o : new android.animation.ObjectAnimator[]{sx, sy}) {
            o.setDuration(1100);
            o.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            o.start();
        }

        // the whole screen is the snooze button; holding it stops the alarm
        TextView hint = Ui.text(this, "Tap anywhere to snooze " + Alarms.SNOOZE_MIN + " min  ·  hold to stop", .05f, Ui.SOFT);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.topMargin = Ui.px(this, .03f);
        root.addView(hint, hl);
        final View bar = new View(this);
        bar.setBackgroundColor(Ui.AMBER);
        bar.setPivotX(0);
        bar.setScaleX(0);
        LinearLayout.LayoutParams barl = new LinearLayout.LayoutParams(-1, Ui.px(this, .02f));
        barl.topMargin = Ui.px(this, .03f);
        root.addView(bar, barl);
        final long holdMs = 1200;
        final Runnable stopNow = new Runnable() {
            public void run() {
                held = true;
                dismiss();
            }
        };
        root.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        held = false;
                        h.postDelayed(stopNow, holdMs);
                        bar.animate().scaleX(1f).setDuration(holdMs).start();
                        return true;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        h.removeCallbacks(stopNow);
                        bar.animate().cancel();
                        bar.setScaleX(0);
                        if (!held && e.getActionMasked() == android.view.MotionEvent.ACTION_UP) snooze();
                        return true;
                }
                return true;
            }
        });

        setContentView(root);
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
