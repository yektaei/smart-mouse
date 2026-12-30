package local.phonepen.bluetooth;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.*;
import java.util.*;

/** Makes the phone act as a Bluetooth mouse and pen. Works only while the app is open on screen. */
@SuppressLint("MissingPermission")
final class HidLink extends BluetoothHidDevice.Callback implements BluetoothProfile.ServiceListener {
    interface Listener { void changed(); }
    enum State { OFF, STARTING, UNSUPPORTED, READY, CONNECTING, CONNECTED }

    final Outbox out = new Outbox();
    private final Context ctx;
    private final BluetoothAdapter adapter;
    private final SharedPreferences prefs;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler tx;
    private BluetoothHidDevice hid;
    private volatile BluetoothDevice host;
    private volatile State state = State.OFF;
    private volatile long openUntil;             // a new laptop may connect only until then
    private int failures;
    private boolean simple;                      // plain keyboard and mouse, for televisions and projectors

    HidLink(Context c, Listener l) {
        ctx = c.getApplicationContext();
        listener = l;
        out.onWork = this::kick;
        prefs = ctx.getSharedPreferences("hosts", Context.MODE_PRIVATE);
        BluetoothManager m = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = m == null ? null : m.getAdapter();
    }

    BluetoothAdapter adapter() { return adapter; }
    State state() { return state; }
    boolean connected() { return state == State.CONNECTED; }
    /** True for the laptop that is connected as mouse right now. */
    boolean isHost(BluetoothDevice d) { return connected() && d.equals(host); }
    String hostName() { BluetoothDevice h = host; return h == null ? "" : name(h); }

    static String name(BluetoothDevice d) { String n = d.getName(); return n == null ? d.getAddress() : n; }

    private void set(State s) { state = s; ui.post(listener::changed); }

    void start() {
        if (state != State.OFF || adapter == null || !adapter.isEnabled()) return;
        set(State.STARTING);
        thread = new HandlerThread("bluetooth-out", android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
        thread.start();
        tx = new Handler(thread.getLooper());
        synchronized (this) { busy = false; }
        beat = best;
        simple = prefs.getBoolean("simple", false);
        out.step = simple ? 127 : 32767;
        if (!adapter.getProfileProxy(ctx, this, BluetoothProfile.HID_DEVICE)) set(State.UNSUPPORTED);
        ui.postDelayed(() -> { if (state == State.STARTING) set(State.UNSUPPORTED); }, 6000);
    }

    /** Called when the app leaves the screen: release everything, then disappear from the laptop. */
    void stop() {
        if (state == State.OFF) return;
        out.release();
        BluetoothHidDevice h = hid;
        BluetoothDevice d = host;
        if (h != null && d != null) for (Outbox.Item i; (i = out.next()) != null; ) send(h, d, i);
        out.clear();
        hid = null;
        host = null;
        openUntil = 0;
        HandlerThread t = thread;
        thread = null;
        state = State.OFF;
        ui.postDelayed(() -> {                 // give the release a moment to arrive
            if (h != null) {
                if (d != null) h.disconnect(d);
                h.unregisterApp();
                adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, h);
            }
            if (t != null) t.quitSafely();
        }, 60);
        listener.changed();
    }

