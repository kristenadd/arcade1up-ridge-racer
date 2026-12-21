package com.kaddington.gridstart;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.util.LruCache;

import java.io.File;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Decodes images off the UI thread, downsampled to about the size they are drawn at
 * (some logos are 6000+ px wide; the cabinet has about 1 GB of RAM).
 */
final class Images {
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(48 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private final Set<String> pending = new HashSet<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(2);
    private final Handler ui;
    private final Runnable onLoaded;

    Images(Handler ui, Runnable onLoaded) { this.ui = ui; this.onLoaded = onLoaded; }

    /** Returns the bitmap if decoded, otherwise starts decoding it and returns null. */
    Bitmap get(final File f, final int maxDim) {
        if (f == null) return null;
        final String key = f.getAbsolutePath() + "@" + maxDim;
        Bitmap b = cache.get(key);
        if (b != null) return b;
        synchronized (pending) {
            if (!pending.add(key)) return null;
        }
        pool.execute(new Runnable() {
            public void run() {
                final Bitmap bm = decode(f, maxDim);
                ui.post(new Runnable() {
                    public void run() {
                        synchronized (pending) { pending.remove(key); }
                        if (bm != null) { cache.put(key, bm); onLoaded.run(); }
                    }
                });
            }
        });
        return null;
    }

    static Bitmap decode(File f, int maxDim) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int big = Math.max(o.outWidth, o.outHeight);
            if (big <= 0) return null;
            // inSampleSize skips pixels (PNG decodes aren't filtered), so it's only used to
            // stay at least 4x the target; the rest is filtered halving, then one final
            // filtered scale, which keeps thin lines in logos smooth.
            int sample = 1;
            while (big / (sample * 2) >= maxDim * 4) sample *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (b == null) return null;
            while (Math.max(b.getWidth(), b.getHeight()) >= maxDim * 2) {
                Bitmap c = Bitmap.createScaledBitmap(b, Math.max(1, b.getWidth() / 2), Math.max(1, b.getHeight() / 2), true);
                if (c != b) b.recycle();
                b = c;
            }
            int w = b.getWidth(), h = b.getHeight(), m = Math.max(w, h);
            if (m > maxDim) {
                float s = maxDim / (float) m;
                Bitmap c = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)), true);
                if (c != b) b.recycle();
                b = c;
            }
            b.setHasMipMap(true);   // smoother when drawn smaller (the carousel's outer tiles)
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    void shutdown() { pool.shutdownNow(); }
}
