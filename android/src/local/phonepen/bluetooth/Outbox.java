package local.phonepen.bluetooth;

import java.util.ArrayDeque;

/**
 * Input waiting for the Bluetooth link. Movement never queues: only the newest pen position and the
 * sum of mouse movement are kept, so nothing lags behind. Presses and releases are never lost or reordered.
 */
final class Outbox {
    static final class Item {
        final int id; final byte[] data; final boolean move;
        Item(int id, byte[] data, boolean move) { this.id = id; this.data = data; this.move = move; }
    }

    Runnable onWork = () -> {};
    Runnable onPress = () -> {};            // a mouse button went down; called by the screen's own thread
    private final ArrayDeque<Item> queue = new ArrayDeque<>();
    private final java.util.ArrayList<byte[]> penMoves = new java.util.ArrayList<>();
    volatile boolean rich;                  // the link has room for two pen points per beat
    volatile double glide;                  // 0..0.85: share of the mouse movement spread over the next beats
    volatile double scale = 1;              // below 1 while the precision button is held
    volatile int step = 32767;              // largest movement in one report
    private double dx, dy, wheel, side;
    private int buttons, sentButtons;

    void move(double x, double y) { double k = scale; synchronized (this) { dx += x * k; dy += y * k; trend(x, y); } onWork.run(); }

    private double tx, ty;
    private long trendAt;

    /** Recent movement as a vector: shaking cancels out, travelling does not. */
    private void trend(double x, double y) {
        long t = System.nanoTime();
        double f = Math.exp(-(t - trendAt) * 1e-9 / 0.15);
        trendAt = t;
        tx = tx * f + x;
        ty = ty * f + y;
    }

    synchronized boolean travelling() { trend(0, 0); return Math.hypot(tx, ty) > 15; }
    void scroll(double x, double y) { synchronized (this) { side += x; wheel += y; } onWork.run(); }

    void button(int n, boolean down) {
        if (down) onPress.run();
        synchronized (this) {
            int b = down ? buttons | 1 << n : buttons & ~(1 << n);
            if (b == buttons) return;
            for (int i = 0; i < 12 && mouseWork(); i++) flushMouse(1);           // movement before the press stays before it
            buttons = b;
            queue.add(mouseItem(0, 0, 0, 0, false));
        }
        onWork.run();
    }

    void key(int mods, int key) {
        synchronized (this) {
            queue.add(new Item(Reports.KEYS, Reports.key(mods, key), false));
            queue.add(new Item(Reports.KEYS, Reports.key(0, 0), false));
        }
        onWork.run();
    }

    void media(int bit) {
        synchronized (this) {
            queue.add(new Item(Reports.MEDIA, new byte[] {(byte) bit}, false));
            queue.add(new Item(Reports.MEDIA, new byte[] {0}, false));
        }
        onWork.run();
    }

    /** change: tip, button or range changed, so this sample must arrive. */
    void pen(byte[] report, boolean change) {
        synchronized (this) {
            if (change) {
                flushPen();
                queue.add(new Item(Reports.PEN, report, false));
            } else penMoves.add(report);
        }
        onWork.run();
    }

    private void flushPen() {
        int n = penMoves.size();
        if (n > 1 && rich) queue.add(new Item(Reports.PEN, penMoves.get(n / 2 - (n % 2 == 0 ? 1 : 0)), true));
        if (n > 0) queue.add(new Item(Reports.PEN, penMoves.get(n - 1), true));
        penMoves.clear();
    }

    private Item mouseItem(int x, int y, int w, int s, boolean move) {
        sentButtons = buttons;
        return new Item(Reports.MOUSE, Reports.mouse(buttons, x, y, w, s), move);
    }

    private boolean mouseWork() { return (int) dx != 0 || (int) dy != 0 || (int) wheel != 0 || (int) side != 0; }

    private int share(double v, double part) {
        int n = (int) (v * part);
        return Reports.clamp(n == 0 && Math.abs(v) >= 1 ? (int) Math.signum(v) : n, -step, step);
    }

    /** Even steps at the pace of the link look smooth on screen even when the finger or sensor data comes in bursts. */
    private void flushMouse(double part) {
        if (!mouseWork()) return;
        int x = share(dx, part), y = share(dy, part);
        int w = Reports.clamp((int) wheel, -127, 127), s = Reports.clamp((int) side, -127, 127);
        dx -= x; dy -= y; wheel -= w; side -= s;
        queue.add(mouseItem(x, y, w, s, true));
    }

    synchronized boolean hasWork() { return !queue.isEmpty() || !penMoves.isEmpty() || mouseWork(); }

    synchronized Item next() {
        if (queue.isEmpty()) flushPen();
        if (queue.isEmpty()) flushMouse(1 - glide);
        return queue.poll();
    }

    /** The link refused it: movement merges with what came since, everything else goes first next time. */
    synchronized void putBack(Item i) {
        if (!i.move || !queue.isEmpty()) queue.addFirst(i);
        else if (i.id == Reports.PEN) { if (penMoves.isEmpty()) penMoves.add(i.data); }
        else {
            byte[] d = i.data;
            dx += (short) (d[1] & 255 | d[2] << 8);
            dy += (short) (d[3] & 255 | d[4] << 8);
            wheel += d[5];
            side += d[6];
        }
    }

    synchronized void clear() { queue.clear(); penMoves.clear(); dx = dy = wheel = side = 0; buttons = sentButtons = 0; }

    /** Lets go of every button, key and the pen. */
    void release() {
        synchronized (this) {
            clear();
            queue.add(mouseItem(0, 0, 0, 0, false));
            queue.add(new Item(Reports.KEYS, Reports.key(0, 0), false));
            queue.add(new Item(Reports.PEN, Reports.pen(0, 0, 0, false, false, false, false, 0, 0), false));
        }
        onWork.run();
    }
}
