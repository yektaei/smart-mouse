package local.phonepen.bluetooth;

/**
 * The phone lies on the table and is pushed like a mouse. Speed is rebuilt from acceleration, corrected for the phone turning
 * with the wrist and rocking on its camera bump, and set to zero whenever the phone rests.
 */
final class Desk {
    /** Found by calibration for one phone, table and hand. */
    static final class Fit {
        double start = 0.16, quietShake = 0.09, quietAcc = 0.22, cut = 0.08, liftAcc = 1.5, liftTurn = 0.8;
        double angle, scaleX = 1, scaleY = 1;

        String save() { return start + " " + quietShake + " " + quietAcc + " " + cut + " " + liftAcc + " " + liftTurn + " " + angle + " " + scaleX + " " + scaleY; }

        static Fit load(String s) {
            Fit f = new Fit();
            if (s == null) return f;
            String[] p = s.split(" ");
            double[] v = new double[9];
            if (p.length != 9) return f;
            try { for (int i = 0; i < 9; i++) { v[i] = Double.parseDouble(p[i]); if (Double.isNaN(v[i]) || Double.isInfinite(v[i])) return f; } } catch (NumberFormatException e) { return f; }
            f.start = v[0]; f.quietShake = v[1]; f.quietAcc = v[2]; f.cut = v[3]; f.liftAcc = v[4]; f.liftTurn = v[5]; f.angle = v[6]; f.scaleX = v[7]; f.scaleY = v[8];
            return f;
        }

        Fit copy() { return load(save()); }
    }

    private static final double G = 9.81;
    private final Fit fit;
    private final double cos, sin;
    private double vx, vy, bx, by, wbx, wby, wbz, fx, fy, fz, tx, ty, tz, level, shake, still, since, peak, lifted;
    private boolean moving, known;
    double dx, dy;                              // millimetres right and down since the last sample
    double upFast, turnFast;                    // for calibration: how strong lifting-like signals are right now

    Desk(Fit f) { fit = f; cos = Math.cos(f.angle); sin = Math.sin(f.angle); }

    Desk fresh() { return new Desk(fit); }

    void add(double ax, double ay, double az, double wx, double wy, double wz, double dt) {
        dx = dy = 0;
        if (dt <= 0 || dt > 0.1) return;
        if (!known) { known = true; bx = fx = ax; by = fy = ay; fz = level = az; }
        double q = 1 - Math.exp(-dt / 0.012), ox = fx, oy = fy, hx = ax - fx, hy = ay - fy;
        fx += q * hx;
        fy += q * hy;
        double tq = 1 - Math.exp(-dt / 0.03);
        fz += tq * (az - fz);
        level += (1 - Math.exp(-dt / 0.6)) * (fz - level);
        double wx0 = wx - wbx, wy0 = wy - wby, wz0 = wz - wbz;
        tx += tq * (wx0 - tx);
        ty += tq * (wy0 - ty);
        tz += tq * (wz0 - tz);
        upFast = Math.abs(fz - level);
        turnFast = Math.hypot(tx, ty);
        double rough = Math.hypot(hx, hy) + 0.4 * Math.sqrt(wx0 * wx0 + wy0 * wy0 + wz0 * wz0) + Math.hypot(fx - ox, fy - oy) / dt * 0.006;
        shake += tq * (rough - shake);

        // rocking tips gravity into the level axes; the gyroscope says by how much
        if (still < 0.05) { bx -= G * wy0 * dt; by += G * wx0 * dt; }
        double ex = fx - bx, ey = fy - by, e = Math.hypot(ex, ey);
        boolean quiet = shake < fit.quietShake && e < (moving ? fit.quietAcc : Math.min(fit.quietAcc, 0.7 * fit.start));
        still = quiet ? still + dt : 0;
        if (still > 0.05) learn(1 - Math.exp(-dt / 0.15));

        // picked up to be put back: ignore everything until it lies still again
        if (upFast > fit.liftAcc || turnFast > fit.liftTurn) lifted = 0.12;
        if (lifted > 0) {
            lifted = quiet || shake < fit.quietShake ? lifted - dt : 0.12;
            vx = vy = 0;
            moving = false;
            learn(1 - Math.exp(-dt / 0.03));
            return;
        }
        if (!moving) {
            if (e < fit.start) return;
            moving = true;
            since = peak = 0;
        }
        since += dt;
        double ux = vx, uy = vy;
        vx += (ex + wz0 * uy) * dt;             // a turning phone sees its own speed turn the other way
        vy += (ey - wz0 * ux) * dt;
        double leak = Math.exp(-dt / 3), v;
        vx *= leak;
        vy *= leak;
        v = Math.hypot(vx, vy);
        peak = Math.max(peak, v);
        if (still > 0.045 || since > 0.08 && v < fit.cut * peak && e < 0.6) {      // at rest, or braked to almost nothing
            vx = vy = peak = 0;
            if (still > 0.045) { moving = false; learn(0.5); }
            return;
        }
        dx = (vx * cos + vy * sin) * fit.scaleX * dt * 1000;
        dy = -(-vx * sin + vy * cos) * fit.scaleY * dt * 1000;
    }

    private void learn(double k) {
        bx += k * (fx - bx);
        by += k * (fy - by);
        double g = Math.min(k, 0.05);
        wbx += g * (tx);
        wby += g * (ty);
        wbz += g * tz;
    }
}
