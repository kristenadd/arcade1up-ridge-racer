package com.kaddington.wheelcalibration;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

/** Everything on screen, drawn on a 1280 x 960 canvas in Grid Start's colours. */
final class Panel extends View {
    static final int BG = 0xFF070B18, BOX = 0xFF111A33, LINE = 0xFF24304F, ACCENT = 0xFF35D2FF, HILITE = 0xFFFFB627,
            TEXT = 0xFFF2F5FF, DIM = 0xFF8A93B5, WARN = 0xFFFF5A4E, GOOD = 0xFF4ADE80, RED = 0xFFFF6B5E;
    /** Centre of the wheel. */
    static final float CX = 370, CY = 372;

    static final String[] TITLE = {"Turn the wheel all the way LEFT", "Turn the wheel all the way RIGHT",
            "Let go of the wheel", "Press the BRAKE all the way down", "Let go of the BRAKE",
            "Press the GAS all the way down", "Let go of the GAS"};
    static final String[] HINT = {"Hold it there and press START", "Hold it there and press START",
            "Wait for it to stop in the middle, then press START", "Hold it down and press START", "Then press START",
            "Hold it down and press START", "Then press START"};
    static final String[] BUTTON = {"START", "VIEW", "LIVE", "SHIFT DOWN", "SHIFT UP"};
    static final int[] BIT = {Buttons.START, Buttons.VIEW, Buttons.LIVE, Buttons.SHIFT_DOWN, Buttons.SHIFT_UP};

