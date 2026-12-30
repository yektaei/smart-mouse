package local.phonepen.bluetooth;

/** Turns text into key strokes for the keyboard layout of the other device. Plain Java, so it can be tested. */
final class Typist {
    static final int ENTER = 0x28, BACK = 0x2A, TAB = 0x2B;
    interface Keys { void key(int mods, int key); }
    private String map;
    private String sent = "";                       // what stands on the other device from this input line

    Typist(int layout) { layout(layout); }

    void layout(int n) { map = Layouts.MAPS[n >= 0 && n < Layouts.MAPS.length ? n : 0]; sent = ""; }

    private int find(char c) {
        for (int i = 0; i < map.length(); i += 5) if (map.charAt(i) == c) return i;
        return -1;
    }

    private static char plain(char c) {
        return c == '\u2019' || c == '\u2018' ? '\'' : c == '\u201c' || c == '\u201d' ? '"' : c == '\u2013' || c == '\u2014' ? '-' : c == '\u00a0' || c == '\u202f' ? ' ' : c;
    }

    boolean can(char c) { return c == '\n' || c == '\t' || find(c) >= 0 || find(plain(c)) >= 0; }

    void type(char c, Keys k) {
        if (c == '\n') { k.key(0, ENTER); return; }
        if (c == '\t') { k.key(0, TAB); return; }
        int i = find(c);
        if (i < 0) i = find(plain(c));
        if (i < 0) return;
        k.key(map.charAt(i + 2), map.charAt(i + 1));
        if (map.charAt(i + 3) != 0) k.key(map.charAt(i + 4), map.charAt(i + 3));
    }

    /** Ctrl+Z and the like, wherever Z sits on that keyboard. Layouts without Latin letters keep the US places. */
    void combo(int mods, char letter, Keys k) {
        int i = find(letter);
        if (i >= 0 && map.charAt(i + 3) == 0) k.key(mods | map.charAt(i + 2), map.charAt(i + 1));
        else if (letter >= 'a' && letter <= 'z') k.key(mods, letter - 93);
    }

    /** The input line changed, by typing, swiping or correction: rub out what differs and type the rest. Returns a character that has no key, or 0. */
    char update(String now, Keys k) {
        StringBuilder b = new StringBuilder();
        char missing = 0;
        for (char c : now.toCharArray()) if (can(c)) b.append(c); else missing = c;
        String want = b.toString();
        int same = 0;
        while (same < want.length() && same < sent.length() && want.charAt(same) == sent.charAt(same)) same++;
        for (int i = sent.length(); i > same; i--) k.key(0, BACK);
        for (int i = same; i < want.length(); i++) type(want.charAt(i), k);
        sent = want;
        return missing;
    }

    /** The place of typing moved: start a new line of input. */
    void fresh() { sent = ""; }
}
