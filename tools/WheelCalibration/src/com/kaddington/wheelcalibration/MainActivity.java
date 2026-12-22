package com.kaddington.wheelcalibration;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.WindowManager;

import java.io.FileInputStream;

/**
 * A live test of the wheel, pedals and buttons, and a walk-through that measures their end
 * points. Hold START to calibrate, hold START + LIVE to exit.
 *
 * It only reads /dev/umidokey3 and /dev/umidokey. The calibration is this app's own: Android
 * doesn't let it write to the wheel's controller (CABINET_NOTES.md section 2). Note that
 * /dev/umidokey3 is already the controller's *calibrated* 0-255 output, so this walk-through
 * calibrates a signal that's normalized upstream and only trims small residual offsets — it
 * is not a substitute for the stock/controller calibration.
 */
public class MainActivity extends Activity {
    static final String TAG = "WheelCalibration";
    static final int TEST = -1;

    /** The calibration in use, and the one being measured during the walk-through. */
    volatile Calibration cal;
    volatile boolean calibrated;
    private Calibration measuring;

    final Calibration.Recent recent = new Calibration.Recent();
    final Buttons buttons = new Buttons();
    WheelLink link;
    CalibrationLog history;
    volatile int brake = 255, gas = 255, wheel = 128, pressed;
    volatile String deviceError;
    volatile int step = TEST;
    volatile String problem;
    volatile long savedAt;
    private volatile boolean running;
    private Panel panel;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Calibration c = Calibration.load(prefs().getString("calibration", ""));
        calibrated = c != null;
        cal = c != null ? c : new Calibration();
        Log.i(TAG, "calibration " + (calibrated ? cal.save() : "none yet"));
        panel = new Panel(this);
        setContentView(panel);
    }

    private SharedPreferences prefs() { return getSharedPreferences("wheel", MODE_PRIVATE); }

    @Override protected void onResume() {
        super.onResume();
        running = true;
        history = new CalibrationLog(this);
        link = new WheelLink(this);
        link.onReplyCb = history::reply;   // every controller reply goes to the timestamped log
        link.start();   // read-only: see WheelLink
        new Thread(this::read, "controls").start();
    }

    @Override protected void onPause() {
        running = false;
        if (link != null) link.stop();
        super.onPause();
    }

    private void read() {
        byte[] a = new byte[8], d = new byte[8];
        while (running) {
            try (FileInputStream analog = new FileInputStream("/dev/umidokey3");
                 FileInputStream digital = new FileInputStream("/dev/umidokey")) {
                deviceError = null;
                while (running) {
                    if (analog.read(a) >= 3) {
                        brake = a[0] & 0xff; gas = a[1] & 0xff; wheel = a[2] & 0xff;
                        recent.add(brake, gas, wheel);
                    }
                    if (digital.read(d) >= 2) {
                        pressed = (d[0] & 0xff) | (d[1] & 0xff) << 8;
                        final int e = buttons.update(SystemClock.uptimeMillis(), pressed);
                        if (e != Buttons.NONE) runOnUiThread(() -> act(e));
                    }
                    Thread.sleep(10);
                }
            } catch (Throwable t) {
                Log.e(TAG, "controls", t);
                deviceError = "Can't read the controls: " + t.getMessage();
                SystemClock.sleep(1000);
            }
        }
    }

    void act(int e) {
        if (e == Buttons.HOLD_EXIT) { finish(); return; }
        if (step == TEST) {
            if (e == Buttons.HOLD_START) { measuring = new Calibration(); problem = null; savedAt = 0; step = 0; }
            return;
        }
        if (e == Buttons.TAP_LIVE) { problem = null; step--; }   // back; before the first step is the test screen
        else if (e == Buttons.TAP_START) {
            int raw = recent.steady(Calibration.CONTROL[step]);
            problem = raw < 0 ? "It's still moving. Hold it still and press START." : measuring.record(step, raw);
            Log.i(TAG, "step " + step + " read " + raw + (problem == null ? "" : ": " + problem));
            if (problem != null) return;
            if (++step == Calibration.STEPS) {
                cal = measuring;
                calibrated = true;
                prefs().edit().putString("calibration", cal.save()).apply();
                history.saved(cal.v);   // keep a timestamped history to roll back to
                Log.i(TAG, "saved " + cal.save());
                savedAt = SystemClock.uptimeMillis();
                step = TEST;
            }
        }
    }

    /** A keyboard works too: Enter = START, C = hold START, Backspace = LIVE, Esc = exit. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN) return super.dispatchKeyEvent(e);
        String dev = e.getDevice() == null ? "" : e.getDevice().getName();
        if (dev.startsWith("umidokey") || dev.equals("robot")) return true;   // read() has these
        if (e.getAction() == KeyEvent.ACTION_UP) switch (k) {
            case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ESCAPE: act(Buttons.HOLD_EXIT); break;
            case KeyEvent.KEYCODE_ENTER: act(Buttons.TAP_START); break;
            case KeyEvent.KEYCODE_DEL: act(Buttons.TAP_LIVE); break;
            case KeyEvent.KEYCODE_C: act(Buttons.HOLD_START); break;
            default: break;
        }
        return true;
    }
}
