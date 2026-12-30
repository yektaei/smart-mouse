package local.phonepen.bluetooth;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;

@SuppressLint({"MissingPermission", "SetTextI18n", "ClickableViewAccessibility"})
public final class MainActivity extends Activity implements HidLink.Listener {
    private static final int BG = 0xFF14181D, PANEL = 0xFF1E242B, LINE = 0xFF343D48, TEXT = 0xFFEEF2F6, SOFT = 0xFFA3AFBD, ACC = 0xFF7DB4FF;
    private static final float[] SHAPES = {16 / 9f, 16 / 10f, 3 / 2f, 4 / 3f, 0};
    private static final String[] SHAPE_NAMES = {"16:9 (most laptops)", "16:10", "3:2", "4:3", "Use the whole phone screen"};
    private HidLink link;
    private AimSensor aim;
    private BoardView board;
    private TouchPad pad;
    private WheelView wheel;
    private ScreenLink screen;
    private SharedPreferences prefs;
    private LinearLayout root, door, work, clicks, list, pane;
    private FrameLayout stage, padBox;
    private TextView status, hint, padHint;
    private Button leftKey, rightKey, twice, precise, keyboard, shortcuts, dim, layout;
    private LinearLayout barA, barB, big, small, typeRow;
    private HorizontalScrollView scrollA, scrollB, keyRow;
    private CheckBox plain;
    private EditText field;
    private Typist typist;
    private boolean clearing, allDevices, preciseOn;
    private Button right, eraser, pause, dpi, visible, area, view, turnBtn, tune;
    private final Button[] styles = new Button[4];
    private static final String[] STYLES = {"Desk", "Point", "Hand", "Tilt"};
    private static final String[] TURNS = {"Auto-rotate", "Vertical", "Horizontal"};
    private static final int WHOLE = 0, WINDOW = 1, OWN = 2;
    private int style;
    private final Button[] tabs = new Button[3];
    private final List<View> penTools = new ArrayList<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private static final int PEN = 0, MOUSE = 1, MOTION = 2;
    private static final int[] DPI = {400, 800, 1200, 1600, 2400, 3200};
    private int mode, dpiStep;
    private boolean asked, started, pausedByTap;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        link = new HidLink(this, this);
        aim = new AimSensor(this, link.out);
        style = prefs.getInt("style", Motion.POINT);
        screen = new ScreenLink(link, this::laptopChanged, () -> { if (mode == PEN) board.invalidate(); else pad.invalidate(); if (screen.showing()) padHint.setVisibility(View.GONE); });
        if (!prefs.contains("layout")) prefs.edit().putInt("layout", likelyLayout()).apply();
        typist = new Typist(prefs.getInt("layout", 0));
        fastestScreen();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = column();
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets s = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(s.left, s.top, s.right, s.bottom);
            } else v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(), in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in;
        });
        buildDoor();
        buildWork();
        setContentView(root);
        apply();
        setMode(prefs.getInt("mode", PEN));
        changed();
    }

    // ---- small view helpers -----------------------------------------------------

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }

    private TextView text(String s, float size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private void paint(Button b, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(8));
        g.setColor(on ? ACC : PANEL);
        g.setStroke(dp(1), on ? ACC : LINE);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x557DB4FF), g, null));
        b.setTextColor(on ? 0xFF0B1A2E : TEXT);
        b.setSelected(on);
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(48));
        b.setPadding(dp(14), 0, dp(14), 0);
        b.setStateListAnimator(null);
        paint(b, false);
        if (l != null) b.setOnClickListener(l);
        return b;
    }

    private LinearLayout.LayoutParams at(int w, int h, float weight, int margin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.setMargins(dp(margin), dp(margin), dp(margin), dp(margin));
        return p;
    }

    private static final int FULL = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    // ---- connect page ---------------------------------------------------------------

    private void buildDoor() {
        door = column();
        ScrollView s = new ScrollView(this);
        LinearLayout in = column();
        in.setPadding(dp(24), dp(28), dp(24), dp(24));
        s.addView(in);
        door.addView(s, new LinearLayout.LayoutParams(FULL, FULL));
        in.addView(text("Smart-Mouse", 28, TEXT));
        status = text("", 16, ACC);
        status.setPadding(0, dp(6), 0, dp(22));
        in.addView(status);
        list = column();
        in.addView(list);
        in.addView(text("New device", 18, TEXT));
        TextView how = text("1. Press the button below and allow it.\n2. On the laptop, TV, projector or tablet, open its Bluetooth settings and add a device.\n"
            + "3. Pick this phone, and check that both show the same number.\n\n"
            + "If it already knows this phone from before, remove it there first, then add it again while this page is open.\n\n"
            + "If a TV or projector does not find the phone, do it the other way round: open the phone\u2019s Bluetooth settings, pair the TV there, come back here and choose it in the list.", 15, SOFT);
        how.setPadding(0, dp(6), 0, dp(12));
        in.addView(how);
        visible = button("Let a new device find this phone", v -> beVisible());
        in.addView(visible, new LinearLayout.LayoutParams(FULL, WRAP));
        in.addView(button("Open the phone\u2019s Bluetooth settings", v -> {
            try { startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)); } catch (ActivityNotFoundException e) { Toast.makeText(this, "Open Bluetooth in the phone\u2019s settings", Toast.LENGTH_LONG).show(); }
        }), at(FULL, WRAP, 0, 4));
        plain = new CheckBox(this);
        plain.setText("Simple mode for TVs and projectors: mouse and keyboard only, no pen");
        plain.setTextColor(TEXT);
        plain.setMinHeight(dp(48));
        plain.setChecked(link.simple());
        plain.setOnCheckedChangeListener((v, on) -> {
            link.simple(on);
            link.stop();
            ui.postDelayed(() -> { if (started) begin(); }, 600);
            Toast.makeText(this, "A device that was paired before must be removed and paired again after this change.", Toast.LENGTH_LONG).show();
        });
        in.addView(plain);
        root.addView(door, new LinearLayout.LayoutParams(FULL, 0, 1));
    }

    private boolean allowed() {
        return Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            && checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED;
    }

    private void askPermission() { requestPermissions(new String[] {Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE}, 1); }

    private void beVisible() {
        if (!allowed()) { askPermission(); return; }
        if (link.adapter() == null) return;
        startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120), 2);
    }

    @Override protected void onActivityResult(int code, int result, Intent d) {
        if (code == 2 && result != RESULT_CANCELED) { link.allowNew(150); Toast.makeText(this, "Visible for 2 minutes", Toast.LENGTH_LONG).show(); }
    }

    private void begin() {
        if (!allowed()) { if (!asked) { asked = true; askPermission(); } }
        else link.start();
        changed();
    }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) { begin(); }

    private final BroadcastReceiver radio = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            int s = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0);
            if (s == BluetoothAdapter.STATE_ON) begin();
            else if (s == BluetoothAdapter.STATE_TURNING_OFF) { letGo(); link.stop(); }
        }
    };

    // The link follows the page: open on screen = can control, anything else = released and gone.
    @Override protected void onStart() { super.onStart(); started = true; registerReceiver(radio, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)); begin(); }
    @Override protected void onStop() { super.onStop(); started = false; unregisterReceiver(radio); letGo(); screen.stop(); if (allowed()) link.stop(); }
    @Override public void onConfigurationChanged(android.content.res.Configuration c) { super.onConfigurationChanged(c); arrange(); }

    private boolean touching;

    /** Desk mode keeps the finger pad for fine corrections; the other styles use it to lift the mouse. */
    private void motionPad(boolean down) {
        touching = down;
        int f = finger();
        aim.pause(pausedByTap || typing() || (style != Motion.DESK && (f == HOLDS ? down : f == MOVES && !down)));
    }

    private static final int BUTTONS = 0, HOLDS = 1, MOVES = 2;
    private static final String[] FINGER = {"Mouse button: tap, hold, double-tap", "Pause the pointer while touching", "Move only while touching"};
    private int finger() { return prefs.getInt("finger", BUTTONS); }

    // ---- calibration of the desk mouse ----

    private AlertDialog tuning;

    /** The calibration belongs to the way the screen is turned. */
    private String fitKey() { return "fit-" + aim.rotation; }

    private void stopTuning() { aim.tuner = null; AlertDialog d = tuning; tuning = null; if (d != null) d.dismiss(); }

    private void calibrate() {
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Calibrate the desk mouse")
            .setMessage("It takes about 20 seconds and learns your phone, your table and your hand.\n\n"
                + "1. Lay the phone flat where you will use it and take your hand off.\n"
                + "2. Push it right by one phone width, stop, push it back, stop. Three times.\n"
                + "3. The same away from you and back. Three times.\n\n"
                + "Push at your normal mouse speed and stop for half a second each time. Do not lift the phone.")
            .setPositiveButton("Start", (d, w) -> record()).setNegativeButton("Cancel", null);
        if (prefs.contains(fitKey())) b.setNeutralButton("Delete calibration", (d, w) -> { prefs.edit().remove(fitKey()).commit(); apply(); });
        b.show();
    }

    private void record() {
        if (mode != MOTION || style != Motion.DESK || !link.connected()) return;
        stopTuning();
        final DeskTuner t = new DeskTuner();
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        double mm = Math.min(dm.widthPixels / dm.xdpi, dm.heightPixels / dm.ydpi) * 25.4 + 5;       // screen plus its frame
        if (mm > 55 && mm < 260) t.width = mm;
        LinearLayout in = column();
        in.setPadding(dp(24), dp(24), dp(24), dp(12));
        TextView what = text("", 20, TEXT), seen = text("", 17, ACC);
        seen.setPadding(0, dp(12), 0, dp(12));
        in.addView(what);
        in.addView(seen);
        final AlertDialog d = new AlertDialog.Builder(this).setView(in).setCancelable(false)
            .setNegativeButton("Cancel", (x, w) -> stopTuning()).setPositiveButton("Next", null).create();
        d.show();
        tuning = d;
        final int[] step = {DeskTuner.REST};
        final boolean[] skip = {false};
        final Button next = d.getButton(AlertDialog.BUTTON_POSITIVE);
        next.setVisibility(View.INVISIBLE);
        next.setOnClickListener(v -> skip[0] = true);
        t.begin(step[0]);
        aim.tuner = t;
        what.setText("Hands off the phone…");
        ui.post(new Runnable() {
            @Override public void run() {
                if (tuning != d) return;
                boolean rest = step[0] == DeskTuner.REST;
                seen.setText(rest ? "Measuring the table" : Math.min(6, t.count) + " of 6 pushes");
                if (!skip[0] && !(rest ? t.length > 2.8 : t.count >= 6 && t.idle > 0.6)) { ui.postDelayed(this, 60); return; }
                t.end(skip[0] ? 0.5 : 0);
                skip[0] = false;
                if (step[0] < DeskTuner.AWAY) {
                    t.begin(++step[0]);
                    what.setText(step[0] == DeskTuner.SIDE ? "Right one phone width, stop, back, stop.\nThree times." : "Now away from you one phone width, stop, back, stop.\nThree times.");
                    next.setVisibility(View.VISIBLE);
                    ui.postDelayed(this, 60);
                    return;
                }
                next.setVisibility(View.INVISIBLE);
                what.setText("Calculating…");
                seen.setText("");
                new Thread(() -> { t.tune(); ui.post(() -> { if (tuning == d) tuned(t); }); }, "tune").start();
            }
        });
    }

    private void tuned(DeskTuner t) {
        stopTuning();
        if (t.best != null) prefs.edit().putString(fitKey(), t.best.save()).commit();
        apply();
        new AlertDialog.Builder(this).setTitle(t.best != null ? "Calibration saved" : "Not saved").setMessage(t.verdict())
            .setPositiveButton("OK", null).setNeutralButton("Try again", (d, w) -> record()).show();
    }

    /** Speed is remembered for the finger mouse and for each motion style. */
    private String dpiKey() { return mode == MOTION ? "dpi-" + style : "dpi"; }

    private void laptopChanged() {
        if (work == null) return;
        boolean on = prefs.getBoolean("view", false);
        paint(view, on && screen.connected());
        fit();
        if (!screen.showing()) { board.invalidate(); pad.invalidate(); if (mode != PEN) padHint.setVisibility(View.VISIBLE); }
    }

    /** Makes the board stand for the whole laptop screen, the active window, or the area marked by hand. */
    private void fit() {
        int a = prefs.getInt("area", WINDOW);
        float shape = screen.connected() ? screen.aspect : SHAPES[prefs.getInt("shape", 0)];
        android.graphics.RectF r = new android.graphics.RectF(0, 0, 1, 1);
        if (a == WINDOW && screen.connected()) r.set(screen.window);
        else if (a == OWN) r.set(prefs.getFloat("ax", 0), prefs.getFloat("ay", 0), prefs.getFloat("bx", 1), prefs.getFloat("by", 1));
        board.area(r, shape == 0 ? 0 : shape * r.width() / r.height());
    }

    private void chooseArea() {
        String[] names = {"Whole laptop screen", "Active window, follows the laptop", "Mark an area myself"};
        new AlertDialog.Builder(this).setTitle("The board stands for").setSingleChoiceItems(names, prefs.getInt("area", WINDOW), (d, i) -> {
            d.dismiss();
            if (i == WINDOW && !screen.connected()) needProgram();
            if (i != OWN) { prefs.edit().putInt("area", i).apply(); fit(); return; }
            prefs.edit().putInt("area", WHOLE).apply();
            fit();
            hint.setText("Drag from one corner to the other, for example around the white page in Paint.");
            hint.setVisibility(View.VISIBLE);
            board.choose(r -> {
                prefs.edit().putFloat("ax", r.left).putFloat("ay", r.top).putFloat("bx", r.right).putFloat("by", r.bottom).putInt("area", OWN).apply();
                fit();
            });
        }).setNegativeButton("Cancel", null).show();
    }

    private void needProgram() { Toast.makeText(this, "On the laptop, open \u201cStart Screen View\u201d first. It then connects by itself.", Toast.LENGTH_LONG).show(); }

    private void picture() {
        boolean on = prefs.getBoolean("view", false) && link.connected();
        paint(view, prefs.getBoolean("view", false) && screen.connected());
        screen.want(on, mode == PEN ? 960 : 480, mode == PEN ? 90 : 140);
        if (!on) { board.invalidate(); pad.invalidate(); }
    }

    private void letGo() { stopTuning(); openKeyboard(false); setPrecise(false); aim.run(false); board.reset(); pad.reset(); }
    private void motor() { aim.run(started && mode == MOTION && link.connected()); }

    private void fastestScreen() {
        Display d = getWindowManager().getDefaultDisplay();
        Display.Mode now = d.getMode(), best = now;
        for (Display.Mode m : d.getSupportedModes())
            if (m.getPhysicalWidth() == now.getPhysicalWidth() && m.getPhysicalHeight() == now.getPhysicalHeight() && m.getRefreshRate() > best.getRefreshRate()) best = m;
        WindowManager.LayoutParams p = getWindow().getAttributes();
        p.preferredDisplayModeId = best.getModeId();
        getWindow().setAttributes(p);
    }

    /** In Motion mode the volume keys are the mouse buttons, for use with one hand. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (mode == MOTION && link.connected() && (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (e.getRepeatCount() == 0) press(k == KeyEvent.KEYCODE_VOLUME_UP ? 0 : 1, e.getAction() == KeyEvent.ACTION_DOWN);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private void press(int id, boolean down) { aim.click(); link.out.button(id, down); }

    @Override public void changed() {
        if (status == null || work == null) return;
        boolean on = link.connected();
        if (on != (work.getVisibility() == View.VISIBLE)) letGo();
        work.setVisibility(on ? View.VISIBLE : View.GONE);
        door.setVisibility(on ? View.GONE : View.VISIBLE);
        bars(on);
        turn(on);
        motor();
        if (on && (tabs[PEN].getVisibility() == View.VISIBLE) == link.simple()) setMode(mode);
        if (on && !link.simple()) screen.start(); else screen.stop();
        picture();
        list.removeAllViews();
        if (!allowed()) { status.setText("Smart-Mouse needs the Nearby devices permission to use Bluetooth. If Android no longer asks, allow it in the app's settings."); return; }
        if (on) { showHint(); return; }
        String s;
        switch (link.state()) {
            case OFF: s = link.adapter() == null ? "This phone has no Bluetooth." : "Turn on Bluetooth."; break;
            case STARTING: s = "Starting…"; break;
            case UNSUPPORTED: s = "Bluetooth mouse mode did not start. Close other Bluetooth mouse apps, or turn Bluetooth off and on. A few phone makers block this mode; then use the browser version, see the README on the laptop."; break;
            case CONNECTING: s = "Connecting to " + link.hostName() + "…"; break;
            default: s = "Ready. Choose a device.";
        }
        status.setText(s);
        if (link.state() == HidLink.State.READY) {
            List<BluetoothDevice> known = link.devices(allDevices);
            if (!known.isEmpty()) list.addView(text("Paired devices", 18, TEXT));
            for (BluetoothDevice d : known) list.addView(button(HidLink.name(d), v -> link.connect(d)), at(FULL, WRAP, 0, 4));
            if (!allDevices && link.devices(true).size() > known.size()) list.addView(button("Show all paired devices", v -> { allDevices = true; changed(); }), at(FULL, WRAP, 0, 4));
            list.setPadding(0, 0, 0, dp(22));
        }
    }

    private void bars(boolean hide) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if (hide) c.hide(WindowInsets.Type.systemBars()); else c.show(WindowInsets.Type.systemBars());
        } else getWindow().getDecorView().setSystemUiVisibility(hide ? View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION : 0);
    }

    // ---- work page ----------------------------------------------------------------------

    private void buildWork() {
        work = column();
        scrollA = strip();
        scrollB = strip();
        barA = (LinearLayout) scrollA.getChildAt(0);
        barB = (LinearLayout) scrollB.getChildAt(0);
        LinearLayout bar = barA;
        String[] names = {"Pen", "Mouse", "Motion"};
        for (int n = 0; n < 3; n++) {
            final int m = n;
            tabs[n] = button(names[n], v -> setMode(m));
            bar.addView(tabs[n], at(WRAP, WRAP, 0, 3));
        }
        keyboard = button("Keyboard", v -> openKeyboard(typeRow.getVisibility() != View.VISIBLE));
        shortcuts = button("Shortcuts", v -> { prefs.edit().putBoolean("keys", !prefs.getBoolean("keys", false)).apply(); showKeys(); });
        bar.addView(keyboard, at(WRAP, WRAP, 0, 3));
        bar.addView(shortcuts, at(WRAP, WRAP, 0, 3));
        bar = barB;
        for (int n = 0; n < 4; n++) {
            final int s = n;
            styles[n] = button(STYLES[n], v -> { letGo(); style = s; prefs.edit().putInt("style", s).apply(); setMode(MOTION); });
            bar.addView(styles[n], at(WRAP, WRAP, 0, 3));
        }
        tune = button("Calibrate", v -> calibrate());
        bar.addView(tune, at(WRAP, WRAP, 0, 3));
        view = button("Laptop screen", v -> {
            boolean on = !prefs.getBoolean("view", false) || !screen.connected();
            prefs.edit().putBoolean("view", on).apply();
            if (on && !screen.connected()) needProgram();
            picture();
            if (!on) showHint();
        });
        area = button("Area", v -> chooseArea());
        penTools.add(area);
        turnBtn = button("", v -> { prefs.edit().putInt("turn-" + mode, (turnSetting() + 1) % 3).apply(); turn(link.connected()); });
        eraser = button("Eraser", v -> { board.eraserOn = !board.eraserOn; paint(eraser, board.eraserOn); });
        right = button("Right-click", v -> { board.rightNext = !board.rightNext; paint(right, board.rightNext); });
        penTools.add(eraser);
        penTools.add(right);
        penTools.add(button("Undo", v -> { combo(Reports.CTRL, 'z'); board.undoInk(); }));
        penTools.add(button("Redo", v -> combo(Reports.CTRL, 'y')));
        penTools.add(button("Wipe phone", v -> board.wipe()));
        for (View v : penTools) bar.addView(v, at(WRAP, WRAP, 0, 3));
        bar.addView(button("Esc", v -> link.out.key(0, Reports.ESC)), at(WRAP, WRAP, 0, 3));
        bar.addView(view, at(WRAP, WRAP, 0, 3));
        bar.addView(turnBtn, at(WRAP, WRAP, 0, 3));
        dim = button("Dim", v -> dim(!dim.isSelected()));
        bar.addView(dim, at(WRAP, WRAP, 0, 3));
        bar.addView(button("Settings", v -> settings()), at(WRAP, WRAP, 0, 3));
        work.addView(scrollA);
        work.addView(scrollB);
        buildKeys();

        stage = new FrameLayout(this);
        board = new BoardView(this, link.out);
        board.onRightUsed = () -> paint(right, false);
        board.onFirstTouch = () -> { hint.setVisibility(View.GONE); elsewhere(); };
        stage.addView(board, new FrameLayout.LayoutParams(FULL, FULL));
        hint = text("", 15, SOFT);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(32), 0, dp(32), 0);
        stage.addView(hint, new FrameLayout.LayoutParams(FULL, WRAP, Gravity.CENTER));

        pane = new LinearLayout(this);
        pane.setPadding(dp(4), 0, dp(4), dp(4));
        padBox = new FrameLayout(this);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(8));
        g.setStroke(dp(1), LINE);
        padBox.setBackground(g);
        padHint = text("", 15, SOFT);
        padHint.setGravity(Gravity.CENTER);
        padHint.setPadding(dp(20), 0, dp(20), 0);
        padBox.addView(padHint, new FrameLayout.LayoutParams(FULL, WRAP, Gravity.CENTER));
        pad = new TouchPad(this, link.out);
        pad.onFirstTouch = () -> { if (mode == MOUSE) padHint.setVisibility(View.GONE); };
        pad.hold = this::motionPad;
        pad.onButton = aim::click;
        link.out.onPress = this::elsewhere;
        pad.screen(screen);
        board.screen(screen);
        screen.busy = () -> mode == PEN ? board.busy() : link.out.travelling();   // movement has the link to itself
        padBox.addView(pad, new FrameLayout.LayoutParams(FULL, FULL));
        wheel = new WheelView(this, link.out);

        clicks = column();
        big = new LinearLayout(this);
        small = new LinearLayout(this);
        LinearLayout extra = new LinearLayout(this);
        leftKey = click("Left", 0);
        rightKey = click("Right", 1);
        pause = button("", null);
        pause.setOnTouchListener((v, e) -> { aimAgain(e); return true; });
        twice = button("Double-click", v -> doubleClick());
        precise = button("Precision", null);
        precise.setOnTouchListener((v, e) -> { precision(e); return true; });
        extra.addView(precise, at(0, WRAP, 1, 3));
        extra.addView(twice, at(0, WRAP, 1, 3));
        dpi = button("", v -> { dpiStep = (dpiStep + 1) % DPI.length; prefs.edit().putInt(dpiKey(), dpiStep).commit(); apply(); });
        small.addView(click("Back", 3), at(0, WRAP, 1, 3));
        small.addView(dpi, at(0, WRAP, 1.3f, 3));
        small.addView(click("Forward", 4), at(0, WRAP, 1.2f, 3));
        for (int n = 0; n < small.getChildCount(); n++) { Button b = (Button) small.getChildAt(n); b.setPadding(0, 0, 0, 0); b.setTextSize(13); }
        clicks.addView(big, new LinearLayout.LayoutParams(FULL, 0, 1));
        clicks.addView(extra, new LinearLayout.LayoutParams(FULL, WRAP));
        clicks.addView(small, new LinearLayout.LayoutParams(FULL, WRAP));
        stage.addView(pane, new FrameLayout.LayoutParams(FULL, FULL));
        work.addView(stage, new LinearLayout.LayoutParams(FULL, 0, 1));
        root.addView(work, new LinearLayout.LayoutParams(FULL, 0, 1));
        arrange();
    }

    private boolean wasPaused;
    private long pauseAt;

    /** Hold: the pointer stays while the phone is moved to a new position; letting go makes that the starting position. Short tap: stay paused. */
    private void aimAgain(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            wasPaused = pausedByTap;
            pauseAt = e.getEventTime();
            pausedByTap = true;
            if (pad.buzz) pause.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        } else if (a == MotionEvent.ACTION_UP) pausedByTap = !wasPaused && e.getEventTime() - pauseAt < 250;
        else if (a == MotionEvent.ACTION_CANCEL) pausedByTap = false;
        else return;
        motionPad(touching);
        showPause();
    }

    private void showPause() {
        pause.setText(pausedByTap ? "Paused\nmove the phone" : "Hold to\nre-aim");
        paint(pause, pausedByTap);
    }

    private HorizontalScrollView strip() {
        HorizontalScrollView s = new HorizontalScrollView(this);
        s.setHorizontalScrollBarEnabled(false);
        LinearLayout l = new LinearLayout(this);
        l.setPadding(dp(4), dp(2), dp(4), dp(2));
        s.addView(l);
        return s;
    }

    // ---- everyday helpers: precision, double-click, dimmed screen ----

    private boolean wasPrecise;
    private long preciseAt;

    /** Hold for slow movement; a short tap keeps it on until the next tap. */
    private void precision(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) { wasPrecise = preciseOn; preciseAt = e.getEventTime(); aim.click(); setPrecise(true); }
        else if (a == MotionEvent.ACTION_UP) setPrecise(!wasPrecise && e.getEventTime() - preciseAt < 250);
        else if (a == MotionEvent.ACTION_CANCEL) setPrecise(false);
    }

    private void setPrecise(boolean on) {
        preciseOn = on;
        link.out.scale = on ? prefs.getFloat("precise", 0.3f) : 1;
        paint(precise, on);
    }

    private void doubleClick() {
        aim.click();
        link.out.button(0, true);
        link.out.button(0, false);
        ui.postDelayed(() -> { if (link.connected()) { aim.click(); link.out.button(0, true); link.out.button(0, false); } }, 70);
    }

    private void dim(boolean on) {
        paint(dim, on);
        WindowManager.LayoutParams p = getWindow().getAttributes();
        p.screenBrightness = on ? 0.01f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(p);
    }

    // ---- keyboard and shortcuts ----

    private static int likelyLayout() {
        String lang = Locale.getDefault().getLanguage(), full = lang + "-" + Locale.getDefault().getCountry();
        for (int i = 0; i < Layouts.LANG.length; i++) if (Layouts.LANG[i].equals(full)) return i;
        for (int i = 0; i < Layouts.LANG.length; i++) if (Layouts.LANG[i].equals(lang)) return i;
        return 0;
    }

    private void combo(int mods, char letter) { elsewhere(); typist.combo(mods, letter, link.out::key); }
    private void tap(int mods, int key) { elsewhere(); link.out.key(mods, key); }

    private Button small(String name, Runnable r) {
        Button b = button(name, v -> r.run());
        b.setTextSize(14);
        return b;
    }

    /** A key that repeats while it is held. */
    private Button repeating(String name, int key) {
        Button b = small(name, () -> {});
        final boolean[] fired = {false};
        Runnable again = new Runnable() {
            @Override public void run() {
                if (!b.isShown() || !link.connected()) return;
                tap(0, key);
                ui.postDelayed(this, fired[0] ? 60 : 350);
                fired[0] = true;
            }
        };
        b.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) { fired[0] = false; ui.postDelayed(again, 90); paint(b, true); }     // a short wait, so scrolling the row presses nothing
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                ui.removeCallbacks(again);
                if (a == MotionEvent.ACTION_UP && !fired[0]) tap(0, key);
                paint(b, false);
            }
            return true;
        });
        return b;
    }

    private void buildKeys() {
        keyRow = strip();
        LinearLayout k = (LinearLayout) keyRow.getChildAt(0);
        final int c = Reports.CTRL, w = Reports.WIN;
        Button[] keys = {
            small("Copy", () -> combo(c, 'c')), small("Paste", () -> combo(c, 'v')), small("Cut", () -> combo(c, 'x')), small("Undo", () -> combo(c, 'z')),
            small("Select all", () -> combo(c, 'a')), small("Save", () -> combo(c, 's')),
            small("Switch window", () -> tap(Reports.ALT, Typist.TAB)), small("All windows", () -> tap(w, Typist.TAB)), small("Desktop", () -> combo(w, 'd')),
            small("Screenshot", () -> combo(w | Reports.SHIFT, 's')), small("Language", () -> tap(w, 0x2C)),
            small("Volume \u2212", () -> link.out.media(Reports.SOFTER)), small("Volume +", () -> link.out.media(Reports.LOUDER)), small("Mute", () -> link.out.media(Reports.MUTE)),
            small("Play / pause", () -> link.out.media(Reports.PLAY)), small("Previous", () -> link.out.media(Reports.PREVIOUS)), small("Next", () -> link.out.media(Reports.NEXT)),
            small("Slide back", () -> tap(0, 0x4B)), small("Slide on", () -> tap(0, 0x4E)), small("Start show", () -> tap(0, 0x3E)),
            small("TV home", () -> link.out.media(Reports.HOME)), small("TV back", () -> link.out.media(Reports.RETURN))};
        for (Button b : keys) k.addView(b, at(WRAP, WRAP, 0, 3));
        work.addView(keyRow);

        typeRow = column();
        LinearLayout line = new LinearLayout(this);
        field = new EditText(this);
        field.setTextColor(TEXT);
        field.setHintTextColor(SOFT);
        field.setHint("Type here, it appears on the other device");
        field.setTextSize(16);
        field.setSingleLine(true);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
            | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int n) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int n) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                if (clearing) return;
                char no = typist.update(s.toString(), link.out::key);
                if (no != 0) Toast.makeText(MainActivity.this, "\u201c" + no + "\u201d is not on this keyboard: " + Layouts.NAMES[prefs.getInt("layout", 0)], Toast.LENGTH_SHORT).show();
            }
        });
        field.setOnEditorActionListener((v, a, e) -> {
            if (e == null || e.getAction() == KeyEvent.ACTION_DOWN) tap(0, Typist.ENTER);
            return true;
        });
        field.setOnKeyListener((v, key, e) -> {                // rubbing out beyond this line
            if (key != KeyEvent.KEYCODE_DEL || field.length() > 0) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN) tap(0, Typist.BACK);
            return true;
        });
        line.addView(field, at(0, WRAP, 1, 3));
        layout = small("", this::chooseLayout);
        line.addView(layout, at(WRAP, WRAP, 0, 3));
        typeRow.addView(line);
        HorizontalScrollView more = strip();
        LinearLayout m = (LinearLayout) more.getChildAt(0);
        for (Button b : new Button[] {small("Enter / OK", () -> tap(0, Typist.ENTER)), repeating("\u232b", Typist.BACK), repeating("\u2190", 0x50), repeating("\u2191", 0x52), repeating("\u2193", 0x51),
            repeating("\u2192", 0x4F), small("Tab", () -> tap(0, Typist.TAB)), small("Esc", () -> tap(0, Reports.ESC)), repeating("Delete", 0x4C), small("Home", () -> tap(0, 0x4A)), small("End", () -> tap(0, 0x4D))})
            m.addView(b, at(WRAP, WRAP, 0, 3));
        typeRow.addView(more);
        typeRow.setVisibility(View.GONE);
        work.addView(typeRow);
        showKeys();
    }

    private void showKeys() {
        boolean on = prefs.getBoolean("keys", false);
        keyRow.setVisibility(on ? View.VISIBLE : View.GONE);
        paint(shortcuts, on);
        layout.setText(Layouts.NAMES[prefs.getInt("layout", 0)]);
    }

    private void chooseLayout() {
        new AlertDialog.Builder(this).setTitle("Keyboard layout set on the other device").setSingleChoiceItems(Layouts.NAMES, prefs.getInt("layout", 0), (d, i) -> {
            d.dismiss();
            elsewhere();
            prefs.edit().putInt("layout", i).apply();
            typist.layout(i);
            showKeys();
        }).setNegativeButton("Cancel", null).show();
    }

    private boolean typing() { return typeRow != null && typeRow.getVisibility() == View.VISIBLE; }

    /** While typing, Motion is paused: the phone moves under the thumbs. */
    private void openKeyboard(boolean on) {
        if (typeRow == null || on == typing()) return;
        typeRow.setVisibility(on ? View.VISIBLE : View.GONE);
        paint(keyboard, on);
        elsewhere();
        android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (on) { field.requestFocus(); field.post(() -> im.showSoftInput(field, 0)); }
        else { im.hideSoftInputFromWindow(field.getWindowToken(), 0); field.clearFocus(); }
        motionPad(touching);
    }

    /** The typing position on the other device may have moved, so corrections must not reach back: start a new line here. */
    private void elsewhere() {
        if (field == null || typist == null) return;
        typist.fresh();
        if (field.length() == 0) return;
        clearing = true;
        field.setText("");
        clearing = false;
    }

    private Button click(String name, int id) {
        Button b = button(name, null);
        b.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) { press(id, true); paint(b, true); if (pad.buzz) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); }
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { press(id, false); paint(b, false); }
            return true;
        });
        return b;
    }

    /** Upright: buttons under the pad. Sideways: buttons under the left thumb, movement under the right. */
    private void arrange() {
        boolean wide = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        pane.removeAllViews();
        ViewGroup old = (ViewGroup) padBox.getParent();
        if (old != null) old.removeAllViews();
        boolean lefty = prefs.getBoolean("lefty", false);
        LinearLayout top = new LinearLayout(this);
        if (lefty) top.addView(wheel, at(dp(64), FULL, 0, 3));
        top.addView(padBox, at(0, FULL, 1, 3));
        if (!lefty) top.addView(wheel, at(dp(64), FULL, 0, 3));
        big.removeAllViews();                       // for the left hand the index finger rests on the other side
        big.addView(lefty ? rightKey : leftKey, at(0, FULL, 1, 3));
        big.addView(pause, at(0, FULL, 1, 3));
        big.addView(lefty ? leftKey : rightKey, at(0, FULL, 1, 3));
        ViewGroup home = (ViewGroup) barB.getParent();
        if (home != null) home.removeView(barB);
        if (wide) barA.addView(barB, new LinearLayout.LayoutParams(WRAP, WRAP)); else scrollB.addView(barB);
        scrollB.setVisibility(wide ? View.GONE : View.VISIBLE);
        pane.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        if (wide) {
            pane.addView(lefty ? top : clicks, new LinearLayout.LayoutParams(0, FULL, lefty ? 0.6f : 0.4f));
            pane.addView(lefty ? clicks : top, new LinearLayout.LayoutParams(0, FULL, lefty ? 0.4f : 0.6f));
        } else {
            pane.addView(top, new LinearLayout.LayoutParams(FULL, 0, 1));
            pane.addView(clicks, new LinearLayout.LayoutParams(FULL, Math.min(dp(262), Math.round(getResources().getDisplayMetrics().heightPixels * 0.42f))));
        }
        aim.rotation = getWindowManager().getDefaultDisplay().getRotation();
        aim.fit(Desk.Fit.load(prefs.getString(fitKey(), null)));
    }

    private void showHint() {
        hint.setText(screen.connected() ? "Write here with the pen. The board matches the active window on the laptop." : "Write here with the pen.\nTo match a window such as Paint, open \u201cStart Screen View\u201d on the laptop, or press Area.");
        hint.setVisibility(mode == PEN ? View.VISIBLE : View.GONE);
        padHint.setVisibility(screen.showing() ? View.GONE : View.VISIBLE);
        padHint.setText(mode == MOUSE ? "Slide to move, tap to click.\nTwo fingers scroll, two-finger tap is right-click.\nTap, then touch again and hold to drag."
            : !aim.can(style) ? "This phone has no motion sensors. Use Mouse or Pen."
            : new String[] {"Desk: lay the phone flat on the table, screen up, and push it like a mouse.\nLift it to put it back, like a normal mouse.\nFor the best result press Calibrate once on your table.\nSlide a finger here for small corrections.",
                "Point: aim the phone at the laptop like a pointer.", "Hand: hold the phone relaxed and turn or roll your wrist.",
                "Tilt: lean the phone and the pointer glides that way. Go back to the starting position to stop. Hold the middle button to set a new one."}[style]
                + (finger() == BUTTONS ? "\n\nTap here = left click, hold = keep the left button down, double-tap = " + (prefs.getBoolean("tapRight", true) ? "right click." : "double-click.") : style == Motion.DESK ? "" : finger() == MOVES ? "\n\nMoves only while a finger rests here." : "\n\nHold a finger here to pause and re-aim.")
                + "\n\nMiddle button: hold it, move the phone to a comfortable position, let go. The pointer waits and continues from there. A short tap keeps it paused."
                + "\n\nVolume up = left click, volume down = right click. For a double-click press volume up twice.");
    }

    /** 0 automatic, 1 vertical, 2 horizontal; remembered for each mode. */
    private int turnSetting() { return prefs.getInt("turn-" + mode, mode == PEN ? 2 : mode == MOUSE ? 0 : 1); }

    private void turn(boolean on) {
        int t = turnSetting();
        turnBtn.setText(TURNS[t]);
        // in Motion mode the phone itself is turned, so horizontal is one fixed side there
        setRequestedOrientation(!on || t == 0 ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            : t == 1 ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            : mode == MOTION ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    private void setMode(int m) {
        letGo();
        mode = Math.max(link.simple() ? MOUSE : PEN, Math.min(MOTION, m));
        tabs[PEN].setVisibility(link.simple() ? View.GONE : View.VISIBLE);
        view.setVisibility(link.simple() ? View.GONE : View.VISIBLE);
        for (int n : new int[] {Motion.POINT, Motion.TILT, Motion.DESK}) if (!aim.can(style)) style = n;
        for (int n = 0; n < 3; n++) paint(tabs[n], n == mode);
        for (View v : penTools) v.setVisibility(mode == PEN ? View.VISIBLE : View.GONE);
        board.rightNext = board.eraserOn = pausedByTap = touching = false;
        dpiStep = Math.max(0, Math.min(DPI.length - 1, prefs.getInt(dpiKey(), mode == MOTION && style == Motion.DESK ? 3 : 1)));
        for (int n = 0; n < 4; n++) { styles[n].setVisibility(mode == MOTION && aim.can(n) ? View.VISIBLE : View.GONE); paint(styles[n], n == style); }
        apply();
        motionPad(false);
        paint(right, false);
        paint(eraser, false);
        showPause();
        pause.setVisibility(mode == MOTION ? View.VISIBLE : View.GONE);
        board.setVisibility(mode == PEN ? View.VISIBLE : View.GONE);
        pane.setVisibility(mode == PEN ? View.GONE : View.VISIBLE);
        tune.setVisibility(mode == MOTION && style == Motion.DESK ? View.VISIBLE : View.GONE);
        showHint();
        prefs.edit().putInt("mode", mode).apply();
        turn(link.connected());
        motor();
        picture();
    }

    private void apply() {
        float d = DPI[dpiStep] / 800f;
        dpi.setText(DPI[dpiStep] + " DPI");
        double steady = prefs.getFloat("steady", 0.5f);
        pad.steady(steady);
        link.out.glide = mode == PEN ? 0 : mode == MOTION ? 0.15 : 0.2 + 0.5 * steady;    // the sensors are even already
        link.best = new int[] {8, 11, 16}[prefs.getInt("pace", 0)];
        aim.style(style, steady);
        aim.fit(Desk.Fit.load(prefs.getString(fitKey(), null)));
        pad.buttons = mode == MOTION && finger() == BUTTONS;
        pad.slides = style == Motion.DESK;
        pad.motion = mode == MOTION && !pad.buttons && style != Motion.DESK;
        aim.perMm = DPI[dpiStep] / 25.4 * prefs.getFloat("aim", 1f);
        board.steady(prefs.getFloat("penSteady", 0.5f));
        pad.buzz = wheel.buzz = prefs.getBoolean("buzz", true) && mode != MOTION;    // vibration shakes the motion sensor
        pad.taps.right = prefs.getBoolean("tapRight", true);
        pad.taps.wait = style == Motion.DESK ? 90 : 0;
        pad.gain = 2f * d * prefs.getFloat("speed", 1f);
        pad.boost = prefs.getBoolean("boost", false);
        pad.scroll = wheel.scroll = prefs.getFloat("scroll", 1f);
        aim.gain = 30 * d * prefs.getFloat("aim", 1f);
        board.firm = prefs.getFloat("firm", 1f);
        board.palm = prefs.getBoolean("palm", true);
        board.keepInk = prefs.getBoolean("ink", true);
        fit();
    }

    private void tick(LinearLayout in, String label, String key, boolean def) {
        CheckBox c = new CheckBox(this);
        c.setText(label);
        c.setMinHeight(dp(48));
        c.setChecked(prefs.getBoolean(key, def));
        c.setOnCheckedChangeListener((v, on) -> { prefs.edit().putBoolean(key, on).apply(); apply(); motionPad(touching); showHint(); if (key.equals("lefty")) arrange(); });
        in.addView(c);
    }

    private void slider(LinearLayout in, String label, String key, float def, float lo, float hi) {
        in.addView(text(label, 15, TEXT));
        SeekBar s = new SeekBar(this);
        s.setMax(100);
        s.setProgress(Math.round((prefs.getFloat(key, def) - lo) / (hi - lo) * 100));
        s.setMinimumHeight(dp(44));
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) { if (user) { prefs.edit().putFloat(key, lo + (hi - lo) * v / 100).apply(); apply(); } }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        });
        in.addView(s);
    }

    private void choice(LinearLayout in, String label, String key, String[] names) {
        in.addView(text(label, 15, TEXT));
        Spinner sp = new Spinner(this);
        sp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
        sp.setSelection(prefs.getInt(key, 0));
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> a, View v, int i, long id) {
                if (prefs.getInt(key, 0) == i) return;
                pad.reset();
                prefs.edit().putInt(key, i).apply();
                apply();
                motionPad(false);
                showHint();
            }
            @Override public void onNothingSelected(AdapterView<?> a) {}
        });
        in.addView(sp);
    }

    private void settings() {
        LinearLayout in = column();
        in.setPadding(dp(22), dp(14), dp(22), dp(4));
        TextView meter = text("", 14, SOFT);
        in.addView(meter);
        slider(in, "Pen: direct to steady", "penSteady", 0.5f, 0f, 1f);
        slider(in, "Mouse and motion: direct to steady", "steady", 0.5f, 0f, 1f);
        slider(in, "Mouse speed", "speed", 1f, 0.4f, 2.5f);
        slider(in, "Motion speed", "aim", 1f, 0.3f, 2.5f);
        slider(in, "Precision button: slower to faster", "precise", 0.3f, 0.1f, 0.7f);
        slider(in, "Scroll speed", "scroll", 1f, 0.3f, 3f);
        slider(in, "Pen pressure: light to firm", "firm", 1f, 0.4f, 2.2f);
        tick(in, "Speed up fast finger movements (off for games)", "boost", false);
        tick(in, "Motion: double-tap is a right click (off: a double-click)", "tapRight", true);
        tick(in, "Left-handed layout", "lefty", false);
        tick(in, "Vibrate on clicks and wheel steps (never in Motion, it shakes the pointer)", "buzz", true);
        tick(in, "Ignore fingers once the pen is used", "palm", true);
        tick(in, "Keep all strokes on the phone", "ink", true);
        choice(in, "Motion: a finger on the pad is", "finger", FINGER);
        choice(in, "Bluetooth pace, if movement lags behind try a calmer one", "pace", new String[] {"Fastest, 125 per second", "Medium, 90 per second", "Calm, 60 per second"});
        choice(in, "Shape of the laptop screen (used without Screen View)", "shape", SHAPE_NAMES);
        ScrollView s = new ScrollView(this);
        s.addView(in);
        new AlertDialog.Builder(this).setTitle("Connected to " + link.hostName()).setView(s).setPositiveButton("Close", null)
            .setNegativeButton("Disconnect", (d, w) -> link.disconnect())
            .setNeutralButton("Forget devices", (d, w) -> link.forgetAll())
            .setOnDismissListener(d -> ui.removeCallbacksAndMessages(meter)).show();
        final int[] was = {link.sent, link.refused};
        Runnable count = new Runnable() {
            @Override public void run() {
                meter.setText("Link: " + (link.sent - was[0]) + " reports in the last second, " + (link.refused - was[1]) + " refused"
                    + (mode == MOTION ? String.format("\nMotion sensor delay: %.0f ms", aim.age) : ""));
                was[0] = link.sent;
                was[1] = link.refused;
                ui.postAtTime(this, meter, SystemClock.uptimeMillis() + 1000);
            }
        };
        count.run();
    }
}
