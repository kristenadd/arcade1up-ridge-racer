package com.kaddington.wheelcalibration;

/** Run with test/run.sh. */
public class CalibrationTest {
    static void eq(Object want, Object got) {
        if (!String.valueOf(want).equals(String.valueOf(got))) throw new AssertionError("want " + want + ", got " + got);
    }
    static void yes(boolean b) { if (!b) throw new AssertionError(); }

    public static void main(String[] a) {
        Calibration f = new Calibration();
        eq(-135f, f.degrees(0)); eq(0f, f.degrees(128)); eq(0f, f.degrees(130)); eq(135f, f.degrees(255));
        eq(0f, f.gas(255)); eq(0f, f.gas(253)); eq(100f, f.gas(0)); eq(100f, f.brake(0));

        // This cabinet's gas only gets down to about 153: 40% before, 100% after
        yes(Math.abs(f.gas(153) - 39.5) < 1);
        Calibration c = new Calibration();
        int[] read = {6, 250, 126, 2, 255, 153, 255};
        for (int i = 0; i < read.length; i++) eq(null, c.record(i, read[i]));
        eq(-135f, c.degrees(6)); eq(-135f, c.degrees(0)); eq(135f, c.degrees(250)); eq(0f, c.degrees(126));
        eq(100f, c.gas(153)); eq(100f, c.gas(140)); eq(0f, c.gas(255)); eq(100f, c.brake(2));
        yes(Math.abs(c.gas(203) - 50) < 1);
        // Always moves one way across the range
        for (int i = 1; i < 256; i++) yes(c.degrees(i) >= c.degrees(i - 1) && c.gas(i) <= c.gas(i - 1));

        eq("6,250,126,2,255,153,255", c.save());
        eq(c.save(), Calibration.load(c.save()).save());
        for (String bad : new String[] {"", "1,2,3", "x,250,126,2,255,153,255", "6,250,126,2,255,250,255"}) eq(null, Calibration.load(bad));

        // Refused readings change nothing
        Calibration q = new Calibration();
        eq(null, q.record(Calibration.LEFT, 5));
        yes(q.record(Calibration.RIGHT, 20) != null); eq(255, q.v[Calibration.RIGHT]);
        eq(null, q.record(Calibration.RIGHT, 250));
        yes(q.record(Calibration.CENTRE, 10) != null && q.record(Calibration.CENTRE, 245) != null);
        eq(null, q.record(Calibration.BRAKE_DOWN, 250)); yes(q.record(Calibration.BRAKE_UP, 255) != null);

        Calibration.Recent n = new Calibration.Recent();
        for (int i = 0; i < 11; i++) n.add(255, 255, 128);
        eq(-1, n.steady(Calibration.WHEEL)); n.add(255, 255, 129); eq(128, n.steady(Calibration.WHEEL));
        n.add(255, 255, 160); eq(-1, n.steady(Calibration.WHEEL)); eq(255, n.steady(Calibration.GAS));

        // Buttons. Held when the app opens: nothing until it's let go
        Buttons b = new Buttons();
        int S = Buttons.START, L = Buttons.LIVE;
        eq(0, b.update(0, S)); eq(0, b.update(5000, S)); eq(0, b.update(5100, 0));
        // Tap, hold, and nothing extra when a hold is let go
        b.update(6000, S); eq(Buttons.TAP_START, b.update(6200, 0));
        b.update(7000, S); eq(0, b.update(7900, S)); yes(b.startHold > .8); eq(Buttons.HOLD_START, b.update(8000, S));
        eq(0, b.update(9500, S)); eq(0, b.update(9600, 0));
        b.update(10000, L); eq(Buttons.TAP_LIVE, b.update(10100, 0));
        // START then LIVE: exits, never calibrates or taps
        b.update(11000, S); b.update(11800, S | L); eq(0, b.update(12700, S | L)); eq(Buttons.HOLD_EXIT, b.update(12800, S | L));
        eq(0, b.update(12900, S)); eq(0, b.update(14500, S)); eq(0, b.update(14600, 0));
        // The combo let go early, one at a time, does nothing
        b.update(15000, S | L); eq(0, b.update(15200, S)); eq(0, b.update(16400, S)); eq(0, b.update(16500, 0));
        System.out.println("all passed");
    }
}
