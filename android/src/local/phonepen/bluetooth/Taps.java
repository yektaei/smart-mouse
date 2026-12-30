package local.phonepen.bluetooth;

/**
 * One finger as mouse buttons, without waiting: the left button goes down with the finger and up with it.
 * A second touch right after a short tap is the right button. Plain Java, so it can be tested.
 */
final class Taps {
    interface Keys { void button(int n, boolean down); }
    static final int SHORT = 220, GAP = 230;            // ms: longest tap, longest pause before the second tap
    private final Keys keys;
    private boolean touching;
    private long at, ended = Long.MIN_VALUE / 2;        // ended: when a short left tap ended
    private int n;                                      // 0 left, 1 right
    boolean pressed;
    boolean right = true;                               // the second tap is the right button; otherwise two taps are a double-click
    int wait;                                           // ms before the press, only where the finger may also slide (Desk)

    Taps(Keys k) { keys = k; }

    private void press() { pressed = true; keys.button(n, true); }

    void down(long t) {
        n = right && t - ended < GAP ? 1 : 0;
        ended = Long.MIN_VALUE / 2;
        touching = true;
        at = t;
        if (wait == 0) press();
    }

    void up(long t) {
        if (!touching) return;
        touching = false;
        if (!pressed) press();
        pressed = false;
        keys.button(n, false);
        if (n == 0 && t - at < SHORT) ended = t;
    }

    void tick(long t) { if (touching && !pressed && t - at >= wait) press(); }

    /** The finger slides before the press: this touch is movement, not a button. */
    void slide() { if (!pressed) touching = false; }

    void cancel() { if (pressed) keys.button(n, false); pressed = touching = false; ended = Long.MIN_VALUE / 2; }

    long next() { return touching && !pressed ? at + wait : -1; }
}
