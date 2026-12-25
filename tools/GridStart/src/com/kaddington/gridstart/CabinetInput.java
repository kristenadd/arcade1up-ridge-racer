package com.kaddington.gridstart;

import android.os.Handler;
import android.os.SystemClock;

import java.io.FileInputStream;

/**
 * Reads the cabinet's controls straight from the devices, as the stock launcher and
 * games do: /dev/umidokey3 (4 bytes: brake, gas, wheel, 0) and /dev/umidokey
 * (P1 16-bit little-endian button bits). Posts menu events on the UI handler.
 *
 * Off the cabinet (an emulator, a phone) the devices don't exist; then
 * {@link #alive()} stays false and the activity uses key events instead.
 */
final class CabinetInput implements Runnable {
    enum Ev { LEFT, RIGHT, GAS, BRAKE, START, VIEW, LIVE, SHIFT_UP, SHIFT_DOWN }

    interface Listener { void onInput(Ev e); }

    static final int RAW_START = 0x0020, RAW_SHIFT_UP = 0x0040, RAW_VIEW = 0x0080,
            RAW_LIVE = 0x0200, RAW_SHIFT_DOWN = 0x4000;

    // The wheel turns about 120° each way; these are fractions of that.
    static final float WHEEL_ON = 0.22f, WHEEL_OFF = 0.12f;
    static final long REPEAT_FIRST_MS = 380, REPEAT_SLOW_MS = 260, REPEAT_FAST_MS = 60;
    static final float PEDAL_ON = 0.40f, PEDAL_OFF = 0.20f;

    private final Handler ui;
    private final Listener listener;
    private volatile boolean running;
    private volatile long lastRead;
    private Thread thread;

    /**
     * Learns how far a pedal goes: the lowest raw value held counts as fully pressed.
     * A lower value must last FLOOR_READS reads, and the floor never drops below
     * FLOOR_MIN. Without that, one stray reading near 0 put the 40% threshold out of
     * reach of a normal press (about 155 raw) until Grid Start restarted.
     */
    static final class PedalRange {
        static final int FLOOR_START = 120, FLOOR_MIN = 90, FLOOR_READS = 5;
        int floor = FLOOR_START;
        private int lower, highest;

        float read(int raw) {
            if (raw >= floor) { lower = 0; highest = 0; }
            else {
                highest = Math.max(highest, raw);
                if (++lower >= FLOOR_READS) { floor = Math.max(FLOOR_MIN, highest); lower = 0; highest = 0; }
            }
            return pedal(raw, floor);
        }
    }

    private final PedalRange gasRange = new PedalRange(), brakeRange = new PedalRange();

    // Edge state
    private boolean gasOn, brakeOn;
    private int wheelDir;
    private long nextRepeat;
    private int buttons;
    /** After a game exits, every control must be released once before it counts. */
    private volatile boolean needRelease = true;
    /** The wheel alone must come back to the centre before it counts. */
    private volatile boolean needCentre;

    CabinetInput(Handler ui, Listener l) { this.ui = ui; this.listener = l; }

    boolean alive() { return SystemClock.uptimeMillis() - lastRead < 1000; }

    void start() {
        if (running) return;
        running = true;
        needRelease = true;
        thread = new Thread(this, "CabinetInput");
        thread.start();
    }

    void stop() {
        running = false;
        if (thread != null) thread.interrupt();
        thread = null;
    }

