package local.phonepen.bluetooth;

import java.util.*;

/** Reads the descriptor the way a laptop does and checks that every report fits it. */
public final class ReportsTest {
    static int n;
    static void ok(boolean c, String s) { n++; System.out.println((c ? "PASS " : "FAIL ") + s); if (!c) System.exit(1); }
    static int s16(byte[] b, int i) { return (short) (b[i] & 255 | b[i + 1] << 8); }

    public static void main(String[] a) {
        descriptor("full", Reports.descriptor(), 4, false);
        descriptor("simple", Simple.descriptor(), 3, true);
        body();
    }

    static void descriptor(String what, byte[] d, int devices, boolean simple) {
        Map<Integer, Integer> bits = new TreeMap<>();
        int id = 0, size = 0, count = 0, depth = 0, apps = 0, lights = 0;
        for (int i = 0; i < d.length; ) {
            int h = d[i] & 255, len = (h & 3) == 3 ? 4 : h & 3, v = 0;
            for (int k = 0; k < len; k++) v |= (d[i + 1 + k] & 255) << 8 * k;
            switch (h & 0xFC) {
                case 0x84: id = v; break;
                case 0x74: size = v; break;
                case 0x94: count = v; break;
                case 0x80: bits.merge(id, size * count, Integer::sum); break;
                case 0xA0: depth++; if (v == 1) apps++; break;
                case 0xC0: depth--; break;
                case 0x90: lights += size * count; break;
            }
            i += 1 + len;
        }
        ok(depth == 0 && apps == devices && lights % 8 == 0, what + " descriptor: " + devices + " devices, all sections closed");
        for (int r = 1; r <= devices; r++) ok(bits.get(r) == (simple ? Simple.size(r) : Reports.size(r)) * 8, what + " descriptor matches report " + r + " (" + bits.get(r) / 8 + " bytes)");
    }

