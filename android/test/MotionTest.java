package local.phonepen.bluetooth;

import java.util.*;

/** Hand tremor, a phone rocking on a desk, and calibration, all simulated from physics. */
public final class MotionTest {
    static int n, bad;
    static void ok(boolean c, String s) { n++; if (!c) bad++; System.out.println((c ? "PASS " : "FAIL ") + s); }

    /** One phone, table and hand. */
    static final class Table {
        final Random r;
        final double shake, rock, yaw, skew, tiltX, tiltY;
        double t, x, y, a, rx, ry;                                    // world place (m), heading, rocking angles
        Table(int seed, double shake, double rock, double yaw, double skew) {
            r = new Random(seed);
            this.shake = shake; this.rock = rock; this.yaw = yaw; this.skew = skew;
            tiltX = r.nextGaussian() * 0.01; tiltY = r.nextGaussian() * 0.01;
        }
        interface Sink { void add(double ax, double ay, double az, double wx, double wy, double wz, double dt); }

        /** Push by (px, py) mm in T seconds as the hand sees it, then rest for some time. T = 0: only rest. */
        void push(Sink out, double px, double py, double T, double rest) {
            double c = Math.cos(skew), s = Math.sin(skew), dt = 0.005, x0 = px * c - py * s, y0 = px * s + py * c, a0 = a;
            double bend = yaw * (px / 100), orx = rx, ory = ry;
            for (double u = 0; u < T + rest; u += dt) {
                double q = T > 0 ? u / T : 2, acc = q < 1 ? (60 * q - 180 * q * q + 120 * q * q * q) / (T * T) / 1000 : 0, spd = q < 1 ? 30 * q * q * (1 - q) * (1 - q) / T : 0;
                double na = q < 1 ? a0 + bend * q * q * q * (10 - 15 * q + 6 * q * q) : a, w = (na - a) / dt;
                a = na;
                double wax = x0 * acc, way = y0 * acc, ax = wax * Math.cos(a) + way * Math.sin(a), ay = -wax * Math.sin(a) + way * Math.cos(a);
                double nry = -rock * Math.tanh(ax / 2), nrx = rock * Math.tanh(ay / 2), k = 1 - Math.exp(-dt / 0.02);
                nrx = rx + k * (nrx - rx); nry = ry + k * (nry - ry);
                double wx = (nrx - rx) / dt, wy = (nry - ry) / dt;
                rx = nrx; ry = nry;
                double z = q < 1 ? shake * Math.min(1, spd * Math.hypot(px, py) / 60) : 0;
                out.add(ax + 9.81 * (tiltX - ry) + r.nextGaussian() * (0.012 + z), ay + 9.81 * (tiltY + rx) + r.nextGaussian() * (0.012 + z), 9.81 + r.nextGaussian() * (0.015 + 2 * z),
                    wx + r.nextGaussian() * (0.002 + z * 0.05), wy + r.nextGaussian() * (0.002 + z * 0.05), w + r.nextGaussian() * 0.002, dt);
            }
        }
    }

    static double[] desk(Desk.Fit f, Table t, double px, double py, double T) {
        double[] s = new double[2];
        Desk[] d = {new Desk(f)};
        Table.Sink k = (a, b, c, e, g, h, dt) -> { d[0].add(a, b, c, e, g, h, dt); s[0] += d[0].dx; s[1] -= d[0].dy; };
        t.push(k, 0, 0, 0, 0.6);
        s[0] = s[1] = 0;
        t.push(k, px, py, T, 0.5);
        return s;
    }

    static double[] score(Desk.Fit f, double shake, double rock, double yaw, double skew) {
        double[][] p = {{80, 0, .35}, {-80, 0, .35}, {0, 60, .3}, {50, 40, .3}, {-25, 0, .22}, {12, -8, .18}, {120, 30, .5}};
        double e = 0, w = 0;
        int c = 0;
        for (int i = 0; i < 12; i++) for (double[] q : p) {
            double[] s = desk(f, new Table(100 + i, shake, rock, yaw, skew), q[0], q[1], q[2]);
            double x = Math.hypot(s[0] - q[0], s[1] - q[1]) / Math.hypot(q[0], q[1]);
            e += x; w = Math.max(w, x); c++;
        }
        return new double[] {100 * e / c, 100 * w};
    }

