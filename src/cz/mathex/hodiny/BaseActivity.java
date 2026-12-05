package cz.mathex.hodiny;

import android.app.Activity;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;

/**
 * Common base of the side screens (alarms, radio, settings…):
 * full screen without bars and, after a while without touch, back to the home screen straight into standby.
 */
public abstract class BaseActivity extends Activity {
    static final long IDLE_MS = 60 * 1000L; // at least this long, even with a shorter standby setting

    private final Handler idle = new Handler(Looper.getMainLooper());
    private long lastTouch;
    private int builtGen = -1;

    @Override
    protected void onCreate(android.os.Bundle b) {
        super.onCreate(b);
        Ui.loadFonts(this);
        builtGen = Ui.paletteGen;
    }

    private final Runnable check = new Runnable() {
        public void run() {
            long idleFor = idleMs();
            if (idleFor <= 0) return; // "Never" in Settings → Look → Standby starts after
            long left = lastTouch + idleFor - System.currentTimeMillis();
            // an open dialog or keyboard → don't wait
            if (left <= 0 && hasWindowFocus()) {
                goStandby();
                return;
            }
            idle.postDelayed(this, Math.max(1000, left));
        }
    };

    /** Follows Settings → Look → "Standby starts after" (min. 1 minute here), 0 = never. */
    private long idleMs() {
        int sec = Prefs.get(this).getInt("standby_idle_sec", 15);
        if (sec <= 0) return 0;
        return Math.max(IDLE_MS, sec * 1000L);
    }

    /** Switch the automatic return off (e.g. while something runs). */
    protected boolean keepAwake() {
        return false;
    }

    private void goStandby() {
        if (keepAwake()) {
            lastTouch = System.currentTimeMillis();
            idle.postDelayed(check, IDLE_MS);
            return;
        }
        startActivity(new Intent(this, MainActivity.class).putExtra("standby", true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        Ui.loadFonts(this);
        if (builtGen != -1 && builtGen != Ui.paletteGen) { // the palette changed meanwhile
            builtGen = Ui.paletteGen;
            recreate();
            return;
        }
        Ui.immersive(this);
        lastTouch = System.currentTimeMillis();
        idle.removeCallbacks(check);
        idle.postDelayed(check, IDLE_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        idle.removeCallbacks(check);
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
    public boolean dispatchTouchEvent(MotionEvent e) {
        lastTouch = System.currentTimeMillis();
        Sounds.touch(this, e);
        return super.dispatchTouchEvent(e);
    }
}
