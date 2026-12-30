package local.phonepen.bluetooth;

/** Turns phone rotation into pointer movement for the in-hand styles. Plain Java, so it can be tested. Axes are those of the screen. */
final class Motion {
    static final int DESK = 0, POINT = 1, HAND = 2, TILT = 3;
    private final int style;
    private final double steady;
    private final Smooth smooth;                        // Point
    private final Steady filter;                        // Hand
    private double rx = 1, ry, rz;                      // level axis to the right
    double dx, dy;                                      // degrees right and down since the last sample

    Motion(int style, double steady) {                  // steady: 0 quick .. 1 calm
        this.style = style;
        this.steady = steady;
        double k = Math.pow(4, 0.5 - steady);
        smooth = new Smooth(2.2 * k, 0.35 * k);
        filter = new Steady(0.06 + 0.08 * steady);
        lean = 2.4 * k;
    }

    /** The same style, starting from rest. */
    Motion fresh() { return new Motion(style, steady); }

    void gyro(double wx, double wy, double wz, double gx, double gy, double gz, double dt) {
        dx = dy = 0;
        double n = Math.sqrt(gx * gx + gy * gy + gz * gz);
        if (n < 1 || dt <= 0 || dt > 0.1) return;
        gx /= n; gy /= n; gz /= n;
        if (style == TILT) { tilt(gx, gy, gz, dt); return; }
        double ax = 1 - gx * gx, ay = -gx * gy, az = -gx * gz, m = Math.sqrt(ax * ax + ay * ay + az * az);
        if (m > 0.25) { rx = ax / m; ry = ay / m; rz = az / m; }
        double x = -(wx * gx + wy * gy + wz * gz), y;
        if (style == HAND) {                            // turning or rolling the wrist both count, up and down follow the phone itself
            x += 0.8 * (-wx * gy * gx + wy * (1 - gy * gy) - wz * gy * gz);
            y = -wx;
        } else y = -(wx * rx + wy * ry + wz * rz);
        x = Math.toDegrees(x);
        y = Math.toDegrees(y);
        if (style == HAND) { filter.add(x, y, dt); x = filter.x; y = filter.y; }
        else { smooth.add(x, y, dt); x = smooth.x; y = smooth.y; }
        double v = Math.hypot(x, y), calm = Math.max(0, Math.min(1, (v - (style == HAND ? 0.5 : 0.2)) / (style == HAND ? 1.5 : 0.8)));   // fades out what is left at rest
        double k = calm * calm * dt;
        if (style == HAND) k *= Math.min(1.7, 0.7 + v / 90);            // slow is precise, quick goes far
        dx = x * k;
        dy = y * k;
    }

    // ---- TILT: like a joystick around the way the phone was held at the start ----
    private final double lean;
    private boolean neutral, away;
    private double roll0, pitch0, r1, r2, p1, p2;

    private void tilt(double gx, double gy, double gz, double dt) {
        double roll = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, -gx)))), pitch = Math.toDegrees(Math.atan2(gy, gz));
        if (!neutral) { neutral = true; roll0 = roll; pitch0 = pitch; }
        double r = roll - roll0, p = pitch - pitch0;
        if (p > 180) p -= 360; else if (p < -180) p += 360;
        double k = 1 - Math.exp(-2 * Math.PI * lean * dt);
        r1 += k * (r - r1); r2 += k * (r1 - r2);
        p1 += k * (p - p1); p2 += k * (p1 - p2);
        double a = Math.hypot(r2, p2);
        away = a > (away ? 3 : 4.2);                    // separate limits for leaving and coming back: no flicker at the edge
        if (!away) {                                    // the hand sinks slowly: follow it while at rest
            double f = 1 - Math.exp(-dt / 5);
            roll0 += f * r2;
            pitch0 += f * p2;
            return;
        }
        double b = a - 3, v = Math.min(70, 0.8 * b + 0.075 * b * b), ux = r2 / a, uy = p2 / a;
        ux *= straight(ux, uy);                         // nearly level or nearly upright lines become straight
        uy *= straight(uy, r2 / a);
        dx = v * ux * dt;
        dy = v * uy * dt;
    }

    private static double straight(double a, double b) {
        double q = Math.abs(a) / Math.max(1e-6, Math.abs(b));
        return Math.max(0, Math.min(1, (q - 0.12) / 0.25));
    }
}
