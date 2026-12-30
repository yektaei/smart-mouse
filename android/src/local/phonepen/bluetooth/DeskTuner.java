package local.phonepen.bluetooth;

import java.util.*;

/**
 * Calibration. The user leaves the phone still, then pushes it right and back three times, then away and back three times.
 * The recording is replayed with many settings; the one whose pushes come out equal, straight and returning home wins.
 */
final class DeskTuner {
    static final int REST = 0, SIDE = 1, AWAY = 2;
    double width = 77;                          // mm: how far one push goes, the width of this phone
    final List<List<double[]>> steps = Arrays.asList(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
    Desk.Fit best;
    double error = 9;                           // 0 = perfect
    int pushes;                                 // recognised, of 12

    // ---- recording, with a live count so the user sees each push arrive
    private Desk live;
    private int step = -1;
    private double time, gap, lx, ly;
    volatile int count;
    volatile double idle;                       // seconds since the last movement, once a push was seen
    volatile double length;                     // seconds recorded in this step

    synchronized void begin(int s) { step = s; steps.get(s).clear(); live = new Desk(new Desk.Fit()); time = gap = lx = ly = idle = length = 0; count = 0; }

    /** cut: seconds to drop at the end, when a finger touched the screen. */
    synchronized void end(double cut) {
        if (step < 0) return;
        List<double[]> r = steps.get(step);
        step = -1;
        while (cut > 0 && !r.isEmpty()) cut -= r.remove(r.size() - 1)[6];
    }

    synchronized void add(double ax, double ay, double az, double wx, double wy, double wz, double dt) {
        if (step < 0 || dt <= 0 || (time += dt) < 0.6) return;                  // the first moment still shakes from the touch
        steps.get(step).add(new double[] {ax, ay, az, wx, wy, wz, dt});
        length = time;
        live.add(ax, ay, az, wx, wy, wz, dt);
        lx += live.dx;
        ly += live.dy;
        if (live.dx != 0 || live.dy != 0) { gap = 0; idle = 0; }
        else {
            idle += dt;
            if ((gap += dt) > 0.09) { if (Math.hypot(lx, ly) > 12) count++; lx = ly = 0; }
        }
    }

    private static List<double[]> run(Desk d, List<double[]> rec, double[] path) {
        List<double[]> out = new ArrayList<>();
        double[] cur = null;
        double gap = 0;
        for (double[] s : rec) {
            d.add(s[0], s[1], s[2], s[3], s[4], s[5], s[6]);
            double m = Math.hypot(d.dx, d.dy);
            path[0] += m;
            path[1] = Math.max(path[1], d.upFast);
            path[2] = Math.max(path[2], d.turnFast);
            if (m > 0) {
                if (cur == null) cur = new double[3];
                cur[0] += d.dx; cur[1] -= d.dy; cur[2] += m;
                gap = 0;
            } else if (cur != null && (gap += s[6]) > 0.09) { if (Math.hypot(cur[0], cur[1]) > 12) out.add(cur); cur = null; }
        }
        if (cur != null && Math.hypot(cur[0], cur[1]) > 12) out.add(cur);
        return out;
    }

    /** Main direction of the pushes in radians, pointing the way of the first one, and their mean length. */
    private static double[] axis(List<double[]> p) {
        double cx = 0, cy = 0, len = 0;
        for (double[] s : p) { double a = 2 * Math.atan2(s[1], s[0]), l = Math.hypot(s[0], s[1]); cx += l * Math.cos(a); cy += l * Math.sin(a); len += l / p.size(); }
        double a = Math.atan2(cy, cx) / 2;
        if (p.get(0)[0] * Math.cos(a) + p.get(0)[1] * Math.sin(a) < 0) a += Math.PI;
        return new double[] {a, len};
    }

    private static double judge(List<double[]> p, double[] ax) {
        double sum = 0, spread = 0, cross = 0, wander = 0, flips = 0, last = 0;
        for (double[] s : p) {
            double along = s[0] * Math.cos(ax[0]) + s[1] * Math.sin(ax[0]), side = -s[0] * Math.sin(ax[0]) + s[1] * Math.cos(ax[0]);
            sum += along;
            spread += Math.abs(Math.abs(along) - ax[1]);
            cross += Math.abs(side);
            wander += s[2] - Math.hypot(s[0], s[1]);
            if (last != 0 && Math.signum(along) == last) flips++;
            last = Math.signum(along);
        }
        double n = p.size() * ax[1];
        return spread / n + 0.7 * cross / n + wander / n + 0.5 * Math.abs(sum) / n + 0.15 * flips + 0.12 * Math.abs(p.size() - 6);
    }

    private static double turn(double a) { while (a > Math.PI) a -= 2 * Math.PI; while (a < -Math.PI) a += 2 * Math.PI; return a; }

    void tune() {
        best = null;
        error = 9;
        double[] seen = new double[3];
        Desk.Fit open = new Desk.Fit();
        open.liftAcc = open.liftTurn = 1e9;
        run(new Desk(open), steps.get(SIDE), seen);
        run(new Desk(open), steps.get(AWAY), seen);
        for (double lift : new double[] {1, 1.6}) for (double start : new double[] {0.1, 0.16, 0.25, 0.4}) for (double qs : new double[] {0.05, 0.09, 0.16, 0.28})
            for (double qa : new double[] {0.12, 0.22, 0.4}) for (double cut : new double[] {0.04, 0.1, 0.2}) {
                Desk.Fit f = new Desk.Fit();
                f.start = start; f.quietShake = qs; f.quietAcc = qa; f.cut = cut;
                f.liftAcc = Math.min(4, Math.max(1.0, lift * seen[1]));
                f.liftTurn = Math.min(2.5, Math.max(0.5, lift * seen[2]));
                double[] rest = new double[3], move = new double[3];
                run(new Desk(f), steps.get(REST), rest);
                if (rest[0] > 1) continue;                                   // moved while lying still
                List<double[]> side = run(new Desk(f), steps.get(SIDE), move), away = run(new Desk(f), steps.get(AWAY), move);
                if (side.size() < 3 || away.size() < 3) continue;
                double[] a = axis(side), b = axis(away);
                double e = (judge(side, a) + judge(away, b)) / 2 + 0.01 * (lift - 1);
                double skew = Math.abs(turn(b[0] - a[0] - Math.PI / 2));
                e += 0.3 * Math.max(0, skew - 0.35);
                if (e >= error) continue;
                error = e;
                pushes = side.size() + away.size();
                f.angle = turn(a[0] + turn(b[0] - Math.PI / 2 - a[0]) / 2);  // the hand's own right and away
                f.scaleX = Math.max(0.5, Math.min(2.5, width / a[1]));
                f.scaleY = Math.max(0.5, Math.min(2.5, width / b[1]));
                best = f;
            }
        if (best != null && (error > 0.75 || Math.abs(best.angle) > 0.8)) best = null;    // not believable: keep the old settings
    }

    String verdict() {
        if (best == null) return "The pushes were not clear enough. Please try again: push firmly, and stop for a moment after each push.";
        return (error < 0.25 ? "Very good" : error < 0.45 ? "Good" : "Usable, a second try may be better") + ": " + pushes + " of 12 pushes recognised.";
    }
}
