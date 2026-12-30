package local.phonepen.bluetooth;

/**
 * Takes hand tremor out of rotation speed. An average over one tremor beat (about a tenth of a second) cancels the shaking;
 * as soon as the hand moves clearly, the average gives way to the direct signal, so there is no delay to feel.
 */
final class Steady {
    private final double[] vx = new double[128], vy = new double[128], dts = new double[128];
    private final double window;
    private int head, n;
    private double sx, sy, st;
    double x, y;

    Steady(double window) { this.window = window; }

    void add(double nx, double ny, double dt) {
        vx[head] = nx; vy[head] = ny; dts[head] = dt;
        head = (head + 1) & 127;
        n++;
        sx += nx * dt; sy += ny * dt; st += dt;
        while (n > 1 && (st > window || n > 127)) {
            int i = (head - n) & 127;
            sx -= vx[i] * dts[i]; sy -= vy[i] * dts[i]; st -= dts[i];
            n--;
        }
        double ax = sx / st, ay = sy / st, f = Math.max(0, Math.min(1, (Math.hypot(ax, ay) - 6) / 24));
        x = ax + f * (nx - ax);
        y = ay + f * (ny - ay);
    }
}
