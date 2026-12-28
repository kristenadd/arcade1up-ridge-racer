package com.kaddington.forcefeedback;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.WindowManager;

import java.io.FileInputStream;

/**
 * Tries the cabinet's wheel motor, and shows how a port uses WheelMotor. Lever: level.
 * VIEW: pattern. START: interval between changes. LIVE: off. Hold START + LIVE to exit.
 *
 * From a computer, one timed pulse, with the wheel's movement in the log (tag ForceFeedback):
 *   adb shell am start -n com.kaddington.forcefeedback/.MainActivity --ei level 1 --ei ms 400
 */
public class MainActivity extends Activity {
    static final String TAG = "ForceFeedback";
    static final int[] INTERVALS = {300, 200, 100, 50};
    static final int MAX_PULSE_MS = 3000;

    WheelMotor motor;
    volatile int gas = 255, wheel = 128, chosen;
    volatile Pattern pattern = Pattern.HOLD;
    volatile String deviceError;
    final Buttons buttons = new Buttons();
    private volatile long patternAt, pulseFrom, pulseUntil;
    private volatile int pulseLevel;
    private volatile boolean running;
    private Thread reader;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        motor = new WheelMotor(this);
        setContentView(new Panel(this));
        if (b == null) pulse(getIntent());
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); pulse(i); }

    @Override protected void onResume() {
        super.onResume();
        chosen = 0;                 // never start with the motor on
        motor.open();
        running = true;
        reader = new Thread(this::run, "controls");
        reader.start();
    }

    @Override protected void onPause() {
        running = false;
        try { reader.join(200); } catch (InterruptedException ignored) { }
        motor.close();              // off before anything else: nothing turns it off for a closed app
        super.onPause();
    }

    private void pulse(Intent i) {
        int level = i.getIntExtra("level", -1), ms = Math.min(MAX_PULSE_MS, i.getIntExtra("ms", 400));
        if (level < 0 || level > WheelMotor.MAX_LEVEL || ms < 1) return;
        motor.minIntervalMs = Pattern.interval = INTERVALS[0];
        long now = SystemClock.uptimeMillis();
        pulseLevel = level; pulseUntil = now + 1000 + ms; pulseFrom = now + 1000;
    }

    int intended() {
        long now = SystemClock.uptimeMillis();
        if (now < pulseUntil) return now >= pulseFrom ? pulseLevel : 0;
        return pattern.level(now - patternAt, chosen, (255 - gas) / 255f);
    }

    private void run() {
        byte[] a = new byte[8], d = new byte[8];
        int last = 0, lastSent = -1;
        StringBuilder trace = null; long traceUntil = 0; int min = 0, max = 0, before = 0;
        while (running) {
            try (FileInputStream analog = new FileInputStream("/dev/umidokey3");
                 FileInputStream digital = new FileInputStream("/dev/umidokey")) {
                deviceError = null;
                while (running) {
                    long now = SystemClock.uptimeMillis();
                    if (analog.read(a) >= 3) { gas = a[1] & 0xff; wheel = a[2] & 0xff; }
                    if (digital.read(d) >= 2) {
                        int raw = (d[0] & 0xff) | (d[1] & 0xff) << 8;
                        if (buttons.update(now, raw)) runOnUiThread(this::finish);
                        pressed(raw & ~last);
                        last = raw;
                    }
                    motor.setLevel(intended());

                    // A pulse from the command line: how far did the wheel move while it was on?
                    if (trace == null && now < pulseUntil && now >= pulseFrom - 200) {
                        trace = new StringBuilder(); traceUntil = pulseUntil + 500; min = max = before = wheel;
                    }
                    if (trace != null) {
                        min = Math.min(min, wheel); max = Math.max(max, wheel);
                        if (motor.lastLevel != lastSent) { lastSent = motor.lastLevel; trace.append(" [").append(lastSent).append(']'); }
                        trace.append(' ').append(wheel);
                        if (now > traceUntil) {
                            Log.i(TAG, "pulse level " + pulseLevel + ": wheel before " + before + ", min " + min + ", max " + max
                                    + ", connected " + motor.connected + ", result " + motor.lastResult + ", commands " + motor.commands + ", error " + motor.error);
                            Log.i(TAG, "trace" + trace);
                            trace = null;
                        }
                    }
                    Thread.sleep(10);
                }
            } catch (Throwable t) {
                Log.e(TAG, "controls", t);
                deviceError = "Can't read the controls: " + t.getMessage();
                SystemClock.sleep(500);
            }
        }
    }

    /** The lever is geared the other way round: down is up a gear, so down is stronger. */
    private void pressed(int now) {
        if ((now & Buttons.SHIFT_DOWN) != 0) chosen = Math.min(WheelMotor.MAX_LEVEL, chosen + 1);
        if ((now & Buttons.SHIFT_UP) != 0) chosen = Math.max(0, chosen - 1);
        if ((now & Buttons.VIEW) != 0) { pattern = Pattern.values()[(pattern.ordinal() + 1) % Pattern.values().length]; patternAt = SystemClock.uptimeMillis(); }
        if ((now & Buttons.START) != 0) {
            int i = 0;
            while (i < INTERVALS.length && INTERVALS[i] != motor.minIntervalMs) i++;
            motor.minIntervalMs = Pattern.interval = INTERVALS[(i + 1) % INTERVALS.length];
        }
        if ((now & Buttons.LIVE) != 0) { chosen = 0; pattern = Pattern.HOLD; pulseUntil = 0; }
    }

    /** A keyboard works too: Esc or Back exits. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN) return super.dispatchKeyEvent(e);
        String dev = e.getDevice() == null ? "" : e.getDevice().getName();
        if (dev.startsWith("umidokey") || dev.equals("robot")) return true;   // run() has these
        if (e.getAction() == KeyEvent.ACTION_UP && (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE)) finish();
        return true;
    }
}
