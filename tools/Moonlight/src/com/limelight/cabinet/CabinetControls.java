package com.limelight.cabinet;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.widget.Toast;

import com.limelight.binding.input.ControllerHandler;

import java.io.FileInputStream;

/**
 * The Arcade1Up cabinet's controls. Reads /dev/umidokey3 (brake, gas, wheel) and
 * /dev/umidokey (the buttons) directly, which needs targetSdk 25 or lower.
 *
 * <p>While streaming, they and a keyboard's arrows, Enter, Backspace and Esc make up one
 * gamepad, player 1 (see {@link CabinetPad}). START + LIVE held for a second leaves the
 * stream when they're let go.
 *
 * <p>Everywhere else they work Moonlight's menus as they do Grid Start's: the wheel moves
 * left and right, gas chooses, brake goes back. The lever (up and down) and START (choose)
 * already do that as the "robot" device's ordinary keys.
 *
 * <p>Key events from umidokey2 are ignored everywhere.
 */
public final class CabinetControls implements Runnable {
    static final String TAG = "CabinetControls";
    private static final String IGNORED = "umidokey2", BUTTONS = "robot";
    private static final long POLL_MS = 4, EXIT_HOLD_MS = 1000;
    private static final int EXIT_COMBO = CabinetPad.RAW_START | CabinetPad.RAW_LIVE;

    private static CabinetControls instance;

    static void init(Context c) { instance = new CabinetControls(c); }

    public static CabinetControls get() { return instance; }

    private final Context context;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final boolean present;
    private volatile Thread thread;
    private volatile boolean running;
    private volatile boolean streaming;

    // Main thread only: the stream's gamepad
    private ControllerHandler handler;
    private Activity game;
    private int padButtons, keyButtons, sentButtons;
    private short padStick;
    private byte padBrake, padGas;

    private CabinetControls(Context c) {
        context = c;
        prefs = c.getSharedPreferences("cabinet", Context.MODE_PRIVATE);
        FileInputStream f = open("/dev/umidokey3");
        present = f != null;
        close(f);
        Log.i(TAG, present ? "cabinet controls found" : "no cabinet controls here");
    }

    /** Whether this is the cabinet. If not, Moonlight is left as it is. */
    public boolean present() { return present; }

    // ------------------------------------------------------------------ events from Android

    private static boolean from(String name, InputDevice d) { return d != null && name.equals(d.getName()); }

    public static boolean isIgnored(KeyEvent e) { return from(IGNORED, e.getDevice()); }

    public static boolean isIgnored(MotionEvent e) { return from(IGNORED, e.getDevice()); }

