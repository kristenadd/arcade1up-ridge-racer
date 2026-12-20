package com.kaddington.wheeltest;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.io.FileInputStream;
import java.util.ArrayDeque;

/**
 * Shows live values from the cabinet's raw control devices:
 *   /dev/umidokey3 : returns 4 bytes per read  [0]=brake [1]=gas [2]=wheel [3]=unknown
 *                    (at rest: 255,255,128 -> pedals rest at 255, wheel centre 128)
 *   /dev/umidokey  : 4 bytes  P1 mask (16-bit LE), P2 mask (16-bit LE)
 * plus every Android KeyEvent / joystick MotionEvent that arrives.
 * Also logs to logcat under tag "WheelTest" so values can be read over ADB.
 */
public class MainActivity extends Activity {
    static final String TAG = "WheelTest";

    volatile int brake = -1, gas = -1, wheel = -1;
    volatile int wMin = 255, wMax = 0, gMin = 255, gMax = 0, bMin = 255, bMax = 0;
    volatile int p1 = -1, p2 = -1;
    volatile String analogErr = null, keyErr = null;
    volatile long analogReads = 0;
    volatile int lastN = -1, extra = -1;
    final ArrayDeque<String> events = new ArrayDeque<>();
    volatile boolean running;
    Panel panel;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        panel = new Panel(this);
        setContentView(panel);
    }

    @Override protected void onResume() {
        super.onResume();
        running = true;
        new Thread(this::analogLoop, "umidokey3").start();
        new Thread(this::buttonLoop, "umidokey").start();
        panel.postInvalidate();
    }

    @Override protected void onPause() {
        running = false;
        super.onPause();
    }

    void analogLoop() {
        byte[] buf = new byte[8];
        long lastLog = 0;
        try (FileInputStream in = new FileInputStream("/dev/umidokey3")) {
            while (running) {
                int n = in.read(buf, 0, 8);
                lastN = n;
                if (n >= 3) {
                    extra = n >= 4 ? (buf[3] & 0xff) : -1;
                    brake = buf[0] & 0xff; gas = buf[1] & 0xff; wheel = buf[2] & 0xff;
                    analogReads++;
                    wMin = Math.min(wMin, wheel); wMax = Math.max(wMax, wheel);
                    gMin = Math.min(gMin, gas);   gMax = Math.max(gMax, gas);
                    bMin = Math.min(bMin, brake); bMax = Math.max(bMax, brake);
                } else {
                    analogErr = "short read: " + n;
                }
                long now = System.currentTimeMillis();
                if (now - lastLog > 250) {
                    lastLog = now;
                    Log.i(TAG, "analog n=" + n + " brake=" + brake + " gas=" + gas + " wheel=" + wheel + " byte3=" + extra);
                }
                Thread.sleep(16);
            }
        } catch (Throwable t) {
            analogErr = t.toString();
            Log.e(TAG, "umidokey3", t);
        }
    }

    void buttonLoop() {
        byte[] buf = new byte[4];
        int lastP1 = -2, lastP2 = -2;
        try (FileInputStream in = new FileInputStream("/dev/umidokey")) {
            while (running) {
                int n = in.read(buf, 0, 4);
                if (n == 4) {
                    p1 = (buf[0] & 0xff) | ((buf[1] & 0xff) << 8);
                    p2 = (buf[2] & 0xff) | ((buf[3] & 0xff) << 8);
                    if (p1 != lastP1 || p2 != lastP2) {
                        Log.i(TAG, String.format("raw buttons p1=0x%04x p2=0x%04x", p1, p2));
                        lastP1 = p1; lastP2 = p2;
                    }
                } else {
                    keyErr = "short read: " + n;
                    Log.i(TAG, "buttons short read n=" + n);
                }
                Thread.sleep(16);
            }
        } catch (Throwable t) {
            keyErr = t.toString();
            Log.e(TAG, "umidokey", t);
        }
    }

    void addEvent(String s) {
        Log.i(TAG, s);
        synchronized (events) {
            events.addFirst(s);
            while (events.size() > 12) events.removeLast();
        }
    }

    static String dev(InputDevice d) { return d == null ? "?" : d.getName(); }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        // Keyboard Esc arrives as KEYCODE_ESCAPE, not BACK, so accept both to exit.
        int kc = e.getKeyCode();
        if ((kc == KeyEvent.KEYCODE_BACK || kc == KeyEvent.KEYCODE_ESCAPE) && e.getAction() == KeyEvent.ACTION_UP) {
            finish();
            return true;
        }
        if (e.getRepeatCount() == 0) {
            addEvent((e.getAction() == KeyEvent.ACTION_DOWN ? "DOWN " : "UP   ")
                    + KeyEvent.keyCodeToString(e.getKeyCode()) + " (" + e.getKeyCode() + ")  dev=" + dev(e.getDevice()));
        }
        return true; // swallow so volume etc. don't change while testing
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        StringBuilder sb = new StringBuilder("MOTION dev=" + dev(e.getDevice()));
        for (int axis = 0; axis < 48; axis++) {
            float v = e.getAxisValue(axis);
            if (v != 0f) sb.append(' ').append(MotionEvent.axisToString(axis)).append('=').append(String.format("%.2f", v));
        }
        addEvent(sb.toString());
        return true;
    }

    class Panel extends View {
        final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint bar = new Paint();
        final Paint frame = new Paint();

        Panel(Context c) {
            super(c);
            setBackgroundColor(Color.BLACK);
            text.setColor(Color.WHITE); text.setTextSize(40);
            small.setColor(Color.LTGRAY); small.setTextSize(26);
            frame.setColor(Color.GRAY); frame.setStyle(Paint.Style.STROKE); frame.setStrokeWidth(3);
            setFocusable(true);
        }

        void drawBar(Canvas c, String label, int v, int lo, int hi, float y, int color) {
            float x0 = 40, x1 = getWidth() * 0.62f;
            c.drawText(label, x0, y - 12, text);
            c.drawRect(x0, y, x1, y + 50, frame);
            if (v >= 0) {
                bar.setColor(color);
                c.drawRect(x0, y, x0 + (x1 - x0) * v / 255f, y + 50, bar);
            }
            c.drawText(v < 0 ? "--" : (v + "   (min " + lo + " / max " + hi + ")"), x1 + 20, y + 40, text);
        }

        @Override protected void onDraw(Canvas c) {
            float y = 60;
            c.drawText("Arcade1Up Ridge Racer - wheel & pedal test   (Esc/Back to exit)", 40, y, text);
            y += 90;
            drawBar(c, "WHEEL  (byte 2)", wheel, wMin, wMax, y, Color.rgb(80, 160, 255));
            if (wheel >= 0) { // centre marker
                float x0 = 40, x1 = getWidth() * 0.62f, cx = x0 + (x1 - x0) * 128 / 255f;
                c.drawLine(cx, y - 6, cx, y + 56, text);
            }
            y += 120;
            drawBar(c, "GAS  (byte 1)", gas, gMin, gMax, y, Color.rgb(80, 220, 100));
            y += 120;
            drawBar(c, "BRAKE  (byte 0)", brake, bMin, bMax, y, Color.rgb(240, 80, 80));
            y += 100;
            c.drawText("reads: " + analogReads + "   bytes/read: " + lastN + "   byte3: " + extra + (analogErr != null ? "   /dev/umidokey3 ERROR: " + analogErr : ""), 40, y, small);
            y += 40;
            c.drawText(String.format("/dev/umidokey raw:  P1=0x%04x  P2=0x%04x", Math.max(p1, 0), Math.max(p2, 0))
                    + (keyErr != null ? "   ERROR: " + keyErr : ""), 40, y, small);
            y += 50;
            c.drawText("Android input events (newest first):", 40, y, text);
            y += 10;
            synchronized (events) {
                for (String s : events) { y += 34; c.drawText(s, 40, y, small); }
            }
            if (running) postInvalidateDelayed(33);
        }
    }
}