    @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
        if (state == State.OFF || thread == null) { adapter.closeProfileProxy(profile, proxy); return; }
        hid = (BluetoothHidDevice) proxy;
        BluetoothHidDeviceAppSdpSettings sdp = new BluetoothHidDeviceAppSdpSettings("Smart-Mouse", "Phone as mouse and keyboard", "Smart-Mouse",
            BluetoothHidDevice.SUBCLASS1_COMBO, simple ? Simple.descriptor() : Reports.descriptor());
        BluetoothHidDeviceAppQosSettings qos = new BluetoothHidDeviceAppQosSettings(
            BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT, 1600, 9, 0, 7500, BluetoothHidDeviceAppQosSettings.MAX);
        if (!hid.registerApp(sdp, null, qos, Runnable::run, this)) set(State.UNSUPPORTED);
    }

    @Override public void onServiceDisconnected(int profile) { hid = null; host = null; if (state != State.OFF) set(State.UNSUPPORTED); }

    @Override public void onAppStatusChanged(BluetoothDevice d, boolean registered) {
        if (state == State.OFF) return;
        if (!registered) { host = null; set(State.UNSUPPORTED); return; }
        set(State.READY);
        String last = prefs.getString("last", null);
        if (last != null) for (BluetoothDevice b : adapter.getBondedDevices()) if (b.getAddress().equals(last)) { ui.post(() -> connect(b)); break; }
    }

    /** Paired devices that can probably use a mouse: computers, televisions, projectors, boxes, tablets. all: also headphones and the rest. */
    List<BluetoothDevice> devices(boolean all) {
        List<BluetoothDevice> r = new ArrayList<>();
        if (adapter != null && adapter.isEnabled()) for (BluetoothDevice d : adapter.getBondedDevices()) {
            BluetoothClass c = d.getBluetoothClass();
            if (all || c == null || known(d) || screenLike(c)) r.add(d);
        }
        return r;
    }

    private static boolean screenLike(BluetoothClass c) {
        switch (c.getMajorDeviceClass()) {
            case BluetoothClass.Device.Major.COMPUTER: case BluetoothClass.Device.Major.UNCATEGORIZED: case BluetoothClass.Device.Major.MISC:
            case BluetoothClass.Device.Major.IMAGING: case BluetoothClass.Device.Major.PHONE: return true;
            case BluetoothClass.Device.Major.AUDIO_VIDEO:
                int t = c.getDeviceClass();
                return t == BluetoothClass.Device.AUDIO_VIDEO_VIDEO_DISPLAY_AND_LOUDSPEAKER || t == BluetoothClass.Device.AUDIO_VIDEO_VIDEO_MONITOR
                    || t == BluetoothClass.Device.AUDIO_VIDEO_SET_TOP_BOX || t == BluetoothClass.Device.AUDIO_VIDEO_VIDEO_CONFERENCING
                    || t == BluetoothClass.Device.AUDIO_VIDEO_VIDEO_GAMING_TOY || t == BluetoothClass.Device.AUDIO_VIDEO_UNCATEGORIZED;
            default: return false;
        }
    }

    private boolean known(BluetoothDevice d) { return prefs.getStringSet("allowed", Collections.emptySet()).contains(d.getAddress()); }

    private void remember(BluetoothDevice d) {
        Set<String> s = new HashSet<>(prefs.getStringSet("allowed", Collections.emptySet()));
        s.add(d.getAddress());
        prefs.edit().putStringSet("allowed", s).putString("last", d.getAddress()).apply();
    }

    boolean simple() { return prefs.getBoolean("simple", false); }

    /** Takes effect when the link starts again. */
    void simple(boolean on) { prefs.edit().putBoolean("simple", on).apply(); }

    void forgetAll() { boolean s = simple(); prefs.edit().clear().apply(); simple(s); disconnect(); }

    private boolean send(BluetoothHidDevice h, BluetoothDevice d, Outbox.Item i) {
        if (!simple) return h.sendReport(d, i.id, i.data);
        int id = Simple.id(i.id);
        return id == 0 || h.sendReport(d, id, Simple.data(i.id, i.data));
    }

    void allowNew(int seconds) { openUntil = SystemClock.elapsedRealtime() + seconds * 1000L; }

    /** The user tapped this laptop, so it is allowed. */
    void connect(BluetoothDevice d) {
        BluetoothHidDevice h = hid;
        if (h == null || state == State.CONNECTED) return;
        remember(d);
        host = d;
        set(State.CONNECTING);
        if (!h.connect(d)) { host = null; set(State.READY); return; }
        ui.postDelayed(() -> { if (state == State.CONNECTING && d.equals(host)) { host = null; set(State.READY); } }, 12000);
    }

    void disconnect() {
        BluetoothHidDevice h = hid;
        BluetoothDevice d = host;
        out.clear();
        if (h != null && d != null) h.disconnect(d);
    }

    @Override public void onConnectionStateChanged(BluetoothDevice d, int s) {
        if (state == State.OFF) return;
        if (s == BluetoothProfile.STATE_CONNECTED) {
            BluetoothDevice h = host;
            boolean fresh = SystemClock.elapsedRealtime() < openUntil;
            if ((h != null && !h.equals(d) && state == State.CONNECTED) || !(known(d) || fresh)) {
                BluetoothHidDevice p = hid;      // not a laptop the user chose
                if (p != null) p.disconnect(d);
                return;
            }
            remember(d);
            openUntil = 0;
            host = d;
            failures = 0;
            set(State.CONNECTED);
            out.release();
            kick();
        } else if (s == BluetoothProfile.STATE_DISCONNECTED && d.equals(host)) {
            host = null;
            out.clear();
            set(State.READY);
        }
    }

    // One report per beat, always the newest position. A refused report slows the beat; a clean run speeds it up again.
    private static final int SLOWEST = 18;
    volatile int best = 8;                      // ms between reports when the link is good
    private boolean busy;                        // guarded by this
    private long last;
    private int beat = 8, clean;
    volatile int sent, refused;

    private void kick() {
        Handler t = tx;
        if (t == null || state != State.CONNECTED) return;
        synchronized (this) {
            if (busy) return;
            busy = true;
        }
        t.postAtTime(pump, Math.max(SystemClock.uptimeMillis(), last + beat));
    }

    private final Runnable pump = new Runnable() {
        @Override public void run() {
            BluetoothHidDevice h = hid;
            BluetoothDevice d = host;
            Handler t = tx;
            if (h == null || d == null || t == null || state != State.CONNECTED) { synchronized (HidLink.this) { busy = false; } return; }
            last = SystemClock.uptimeMillis();
            boolean rich = out.rich = beat <= best + 1;
            int moves = 0;
            for (int n = 0; n < 5; n++) {
                Outbox.Item i = out.next();
                if (i == null) break;
                if (!send(h, d, i)) {
                    refused++;
                    clean = 0;
                    beat = Math.max(best, Math.min(SLOWEST, beat + 2));
                    if (++failures < 200) out.putBack(i); else failures = 0;
                    break;
                }
                sent++;
                failures = 0;
                if (++clean > 400 && beat > best) { beat--; clean = 0; }
                if (beat < best) beat = best;
                if (i.move && ++moves >= (rich && i.id == Reports.PEN ? 2 : 1)) break;   // presses go out together, movement once per beat
            }
            if (out.hasWork()) { t.postAtTime(this, last + beat); return; }
            synchronized (HidLink.this) { busy = false; }
            if (out.hasWork()) kick();
        }
    };

    private int size(int id) { return simple ? Simple.size(id) : Reports.size(id); }

    @Override public void onGetReport(BluetoothDevice d, byte type, byte id, int size) {
        BluetoothHidDevice h = hid;
        if (h == null) return;
        if (type == BluetoothHidDevice.REPORT_TYPE_INPUT && size(id) > 0) h.replyReport(d, type, id, new byte[size(id)]);
        else h.reportError(d, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID);
    }

    @Override public void onSetReport(BluetoothDevice d, byte type, byte id, byte[] data) {
        BluetoothHidDevice h = hid;
        if (h != null) h.reportError(d, BluetoothHidDevice.ERROR_RSP_SUCCESS);
    }

    @Override public void onVirtualCableUnplug(BluetoothDevice d) { if (d.equals(host)) { host = null; out.clear(); set(State.READY); } }
}
