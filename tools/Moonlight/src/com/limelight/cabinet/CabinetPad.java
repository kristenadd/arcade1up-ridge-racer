package com.limelight.cabinet;

/**
 * Turns the cabinet's raw readings and a keyboard's keys into one gamepad. No Android
 * classes here, so test/CabinetPadTest.java can run on the computer that builds it.
 *
 * <pre>
 * wheel                  left stick, left and right
 * brake, gas             left and right trigger (ZL, ZR)
 * lever up, lever down   L (shift down), R (shift up): the shifter gate is inverted
 * START, LIVE, VIEW      Start, Select, Y
 * keyboard arrows        D-pad
 * keyboard Enter         A
 * keyboard Backspace/Esc B
 * </pre>
 */
final class CabinetPad {
    // Moonlight's button flags (ControllerPacket), which are XInput's.
    static final int UP = 0x0001, DOWN = 0x0002, LEFT = 0x0004, RIGHT = 0x0008,
            START = 0x0010, SELECT = 0x0020, L = 0x0100, R = 0x0200,
            A = 0x1000, B = 0x2000, Y = 0x8000;

    // /dev/umidokey, player 1's 16-bit word. Named by the lever's direction, not the gear.
    static final int RAW_START = 0x0020, RAW_LEVER_UP = 0x0040, RAW_VIEW = 0x0080,
            RAW_LIVE = 0x0200, RAW_LEVER_DOWN = 0x4000;

    // Android key codes (KeyEvent)
    private static final int KEY_BACK = 4, KEY_UP = 19, KEY_DOWN = 20, KEY_LEFT = 21, KEY_RIGHT = 22,
            KEY_ENTER = 66, KEY_BACKSPACE = 67, KEY_ESCAPE = 111, KEY_NUMPAD_ENTER = 160;

    static final int WHEEL_CENTRE = 128, WHEEL_DEADZONE = 2;

    static int buttons(int raw) {
        int b = 0;
        if ((raw & RAW_START) != 0) b |= START;
        if ((raw & RAW_LIVE) != 0) b |= SELECT;
        if ((raw & RAW_VIEW) != 0) b |= Y;
        if ((raw & RAW_LEVER_UP) != 0) b |= L;
        if ((raw & RAW_LEVER_DOWN) != 0) b |= R;
        return b;
    }

    /** The button a keyboard key presses, or 0 if it stays a keyboard key. */
    static int buttonForKey(int keyCode) {
        switch (keyCode) {
            case KEY_UP: return UP;
            case KEY_DOWN: return DOWN;
            case KEY_LEFT: return LEFT;
            case KEY_RIGHT: return RIGHT;
            case KEY_ENTER: case KEY_NUMPAD_ENTER: return A;
            // Android's own Back key is what some keyboards send for Esc.
            case KEY_BACKSPACE: case KEY_ESCAPE: case KEY_BACK: return B;
            default: return 0;
        }
    }

    /** 0 = full left, 128 = centre, 255 = full right, to a stick's -32767..32767. */
    static short stick(int wheel) {
        int d = wheel - WHEEL_CENTRE;
        if (Math.abs(d) <= WHEEL_DEADZONE) return 0;
        return (short) Math.max(-32767, Math.round(d / (d < 0 ? 128f : 127f) * 32767));
    }

    /**
     * A pedal rests at 255 and falls as it's pressed, but how far it falls varies. This
     * learns it: the lowest value held for a while counts as fully pressed. One stray
     * reading near 0 doesn't, or a normal press could never reach full again.
     */
    static final class Pedal {
        static final int REST_DEADZONE = 6, FLOOR_START = 155, FLOOR_MIN = 90, FLOOR_READS = 10;
        int floor;
        private int lower, highest;

        Pedal(int savedFloor) { floor = Math.max(FLOOR_MIN, Math.min(FLOOR_START, savedFloor)); }

        float read(int raw) {
            if (raw >= floor) {
                lower = highest = 0;
            } else {
                highest = Math.max(highest, raw);
                if (++lower >= FLOOR_READS) {
                    floor = Math.max(FLOOR_MIN, highest);
                    lower = highest = 0;
                }
            }
            float v = (255 - raw - REST_DEADZONE) / (float) (255 - floor - REST_DEADZONE);
            return Math.max(0f, Math.min(1f, v));
        }
    }

    /** A trigger's 0..255, as the signed byte Moonlight sends. */
    static byte trigger(float pedal) { return (byte) Math.round(pedal * 255); }

    private CabinetPad() { }
}