    static double[] hold(int style, double aim, double steady) {
        Random r = new Random(3);
        Motion m = new Motion(style, steady);
        double px = 0, py = 0, path = 0;
        for (int i = 0; i < 4000; i++) {
            double t = i * .005, w = 2 * Math.PI * 9, am = Math.toRadians(.12) * (1 + .4 * Math.sin(t * 2.1));
            double lean = style == Motion.TILT && i > 40 ? Math.toRadians(aim) : 0, ang = am * Math.sin(w * t);
            m.gyro(am * w * Math.cos(w * t) + r.nextGaussian() * .003, am * w * Math.cos(w * t * 1.13 + 1) + r.nextGaussian() * .003, (style == Motion.TILT ? 0 : -Math.toRadians(aim)) + r.nextGaussian() * .003,
                -9.81 * Math.sin(lean + ang) + r.nextGaussian() * .03, 9.81 * Math.sin(ang * .8) + r.nextGaussian() * .03, 9.81 * Math.cos(lean + ang), .005);
            if (i > 400) { px += m.dx; py += m.dy; path += Math.hypot(m.dx, m.dy); }
        }
        return new double[] {Math.hypot(px, py), path};
    }

    public static void main(String[] a) {
        String[] name = {"", "Point", "Hand", "Tilt"};
        for (int s = 1; s <= 3; s++) {
            double[] h = hold(s, 0, 0.5);
            if (s != 1) ok(h[1] < 3, String.format("%s: trembling hand holding still for 18 s, pointer travels %.2f degrees", name[s], h[1]));
            h = hold(s, 12, 0.5);
            ok(h[0] > 40 && h[1] / h[0] < 1.12, String.format("%s: slow steady movement with tremor, only %.1f %% extra wandering", name[s], 100 * (h[1] / h[0] - 1)));
        }
        for (int s = 1; s <= 2; s++) {                       // how late is a quick flick?
            Motion m = new Motion(s, 0.5);
            double want = 0, got = 0, late = 0, tot = 0;
            for (int i = 0; i < 400; i++) {
                double q = (i - 100) / 50.0, v = q > 0 && q < 1 ? 160 * Math.sin(Math.PI * q) : 0;
                m.gyro(0, 0, -Math.toRadians(v), 0, 0, 9.81, 0.005);
                want += v * .005; got += m.dx;
                if (q > 0) late += (want * (s == 2 ? 1 : 1) - got) * .005;
                tot = want;
            }
            ok(got > 0.85 * tot, String.format("%s: quick 25-degree flick gives %.0f degrees%s", name[s], got, s == 1 ? String.format(", about %.0f ms behind the hand", 1000 * late / tot) : ""));
        }
        double[][] tables = {{0.10, 0.002, 0.05, 0}, {0.25, 0.006, 0.12, 0.15}, {0.5, 0.010, 0.15, -0.25}};
        for (int s = 1; s <= 2; s++) for (double deg : new double[] {1, 2, 5, 10}) {       // delay in ordinary aiming, the thing v4 got wrong
            Motion m = new Motion(s, 0.5);
            double got = 0, half = 9;
            double[] all = new double[300];
            for (int i = 0; i < 300; i++) {
                double q = (i - 100) / 100.0, v = q > 0 && q < 1 ? deg / 0.5 * 30 * q * q * (1 - q) * (1 - q) : 0;
                m.gyro(0, 0, -Math.toRadians(v), 0, 0, 9.81, 0.005);
                all[i] = got += m.dx;
            }
            for (int i = 299; i >= 0; i--) if (all[i] >= got / 2) half = (i - 150) * 5;
            ok(half <= (s == 1 ? 25 : 90), String.format("%s: %.0f degrees in half a second, %.0f ms behind the hand", name[s], deg, half));
        }
        String[] tn = {"smooth desk", "normal desk, phone rocks", "rough desk, phone rocks a lot"};
        for (int i = 0; i < 3; i++) {
            double[] q = tables[i];
            DeskTuner u = new DeskTuner();
            Table t = new Table(7 + i, q[0], q[1], q[2], q[3]);
            int[] st = {0};
            Table.Sink k = (x, y, z, wx, wy, wz, dt) -> u.add(x, y, z, wx, wy, wz, dt);
            u.begin(0);
            t.push(k, 0, 0, 0, 3);
            u.end(0);
            int[] seen = new int[3];
            for (st[0] = 1; st[0] <= 2; st[0]++) {
                u.begin(st[0]);
                t.push(k, 0, 0, 0, 1.2);
                for (int j = 0; j < 6; j++) { double l = (j % 2 == 0 ? 1 : -1) * 77 * (1 + 0.06 * t.r.nextGaussian()), T = 0.38 + 0.05 * t.r.nextGaussian(); t.push(k, st[0] == 1 ? l : 0, st[0] == 2 ? l : 0, T, 0.45); }
                seen[st[0]] = u.count;
                u.end(0);
            }
            ok(seen[1] == 6 && seen[2] == 6, "Desk, " + tn[i] + ": live count shows " + seen[1] + " and " + seen[2] + " of 6 pushes");
            long t0 = System.currentTimeMillis();
            u.tune();
            t0 = System.currentTimeMillis() - t0;
            double[] b = score(new Desk.Fit(), q[0], q[1], q[2], q[3]), c = u.best == null ? new double[] {999, 999} : score(u.best, q[0], q[1], q[2], q[3]);
            ok(c[0] < 20, String.format("Desk, %s: error %.0f %% before and %.0f %% after calibration (worst %.0f %%). %s [%.2f, %d ms]", tn[i], b[0], c[0], c[1], u.verdict(), u.error, t0));
            if (u.best != null) System.out.println("      " + u.best.save());
            double back = 0;
            for (int m = 0; m < 20; m++) {                      // lifted, carried back 100 mm through the air, set down
                Desk l = new Desk(u.best == null ? new Desk.Fit() : u.best);
                double lx = 0, ly = 0;
                for (int n = 0; n < 800; n++) {
                    double s = n * 0.005 - 1, h = (s - 0.12) / 0.4, acc = h > 0 && h < 1 ? -100 * (60 * h - 180 * h * h + 120 * h * h * h) / 0.16 / 1000 : 0;
                    double up = s > 0 && s < 0.12 ? 3 * Math.sin(s / 0.12 * 2 * Math.PI) : s > 0.52 && s < 0.6 ? 5 * Math.sin((s - 0.52) / 0.08 * Math.PI) : 0;
                    boolean air = s > 0 && s < 0.6;
                    double turn = air ? 0.25 : 0.003;
                    l.add(acc + t.r.nextGaussian() * (air ? 0.15 : 0.012), t.r.nextGaussian() * 0.012, 9.81 + up + t.r.nextGaussian() * 0.02, t.r.nextGaussian() * turn, t.r.nextGaussian() * turn, 0, 0.005);
                    lx += l.dx; ly += l.dy;
                }
                back += Math.hypot(lx, ly) / 20;
            }
            ok(back < 8, String.format("Desk, %s: lifted and put back 100 mm away, pointer moves %.1f mm", tn[i], back));
            Desk d = new Desk(u.best == null ? new Desk.Fit() : u.best);
            double[] rest = {0};
            new Table(50, q[0], q[1], q[2], q[3]).push((x, y, z, wx, wy, wz, dt) -> { d.add(x, y, z, wx, wy, wz, dt); rest[0] += Math.hypot(d.dx, d.dy); }, 0, 0, 0, 60);
            ok(rest[0] == 0, "Desk, " + tn[i] + ": at rest for a minute, pointer does not move");
        }
        DeskTuner u = new DeskTuner();
        Random r = new Random(5);
        for (int s = 0; s < 3; s++) { u.begin(s); for (int i = 0; i < 1500; i++) u.add(r.nextGaussian() * (s == 0 ? .01 : .6), r.nextGaussian() * (s == 0 ? .01 : .6), 9.81, 0, 0, 0, .005); u.end(0); }
        u.tune();
        ok(u.best == null, "calibration without real pushes is refused, old settings stay");
        ok(Desk.Fit.load("1 2 x").start == new Desk.Fit().start && Desk.Fit.load(new Desk.Fit().save()).cut == new Desk.Fit().cut, "saved calibration survives, damaged one is ignored");
        for (int hz : new int[] {50, 100, 400}) for (int st = 1; st <= 2; st++) {          // other phones deliver at another pace
            Motion m = new Motion(st, 0.5);
            double got = 0, dt = 1.0 / hz;
            for (int i = 0; i < 2 * hz; i++) { double q = (i * dt - 0.5) / 0.5, v = q > 0 && q < 1 ? 10 / 0.5 * 30 * q * q * (1 - q) * (1 - q) : 0; m.gyro(0, 0, -Math.toRadians(v), 0, 0, 9.81, dt); got += m.dx; }
            ok(Math.abs(got - 10) < 1.5, String.format("%s: sensor at %d per second, 10 degrees give %.1f", name[st], hz, got));
        }
        Motion simple = new Motion(Motion.TILT, 0.5);
        double lx = 0, restMove = 0;
        float gz = 9.81f, gx = 0;
        Random rs = new Random(8);
        for (int i = 0; i < 800; i++) {
            double lean = i > 400 ? Math.toRadians(12) : 0;
            gx += 0.06f * (-9.81 * Math.sin(lean) + rs.nextGaussian() * 0.15 - gx);
            gz += 0.06f * (9.81 * Math.cos(lean) + rs.nextGaussian() * 0.15 - gz);
            simple.gyro(0, 0, 0, gx, 0, gz, 0.005);
            if (i < 400) restMove += Math.abs(simple.dx); else lx += simple.dx;
        }
        ok(restMove == 0 && lx > 5, String.format("Tilt without gyroscope: still at rest, moves %.0f degrees when leaned", lx));
        // finger buttons, written as time:action, d = touch, u = lift, s = slide, c = cancel; the result carries the time of each change
        String[][] g = {{"0", "tap", "0d 80u", "L+0 L-80"}, {"0", "hold", "0d 900u", "L+0 L-900"}, {"0", "double tap", "0d 80u 200d 270u", "L+0 L-80 R+200 R-270"},
            {"0", "tap, pause, tap", "0d 80u 500d 580u", "L+0 L-80 L+500 L-580"}, {"0", "drag, then touch again", "0d 600u 700d 900u", "L+0 L-600 L+700 L-900"},
            {"0", "three taps", "0d 60u 160d 220u 330d 390u", "L+0 L-60 R+160 R-220 L+330 L-390"}, {"0", "interrupted hold", "0d 400c", "L+0 L-400"},
            {"90", "Desk tap", "0d 50u", "L+50 L-50"}, {"90", "Desk hold", "0d 900u", "L+90 L-900"}, {"90", "Desk slide", "0d 60s 900u", ""}, {"90", "Desk double tap", "0d 50u 180d 230u", "L+50 L-50 R+230 R-230"}};
        for (String[] c : g) {
            StringBuilder o = new StringBuilder();
            long[] now = {0};
            Taps q = new Taps((b, d) -> o.append(b == 0 ? "L" : "R").append(d ? "+" : "-").append(now[0]).append(" "));
            q.wait = Integer.parseInt(c[0]);
            Map<Long, Character> ev = new HashMap<>();
            for (String e : c[2].split(" ")) ev.put(Long.parseLong(e.substring(0, e.length() - 1)), e.charAt(e.length() - 1));
            for (long t = 0; t < 1500; t++) {
                now[0] = t;
                Character e = ev.get(t);
                if (e != null) { if (e == 'd') q.down(t); else if (e == 'u') q.up(t); else if (e == 's') q.slide(); else q.cancel(); }
                else if (q.next() >= 0 && t >= q.next()) q.tick(t);
            }
            ok(o.toString().trim().equals(c[3]) && !q.pressed, "finger: " + c[1] + " gives " + (o.length() == 0 ? "movement only" : o.toString().trim()));
        }
        StringBuilder two = new StringBuilder();
        Taps dbl = new Taps((b, d) -> two.append(b == 0 ? "L" : "R").append(d ? "+ " : "- "));
        dbl.right = false;
        dbl.down(0); dbl.up(80); dbl.down(200); dbl.up(270);
        ok(two.toString().equals("L+ L- L+ L- "), "finger: with the option off, two taps are a double-click");
        // pressing while moving, and a nudge from the finger
        ClickHold h = new ClickHold();
        double limit = 0.25 * 30, sum = 0, worst = 0, want = 0;
        for (int i = 0; i < 200; i++) {
            if (i == 50) h.arm(i * 5);
            want += 10 * 0.005 * 30;                    // aiming at 10 degrees per second
            if (h.add(10 * 0.005 * 30, 0, limit, i * 5)) sum += h.x;
            worst = Math.max(worst, (want - sum) / (10 * 30) * 1000);
        }
        ok(worst <= 30 && Math.abs(want - sum) < 1e-6, String.format("pressing while the phone moves: pointer at most %.0f ms behind, no movement lost", worst));
        h = new ClickHold();
        h.arm(0);
        int leaks = 0;
        for (int i = 0; i < 20; i++) if (h.add(2.4 * Math.cos(i * 0.8), 2.4 * Math.sin(i * 0.8), limit, i * 5)) leaks++;
        ok(leaks == 0, "a nudge of 0.2 degrees from a tap does not move the pointer off its target");
        Outbox box = new Outbox();
        for (int i = 0; i < 200; i++) box.move(1.2 * Math.sin(i * 0.3), 0);
        boolean shaking = box.travelling();
        for (int i = 0; i < 20; i++) box.move(2, 1);
        ok(!shaking && box.travelling(), "live screen waits while the pointer travels, not while it only trembles");
        System.out.println(bad == 0 ? "All " + n + " checks passed." : bad + " of " + n + " FAILED");
        System.exit(bad);
    }
}