    @Override public void run() {
        FileInputStream analog = null, digital = null;
        byte[] a = new byte[8], d = new byte[8];
        long lastOpen = 0;
        while (running) {
            long now = SystemClock.uptimeMillis();
            if ((analog == null || digital == null) && now - lastOpen > 2000) {
                lastOpen = now;
                try { if (analog == null) analog = new FileInputStream("/dev/umidokey3"); } catch (Exception e) { analog = null; }
                try { if (digital == null) digital = new FileInputStream("/dev/umidokey"); } catch (Exception e) { digital = null; }
            }
            if (analog == null && digital == null) { sleep(500); continue; }
            int brake = 255, gas = 255, wheel = 128, raw = 0;
            boolean ok = false;
            try {
                if (analog != null && analog.read(a) >= 3) {
                    brake = a[0] & 0xff; gas = a[1] & 0xff; wheel = a[2] & 0xff; ok = true;
                }
            } catch (Exception e) { close(analog); analog = null; }
            try {
                if (digital != null && digital.read(d) >= 2) { raw = (d[0] & 0xff) | (d[1] & 0xff) << 8; ok = true; }
            } catch (Exception e) { close(digital); digital = null; }
            if (ok) { lastRead = now; step(now, brake, gas, wheel, raw); }
            sleep(8);
        }
        close(analog);
        close(digital);
    }

    private void step(long now, int brakeRaw, int gasRaw, int wheelRaw, int raw) {
        float gas = gasRange.read(gasRaw), brake = brakeRange.read(brakeRaw);
        float wheel = (wheelRaw - 128) / 127f;
        float aw = Math.abs(wheel);

        if (needRelease) {
            if (gas < PEDAL_OFF && brake < PEDAL_OFF && aw < WHEEL_OFF && raw == 0) {
                needRelease = false;
                gasOn = brakeOn = false; wheelDir = 0; buttons = 0;
            }
            return;
        }

        boolean g = gasOn ? gas > PEDAL_OFF : gas > PEDAL_ON;
        if (g && !gasOn) post(Ev.GAS);
        gasOn = g;
        boolean b = brakeOn ? brake > PEDAL_OFF : brake > PEDAL_ON;
        if (b && !brakeOn) post(Ev.BRAKE);
        brakeOn = b;

        // Wheel: a step as it passes the threshold, then repeats that speed up with lock.
        int dir = wheelDir != 0 ? (aw > WHEEL_OFF ? (wheel < 0 ? -1 : 1) : 0)
                                : (aw > WHEEL_ON ? (wheel < 0 ? -1 : 1) : 0);
        if (needCentre) {
            if (aw < WHEEL_OFF) needCentre = false;
            dir = 0;
        }
        if (dir != 0 && dir != wheelDir) {
            post(dir < 0 ? Ev.LEFT : Ev.RIGHT);
            nextRepeat = now + REPEAT_FIRST_MS;
        } else if (dir != 0 && now >= nextRepeat) {
            post(dir < 0 ? Ev.LEFT : Ev.RIGHT);
            float t = Math.min(1f, Math.max(0f, (aw - WHEEL_ON) / (0.85f - WHEEL_ON)));
            nextRepeat = now + (long) (REPEAT_SLOW_MS + (REPEAT_FAST_MS - REPEAT_SLOW_MS) * t);
        }
        wheelDir = dir;

        int pressed = raw & ~buttons;
        buttons = raw;
        if ((pressed & RAW_START) != 0) post(Ev.START);
        if ((pressed & RAW_VIEW) != 0) post(Ev.VIEW);
        if ((pressed & RAW_LIVE) != 0) post(Ev.LIVE);
        if ((pressed & RAW_SHIFT_UP) != 0) post(Ev.SHIFT_UP);
        if ((pressed & RAW_SHIFT_DOWN) != 0) post(Ev.SHIFT_DOWN);
    }

    /** Ignore whatever is held until everything has been let go (call on resume). */
    void requireRelease() { needRelease = true; }

    /** Ignore the wheel until it's back at the centre (call when what it changes changes). */
    void requireWheelCentre() { needCentre = true; }

    static float pedal(int raw, int floor) {
        int range = 255 - floor;
        if (range < 40) return 0f;
        float v = (255 - raw - 6) / (float) (range - 6);
        return v < 0 ? 0 : v > 1 ? 1 : v;
    }

    private void post(final Ev e) {
        ui.post(new Runnable() { public void run() { listener.onInput(e); } });
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    private static void close(FileInputStream s) {
        try { if (s != null) s.close(); } catch (Exception ignored) { }
    }
}
