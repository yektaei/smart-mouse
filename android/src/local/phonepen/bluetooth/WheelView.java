package local.phonepen.bluetooth;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.*;
import android.view.*;

/** A mouse wheel: pull down to scroll down, like the real one, with a small tick per step; tap for a middle click. */
@SuppressLint("ViewConstructor")
final class WheelView extends View {
    float scroll = 1f;
    boolean buzz = true;
    private final Outbox out;
    private final float dp;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float last, turn, rest, travel;
    private long start;

    WheelView(Context c, Outbox o) {
        super(c);
        out = o;
        dp = getResources().getDisplayMetrics().density;
        setContentDescription("Wheel. Slide to scroll, tap for middle click");
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), gap = 16 * dp;
        paint.setColor(0xFF1E242B);
        c.drawRoundRect(0, 0, w, h, 8 * dp, 8 * dp, paint);
        paint.setStrokeWidth(2 * dp);
        for (float y = ((turn % gap) + gap) % gap; y < h; y += gap) {
            float edge = Math.abs(y - h / 2) / (h / 2);
            paint.setColor(0xFFA3AFBD);
            paint.setAlpha((int) (200 * (1 - edge * edge)));
            c.drawLine(w * 0.28f, y, w * 0.72f, y, paint);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: last = e.getY(); travel = rest = 0; start = e.getEventTime(); break;
            case MotionEvent.ACTION_MOVE: {
                float d = e.getY() - last;
                last = e.getY();
                travel += Math.abs(d);
                turn += d;
                rest += d / dp / 16 * scroll;
                int n = (int) rest;
                if (n != 0) { rest -= n; out.scroll(0, -n); if (buzz) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); }
                invalidate();
                break;
            }
            case MotionEvent.ACTION_UP:
                if (travel < 8 * dp && e.getEventTime() - start < 250) { out.button(2, true); out.button(2, false); if (buzz) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); }
                break;
        }
        return true;
    }
}