    static void body() {
        ok(Reports.mouse(0, 0, 0, 0, 0).length == 7 && Reports.key(0, 0).length == 2 && Reports.pen(0, 0, 0, false, false, false, false, 0, 0).length == 9, "report lengths");
        byte[] p = Reports.pen(1, 0.5f, 1, true, true, false, true, -30, 45);
        ok(p[0] == 19 && s16(p, 1) == 32767 && s16(p, 3) == 16384 && s16(p, 5) == 4095 && p[7] == -30 && p[8] == 45, "pen values");
        ok(Reports.pen(0, 0, 0.5f, true, false, true, true, 0, 0)[0] == 28, "eraser: turned over + eraser, no tip");
        ok(s16(Reports.pen(0, 0, 0, true, false, false, true, 0, 0), 5) == 1, "a touching pen always has some pressure");

        Outbox o = new Outbox();
        int x = 0;
        for (int i = 0; i < 1000; i++) o.move(0.25, -0.5);
        Outbox.Item it = o.next();
        ok(s16(it.data, 1) == 250 && s16(it.data, 3) == -500 && o.next() == null, "slow link: 1000 small moves become one exact move");
        o.move(10, 0); o.button(0, true); o.move(5, 0); o.button(0, false);
        StringBuilder sb = new StringBuilder();
        while ((it = o.next()) != null) sb.append(it.data[0]).append(':').append(s16(it.data, 1)).append(' ');
        ok(sb.toString().equals("0:10 1:0 1:5 0:0 "), "order kept: move, press, drag, release");
        byte[] q = Reports.pen(0, 0, 1, true, false, false, true, 0, 0);
        o.pen(q, true);
        for (int i = 0; i < 500; i++) o.pen(Reports.pen(i / 500f, 0, 1, true, false, false, true, 0, 0), false);
        o.pen(Reports.pen(1, 0, 0, false, false, false, true, 0, 0), true);
        List<byte[]> l = new ArrayList<>();
        while ((it = o.next()) != null) l.add(it.data);
        ok(l.size() == 3 && l.get(0)[0] == 17 && l.get(l.size() - 1)[0] == 16 && s16(l.get(l.size() - 2), 1) > 32600, "slow link: strokes keep start, newest point and end (" + l.size() + " reports)");
        o.move(99, 99); o.button(1, true); o.release();
        boolean clean = true;
        while ((it = o.next()) != null) for (byte b : it.data) clean &= b == 0;
        ok(clean, "release lets go of everything");
        o.move(3, 4);
        it = o.next();
        o.putBack(it);
        o.move(1, 1);
        it = o.next();
        ok(s16(it.data, 1) == 4 && s16(it.data, 3) == 5 && !o.hasWork(), "a refused movement is added to the next one, not lost");
        o.button(3, true); it = o.next(); o.putBack(it); o.button(3, false);
        ok(o.next().data[0] == 8 && o.next().data[0] == 0, "a refused press still comes before its release (Back button)");

        // motion: turn the phone by exact amounts in different grips
        double[][] grips = {{0, 0, 9.81}, {0, 9.81, 0}, {6.9, 0, 6.9}, {0, 6.9, 6.9}};
        for (double[] g : grips) {
            double k = Math.sqrt(g[0] * g[0] + g[1] * g[1] + g[2] * g[2]), x1 = 0, y1 = 0;
            Motion m = new Motion(Motion.POINT, 0.5);
            double w = -Math.toRadians(40);                     // clockwise seen from above = to the right
            for (int i = 0; i < 200; i++) { m.gyro(w * g[0] / k, w * g[1] / k, w * g[2] / k, g[0], g[1], g[2], 0.005); x1 += m.dx; y1 += m.dy; }
            ok(x1 > 37 && x1 <= 40.01 && Math.abs(y1) < 0.01, String.format("motion: 40 degrees right, grip %.0f,%.0f,%.0f gives %.1f right, %.2f down", g[0], g[1], g[2], x1, y1));
        }
        Motion m = new Motion(Motion.POINT, 0.5);
        double up = 0;
        for (int i = 0; i < 200; i++) { m.gyro(Math.toRadians(20), 0, 0, 0, 0, 9.81, 0.005); up += m.dy; }
        ok(up < -18, "Point: raising the front moves the pointer up");
        Random rnd = new Random(1);
        // even steps on screen from bursty finger data
        o.clear();
        o.glide = 0.5;
        double sum = 0, rough = 0, roughRaw = 0, prev = 0;
        for (int i = 0; i < 200; i++) {
            double in = i % 2 == 0 ? 16 : 0;
            o.move(in, 0);
            it = o.next();
            double x9 = it == null ? 0 : s16(it.data, 1);
            sum += x9;
            if (i > 20) { rough += Math.abs(x9 - prev); roughRaw += 16; }
            prev = x9;
        }
        while ((it = o.next()) != null) sum += s16(it.data, 1);
        ok(sum == 1600 && rough < 0.45 * roughRaw, String.format("mouse: shaking between steps cut to %.0f %%, no movement lost", 100 * rough / roughRaw));
        o.move(50, 0); o.button(0, true);
        ok(s16(o.next().data, 1) == 50 && o.next().data[0] == 1, "mouse: a click lands exactly where the finger stopped");
        o.clear(); o.glide = 0; o.rich = true;
        for (int i = 1; i <= 4; i++) o.pen(Reports.pen(i / 10f, 0, 1, true, false, false, true, 0, 0), false);
        ok(Math.round(s16(o.next().data, 1) / 3276.7) == 2 && Math.round(s16(o.next().data, 1) / 3276.7) == 4 && o.next() == null, "pen: a free link gets two evenly spaced points per beat");

        // smoothing: noise on a slow line shrinks, a fast stroke is not delayed
        Smooth f = new Smooth(7, 0.05);
        double before = 0, after = 0;
        for (int i = 0; i < 960; i++) { double e = rnd.nextGaussian() * 0.15; f.add(i * 0.02, e, 1 / 480.0); if (i > 100) { before += e * e; after += f.y * f.y; } }
        ok(after < before / 2.5, String.format("pen: wobble in slow writing cut to %.0f %%", 100 * Math.sqrt(after / before)));
        f = new Smooth(7, 0.05);
        for (int i = 0; i < 100; i++) f.add(i * 1200 / 480.0, 0, 1 / 480.0);
        double lag = (99 * 1200 / 480.0 - f.x) / 1200 * 1000;
        ok(lag < 4, String.format("pen: fast stroke delayed by only %.1f ms", lag));
        // precision and simple devices
        o = new Outbox();
        o.scale = 0.3;
        for (int i = 0; i < 100; i++) o.move(1, -1);
        it = o.next();
        ok(Math.abs(s16(it.data, 1) - 30) <= 1 && Math.abs(s16(it.data, 3) + 30) <= 1, "precision: 100 steps become 30");
        o = new Outbox();
        o.step = 127;
        o.move(1000, -600);
        int sx = 0, sy = 0, parts = 0;
        while ((it = o.next()) != null) { byte[] b = Simple.data(it.id, it.data); sx += b[1]; sy += b[2]; parts++; }
        ok(sx == 1000 && sy == -600 && parts == 8, "simple device: a long movement arrives complete in " + parts + " steps");
        o.move(500, 0); o.button(0, true); o.move(0, 300); o.button(0, false);
        sb = new StringBuilder();
        sx = 0;
        while ((it = o.next()) != null) { byte[] b = Simple.data(it.id, it.data); if (b[1] == 0 && b[2] == 0) sb.append(sx).append(b[0] == 1 ? "+" : "-"); sx += b[1] + b[2]; }
        ok(sb.toString().equals("500+800-"), "simple device: press and release stay in their place");
        ok(Simple.data(Reports.KEYS, Reports.key(2, 4)).length == 8 && Simple.data(Reports.KEYS, Reports.key(2, 4))[2] == 4 && Simple.id(Reports.PEN) == 0, "simple device: standard keyboard report, no pen");
        // typing: known places on real keyboards
        String[][] known = {{"English (US)", "aZ@?", "0:4 2:29 2:31 2:56 "}, {"Italian", "\u00e8@\u20ac/", "0:47 64:51 64:34 2:36 "}, {"German", "zy@\u00df", "0:28 0:29 64:20 0:45 "},
            {"French", "aq1\u00e9", "0:20 0:4 2:30 0:31 "}, {"English (UK)", "\u00a3\"@#", "2:32 2:31 2:52 0:49 "}, {"Spanish", "\u00f1\u00e1", "0:51 0:52 0:4 "}, {"French", "\u00ea\u00e0", "0:47 0:8 0:39 "}, {"German", "^", "0:53 0:44 "}};
        for (String[] k : known) {
            Typist t = new Typist(Arrays.asList(Layouts.NAMES).indexOf(k[0]));
            StringBuilder r = new StringBuilder();
            for (char c : k[1].toCharArray()) t.type(c, (mod, key) -> r.append(mod).append(':').append(key).append(' '));
            ok(r.toString().equals(k[2]), "typing " + k[0] + ": " + k[1] + " uses " + r);
        }
        for (int q1 = 0; q1 < Layouts.NAMES.length; q1++) {
            Typist t = new Typist(q1);
            StringBuilder miss = new StringBuilder();
            boolean own = Layouts.NAMES[q1].startsWith("Persian");
            for (char c = own ? '\u0627' : ' '; c < (own ? '\u0629' : 127); c++) if (!t.can(c)) miss.append(c);
            if (miss.length() > 0 || q1 == 0) System.out.println("     " + Layouts.NAMES[q1] + (miss.length() == 0 ? ": complete" : " has no key for " + miss));
        }
        // corrections: whatever happens in the input line, the other side ends up with the same text
        Typist t = new Typist(0);
        StringBuilder far = new StringBuilder();
        String rev = "";
        Map<String, Character> back = new HashMap<>();
        for (char c = 32; c < 127; c++) { char cc = c; new Typist(0).type(c, (mod, key) -> back.put(mod + ":" + key, cc)); }
        Typist.Keys screen = (mod, key) -> { if (key == Typist.BACK) far.setLength(far.length() - 1); else far.append(back.get(mod + ":" + key)); };
        boolean same = true;
        for (String now : new String[] {"h", "he", "helo", "hello", "hello wrold", "hello world", "Hello world", "Hello", "", "caf\u00e9 ok", "\u201cHi\u201d \u2013 it\u2019s"}) {
            char no = t.update(now, screen);
            rev = now.replace("\u00e9", "").replace('\u201c', '"').replace('\u201d', '"').replace('\u2013', '-').replace('\u2019', '\'');
            same &= far.toString().equals(rev) && (no != 0) == now.contains("\u00e9");
        }
        ok(same, "typing with corrections: both sides always show the same text");
        StringBuilder z = new StringBuilder();
        for (String k : new String[] {"English (US)", "German", "French", "Persian (standard)"}) new Typist(Arrays.asList(Layouts.NAMES).indexOf(k)).combo(1, 'z', (mod, key) -> z.append(mod).append(':').append(key).append(' '));
        ok(z.toString().equals("1:29 1:28 1:26 1:29 "), "Undo finds Z on US, German, French and Persian keyboards");
        System.out.println("All " + n + " checks passed.");
    }
}
