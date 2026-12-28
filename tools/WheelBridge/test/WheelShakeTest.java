package com.kaddington.wheelbridge;

/** Run by build.sh. */
public class WheelShakeTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    /** Ticks until it's still, with no more forces from the game. */
    static int fade(WheelShake w) {
        float last = 2;
        for (int n = 0; n < 1000; n++) {
            float v = w.tick();
            check(v <= last, w.name + " fades");
            last = v;
            if (w.still()) { check(v == 0, w.name + " ends at 0"); return n; }
        }
        throw new AssertionError(w.name + " never stops");
    }

    public static void main(String[] a) {
        for (String s : new String[] {"off", "", "loud", null}) check(WheelShake.named(s) == null, s + " is off");
        float peak = 0;
        for (String s : new String[] {"weak", "normal", "strong"}) {
            WheelShake w = WheelShake.named(s);
            check(w.still() && w.tick() == 0, s + " starts still");
            w.force(255);
            float v = w.tick();
            check(v > peak && v <= 1, s + " is stronger than the last");
            peak = v;
            for (int i = 0; i < 100; i++) { w.force(255); check(w.tick() == v, s + " holds"); }
            int n = fade(w);      // the game stopped sending
            check(n < 100, s + " stops after " + n + " ticks");
            w.force(999); check(w.tick() <= 1, s + " limits a bad force");
            w.force(0); fade(w);
            System.out.printf("%-7s peak %.2f, still after %d ticks%n", s, v, n);
        }
        System.out.println("all passed");
    }
}