    private final MainActivity m;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Typeface heavy = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC);
    private final Typeface bold = Typeface.create("sans-serif-condensed", Typeface.BOLD);

    Panel(MainActivity m) { super(m); this.m = m; }

    private void text(Canvas c, String s, float x, float y, float size, int colour, Typeface f, Paint.Align a) {
        p.setStyle(Paint.Style.FILL); p.setTypeface(f); p.setTextSize(size); p.setColor(colour); p.setTextAlign(a);
        c.drawText(s, x, y, p);
    }

    private void box(Canvas c, float x0, float y0, float x1, float y1, float round, int colour) {
        p.setStyle(Paint.Style.FILL); p.setColor(colour);
        r.set(x0, y0, x1, y1);
        c.drawRoundRect(r, round, round, p);
    }

    private void arc(Canvas c, float radius, float from, float sweep, float width, int colour) {
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(width); p.setColor(colour);
        r.set(CX - radius, CY - radius, CX + radius, CY + radius);
        c.drawArc(r, from - 90, sweep, false, p);   // 0 is straight up
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(BG);
        float s = Math.min(getWidth() / 1280f, getHeight() / 960f);
        c.translate((getWidth() - 1280 * s) / 2, (getHeight() - 960 * s) / 2);
        c.scale(s, s);
        int step = m.step;
        boolean test = step < 0;
        long now = SystemClock.uptimeMillis();
        int control = test ? -1 : Calibration.CONTROL[Math.min(step, Calibration.STEPS - 1)];

        text(c, test ? "WHEEL & PEDAL TEST" : "CALIBRATION", 50, 72, 42, TEXT, heavy, Paint.Align.LEFT);
        if (test) text(c, m.calibrated ? "CALIBRATED" : "NOT CALIBRATED YET", 1230, 70, 28,
                m.calibrated ? GOOD : HILITE, bold, Paint.Align.RIGHT);
        else text(c, "STEP " + (step + 1) + " OF " + Calibration.STEPS, 1230, 70, 28, ACCENT, bold, Paint.Align.RIGHT);

        wheel(c, test, step, control, now);
        pedal(c, "BRAKE", 750, RED, m.cal.brake(m.brake), test, control == Calibration.BRAKE, step == Calibration.BRAKE_DOWN, now);
        pedal(c, "GAS", 1000, GOOD, m.cal.gas(m.gas), test, control == Calibration.GAS, step == Calibration.GAS_DOWN, now);

        if (test) { link(c); buttons(c); } else instruction(c, step);
        footer(c, test, now);
        postInvalidateOnAnimation();
    }

    private void wheel(Canvas c, boolean test, int step, int control, long now) {
        boolean on = test || control == Calibration.WHEEL;
        float deg = m.cal.degrees(m.wheel);
        arc(c, 256, -135, 270, 16, LINE);
        if (on && deg != 0) arc(c, 256, Math.min(0, deg), Math.abs(deg), 16, ACCENT);
        for (int d = -135; d <= 135; d += 45) {
            double a = Math.toRadians(d);
            float sin = (float) Math.sin(a), cos = (float) Math.cos(a);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(4); p.setColor(on ? DIM : LINE);
            c.drawLine(CX + sin * 268, CY - cos * 268, CX + sin * 282, CY - cos * 282, p);
            if (test && d != 0) text(c, (d > 0 ? "+" : "") + d + "°", CX + sin * 312, CY - cos * 304 + 9, 24, DIM, bold, Paint.Align.CENTER);
        }
        // Where to turn it to, during the walk-through
        if (on && !test) {
            float to = step == Calibration.LEFT ? -135 : step == Calibration.RIGHT ? 135 : 0;
            arc(c, 256, to - 5, 10, 34 + 8 * (float) Math.sin(now / 160.0), HILITE);
        }
        c.save();
        c.rotate(deg, CX, CY);
        int rim = on ? 0xFF4A5674 : 0xFF1C2540, spoke = on ? 0xFFB9C2DA : 0xFF2A3454;
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(34); p.setColor(spoke);
        c.drawLine(CX - 180, CY, CX + 180, CY, p);
        c.drawLine(CX, CY, CX, CY + 180, p);
        p.setStrokeWidth(42); p.setColor(rim);
        c.drawCircle(CX, CY, 195, p);
        p.setStyle(Paint.Style.FILL); p.setColor(rim);
        c.drawCircle(CX, CY, 58, p);
        box(c, CX - 11, CY - 216, CX + 11, CY - 174, 4, on ? HILITE : LINE);
        c.restore();
        if (!test) return;
        int n = Math.round(deg);
        text(c, (n > 0 ? "+" : "") + n + "°", CX, 682, 84, TEXT, bold, Paint.Align.CENTER);
        text(c, n < 0 ? "LEFT" : n > 0 ? "RIGHT" : "CENTER", CX, 718, 28, ACCENT, bold, Paint.Align.CENTER);
    }

    /** Slope of a pedal's plate, released and all the way down. */
    static final float UP = 58, DOWN = 12;

    /** A pedal seen from the side, hinged at the heel: it tilts down to the floor as it's pressed. */
    private void pedal(Canvas c, String name, float x, int colour, float pct, boolean test, boolean asked, boolean down, long now) {
        boolean on = test || asked;
        float hx = x + 24, hy = 440, slope = UP + (DOWN - UP) * pct / 100;
        int metal = on ? 0xFFB9C2DA : 0xFF2A3454, dark = on ? 0xFF4A5674 : 0xFF1C2540;
        box(c, x, 170, x + 230, 500, 16, BOX);
        // How far it can travel
        p.setStyle(Paint.Style.FILL); p.setColor(on ? 0xFF1A2646 : 0xFF141E3A);
        r.set(hx - 194, hy - 194, hx + 194, hy + 194);
        c.drawArc(r, -UP, UP - DOWN, true, p);
        // The floor plate, and the spring under the pedal
        box(c, x + 12, hy + 16, x + 218, hy + 32, 6, dark);
        double a = Math.toRadians(slope);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(10); p.setColor(dark);
        c.drawLine(hx + 112 * (float) Math.cos(a), hy - 112 * (float) Math.sin(a), hx + 128, hy + 18, p);
        plate(c, hx, hy, slope, metal, dark);
        // Where the walk-through wants it
        if (asked) {
            int glow = (int) (130 + 90 * Math.sin(now / 160.0));
            c.save();
            c.rotate(-(down ? DOWN : UP), hx, hy);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(6); p.setColor(glow << 24 | HILITE & 0xFFFFFF);
            r.set(hx - 8, hy - 26, hx + 194, hy + 16);
            c.drawRoundRect(r, 10, 10, p);
            c.restore();
        }
        box(c, x, 520, x + 230, 544, 12, LINE);
        if (on && pct > 0) box(c, x, 520, x + Math.max(24, 230 * pct / 100), 544, 12, colour);
        text(c, name, x + 115, 594, 32, on ? TEXT : LINE, heavy, Paint.Align.CENTER);
        if (test) text(c, Math.round(pct) + "%", x + 115, 678, 72, TEXT, bold, Paint.Align.CENTER);
    }

    private void plate(Canvas c, float hx, float hy, float slope, int metal, int dark) {
        c.save();
        c.rotate(-slope, hx, hy);
        for (int i = 0; i < 6; i++) box(c, hx + 34 + i * 26, hy - 18, hx + 48 + i * 26, hy - 4, 3, dark);
        box(c, hx, hy - 10, hx + 188, hy + 10, 8, metal);
        c.restore();
        p.setStyle(Paint.Style.FILL); p.setColor(dark);
        c.drawCircle(hx, hy, 17, p);
        p.setColor(metal);
        c.drawCircle(hx, hy, 7, p);
    }

    /** The read-only wheel-controller link: whether it connected and what it got back. */
    private void link(Canvas c) {
        WheelLink l = m.link;
        if (l == null) return;
        boolean ok = l.state == WheelLink.State.CONNECTED && l.received > 0;
        int colour = ok ? GOOD : l.state == WheelLink.State.ERROR || l.state == WheelLink.State.NO_SERVICE ? WARN : DIM;
        text(c, "LINK  " + l.status(), 1230, 104, 24, colour, bold, Paint.Align.RIGHT);
        String reply = l.lastReply;
        if (reply != null && !reply.isEmpty())
            text(c, reply.length() > 40 ? reply.substring(0, 40) : reply, 1230, 134, 20, DIM, bold, Paint.Align.RIGHT);
    }

    private void buttons(Canvas c) {
        for (int i = 0; i < BUTTON.length; i++) {
            boolean on = (m.pressed & BIT[i]) != 0;
            float x = 50 + i * 239;
            box(c, x, 746, x + 224, 826, 14, on ? HILITE : BOX);
            text(c, BUTTON[i], x + 112, 797, 32, on ? BG : DIM, bold, Paint.Align.CENTER);
        }
    }

    private void instruction(Canvas c, int step) {
        step = Math.min(step, Calibration.STEPS - 1);
        for (int i = 0; i < Calibration.STEPS; i++)
            box(c, 50 + i * 170, 656, 210 + i * 170, 666, 5, i < step ? GOOD : i == step ? ACCENT : LINE);
        text(c, TITLE[step], 640, 740, 60, TEXT, bold, Paint.Align.CENTER);
        String wrong = m.problem;
        text(c, wrong != null ? wrong : HINT[step], 640, 796, 34, wrong != null ? WARN : HILITE, bold, Paint.Align.CENTER);
    }

    private void footer(Canvas c, boolean test, long now) {
        String note = m.deviceError != null ? m.deviceError
                : test && m.savedAt != 0 && now - m.savedAt < 6000 ? "Calibration saved for this screen. Try it out!" : null;
        if (note != null) {
            box(c, 50, 852, 1230, 932, 14, m.deviceError != null ? WARN : GOOD);
            text(c, note, 640, 903, 36, BG, bold, Paint.Align.CENTER);
            if (m.buttons.exitHold == 0 && m.buttons.startHold == 0) return;
        }
        if (test) hold(c, 50, 725, "HOLD START", "Calibrate wheel & pedals", m.buttons.startHold);
        else {
            text(c, "START", 50, 903, 32, ACCENT, bold, Paint.Align.LEFT);
            text(c, "Next", 146, 903, 32, TEXT, bold, Paint.Align.LEFT);
            text(c, "LIVE", 270, 903, 32, ACCENT, bold, Paint.Align.LEFT);
            text(c, "Back", 344, 903, 32, TEXT, bold, Paint.Align.LEFT);
        }
        hold(c, 745, 1230, "HOLD START + LIVE", "Exit", m.buttons.exitHold);
    }

    /** A prompt that fills up while its buttons are held. */
    private void hold(Canvas c, float x0, float x1, String keys, String what, float done) {
        box(c, x0, 852, x1, 932, 14, BOX);
        if (done > 0) box(c, x0, 852, x0 + Math.max(28, (x1 - x0) * done), 932, 14, 0xFF1E6F8C);
        text(c, keys, x0 + 26, 903, 34, ACCENT, bold, Paint.Align.LEFT);
        text(c, what, x1 - 26, 903, 34, TEXT, bold, Paint.Align.RIGHT);
    }
}
