package local.phonepen.bluetooth;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.graphics.*;
import android.os.*;
import java.io.*;
import java.util.UUID;
import org.json.*;

/** Receives the laptop's screen over Bluetooth, only from the laptop that is connected as mouse. */
@SuppressLint("MissingPermission")
final class ScreenLink {
    static final UUID SERVICE = UUID.fromString("6f1d2a54-8c0b-4f6e-9a53-70686f6e6550");
    interface Busy { boolean busy(); }

    private final HidLink hid;
    private final Runnable changed;                 // connection, window or sharing changed
    private final Runnable painted;                 // new picture or pointer position
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile BluetoothServerSocket server;
    private volatile BluetoothSocket socket;
    private HandlerThread writer;
    private Handler out;
    private int run;                                // counts start() calls, so an old thread cannot touch a new link
    // the rest belongs to the main thread
    Bitmap picture;
    float px = -1, py = -1;
    float aspect;                                   // 0 = laptop program not connected
    final RectF window = new RectF(0, 0, 1, 1);
    boolean sharing;
    long paintedAt;
    Busy busy = () -> false;
    private boolean wanted;
    private int width = 480, pause = 120;

    ScreenLink(HidLink h, Runnable changed, Runnable painted) { hid = h; this.changed = changed; this.painted = painted; }

    boolean connected() { return aspect > 0; }
    boolean showing() { return wanted && sharing && picture != null; }

    void start() {
        if (server != null || hid.adapter() == null) return;
        final int id = ++run;
        try { server = hid.adapter().listenUsingRfcommWithServiceRecord("Smart-Mouse screen", SERVICE); }
        catch (IOException | SecurityException e) { return; }
        writer = new HandlerThread("screen-out");
        writer.start();
        out = new Handler(writer.getLooper());
        final BluetoothServerSocket s = server;
        new Thread(() -> {
            while (true) {
                BluetoothSocket c;
                try { c = s.accept(); } catch (IOException e) { return; }
                if (!hid.isHost(c.getRemoteDevice())) { close(c); continue; }
                socket = c;
                ui.post(() -> { if (id == run) ask(); });
                try { read(c, id); } catch (IOException | JSONException | RuntimeException e) { /* link ended */ }
                close(c);
                ui.post(() -> { if (id == run) lost(); });
            }
        }, "screen-in").start();
    }

    void stop() {
        run++;
        close(server);
        close(socket);
        server = null;
        socket = null;
        if (writer != null) writer.quitSafely();
        writer = null;
        lost();
    }

    private static void close(Closeable c) { if (c != null) try { c.close(); } catch (IOException e) { /* already closed */ } }

    private void lost() { aspect = 0; picture = null; px = -1; sharing = false; window.set(0, 0, 1, 1); changed.run(); }

    /** w: picture width; ms: shortest time between pictures. */
    void want(boolean on, int w, int ms) {
        if (on == wanted && w == width && ms == pause) return;
        wanted = on;
        width = w;
        pause = ms;
        if (!on) picture = null;
        ask();
    }

    private void ask() { write("V " + (wanted ? 1 : 0) + " " + width + "\n"); }

    private void write(String s) {
        BluetoothSocket c = socket;
        if (c == null || writer == null) return;
        out.post(() -> { try { c.getOutputStream().write(s.getBytes()); } catch (IOException e) { close(c); } });
    }

    private void read(BluetoothSocket c, int id) throws IOException, JSONException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(c.getInputStream(), 16384));
        while (true) {
            int kind = in.readUnsignedByte(), n = in.readInt();
            if (n < 0 || n > 3_000_000) throw new IOException("size");
            byte[] d = new byte[n];
            in.readFully(d);
            if (kind == 1 && n > 8) {
                int w = u16(d, 0), h = u16(d, 2), y = u16(d, 4);
                if (w < 1 || h < 1 || w > 4000 || h > 4000) throw new IOException("picture");
                Bitmap b = BitmapFactory.decodeByteArray(d, 8, n - 8);
                ui.post(() -> { if (id == run) show(b, w, h, y); });
            } else if (kind == 2) {
                JSONObject o = new JSONObject(new String(d, "UTF-8"));
                JSONArray r = o.getJSONArray("win");
                float a = (float) (o.getDouble("w") / o.getDouble("h"));
                float x = (float) r.getDouble(0), y = (float) r.getDouble(1), w = (float) r.getDouble(2), h = (float) r.getDouble(3);
                boolean on = o.getBoolean("on");
                if (!(a > 0.2 && a < 6 && x >= 0 && y >= 0 && w > 0.02 && h > 0.02 && x + w < 1.01 && y + h < 1.01)) throw new IOException("window");
                ui.post(() -> { if (id == run) { aspect = a; window.set(x, y, x + w, y + h); sharing = on; if (!on) picture = null; changed.run(); } });
            } else if (kind == 3 && n == 4) {
                float x = u16(d, 0) / 65535f, y = u16(d, 2) / 65535f;
                ui.post(() -> { if (id == run) { px = x; py = y; painted.run(); } });
            }
        }
    }

    private static int u16(byte[] d, int i) { return (d[i] & 255) << 8 | d[i + 1] & 255; }

    private void show(Bitmap band, int w, int h, int y) {
        if (!wanted) return;
        if (band != null) {
            if (picture == null || picture.getWidth() != w || picture.getHeight() != h) picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            new Canvas(picture).drawBitmap(band, 0, y, null);
        }
        paintedAt = SystemClock.uptimeMillis();
        painted.run();
        final int id = run;
        ui.postDelayed(() -> next(id), pause);
    }

    /** Ask for the next picture, but never while a stroke is being drawn: the pen has the whole link then. */
    private void next(int id) {
        if (id != run || !wanted) return;
        if (busy.busy()) ui.postDelayed(() -> next(id), 60); else write("A\n");
    }
}
