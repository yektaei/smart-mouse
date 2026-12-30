package local.phonepen.bluetooth;

import java.util.*;

/** Prints reference results as JSON. The iPhone version is tested against them, so both apps feel the same. */
public final class Golden {
    public static void main(String[] a) {
        StringBuilder b = new StringBuilder("{\"motion\":{");
        for (int s = 1; s <= 3; s++) {
            Motion m = new Motion(s, 0.5);
            double x = 0, y = 0;
            b.append(s > 1 ? "," : "").append('"').append(s).append("\":[");
            for (int i = 0; i < 600; i++) {
                double t = i * 0.01, p = 0.5 + 0.2 * Math.sin(t), r = 0.3 * Math.sin(1.3 * t);
                m.gyro(0.6 * Math.sin(2.1 * t) + 0.05 * Math.sin(50 * t), 0.4 * Math.cos(1.7 * t), 0.5 * Math.sin(1.1 * t),
                    -9.81 * Math.sin(r), 9.81 * Math.cos(r) * Math.sin(p), 9.81 * Math.cos(r) * Math.cos(p), 0.01);
                x += m.dx; y += m.dy;
                if (i % 60 == 59) b.append(i > 60 ? "," : "").append(x).append(',').append(y);
            }
            b.append(']');
        }
        b.append("},\"typing\":[");
        for (int n = 0; n < Layouts.MAPS.length; n++) {
            Typist t = new Typist(n);
            List<Integer> k = new ArrayList<>();
            Typist.Keys keys = (mods, key) -> { k.add(mods); k.add(key); };
            for (String w : new String[] {"Hello", "Hallo, World! 12", "Hallo \u20ac @ # { } \\ \u00f1 \u00e8 \u00dc \u2019x\u201d", "\u0633\u0644\u0627\u0645"}) t.update(w, keys);
            t.combo(1, 'z', keys);
            b.append(n > 0 ? "," : "").append(k.toString().replace(" ", ""));
        }
        System.out.println(b.append("]}"));
    }
}
