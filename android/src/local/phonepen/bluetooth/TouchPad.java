package local.phonepen.bluetooth;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.view.*;

/** Mouse mode: finger movement, direct and without added acceleration. In Motion mode it pauses the pointer. */
@SuppressLint("ViewConstructor")
final class TouchPad extends View {
    float gain = 2f, scroll = 1f;
    boolean boost, motion, buzz = true;
    interface Hold { void changed(boolean down); }
    Hold hold = d -> {};
    Runnable onFirstTouch = () -> {};
    boolean buttons, slides;                        // Motion: the finger is the mouse buttons; slides: it may also move the pointer
    Runnable onButton = () -> {};
    final Taps taps;
    private final Outbox out;
    private final float dp;
    private final Smooth smooth = new Smooth(9, 0.06);
    private int fingers, most;
    private boolean held, moving;
    private long startTime, tapTime, moveTime;
    private float px, py, sx, sy, travel, vx, vy;

    TouchPad(Context c, Outbox o) {
        super(c);
        out = o;
        taps = new Taps((n, down) -> { onButton.run(); out.button(n, down); if (down && buzz) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); });
        dp = getResources().getDisplayMetrics().density;
        setContentDescription("Mouse area");
    }

    private ScreenLink screen;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF box = new RectF();
    void screen(ScreenLink s) { screen = s; }

    void steady(double s) { double k = Math.pow(4, 0.5 - s); smooth.calm = 6 * k; smooth.eager = 0.05 * k; }

    @Override protected void onDraw(Canvas c) {
        if (screen == null || !screen.showing()) return;
        Bitmap b = screen.picture;
        float m = 6 * dp, s = Math.min((getWidth() - 2 * m) / b.getWidth(), (getHeight() - 2 * m) / b.getHeight()), w = b.getWidth() * s, h = b.getHeight() * s;
        box.set((getWidth() - w) / 2, (getHeight() - h) / 2, (getWidth() + w) / 2, (getHeight() + h) / 2);
        c.drawBitmap(b, null, box, paint);
        if (screen.px < 0) return;
        float x = box.left + screen.px * w, y = box.top + screen.py * h;
        paint.setColor(0xFF0B1A2E);
        c.drawCircle(x, y, 7 * dp, paint);
        paint.setColor(0xFF7DB4FF);
        c.drawCircle(x, y, 5 * dp, paint);
        paint.setColor(0xFFFFFFFF);
    }

    void reset() {
        if (held) out.button(0, false);
        held = false;
        fingers = 0;
        hold.changed(false);
        taps.cancel();
        removeCallbacks(tapTimer);
        removeCallbacks(glide);
    }

    private void centre(MotionEvent e, int h, int skip) {
        float x = 0, y = 0;
        int n = 0;
        for (int i = 0; i < e.getPointerCount(); i++) if (i != skip) {
            x += h < 0 ? e.getX(i) : e.getHistoricalX(i, h);
            y += h < 0 ? e.getY(i) : e.getHistoricalY(i, h);
            n++;
        }
        px = x / Math.max(1, n) / dp;
        py = y / Math.max(1, n) / dp;
        fingers = n;
    }

    /** Start measuring from here, so adding or lifting a finger never makes the pointer jump. */
    private void rest() { smooth.reset(); smooth.add(px, py, 0); sx = px; sy = py; }

    private void step(long now) {
        double dt = Math.max(1, now - moveTime) / 1000.0;
        moveTime = now;
        smooth.add(px, py, dt);
        float dx = (float) smooth.x - sx, dy = (float) smooth.y - sy;
        if (buttons && !moving) {
            if (Math.hypot(dx, dy) < 5) return;                             // a finger that rests or taps does not move the pointer
            sx = (float) smooth.x;
            sy = (float) smooth.y;
            moving = true;
            taps.slide();
            return;
        }
        travel += Math.hypot(dx, dy);
        if (!moving && travel < 1.5f && now - startTime < 120) return;     // a tap wobbles a little; nothing is lost, it is sent later
        moving = true;
        sx = (float) smooth.x;
        sy = (float) smooth.y;
        if (most == 1) {
            double g = gain * (boost ? Math.min(2.5, 0.8 + Math.hypot(dx, dy) / dt / 700) : 1);
            out.move(dx * g, dy * g);
        } else if (fingers == 2) {
            float k = scroll / 20;
            out.scroll(-dx * k, dy * k);
            vx = 0.7f * vx - 0.3f * dx * k / (float) dt;
            vy = 0.7f * vy + 0.3f * dy * k / (float) dt;
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        long now = e.getEventTime();
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) { requestUnbufferedDispatch(e); onFirstTouch.run(); }
        if (motion) {
            if (act == MotionEvent.ACTION_DOWN) hold.changed(true);
            else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) hold.changed(false);
            return true;
        }
        if (buttons) { finger(e, act, now); return true; }
        switch (act) {
            case MotionEvent.ACTION_DOWN:
                removeCallbacks(glide);
                startTime = moveTime = now;
                travel = vx = vy = 0;
                moving = false;
                most = 1;
                centre(e, -1, -1);
                rest();
                if (now - tapTime < 250) { held = true; out.button(0, true); }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                centre(e, -1, -1);
                most = Math.max(most, fingers);
                rest();
                break;
            case MotionEvent.ACTION_POINTER_UP:
                centre(e, -1, e.getActionIndex());
                rest();
                break;
            case MotionEvent.ACTION_MOVE:
                for (int h = 0; h < e.getHistorySize(); h++) { centre(e, h, -1); step(e.getHistoricalEventTime(h)); }
                centre(e, -1, -1);
                step(now);
                break;
            case MotionEvent.ACTION_UP:
                if (held) { held = false; out.button(0, false); tapTime = 0; }
                else if (now - startTime < 220 && travel < 8) {
                    int b = Math.min(most, 3) - 1;
                    out.button(b, true);
                    out.button(b, false);
                    if (buzz) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    tapTime = b == 0 ? now : 0;
                    performClick();
                } else if (most == 2 && now - moveTime < 60) { moveTime = SystemClock.uptimeMillis(); postOnAnimation(glide); }
                fingers = 0;
                break;
            case MotionEvent.ACTION_CANCEL:
                reset();
                break;
        }
        return true;
    }

    private final Runnable tapTimer = new Runnable() {
        @Override public void run() { taps.tick(SystemClock.uptimeMillis()); settle(); }
    };

    private void settle() {
        removeCallbacks(tapTimer);
        long t = taps.next();
        if (t >= 0) postDelayed(tapTimer, Math.max(1, t - SystemClock.uptimeMillis() + 1));
    }

    private void finger(MotionEvent e, int act, long now) {
        if (act == MotionEvent.ACTION_CANCEL) { reset(); return; }
        if (act == MotionEvent.ACTION_DOWN) {
            startTime = moveTime = now;
            travel = vx = vy = 0;
            moving = false;
            most = 1;
            centre(e, -1, -1);
            rest();
            taps.down(now);
        } else if (act == MotionEvent.ACTION_UP) taps.up(now);
        else if (slides && act == MotionEvent.ACTION_MOVE) {
            for (int h = 0; h < e.getHistorySize(); h++) { centre(e, h, -1); step(e.getHistoricalEventTime(h)); }
            centre(e, -1, -1);
            step(now);
        } else if (slides && (act == MotionEvent.ACTION_POINTER_DOWN || act == MotionEvent.ACTION_POINTER_UP)) {
            centre(e, -1, act == MotionEvent.ACTION_POINTER_UP ? e.getActionIndex() : -1);
            most = Math.max(most, fingers);
            rest();
            taps.slide();
        }
        settle();
    }

    @Override public boolean performClick() { return super.performClick(); }

    private final Runnable glide = new Runnable() {
        @Override public void run() {
            long now = SystemClock.uptimeMillis();
            float dt = Math.min(40, now - moveTime) / 1000f, f = (float) Math.exp(-dt / 0.28);
            moveTime = now;
            vx *= f;
            vy *= f;
            if (Math.hypot(vx, vy) < 1.5) return;
            out.scroll(vx * dt, vy * dt);
            postOnAnimation(this);
        }
    };
}
