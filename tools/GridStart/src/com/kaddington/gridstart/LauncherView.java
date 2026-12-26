package com.kaddington.gridstart;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

import org.json.JSONObject;

import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * Draws the whole launcher on a 1280×960 canvas (the cabinet's screen), scaled to fit.
 *
 * Layout: the selected item's logo large on the left, a panel on the right (where the
 * stock launcher shows its leaderboard) with the system's cabinet, a carousel of logos
 * along the bottom, and the control hints under it.
 */
final class LauncherView extends View {
    static final int W = 1280, H = 960;

    // Palette: night blue, with a cyan accent and an amber highlight.
    static final int BG = 0xFF070B18, PANEL = 0xCC0D1428, ACCENT = 0xFF35D2FF, HILITE = 0xFFFFB627,
            TEXT = 0xFFF2F5FF, DIM = 0xFF8A93B5, WARN = 0xFFFF5A4E;

    interface Model {
        Config config();
        int mode();                     // MainActivity.MODE_*
        int systemIndex();
        int gameIndex();
        int optionRow();
        Map<String, Integer> choices(Config.Game g);
        String message();
        String error();
        /** The controls splash's labels while it's up, else null. */
        JSONObject splash();
    }

    private final Model model;
    final Images images;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface heavy = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC);
    private final Typeface plain = Typeface.create("sans-serif-condensed", Typeface.BOLD);
    private final RectF r = new RectF();
    private final Rect src = new Rect();
    private final SplashView splash = new SplashView();

    // Animation state: carousel position eases toward the selected index.
    private float carouselPos;
    private int carouselMode = -1, carouselSystem = -1;
    private long lastFrame;
    private float heroSlide;           // -1..1, eases to 0 after a move
    private float modeBlend = 1f;      // 0→1 after switching between systems and games
    private File lastBg;
    private File fadingBg;
    private float bgFade = 1f;

    LauncherView(Context c, Model m, Images images) {
        super(c);
        this.model = m;
        this.images = images;
        setBackgroundColor(BG);
    }

    /** Called by the activity when the selection moves: dir is -1 or +1. */
    void moved(int dir) { heroSlide = dir; postInvalidateOnAnimation(); }

    void modeChanged() { modeBlend = 0f; heroSlide = 0f; postInvalidateOnAnimation(); }

    @Override protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.05f, (now - lastFrame) / 1000f);
        lastFrame = now;
        boolean animating = false;

        float scale = Math.min(getWidth() / (float) W, getHeight() / (float) H);
        c.save();
        c.translate((getWidth() - W * scale) / 2f, (getHeight() - H * scale) / 2f);
        c.scale(scale, scale);
        c.clipRect(0, 0, W, H);

        String err = model.error();
        Config cfg = model.config();
        if (err != null || cfg == null || cfg.systems.isEmpty()) {
            drawError(c, err != null ? err : "No systems found");
            c.restore();
            return;
        }

        int mode = model.mode();
        Config.GameSystem sys = cfg.systems.get(clamp(model.systemIndex(), 0, cfg.systems.size() - 1));
        boolean games = mode != MainActivity.MODE_SYSTEMS;
        int count = games ? sys.games.size() : cfg.systems.size();
        int sel = games ? model.gameIndex() : model.systemIndex();

        JSONObject labels = model.splash();
        if (labels != null) {
            Config.Game g = games ? sys.games.get(sel) : null;
            File logo = g != null ? g.logo : sys.logo;
            Bitmap picture = images.get(cfg.splashImage, W), l = images.get(logo, 900);
            // Black until both are read, so the title doesn't flash up before the logo.
            c.drawColor(0xFF000000);
            if (picture != null && (l != null || logo == null))
                splash.draw(c, picture, l, g != null ? g.title : sys.name, labels);
            c.restore();
            lastFrame = 0;
            return;
        }

        // Ease animations.
        if (carouselMode != (games ? 1 : 0) || carouselSystem != model.systemIndex()) {
            carouselMode = games ? 1 : 0;
            carouselSystem = model.systemIndex();
            carouselPos = sel;
        }
        float target = sel;
        if (Math.abs(carouselPos - target) > 0.001f) {
            carouselPos += (target - carouselPos) * Math.min(1f, dt * 14f);
            animating = true;
        } else carouselPos = target;
        if (Math.abs(heroSlide) > 0.001f) { heroSlide *= Math.max(0f, 1f - dt * 12f); animating = true; } else heroSlide = 0;
        if (modeBlend < 1f) { modeBlend = Math.min(1f, modeBlend + dt * 5f); animating = true; }

        // Background: the selected game's own, or else the system's, cross-faded when it changes.
        File bg = games ? background(sys, sel) : sys.background;
        // Until the new picture is decoded, the old one stays.
        if (bg != null && bg != lastBg && lastBg != null && images.get(bg, W) == null) bg = lastBg;
        else if (games && count > 1) {   // ready before they're needed
            images.get(background(sys, (sel + 1) % count), W);
            images.get(background(sys, (sel + count - 1) % count), W);
        }
        if (bg != lastBg) { fadingBg = lastBg; lastBg = bg; bgFade = 0f; }
        if (bgFade < 1f) { bgFade = Math.min(1f, bgFade + dt * 4f); animating = true; }
        if (fadingBg != null && bgFade < 1f) drawBackground(c, fadingBg, 255);
        drawBackground(c, bg, (int) (255 * bgFade));
        drawShade(c, games && sys.games.get(sel).background != null);

        drawHeader(c, cfg, sys, games, sel, count);
        drawHero(c, sys, games, sel);
        Config.Game cur = games ? sys.games.get(sel) : null;
        // A game with settings shows them beside it, ready to change.
        if (cur != null && !cur.options.isEmpty()) drawOptions(c, sys, cur, model.optionRow());
        else drawPanel(c, sys, cur);
        drawCarousel(c, cfg, sys, games, count);
        drawHints(c, mode, sys, games ? sys.games.get(sel) : null);
        String msg = model.message();
        if (msg != null) drawMessage(c, msg);

        c.restore();
        if (animating) postInvalidateOnAnimation(); else lastFrame = 0;
    }

    // ------------------------------------------------------------------ pieces

    private static File background(Config.GameSystem sys, int game) {
        File own = sys.games.get(game).background;
        return own != null ? own : sys.background;
    }

    private void drawBackground(Canvas c, File f, int alpha) {
        Bitmap b = images.get(f, W);
        if (b == null) return;
        // Cover the screen, centred.
        float s = Math.max(W / (float) b.getWidth(), H / (float) b.getHeight());
        float w = b.getWidth() * s, h = b.getHeight() * s;
        r.set((W - w) / 2, (H - h) / 2, (W + w) / 2, (H + h) / 2);
        p.setAlpha(alpha);
        c.drawBitmap(b, null, r, p);
        p.setAlpha(255);
    }

    private void drawShade(Canvas c, boolean light) {
        // Darken so logos read, more at the bottom for the carousel. Less over a game's own background,
        // which is a shot of the game and there to be seen.
        p.setShader(new LinearGradient(0, 0, 0, H, light
                ? new int[]{0x70070B18, 0x60070B18, 0xE8070B18} : new int[]{0xB0070B18, 0xC8070B18, 0xF2070B18},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(new RadialGradient(W * 0.32f, H * 0.38f, W * 0.7f, 0x00000000, light ? 0x48000000 : 0x90000000, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);
        // Speed stripes, top-left.
        p.setColor(ACCENT);
        Path path = new Path();
        for (int i = 0; i < 3; i++) {
            float y = 34 + i * 14, x = 0, len = 300 - i * 70;
            path.reset();
            path.moveTo(x, y); path.lineTo(x + len, y); path.lineTo(x + len - 10, y + 7); path.lineTo(x, y + 7); path.close();
            p.setAlpha(200 - i * 60);
            c.drawPath(path, p);
        }
        p.setAlpha(255);
    }

    private void drawHeader(Canvas c, Config cfg, Config.GameSystem sys, boolean games, int sel, int count) {
        text.setTypeface(heavy);
        text.setTextAlign(Paint.Align.LEFT);
        text.setColor(TEXT);
        text.setTextSize(30);
        text.setShadowLayer(6, 0, 2, 0xC0000000);
        String head = games ? "SELECT GAME" : "SELECT SYSTEM";
        c.drawText(head, 330, 52, text);
        text.setTypeface(plain);
        text.setTextSize(22);
        text.setColor(DIM);
        c.drawText(games ? cfg.title + "  ›  " + sys.name.toUpperCase() : cfg.title, 330, 80, text);
        text.setTextAlign(Paint.Align.RIGHT);
        text.setTypeface(heavy);
        text.setTextSize(28);
        text.setColor(HILITE);
        c.drawText((sel + 1) + " / " + count, W - 40, 60, text);
        text.clearShadowLayer();
    }

    private void drawHero(Canvas c, Config.GameSystem sys, boolean games, int sel) {
        Config.Game g = games ? sys.games.get(sel) : null;
        File logo = g != null ? g.logo : sys.logo;
        float ease = 1f - modeBlend;
        float dx = heroSlide * 120f + ease * 60f;
        int alpha = (int) (255 * (1f - Math.abs(heroSlide) * 0.8f) * (0.3f + 0.7f * modeBlend));
        RectF box = new RectF(50 + dx, 130, 760 + dx, 520);
        Bitmap b = images.get(logo, 900);
        if (b != null) {
            fit(b, box, r);
            // Soft glow behind the logo.
            float rad = Math.max(r.width(), r.height()) * 0.6f;
            p.setShader(new RadialGradient(r.centerX(), r.centerY(), rad, 0x4435D2FF, 0x0035D2FF, Shader.TileMode.CLAMP));
            p.setAlpha(alpha);
            c.drawCircle(r.centerX(), r.centerY(), rad, p);
            p.setShader(null);
            p.setAlpha(alpha);
            c.drawBitmap(b, null, r, p);
            p.setAlpha(255);
        } else {
            text.setTypeface(heavy);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(64);
            text.setColor(TEXT);
            text.setAlpha(alpha);
            c.drawText(g != null ? g.title : sys.name, box.centerX(), box.centerY(), text);
            text.setAlpha(255);
        }
        // Title plate under the logo.
        String title = g != null ? g.title : sys.name;
        String sub = g != null ? (g.subtitle != null ? g.subtitle : "")
                : sys.direct ? (sys.subtitle.isEmpty() ? "STARTS DIRECTLY" : sys.subtitle)
                : (sys.subtitle.isEmpty() ? "" : sys.subtitle + "  ·  ") + sys.count();
        float y = 580;
        p.setShader(new LinearGradient(50, 0, 760, 0, new int[]{0xE0101A36, 0x00101A36}, null, Shader.TileMode.CLAMP));
        c.drawRect(50, y - 44, 760, y + 30, p);
        p.setShader(null);
        p.setColor(HILITE);
        c.drawRect(50, y - 44, 56, y + 30, p);
        text.setTypeface(heavy);
        text.setTextAlign(Paint.Align.LEFT);
        text.setColor(TEXT);
        text.setTextSize(fitSize(title.toUpperCase(), 40, 680));
        c.drawText(title.toUpperCase(), 72, y - 6, text);
        text.setTypeface(plain);
        text.setTextSize(20);
        text.setColor(DIM);
        c.drawText(sub.toUpperCase(), 74, y + 20, text);
    }

    private void drawPanel(Canvas c, Config.GameSystem sys, Config.Game g) {
        RectF box = new RectF(820, 110, 1240, 640);
        panelFrame(c, box);
        // The cabinet only on the system selector (unless the system keeps it inside too);
        // inside a system, the system's logo and how many games it holds.
        File cab = model.mode() == MainActivity.MODE_SYSTEMS || sys.cabinetInGames ? sys.cabinet : null;
        Bitmap b = cab != null ? images.get(cab, 720) : null;
        RectF inner = new RectF(box.left + 24, box.top + 24, box.right - 24, box.bottom - 24);
        if (b != null) {
            fit(b, inner, r);
            c.drawBitmap(b, null, r, p);
        } else {
            // Inside a system, or no cabinet art: the system's logo, smaller, and what's inside.
            Bitmap l = images.get(sys.logo, 600);
            if (l != null) {
                fit(l, new RectF(inner.left + 20, inner.top + 40, inner.right - 20, inner.top + 240), r);
                c.drawBitmap(l, null, r, p);
            }
            text.setTypeface(heavy);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(30);
            text.setColor(TEXT);
            c.drawText(sys.name.toUpperCase(), inner.centerX(), inner.top + 310, text);
            text.setTypeface(plain);
            text.setTextSize(22);
            text.setColor(DIM);
            c.drawText(sys.direct ? "STARTS DIRECTLY" : sys.count(), inner.centerX(), inner.top + 346, text);
        }
        if (g != null && !g.options.isEmpty()) {
            // A tab on the panel's foot: the options this game will start with.
            Map<String, Integer> ch = model.choices(g);
            StringBuilder sb = new StringBuilder();
            for (Config.Option o : g.options) {
                Integer i = ch.get(o.id);
                int k = i == null ? o.defaultIndex : i;
                if (sb.length() > 0) sb.append("  ·  ");
                sb.append(o.label.toUpperCase()).append(": ").append(o.labels.get(k).toUpperCase());
            }
            RectF tab = new RectF(box.left, box.bottom - 50, box.right, box.bottom);
            p.setColor(0xE0070B18);
            c.drawRect(tab, p);
            text.setTypeface(plain);
            text.setTextAlign(Paint.Align.CENTER);
            text.setColor(HILITE);
            text.setTextSize(fitSize(sb.toString(), 22, tab.width() - 30));
            c.drawText(sb.toString(), tab.centerX(), tab.centerY() + 8, text);
        }
    }

    /** @param row the active row; the one after the last setting is START RACE */
    private void drawOptions(Canvas c, Config.GameSystem sys, Config.Game g, int row) {
        RectF box = new RectF(820, 110, 1240, 640);
        panelFrame(c, box);
        text.setTypeface(heavy);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(30);
        text.setColor(TEXT);
        c.drawText("RACE SETTINGS", box.left + 28, box.top + 54, text);
        p.setColor(ACCENT);
        c.drawRect(box.left + 28, box.top + 68, box.left + 140, box.top + 72, p);

        Map<String, Integer> ch = model.choices(g);
        float y = box.top + 110;
        // Rows shrink to fit the panel when a game has more settings (Rave Racer has four).
        int n = g.options.size();
        float gap = n > 3 ? 10 : 14, goH = n > 3 ? 60 : 70;
        float rowH = n == 0 ? 84 : Math.min(84, (box.bottom - 18 - y - goH - n * gap) / n);
        for (int i = 0; i <= n; i++) {
            boolean go = i == n;
            boolean on = i == row;
            RectF rr = new RectF(box.left + 20, y, box.right - 20, y + (go ? goH : rowH));
            p.setColor(on ? 0x5535D2FF : 0x30FFFFFF);
            c.drawRoundRect(rr, 10, 10, p);
            if (on) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(3);
                p.setColor(ACCENT);
                c.drawRoundRect(rr, 10, 10, p);
                p.setStyle(Paint.Style.FILL);
            }
            if (go) {
                text.setTypeface(heavy);
                text.setTextAlign(Paint.Align.CENTER);
                text.setTextSize(32);
                text.setColor(on ? HILITE : TEXT);
                c.drawText("START RACE", rr.centerX(), rr.centerY() + 11, text);
            } else {
                Config.Option o = g.options.get(i);
                Integer v = ch.get(o.id);
                int k = v == null ? o.defaultIndex : v;
                text.setTypeface(plain);
                text.setTextAlign(Paint.Align.LEFT);
                text.setTextSize(20);
                text.setColor(DIM);
                c.drawText(o.label.toUpperCase(), rr.left + 18, rr.top + rowH * 0.33f, text);
                text.setTypeface(heavy);
                text.setTextAlign(Paint.Align.CENTER);
                text.setTextSize(32);
                text.setColor(on ? TEXT : 0xFFC9D0EA);
                c.drawText(o.labels.get(k).toUpperCase(), rr.centerX(), rr.top + rowH * 0.81f, text);
                if (on) {
                    // Arrows show the wheel changes this one, and which way there is more.
                    p.setColor(k > 0 ? HILITE : 0x40FFFFFF);
                    arrow(c, rr.left + 34, rr.top + rowH * 0.69f, -1);
                    p.setColor(k < o.values.size() - 1 ? HILITE : 0x40FFFFFF);
                    arrow(c, rr.right - 34, rr.top + rowH * 0.69f, 1);
                }
            }
            y = rr.bottom + gap;
        }
    }

    private void drawCarousel(Canvas c, Config cfg, Config.GameSystem sys, boolean games, int count) {
        float cy = 760, tw = 220, th = 124, gap = 34, step = tw + gap;
        float cx = W / 2f;
        // Track
        p.setColor(0x60000000);
        c.drawRect(0, cy - th / 2 - 26, W, cy + th / 2 + 26, p);
        p.setColor(0x4035D2FF);
        c.drawRect(0, cy - th / 2 - 26, W, cy - th / 2 - 24, p);
        c.drawRect(0, cy + th / 2 + 24, W, cy + th / 2 + 26, p);

        int first = (int) Math.floor(carouselPos - cx / step) - 1, last = (int) Math.ceil(carouselPos + cx / step) + 1;
        // Draw outer tiles first so the selected one sits on top.
        for (int pass = 0; pass < 2; pass++)
            for (int i = Math.max(0, first); i <= Math.min(count - 1, last); i++) {
                float off = i - carouselPos;
                float near = Math.max(0f, 1f - Math.abs(off));
                if ((pass == 1) != (near > 0.5f)) continue;
                float s = 1f + 0.28f * near;
                float x = cx + off * step;
                float w = tw * s, h = th * s;
                RectF t = new RectF(x - w / 2, cy - h / 2, x + w / 2, cy + h / 2);
                int alpha = (int) (255 * Math.max(0.25f, 1f - Math.abs(off) * 0.22f));
                p.setColor(near > 0.5f ? 0xF0142046 : 0xC00D1428);
                p.setAlpha(alpha * (near > 0.5f ? 240 : 192) / 255);
                c.drawRoundRect(t, 12, 12, p);
                File logo = games ? sys.games.get(i).logo : cfg.systems.get(i).logo;
                Bitmap b = images.get(logo, 320);
                RectF in = new RectF(t.left + 14, t.top + 12, t.right - 14, t.bottom - 12);
                if (b != null) {
                    // A copy made at about the drawn size (16 px steps), since the GPU's
                    // filtering leaves thin lines jagged when it shrinks much; the 320 px
                    // one stands in while that loads.
                    fit(b, in, r);
                    int dim = ((int) Math.ceil(Math.max(r.width(), r.height()) / 16f)) * 16;
                    Bitmap exact = dim < 320 ? images.get(logo, dim) : null;
                    if (exact != null) b = exact;
                    p.setAlpha(alpha);
                    c.drawBitmap(b, null, r, p);
                    p.setAlpha(255);
                } else {
                    text.setTypeface(heavy);
                    text.setTextAlign(Paint.Align.CENTER);
                    text.setColor(TEXT);
                    text.setAlpha(alpha);
                    String n = games ? sys.games.get(i).title : cfg.systems.get(i).name;
                    text.setTextSize(fitSize(n, 24, in.width()));
                    c.drawText(n, in.centerX(), in.centerY() + 8, text);
                    text.setAlpha(255);
                }
                if (near > 0.5f) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(4);
                    p.setColor(HILITE);
                    c.drawRoundRect(t, 12, 12, p);
                    p.setStyle(Paint.Style.FILL);
                }
            }
        // Fade the ends.
        p.setShader(new LinearGradient(0, 0, 160, 0, 0xFF070B18, 0x00070B18, Shader.TileMode.CLAMP));
        c.drawRect(0, cy - th, 160, cy + th, p);
        p.setShader(new LinearGradient(W - 160, 0, W, 0, 0x00070B18, 0xFF070B18, Shader.TileMode.CLAMP));
        c.drawRect(W - 160, cy - th, W, cy + th, p);
        p.setShader(null);
    }

    private void drawHints(Canvas c, int mode, Config.GameSystem sys, Config.Game g) {
        float y = 912;
        float x = 50;
        if (mode == MainActivity.MODE_SYSTEMS) {
            x = hint(c, x, y, "WHEEL", "CHOOSE");
            x = hint(c, x, y, "GAS", sys.direct ? "START" : "SELECT");
        } else {
            boolean settings = g != null && !g.options.isEmpty();
            boolean onSetting = settings && model.optionRow() < g.options.size();
            x = hint(c, x, y, "WHEEL", onSetting ? "CHANGE" : "CHOOSE");
            if (settings) x = hint(c, x, y, "SHIFTER / VIEW", "SETTINGS");
            x = hint(c, x, y, "GAS", "START");
            x = hint(c, x, y, "BRAKE", "BACK");
        }
    }

    private float hint(Canvas c, float x, float y, String key, String what) {
        text.setTypeface(heavy);
        text.setTextSize(20);
        text.setTextAlign(Paint.Align.LEFT);
        float kw = text.measureText(key) + 24;
        RectF k = new RectF(x, y - 24, x + kw, y + 8);
        p.setColor(ACCENT);
        c.drawRoundRect(k, 6, 6, p);
        text.setColor(BG);
        c.drawText(key, x + 12, y - 1, text);
        text.setTypeface(plain);
        text.setColor(TEXT);
        c.drawText(what, k.right + 10, y - 1, text);
        return k.right + 10 + text.measureText(what) + 36;
    }

    private void drawMessage(Canvas c, String msg) {
        String[] lines = msg.split("\n");
        text.setTypeface(plain);
        text.setTextSize(24);
        float w = 0;
        for (String l : lines) w = Math.max(w, text.measureText(l));
        w = Math.min(W - 80, w + 60);
        float h = 30 * lines.length + 34;
        RectF b = new RectF((W - w) / 2, 380 - h / 2, (W + w) / 2, 380 + h / 2);
        p.setColor(0xF0140A10);
        c.drawRoundRect(b, 12, 12, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3);
        p.setColor(WARN);
        c.drawRoundRect(b, 12, 12, p);
        p.setStyle(Paint.Style.FILL);
        text.setTextAlign(Paint.Align.CENTER);
        text.setColor(TEXT);
        for (int i = 0; i < lines.length; i++) {
            text.setTextSize(fitSize(lines[i], 24, w - 40));
            c.drawText(lines[i], W / 2f, b.top + 40 + i * 30, text);
        }
    }

    private void drawError(Canvas c, String err) {
        c.drawColor(BG);
        text.setTypeface(heavy);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(40);
        text.setColor(WARN);
        c.drawText("GRID START", 60, 100, text);
        text.setTypeface(plain);
        text.setTextSize(24);
        text.setColor(TEXT);
        float y = 160;
        for (String l : err.split("\n")) { c.drawText(l, 60, y, text); y += 34; }
    }

    // ------------------------------------------------------------------ helpers

    private void panelFrame(Canvas c, RectF box) {
        p.setColor(PANEL);
        c.drawRoundRect(box, 16, 16, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2);
        p.setColor(0x6035D2FF);
        c.drawRoundRect(box, 16, 16, p);
        p.setStyle(Paint.Style.FILL);
        // Corner accents
        p.setColor(ACCENT);
        c.drawRect(box.left + 16, box.top - 3, box.left + 90, box.top + 3, p);
        c.drawRect(box.right - 90, box.bottom - 3, box.right - 16, box.bottom + 3, p);
    }

    private void arrow(Canvas c, float x, float y, int dir) {
        Path a = new Path();
        a.moveTo(x + dir * 12, y - 12);
        a.lineTo(x + dir * 12, y + 12);
        a.lineTo(x + dir * 26, y);
        a.close();
        Path b = new Path();
        b.moveTo(x - dir * 2, y - 12); b.lineTo(x - dir * 2, y + 12); b.lineTo(x + dir * 12, y); b.close();
        c.drawPath(a, p);
        c.drawPath(b, p);
    }

    private float fitSize(String s, float size, float maxW) {
        text.setTextSize(size);
        float w = text.measureText(s);
        return w > maxW ? size * maxW / w : size;
    }

    static void fit(Bitmap b, RectF box, RectF out) {
        float s = Math.min(box.width() / b.getWidth(), box.height() / b.getHeight());
        float w = b.getWidth() * s, h = b.getHeight() * s;
        out.set(box.centerX() - w / 2, box.centerY() - h / 2, box.centerX() + w / 2, box.centerY() + h / 2);
    }

    static int clamp(int v, int lo, int hi) { return v < lo ? lo : v > hi ? hi : v; }
}
