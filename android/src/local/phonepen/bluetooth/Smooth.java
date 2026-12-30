package local.phonepen.bluetooth;

/** Speed-adaptive smoothing of a point: steadies slow movement, adds almost no delay to fast movement. */
final class Smooth {
    volatile double calm, eager;
    private double lastX, lastY, speed;
    private boolean started;
    double x, y;

    /** calm: cut-off in Hz when still. eager: extra Hz per unit of speed (units per second). */
    Smooth(double calm, double eager) { this.calm = calm; this.eager = eager; }

    void reset() { started = false; }

    private static double part(double hz, double dt) { return 1 - Math.exp(-2 * Math.PI * hz * dt); }

    void add(double nx, double ny, double dt) {
        if (!started) { started = true; x = lastX = nx; y = lastY = ny; speed = 0; return; }
        dt = Math.max(0.001, Math.min(0.1, dt));
        speed += part(12, dt) * (Math.hypot(nx - lastX, ny - lastY) / dt - speed);
        lastX = nx;
        lastY = ny;
        double k = part(calm + eager * speed, dt);
        x += k * (nx - x);
        y += k * (ny - y);
    }
}
