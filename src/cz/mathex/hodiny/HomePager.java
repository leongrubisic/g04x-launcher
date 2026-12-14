package cz.mathex.hodiny;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.Scroller;

/** Horizontal pages that snap, with dots at the bottom (like the stock clock's home screens). */
class HomePager extends ViewGroup {
    interface Listener {
        void onPage(int page);
    }

    private final Scroller scroller;
    private final int slop, minFling;
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private VelocityTracker vt;
    private float downX, downY, lastX;
    private boolean dragging;
    private int page;
    private Listener listener;
    private float dotY = .975f;

    HomePager(Context c) {
        super(c);
        scroller = new Scroller(c);
        ViewConfiguration vc = ViewConfiguration.get(c);
        slop = vc.getScaledTouchSlop();
        minFling = vc.getScaledMinimumFlingVelocity() * 4;
        setWillNotDraw(false);
    }

    void setListener(Listener l) {
        listener = l;
    }

    /** Dots' vertical position as a fraction of the height. */
    void setDotY(float f) {
        dotY = f;
        invalidate();
    }

    int page() {
        return page;
    }

    void setPage(int p, boolean animate) {
        p = Math.max(0, Math.min(getChildCount() - 1, p));
        boolean changed = p != page;
        page = p;
        int target = p * getWidth();
        if (animate) {
            scroller.forceFinished(true);
            scroller.startScroll(getScrollX(), 0, target - getScrollX(), 0, 320);
            postInvalidateOnAnimation();
        } else {
            scroller.forceFinished(true);
            scrollTo(target, 0);
        }
        if (changed && listener != null) listener.onPage(p);
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec), h = MeasureSpec.getSize(hSpec);
        int cw = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), ch = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).measure(cw, ch);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l, h = b - t;
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).layout(i * w, 0, (i + 1) * w, h);
        if (changed && scroller.isFinished()) scrollTo(page * w, 0);
    }

    private long touchedAt;

    /** A finger was on the pager just now (so a page change came from a swipe, not from the clock). */
    boolean touched() {
        return android.os.SystemClock.uptimeMillis() - touchedAt < 1500;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        touchedAt = android.os.SystemClock.uptimeMillis();
        return super.dispatchTouchEvent(e);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = e.getX();
                downY = e.getY();
                dragging = !scroller.isFinished();
                if (dragging) scroller.forceFinished(true);
                track(e);
                break;
            case MotionEvent.ACTION_MOVE:
                float dx = Math.abs(e.getX() - downX), dy = Math.abs(e.getY() - downY);
                if (dx > slop && dx > dy * 1.3f) {
                    dragging = true;
                    lastX = e.getX();
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                track(e);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging) settle(0);
                dragging = false;
                recycle();
                break;
        }
        return dragging;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        track(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = e.getX();
                return true;
            case MotionEvent.ACTION_MOVE: {
                float x = e.getX();
                if (!dragging && Math.abs(x - downX) > slop) dragging = true;
                if (dragging) {
                    int max = (getChildCount() - 1) * getWidth();
                    float nx = getScrollX() + (lastX - x);
                    if (nx < 0 || nx > max) nx = getScrollX() + (lastX - x) * .35f; // rubber band at the ends
                    scrollTo((int) nx, 0);
                }
                lastX = x;
                return true;
            }
            case MotionEvent.ACTION_UP: {
                float v = 0;
                if (vt != null) {
                    vt.computeCurrentVelocity(1000);
                    v = vt.getXVelocity();
                }
                settle(v);
                dragging = false;
                recycle();
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                settle(0);
                dragging = false;
                recycle();
                return true;
        }
        return true;
    }

    private void settle(float velocity) {
        int w = Math.max(1, getWidth());
        int p = Math.round(getScrollX() / (float) w);
        if (velocity < -minFling) p = (int) Math.floor(getScrollX() / (float) w) + 1;
        else if (velocity > minFling) p = (int) Math.ceil(getScrollX() / (float) w) - 1;
        setPage(p, true);
    }

    private void track(MotionEvent e) {
        if (vt == null) vt = VelocityTracker.obtain();
        vt.addMovement(e);
    }

    private void recycle() {
        if (vt != null) {
            vt.recycle();
            vt = null;
        }
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.getCurrX(), 0);
            postInvalidateOnAnimation();
        }
    }

    @Override
    protected void dispatchDraw(Canvas c) {
        super.dispatchDraw(c);
        int n = getChildCount();
        if (n < 2) return;
        float h = getHeight(), r = h * .009f, gap = h * .035f;
        float cx = getScrollX() + getWidth() / 2f - (n - 1) * gap / 2f, cy = h * dotY;
        float pos = getScrollX() / (float) Math.max(1, getWidth());
        for (int i = 0; i < n; i++) {
            float a = Math.max(0, 1 - Math.abs(pos - i));
            dot.setColor(Ui.mix(Ui.FAINT, Ui.INK, a));
            c.drawCircle(cx + i * gap, cy, r * (1 + .35f * a), dot);
        }
    }

    @Override
    public void addView(View child, int index, ViewGroup.LayoutParams params) {
        super.addView(child, index, params);
        invalidate();
    }
}