    /**
     * A key while streaming. True if it was the gamepad's, or one to ignore; then Moonlight
     * must not handle it as well.
     */
    public boolean onStreamKey(KeyEvent e) {
        if (isIgnored(e)) return true;
        if (!present || !streaming) return false;
        // The cabinet's buttons, already read from /dev/umidokey. Its volume keys still work.
        if (from(BUTTONS, e.getDevice())) {
            int k = e.getKeyCode();
            return k != KeyEvent.KEYCODE_VOLUME_UP && k != KeyEvent.KEYCODE_VOLUME_DOWN
                    && k != KeyEvent.KEYCODE_VOLUME_MUTE;
        }
        // A real gamepad keeps its own mapping, and joins player 1 below. A right mouse click
        // can arrive as Back.
        if (isGamepad(e.getDevice()) || !e.isFromSource(InputDevice.SOURCE_KEYBOARD)) return false;
        int b = CabinetPad.buttonForKey(e.getKeyCode());
        if (b == 0) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            // With Ctrl, Alt or Windows held it's a shortcut for the PC.
            if ((keyButtons & b) == 0 && (e.isCtrlPressed() || e.isAltPressed() || e.isMetaPressed())) return false;
            if ((keyButtons & b) == 0) { keyButtons |= b; report(); }
            return true;
        }
        if ((keyButtons & b) == 0) return false;
        keyButtons &= ~b;
        report();
        return true;
    }

    private static boolean isGamepad(InputDevice d) {
        return d == null || d.supportsSource(InputDevice.SOURCE_GAMEPAD)
                || d.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_JOYSTICK) != null;
    }

    /** Keys held when a window loses the focus may never be reported as released. */
    void focusLost() {
        if (keyButtons != 0) { keyButtons = 0; report(); }
    }

    // ------------------------------------------------------------------ the stream (main thread)

    public void streamStarted(Activity a, ControllerHandler h) {
        if (!present) return;
        game = a;
        handler = h;
        keyButtons = 0;
        streaming = true;
        report();   // so the PC sees the gamepad before anything is touched
        Log.i(TAG, "stream started: cabinet is gamepad 1");
    }

    public void streamEnded() {
        if (!streaming) return;
        streaming = false;
        handler = null;
        game = null;
        Log.i(TAG, "stream ended");
    }

    private void report() {
        if (handler == null) return;
        int buttons = padButtons | keyButtons;
        if (buttons != sentButtons) {
            sentButtons = buttons;
            Log.d(TAG, String.format("gamepad: buttons 0x%04x stick %d ZL %d ZR %d",
                    buttons, padStick, padBrake & 0xff, padGas & 0xff));
        }
        handler.reportOscState(buttons, padStick, (short) 0, (short) 0, (short) 0,
                padBrake, padGas);
    }

    // ------------------------------------------------------------------ the reader

    void resume() {
        if (!present || running) return;
        running = true;
        thread = new Thread(this, "CabinetControls");
        thread.start();
    }

    void pause() {
        running = false;
        if (thread != null) {
            thread.interrupt();
            try { thread.join(200); } catch (InterruptedException ignored) { }
        }
        thread = null;
    }

    @Override public void run() {
        Thread me = Thread.currentThread();
        CabinetPad.Pedal gas = new CabinetPad.Pedal(prefs.getInt("gasFloor", 255));
        CabinetPad.Pedal brake = new CabinetPad.Pedal(prefs.getInt("brakeFloor", 255));
        FileInputStream analog = null, digital = null;
        byte[] a = new byte[8], d = new byte[8];
        Menu menu = new Menu();
        int lastButtons = -1, lastStick = 0, lastBrake = 0, lastGas = 0;
        long comboSince = 0;
        boolean exiting = false;
        while (running && thread == me) {
            if (analog == null) analog = open("/dev/umidokey3");
            if (digital == null) digital = open("/dev/umidokey");
            int raw = 0, wheel = CabinetPad.WHEEL_CENTRE, b = 255, g = 255;
            try {
                if (analog != null && analog.read(a) >= 3) { b = a[0] & 0xff; g = a[1] & 0xff; wheel = a[2] & 0xff; }
            } catch (Exception e) { close(analog); analog = null; }
            try {
                if (digital != null && digital.read(d) >= 2) raw = (d[0] & 0xff) | (d[1] & 0xff) << 8;
            } catch (Exception e) { close(digital); digital = null; }

            float gasNow = gas.read(g), brakeNow = brake.read(b);
            final short stick = CabinetPad.stick(wheel);
            long now = SystemClock.uptimeMillis();
            if (streaming) {
                menu.needRelease = true;
                final int buttons = CabinetPad.buttons(raw);
                final byte lt = CabinetPad.trigger(brakeNow), rt = CabinetPad.trigger(gasNow);
                if (buttons != lastButtons || stick != lastStick || lt != lastBrake || rt != lastGas) {
                    lastButtons = buttons; lastStick = stick; lastBrake = lt; lastGas = rt;
                    main.post(() -> {
                        padButtons = buttons; padStick = stick; padBrake = lt; padGas = rt;
                        report();
                    });
                }
                if ((raw & EXIT_COMBO) == EXIT_COMBO) {
                    if (comboSince == 0) comboSince = now;
                    else if (!exiting && now - comboSince >= EXIT_HOLD_MS) {
                        exiting = true;
                        main.post(() -> Toast.makeText(context, "Let go to leave the stream", Toast.LENGTH_SHORT).show());
                    }
                } else {
                    comboSince = 0;
                    // Once both are up, or START would press Enter on whatever comes next.
                    if (exiting && (raw & EXIT_COMBO) == 0) {
                        exiting = false;
                        main.post(() -> { if (game != null) game.finish(); });
                    }
                }
            } else {
                comboSince = 0;
                exiting = false;
                lastButtons = -1;
                menu.step(now, stick / 32767f, gasNow, brakeNow);
            }
            SystemClock.sleep(streaming ? POLL_MS : 2 * POLL_MS);
        }
        close(analog);
        close(digital);
        prefs.edit().putInt("gasFloor", gas.floor).putInt("brakeFloor", brake.floor).apply();
        // Nothing stays pressed on the PC if the reader stops first.
        main.post(() -> { padButtons = 0; padStick = 0; padBrake = padGas = 0; report(); });
    }

    /** The wheel and pedals as the keys that move through Moonlight's own screens. */
    private static final class Menu {
        private static final float WHEEL_ON = 0.22f, WHEEL_OFF = 0.12f, PEDAL_ON = 0.40f, PEDAL_OFF = 0.20f;
        private static final long REPEAT_FIRST_MS = 380, REPEAT_MS = 180;
        private final Instrumentation keys = new Instrumentation();
        /** What was held as this screen opened doesn't count until it's let go. */
        boolean needRelease = true;
        private boolean gasOn, brakeOn;
        private int dir;
        private long repeatAt;

        void step(long now, float wheel, float gas, float brake) {
            float turn = Math.abs(wheel);
            if (needRelease) {
                if (gas < PEDAL_OFF && brake < PEDAL_OFF && turn < WHEEL_OFF) {
                    needRelease = gasOn = brakeOn = false;
                    dir = 0;
                }
                return;
            }
            boolean g = gas > (gasOn ? PEDAL_OFF : PEDAL_ON), b = brake > (brakeOn ? PEDAL_OFF : PEDAL_ON);
            boolean gasPressed = g && !gasOn, brakePressed = b && !brakeOn;
            gasOn = g;
            brakeOn = b;
            int d = turn > (dir != 0 ? WHEEL_OFF : WHEEL_ON) ? (wheel < 0 ? -1 : 1) : 0;
            boolean turned = d != 0 && (d != dir || now >= repeatAt);
            if (turned) repeatAt = now + (d != dir ? REPEAT_FIRST_MS : REPEAT_MS);
            dir = d;
            if (gasPressed) press(KeyEvent.KEYCODE_ENTER);
            if (brakePressed) press(KeyEvent.KEYCODE_BACK);
            if (turned) press(d < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT);
        }

        private void press(int key) {
            // Android only lets an app send keys to its own windows, and refuses if another is in front.
            try { keys.sendKeyDownUpSync(key); }
            catch (RuntimeException e) { Log.w(TAG, "menu key " + key + ": " + e); }
        }
    }

    private static FileInputStream open(String path) {
        try { return new FileInputStream(path); } catch (Exception e) { return null; }
    }

    private static void close(FileInputStream f) {
        try { if (f != null) f.close(); } catch (Exception ignored) { }
    }
}
