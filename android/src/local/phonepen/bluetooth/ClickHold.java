package local.phonepen.bluetooth;

/**
 * Pressing a button nudges the phone. For a moment after a press, tiny movement is held back so the click stays on its target.
 * Anything larger passes at once, together with what was held, so nothing is delayed or lost.
 */
final class ClickHold {
    static final int TIME = 110;                        // ms
    private double hx, hy;
    private long until;
    double x, y;                                        // movement to send now

    synchronized void arm(long now) { until = now + TIME; }
    synchronized void clear() { until = 0; hx = hy = 0; }

    synchronized boolean add(double mx, double my, double limit, long now) {
        hx += mx;
        hy += my;
        if (now < until && Math.hypot(hx, hy) <= limit) return false;
        until = 0;
        x = hx; y = hy;
        hx = hy = 0;
        return x != 0 || y != 0;
    }
}
