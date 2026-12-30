package local.phonepen.bluetooth;

import android.content.Context;
import android.hardware.*;
import android.os.*;

/** Reads the motion sensors on its own thread and moves the mouse. Runs only in Motion mode while connected. */
final class AimSensor implements SensorEventListener {
    private final SensorManager sm;
    private final Sensor gyro, gravity, accel;
    private final Outbox out;
    private final float[] g = new float[3], w = new float[3];
    private volatile Motion motion = new Motion(Motion.POINT, 0.5);
    private volatile int style = Motion.POINT;
    private volatile Desk table = new Desk(new Desk.Fit());
    private final ClickHold hold = new ClickHold();
    volatile double age;                           // ms between the movement and the app hearing of it, for the meter
    volatile DeskTuner tuner;                      // set while calibrating: movement is recorded, the pointer stays
    private HandlerThread thread;
    private long last;
    private volatile long quietUntil;
    private volatile boolean paused;
    volatile double gain = 30, perMm = 31.5;       // mouse counts per degree, and per millimetre on the desk
    volatile int rotation;                         // Surface.ROTATION_*

    AimSensor(Context c, Outbox o) {
        sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        gravity = sm.getDefaultSensor(Sensor.TYPE_GRAVITY);
        accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        out = o;
    }

    /** What this phone can do: Desk and Tilt need only the accelerometer that nearly every phone has, Point and Hand a gyroscope. */
    boolean can(int s) {
        if (s == Motion.DESK) return accel != null;
        return (gravity != null || accel != null) && (s == Motion.TILT || gyro != null);
    }

    void style(int s, double steady) { style = s; motion = new Motion(s, steady); }

    void fit(Desk.Fit f) { table = new Desk(f); }

    void pause(boolean p) {
        if (paused && !p) { motion = motion.fresh(); table = table.fresh(); hold.clear(); hush(40); }         // start again from the new way of holding it
        paused = p;
    }

    void run(boolean on) {
        if (on == (thread != null) || on && !can(style)) return;
        if (on) {
            g[0] = g[1] = g[2] = 0;
            last = 0;
            motion = motion.fresh();
            table = table.fresh();
            hold.clear();
            hush(250);
            thread = new HandlerThread("motion", android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
            thread.start();
            Handler h = new Handler(thread.getLooper());
            w[0] = w[1] = w[2] = 0;
            if (gravity != null) sm.registerListener(this, gravity, 10000, h);
            if (gyro != null) sm.registerListener(this, gyro, 5000, h);
            if (accel != null) sm.registerListener(this, accel, 5000, h);
        } else {
            sm.unregisterListener(this);
            thread.quitSafely();
            thread = null;
        }
    }

    /** A button goes down or up: keep the nudge of the finger away from the pointer. */
    void click() { hold.arm(SystemClock.uptimeMillis()); }

    private void hush(int ms) { quietUntil = SystemClock.uptimeMillis() + ms; }

    private float sx(float x, float y) { return rotation == 1 ? -y : rotation == 2 ? -x : rotation == 3 ? y : x; }
    private float sy(float x, float y) { return rotation == 1 ? x : rotation == 2 ? -y : rotation == 3 ? -x : y; }

    @Override public void onSensorChanged(SensorEvent e) {
        float x = sx(e.values[0], e.values[1]), y = sy(e.values[0], e.values[1]), z = e.values[2];
        Motion m = motion;
        boolean desk = style == Motion.DESK;
        if (e.sensor == gravity) {
            g[0] = x; g[1] = y; g[2] = z;
            if (gyro != null || accel != null) return;
        } else if (e.sensor == gyro) { w[0] = x; w[1] = y; w[2] = z; if (desk) return; }
        else {
            if (gravity == null) {                 // simpler phones: gravity is the slow part of the acceleration
                float k = g[0] == 0 && g[1] == 0 && g[2] == 0 ? 1 : 0.06f;
                g[0] += k * (x - g[0]); g[1] += k * (y - g[1]); g[2] += k * (z - g[2]);
            }
            if (!desk && gyro != null) return;     // the gyroscope sets the pace when there is one
        }
        double dt = last == 0 ? 0 : (e.timestamp - last) * 1e-9;
        last = e.timestamp;
        DeskTuner t = tuner;
        if (t != null) { if (desk) t.add(x, y, z, w[0], w[1], w[2], dt); return; }
        if (paused) return;
        double mx, my;
        if (desk) {
            Desk d = table;
            d.add(x, y, z, w[0], w[1], w[2], dt);
            mx = d.dx * perMm;
            my = d.dy * perMm;
        } else {
            m.gyro(w[0], w[1], w[2], g[0], g[1], g[2], dt);
            mx = m.dx * gain;
            my = m.dy * gain;
        }
        if (SystemClock.uptimeMillis() > quietUntil && (mx != 0 || my != 0)) {
            if (hold.add(mx, my, desk ? 0.4 * perMm : 0.25 * gain, SystemClock.uptimeMillis())) out.move(hold.x, hold.y);
            age += 0.02 * ((SystemClock.elapsedRealtimeNanos() - e.timestamp) * 1e-6 - age);
        }
    }

    @Override public void onAccuracyChanged(Sensor s, int a) {}
}
