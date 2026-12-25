package com.kaddington.wheelbridge;

/** Run by build.sh. */
public class WheelModeTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] a) {
        for (WheelMode m : WheelMode.ALL) {
            check(m.shape(0) == 0, m.name + " centre");
            check(m.shape(32767) == 32767 && m.shape(-32767) == -32767, m.name + " full lock");
            for (int v = 1; v <= 32767; v++) {
                check(m.shape(v) >= m.shape(v - 1), m.name + " never goes backwards");
                check(m.shape(-v) == -m.shape(v), m.name + " same both ways");
            }
            double s = 0;
            int ms = 0;
            while (s != 32767 && ms < 5000) { double n = m.smooth(s, 32767, 4); check(n >= s && n <= 32767, m.name + " overshoot"); s = n; ms += 4; }
            check(s == 32767, m.name + " reaches full lock");
            check(m.smoothMs == 0 ? ms == 4 : ms < 500, m.name + " settles in " + ms + " ms");
            while (s != 0 && ms < 10000) { s = m.smooth(s, 0, 4); ms += 4; }
            check(s == 0, m.name + " returns to centre");
            System.out.printf("%-18s half turn %d%%%n", m.name, Math.round(m.shape(16384) / 327.67));
        }
        System.out.println("all passed");
    }
}
