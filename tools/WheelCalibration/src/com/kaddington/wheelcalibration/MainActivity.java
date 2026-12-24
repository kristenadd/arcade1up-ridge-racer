package com.kaddington.wheelcalibration;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.WindowManager;

import java.io.FileInputStream;

/**
 * A live test of the cabinet's wheel, pedals and buttons: the wheel in degrees and
 * the pedals in percent, with /dev/umidokey3's raw bytes (brake, gas, wheel) underneath, and
 * each button as it's pressed, from /dev/umidokey. Hold START + LIVE to exit.
 */
public class MainActivity extends Activity {
    static final String TAG = "WheelTest";

    volatile int brake = 255, gas = 255, wheel = 128, pressed;
    volatile String deviceError;
    final Buttons buttons = new Buttons();
    private volatile boolean running;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(new Panel(this));
    }

    @Override protected void onResume() {
        super.onResume();
        running = true;
        new Thread(this::read, "controls").start();
    }

    @Override protected void onPause() { running = false; super.onPause(); }

    private void read() {
        byte[] a = new byte[8], d = new byte[8];
        while (running) {
            try (FileInputStream analog = new FileInputStream("/dev/umidokey3");
                 FileInputStream digital = new FileInputStream("/dev/umidokey")) {
                deviceError = null;
                while (running) {
                    if (analog.read(a) >= 3) { brake = a[0] & 0xff; gas = a[1] & 0xff; wheel = a[2] & 0xff; }
                    if (digital.read(d) >= 2) {
                        pressed = (d[0] & 0xff) | (d[1] & 0xff) << 8;
                        if (buttons.update(SystemClock.uptimeMillis(), pressed)) runOnUiThread(this::finish);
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

    /** A keyboard works too, for use off the cabinet: Esc or Back exits. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN) return super.dispatchKeyEvent(e);
        String dev = e.getDevice() == null ? "" : e.getDevice().getName();
        if (dev.startsWith("umidokey") || dev.equals("robot")) return true;   // read() has these
        if (e.getAction() == KeyEvent.ACTION_UP && (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE)) { finish(); return true; }
        return true;
    }
}
