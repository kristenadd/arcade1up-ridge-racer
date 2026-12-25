package com.kaddington.gridstart;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Typeface;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Draws the controls splash shown before a game starts: the Ridge Racer game app's own "GAME
 * CONTROLS" picture with nothing written on it (splash.png, made by make_splash.py), with
 * this game's logo and what its controls do on top. Positions are those of the original's labels.
 */
final class SplashView {
    private static final int WHITE = 0xFFFFFFFF, YELLOW = 0xFFFFC814;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    SplashView() {
        text.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
        text.setLetterSpacing(0.06f);
        text.setShadowLayer(4, 1, 2, 0xC0000000);
    }

    /** @param logo the game's logo, or null to write its title instead */
    void draw(Canvas c, Bitmap picture, Bitmap logo, String title, JSONObject labels) {
        r.set(0, 0, LauncherView.W, LauncherView.H);
        c.drawBitmap(picture, null, r, p);

        RectF box = new RectF(200, 92, 760, 318);
        if (logo != null) {
            LauncherView.fit(logo, box, r);
            RectF shadow = new RectF(r);
            shadow.offset(7, 8);
            p.setColorFilter(new PorterDuffColorFilter(0xFF000000, PorterDuff.Mode.SRC_IN));
            p.setAlpha(110);
            c.drawBitmap(logo, null, shadow, p);
            if (labels.optBoolean("logo_outline")) {
                // For a logo too close to the sky's blue: a pale edge around it.
                p.setColorFilter(new PorterDuffColorFilter(WHITE, PorterDuff.Mode.SRC_IN));
                p.setAlpha(150);
                for (int i = 0; i < 8; i++) {
                    shadow.set(r);
                    shadow.offset((float) Math.cos(i * Math.PI / 4) * 2.5f, (float) Math.sin(i * Math.PI / 4) * 2.5f);
                    c.drawBitmap(logo, null, shadow, p);
                }
            }
            p.setColorFilter(null);
            p.setAlpha(255);
            c.drawBitmap(logo, null, r, p);
        } else {
            block(c, title, box.centerX(), box.centerY(), box.width(), 48, 3, WHITE, Paint.Align.CENTER);
        }

        // The buttons, labelled to the left of the console.
        button(c, labels.optString("start"), 385, 410, 405);
        button(c, labels.optString("view"), 455, 410, 465);
        button(c, labels.optString("live"), 525, 413, 532);

        block(c, labels.optString("steering"), 719, 773, 150, 25, 2, WHITE, Paint.Align.CENTER);
        block(c, labels.optString("quit"), 719, 836, 350, 17, 1, YELLOW, Paint.Align.CENTER);
        block(c, labels.optString("note"), 719, 874, 480, 17, 2, WHITE, Paint.Align.CENTER);

        // Gas and brake, to the left of the pedals.
        float w = block(c, labels.optString("brake"), 970, 796, 74, 17, 2, WHITE, Paint.Align.RIGHT);
        if (w > 0) line(c, 976, 801, 1071, 797);
        w = block(c, labels.optString("gas"), 987, 845, 90, 17, 2, WHITE, Paint.Align.RIGHT);
        if (w > 0) line(c, 994, 844, 1119, 838);

        // The shifter, under its icon: one label for both ways, or one each.
        String both = labels.optString("shifter");
        if (!both.isEmpty()) {
            block(c, both, 1211, 576, 130, 17, 3, YELLOW, Paint.Align.CENTER);
        } else {
            lever(c, labels.optString("lever_up"), 572, -1);
            lever(c, labels.optString("lever_down"), 618, 1);
        }
    }

    /** A button's label, with a line from its right edge to the button. */
    private void button(Canvas c, String s, float cy, float x, float y) {
        float w = block(c, s, 266, cy, 150, 17, 3, WHITE, Paint.Align.CENTER);
        if (w > 0) line(c, 266 + w / 2 + 8, cy + (y - cy) * 0.35f, x, y);
    }

    /** What the lever does one way, after an arrow for it: dir -1 is up, 1 is down. */
    private void lever(Canvas c, String s, float cy, int dir) {
        if (s.isEmpty()) return;
        Path a = new Path();
        a.moveTo(1140, cy - dir * 6);
        a.lineTo(1154, cy - dir * 6);
        a.lineTo(1147, cy + dir * 6);
        a.close();
        p.setColor(WHITE);
        c.drawPath(a, p);
        block(c, s, 1160, cy, 116, 17, 2, YELLOW, Paint.Align.LEFT);
    }

    private void line(Canvas c, float x0, float y0, float x1, float y1) {
        p.setStrokeWidth(3);
        p.setColor(0xF0FFFFFF);
        c.drawLine(x0, y0, x1, y1, p);
        p.setColor(WHITE);
    }

    /**
     * Writes s in capitals around the height cy, wrapped to maxW, and smaller if it still takes more
     * than maxLines. "\n" starts a new line.
     * @return the width of the widest line, 0 if there's nothing to write
     */
    private float block(Canvas c, String s, float x, float cy, float maxW, float size, int maxLines,
                        int color, Paint.Align align) {
        s = s.trim().toUpperCase();
        if (s.isEmpty()) return 0;
        List<String> lines;
        while (true) {
            text.setTextSize(size);
            lines = wrap(s, maxW);
            if (size <= 10 || lines.size() <= maxLines && widest(lines) <= maxW) break;
            size -= 1;
        }
        text.setColor(color);
        text.setTextAlign(align);
        float pitch = size * 1.18f;
        // Capitals are about 0.71 of the text size tall.
        float y = cy - pitch * (lines.size() - 1) / 2 + size * 0.355f;
        for (String l : lines) {
            c.drawText(l, x, y, text);
            y += pitch;
        }
        return widest(lines);
    }

    private float widest(List<String> lines) {
        float w = 0;
        for (String l : lines) w = Math.max(w, text.measureText(l));
        return w;
    }

    private List<String> wrap(String s, float maxW) {
        List<String> out = new ArrayList<>();
        for (String part : s.split("\n")) {
            String line = "";
            for (String word : part.trim().split(" +")) {
                String longer = line.isEmpty() ? word : line + " " + word;
                if (!line.isEmpty() && text.measureText(longer) > maxW) {
                    out.add(line);
                    line = word;
                } else line = longer;
            }
            out.add(line);
        }
        return out;
    }
}
