package com.kaddington.forcefeedback;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/** The test screen, on a 1280x960 canvas in Grid Start's colours. */
final class Panel extends View {
    static final int BG = 0xFF070B18, BOX = 0xFF111A33, ACCENT = 0xFF35D2FF, HILITE = 0xFFFFB627,
            TEXT = 0xFFF2F5FF, DIM = 0xFF8A93B5, WARN = 0xFFFF5A4E, GOOD = 0xFF4ADE80;

    private final MainActivity m;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Typeface heavy = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC);
    private final Typeface bold = Typeface.create("sans-serif-condensed", Typeface.BOLD);

    Panel(MainActivity m) { super(m); this.m = m; }

    private void text(Canvas c, String s, float x, float y, float sz, int col, Typeface f, Paint.Align a) {
        p.setTypeface(f); p.setTextSize(sz); p.setColor(col); p.setTextAlign(a);
        c.drawText(s, x, y, p);
    }
    private void left(Canvas c, String s, float x, float y, float sz, int col) { text(c, s, x, y, sz, col, bold, Paint.Align.LEFT); }
    private void box(Canvas c, float x0, float y0, float x1, float y1, int col) {
        p.setColor(col); r.set(x0, y0, x1, y1); c.drawRoundRect(r, 14, 14, p);
    }

    @Override protected void onDraw(Canvas c) {
        WheelMotor w = m.motor;
        c.drawColor(BG);
        float s = Math.min(getWidth() / 1280f, getHeight() / 960f);
        c.translate((getWidth() - 1280 * s) / 2, (getHeight() - 960 * s) / 2); c.scale(s, s);
        text(c, "FORCE FEEDBACK TEST", 50, 72, 42, TEXT, heavy, Paint.Align.LEFT);
        text(c, w.connected ? "MOTOR SERVICE CONNECTED" : "NO MOTOR SERVICE", 1230, 70, 26, w.connected ? GOOD : WARN, bold, Paint.Align.RIGHT);

        // the level the motor was last sent
        for (int i = 0; i <= WheelMotor.MAX_LEVEL; i++) {
            float x = 50 + i * 239;
            boolean on = w.lastLevel == i;
            box(c, x, 110, x + 224, 330, on ? (i == 0 ? DIM : HILITE) : BOX);
            text(c, i == 0 ? "OFF" : "" + i, x + 112, 250, 90, on ? BG : DIM, bold, Paint.Align.CENTER);
            text(c, "A602EF0" + i, x + 112, 306, 26, on ? BG : DIM, bold, Paint.Align.CENTER);
        }

        row(c, 360, "SHIFTER", "Level", "" + m.chosen, "Pull down for stronger, push up for weaker");
        row(c, 460, "VIEW", "Pattern", m.pattern.title, m.pattern.help);
        row(c, 560, "START", "Interval", w.minIntervalMs + " ms", "Shortest time between changes. The stock games use 300");
        row(c, 660, "LIVE", "Off", "", "Stops the motor");

        left(c, "Wheel " + m.wheel + "     Gas " + (255 - m.gas) * 100 / 255 + "%     Commands sent " + w.commands
                + "     Last answer " + (w.lastResult < 0 ? "none" : "" + w.lastResult), 50, 810, 28, DIM);

        String error = m.deviceError != null ? m.deviceError : w.error;
        float done = m.buttons.exitHold;
        box(c, 50, 852, 1230, 932, error != null ? WARN : BOX);
        if (error != null) { left(c, error, 76, 903, 28, BG); }
        else {
            if (done > 0) box(c, 50, 852, 50 + Math.max(28, 1180 * done), 932, 0xFF1E6F8C);
            left(c, "HOLD START + LIVE", 76, 903, 34, ACCENT);
            text(c, "Exit", 1204, 903, 34, TEXT, bold, Paint.Align.RIGHT);
        }
        postInvalidateOnAnimation();
    }

    private void row(Canvas c, float y, String control, String name, String value, String help) {
        box(c, 50, y, 1230, y + 84, BOX);
        left(c, control, 76, y + 54, 32, ACCENT);
        left(c, name, 260, y + 54, 32, TEXT);
        left(c, value, 420, y + 54, 36, HILITE);
        text(c, help, 1204, y + 53, 26, DIM, bold, Paint.Align.RIGHT);
    }
}
