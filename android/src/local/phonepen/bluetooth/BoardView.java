package local.phonepen.bluetooth;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.*;
import android.os.Build;
import android.view.*;
import java.util.ArrayList;

/** Pen mode: a blackboard that stands for the whole laptop screen. */
@SuppressLint("ViewConstructor")
final class BoardView extends View {
    boolean rightNext, eraserOn, palm = true, keepInk = true;
    float aspect = 16 / 9f, firm = 1f;
    Runnable onRightUsed = () -> {}, onFirstTouch = () -> {};
    interface Chosen { void area(RectF r); }
    private Chosen choosing;                        // not null: the next drag marks an area instead of drawing
    private final RectF part = new RectF(0, 0, 1, 1), mark = new RectF();
    private RectF nextPart;
    private float nextAspect;
    private ScreenLink screen;
    private final Paint soft = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect cut = new Rect();
    private long inkAt;
    private final Outbox out;
    private final float dp;
    private final RectF area = new RectF();
    private final Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG), ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Smooth smooth = new Smooth(7, 0.05);

    // ink: finished pieces sit in one cached picture, only the piece being drawn is redone per frame
    private static final class Piece {
        float[] p = new float[4 * 64]; int n; int stroke; boolean erase;
        void add(float x, float y, float w) {
            if (n + 3 > p.length) p = java.util.Arrays.copyOf(p, p.length * 2);
            p[n++] = x; p[n++] = y; p[n++] = w;
        }
    }
    private final ArrayList<Piece> done = new ArrayList<>();
    private final Layer cache = Build.VERSION.SDK_INT >= 29 ? new NodeLayer() : new Layer();

    /** Finished strokes as one picture. */
    private static class Layer {
        private Bitmap map;
        private Canvas on;
        void size(int w, int h) {
            if (map != null && map.getWidth() == w && map.getHeight() == h) return;
            map = w > 0 && h > 0 ? Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) : null;
            on = map == null ? null : new Canvas(map);
        }
        Canvas begin() { if (map != null) map.eraseColor(0); return on; }
        void end() {}
        void draw(Canvas c) { if (map != null) c.drawBitmap(map, 0, 0, null); }
    }

    /** The same on the graphics chip, Android 10 and newer. */
    @android.annotation.TargetApi(29)
    private static final class NodeLayer extends Layer {
        private final RenderNode node = new RenderNode("ink");
        NodeLayer() { node.setUseCompositingLayer(true, null); }
        @Override void size(int w, int h) { node.setPosition(0, 0, w, h); }
        @Override Canvas begin() { return node.beginRecording(); }
        @Override void end() { node.endRecording(); }
        @Override void draw(Canvas c) { c.drawRenderNode(node); }
    }
    private boolean stale = true;
    private Piece live;
    private int stroke;

    private boolean penSeen, tip, near, lastSide, lastEraser;
    private int pointer = -1;
    private long lastTime;
    private float lastX, lastY, rawX, rawY;

    BoardView(Context c, Outbox o) {
        super(c);
        out = o;
        dp = getResources().getDisplayMetrics().density;
        frame.setStyle(Paint.Style.STROKE);
        frame.setColor(0xFF5C6B60);
        frame.setStrokeWidth(dp);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeCap(Paint.Cap.ROUND);
        setContentDescription("Drawing board");
        if (Build.VERSION.SDK_INT >= 33) setAutoHandwritingEnabled(false);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (Build.VERSION.SDK_INT >= 30) requestUnbufferedDispatch(InputDevice.SOURCE_STYLUS | InputDevice.SOURCE_TOUCHSCREEN);
    }

    void screen(ScreenLink s) { screen = s; }

    void steady(double s) { double k = Math.pow(4, 0.5 - s); smooth.calm = 5 * k; smooth.eager = 0.045 * k; }

    /** The piece of the laptop screen this board stands for (0..1), and its shape. Waits until a stroke is finished. */
    void area(RectF r, float shape) {
        if (tip) { nextPart = new RectF(r); nextAspect = shape; return; }
        nextPart = null;
        if (part.equals(r) && aspect == shape) return;
        if (near) penUp(false);
        part.set(r);
        aspect = shape;
        wipe();
        layoutArea();
    }

    boolean busy() { return tip; }

    void choose(Chosen c) { choosing = c; mark.setEmpty(); invalidate(); }

    private boolean pick(MotionEvent e) {
        float x = part(e.getX(), area.left, area.width()), y = part(e.getY(), area.top, area.height());
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) mark.set(x, y, x, y);
        mark.right = x;
        mark.bottom = y;
        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            RectF r = new RectF(mark);
            r.sort();
            mark.setEmpty();
            if (r.width() > 0.05f && r.height() > 0.05f) { Chosen c = choosing; choosing = null; c.area(r); }
        }
        invalidate();
        return true;
    }

    void layoutArea() {
        float m = 6 * dp, w = Math.max(1, getWidth() - 2 * m), h = Math.max(1, getHeight() - 2 * m);
        if (aspect > 0) { if (w / h > aspect) w = h * aspect; else h = w / aspect; }
        area.set((getWidth() - w) / 2, (getHeight() - h) / 2, (getWidth() + w) / 2, (getHeight() + h) / 2);
        cache.size(Math.max(1, getWidth()), Math.max(1, getHeight()));
        stale = true;
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { reset(); wipe(); layoutArea(); }

    void wipe() { done.clear(); live = null; stale = true; invalidate(); }

    /** Takes the newest stroke off the phone, to match Undo on the laptop. */
    void undoInk() {
        if (done.isEmpty()) return;
        int s = done.get(done.size() - 1).stroke;
        while (!done.isEmpty() && done.get(done.size() - 1).stroke == s) done.remove(done.size() - 1);
        stale = true;
        invalidate();
    }

    private void paintPiece(Canvas c, Piece q) {
        float[] p = q.p;
        ink.setColor(q.erase ? 0xFF18211C : 0xFFF4F1E8);
        for (int i = 3; i < q.n; i += 3) {
            ink.setStrokeWidth((p[i - 1] + p[i + 2]) / 2);
            c.drawLine(p[i - 3], p[i - 2], p[i], p[i + 1], ink);
        }
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(0xFF101512);
        frame.setStyle(Paint.Style.FILL);
        frame.setColor(0xFF18211C);
        c.drawRect(area, frame);
        boolean seen = screen != null && screen.showing();
        if (seen) {
            Bitmap b = screen.picture;
            cut.set(Math.round(part.left * b.getWidth()), Math.round(part.top * b.getHeight()), Math.round(part.right * b.getWidth()), Math.round(part.bottom * b.getHeight()));
            c.drawBitmap(b, cut, area, soft);
            // once the laptop's own ink is in the picture, the phone's copy is no longer needed
            if (!done.isEmpty() && live == null && screen.paintedAt > inkAt + 350) { done.clear(); stale = true; }
        }
        frame.setStyle(Paint.Style.STROKE);
        frame.setColor(0xFF5C6B60);
        if (c.isHardwareAccelerated()) {
            if (stale) {
                Canvas r = cache.begin();
                if (r != null) for (Piece q : done) paintPiece(r, q);
                cache.end();
                stale = false;
            }
            cache.draw(c);
        } else for (Piece q : done) paintPiece(c, q);
        if (live != null) paintPiece(c, live);
        c.drawRect(area, frame);
        if (choosing != null && mark.width() != 0) {
            frame.setColor(0xFF7DB4FF);
            frame.setStrokeWidth(2 * dp);
            c.drawRect(area.left + mark.left * area.width(), area.top + mark.top * area.height(), area.left + mark.right * area.width(), area.top + mark.bottom * area.height(), frame);
            frame.setStrokeWidth(dp);
        }
    }

    private void mark(float x, float y, float p, boolean first, boolean erase) {
        if (first) { if (!keepInk) done.clear(); stroke++; stale |= !keepInk; }
        if (first || live == null) { live = new Piece(); live.stroke = stroke; live.erase = erase; }
        float w = erase ? 26 * dp : dp * (1.1f + 4.2f * p);
        live.add(x, y, w);
        if (first) live.add(x + 0.1f, y, w);
        if (live.n > 900) { Piece q = live; finish(); live = new Piece(); live.stroke = q.stroke; live.erase = erase; live.add(x, y, w); }
        invalidate();
    }

    private void finish() {
        if (live == null) return;
        done.add(live);
        inkAt = android.os.SystemClock.uptimeMillis();
        live = null;
        while (done.size() > 1500) done.remove(0);
        stale = true;
        invalidate();
    }

    void reset() {
        if (near || tip) out.release();
        tip = near = false;
        pointer = -1;
        finish();
    }

    private static boolean isPen(MotionEvent e, int i) {
        int t = e.getToolType(i);
        return t == MotionEvent.TOOL_TYPE_STYLUS || t == MotionEvent.TOOL_TYPE_ERASER;
    }

    @Override public boolean onHoverEvent(MotionEvent e) {
        if (!isPen(e, 0) || tip || choosing != null) return super.onHoverEvent(e);
        penSeen = true;
        if (e.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT) { if (near) penUp(false); }
        else send(e, 0, -1, false);
        return true;
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        int act = e.getActionMasked(), i = e.getActionIndex();
        if (act == MotionEvent.ACTION_DOWN) { requestUnbufferedDispatch(e); onFirstTouch.run(); }
        if (choosing != null) return pick(e);
        if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_POINTER_DOWN) {
            if (isPen(e, i)) {
                penSeen = true;
                if (tip) penUp(false);            // a finger was drawing: the pen takes over
            } else if (tip || (palm && penSeen)) return true;
            pointer = e.getPointerId(i);
            smooth.reset();
            send(e, i, -1, true);
        } else if (act == MotionEvent.ACTION_MOVE) {
            int n = e.findPointerIndex(pointer);
            if (n < 0 || !tip) return true;
            for (int h = 0; h < e.getHistorySize(); h++) send(e, n, h, true);
            send(e, n, -1, true);
        } else if (act == MotionEvent.ACTION_CANCEL) { if (tip) penUp(false); }
        else if ((act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_POINTER_UP) && tip && e.getPointerId(i) == pointer) {
            penUp(isPen(e, i));
            if (rightNext) { rightNext = false; onRightUsed.run(); }
        }
        return true;
    }

    private void penUp(boolean stay) {
        float x = tip ? rawX : lastX, y = tip ? rawY : lastY;          // end exactly where the pen left
        if (tip) out.pen(Reports.pen(x, y, 0, false, lastSide, lastEraser, true, 0, 0), true);
        if (!stay) out.pen(Reports.pen(x, y, 0, false, false, false, false, 0, 0), true);
        tip = false;
        near = stay;
        pointer = -1;
        smooth.reset();
        finish();
        if (nextPart != null) { RectF r = nextPart; post(() -> area(r, nextAspect)); }
    }

    private float sx(float v) { return part.left + v * part.width(); }
    private float sy(float v) { return part.top + v * part.height(); }

    private static float part(float v, float lo, float size) { return Math.max(0, Math.min(1, (v - lo) / size)); }

    private void send(MotionEvent e, int i, int h, boolean down) {
        float x = h < 0 ? e.getX(i) : e.getHistoricalX(i, h), y = h < 0 ? e.getY(i) : e.getHistoricalY(i, h);
        long time = h < 0 ? e.getEventTime() : e.getHistoricalEventTime(h);
        boolean pen = isPen(e, i);
        float p = 0.5f;
        double tilt = 0, dir = 0;
        if (pen) {
            p = (float) Math.pow(Math.max(0, Math.min(1, h < 0 ? e.getPressure(i) : e.getHistoricalPressure(i, h))), firm);
            tilt = h < 0 ? e.getAxisValue(MotionEvent.AXIS_TILT, i) : e.getHistoricalAxisValue(MotionEvent.AXIS_TILT, i, h);
            dir = h < 0 ? e.getOrientation(i) : e.getHistoricalOrientation(i, h);
        }
        rawX = sx(part(x, area.left, area.width()));
        rawY = sy(part(y, area.top, area.height()));
        smooth.add(x / dp, y / dp, (time - lastTime) / 1000.0);
        lastTime = time;
        x = (float) smooth.x * dp;
        y = (float) smooth.y * dp;
        lastX = sx(part(x, area.left, area.width()));
        lastY = sy(part(y, area.top, area.height()));
        float tx = (float) Math.toDegrees(Math.atan2(Math.sin(-dir) * Math.sin(tilt), Math.cos(tilt)));
        float ty = (float) Math.toDegrees(Math.atan2(Math.cos(-dir) * Math.sin(tilt), Math.cos(tilt)));
        boolean side = rightNext || pen && (e.getButtonState() & (MotionEvent.BUTTON_STYLUS_PRIMARY | MotionEvent.BUTTON_SECONDARY)) != 0;
        boolean eraser = eraserOn || e.getToolType(i) == MotionEvent.TOOL_TYPE_ERASER;
        boolean arrive = !near && !tip || eraser != lastEraser;
        if (arrive) {                              // arrive first, then touch: Windows needs this for the eraser
            if (near || tip) out.pen(Reports.pen(lastX, lastY, 0, false, false, false, false, 0, 0), true);
            out.pen(Reports.pen(lastX, lastY, 0, false, side, eraser, true, tx, ty), true);
        }
        boolean first = down && !tip;
        if (!arrive || down) out.pen(Reports.pen(lastX, lastY, p, down, side, eraser, true, tx, ty), down != tip || side != lastSide || arrive);
        tip = down;
        near = true;
        lastSide = side;
        lastEraser = eraser;
        if (down && !side) mark(x, y, p, first, eraser);
    }
}
