package com.kaddington.gridstart;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.SoundPool;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Menu sound effects. Each one is synthesized at startup (written as a small WAV in the
 * cache folder); a file in the content folder's sounds/ with the same name (.wav or .ogg)
 * replaces it: move, select, back, start, error.
 */
final class Sounds {
    static final String[] NAMES = {"move", "select", "back", "start", "error"};
    static final int RATE = 44100;

    private final SoundPool pool;
    private final Map<String, Integer> ids = new HashMap<>();
    private float volume = 0.8f;
    private long lastMove;
    private boolean enabled = true;

    @SuppressWarnings("deprecation")
    Sounds() {
        if (Build.VERSION.SDK_INT >= 21) {
            pool = new SoundPool.Builder().setMaxStreams(4).setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build();
        } else {
            pool = new SoundPool(4, AudioManager.STREAM_MUSIC, 0);
        }
    }

    /** (Re)loads every sound: from root/sounds/ when there, otherwise synthesized. */
    void load(Context ctx, File root, float volume, boolean enabled) {
        this.volume = Math.max(0f, Math.min(1f, volume));
        this.enabled = enabled;
        for (Integer id : ids.values()) pool.unload(id);
        ids.clear();
        if (!enabled) return;
        for (String n : NAMES) {
            File f = null;
            if (root != null)
                for (String ext : new String[]{".wav", ".ogg"}) {
                    File c = new File(new File(root, "sounds"), n + ext);
                    if (c.isFile()) { f = c; break; }
                }
            if (f == null) {
                f = new File(ctx.getCacheDir(), "sfx_" + n + ".wav");
                try { writeWav(f, synth(n)); } catch (IOException e) { Log.w(MainActivity.TAG, "sfx " + n, e); continue; }
            }
            ids.put(n, pool.load(f.getAbsolutePath(), 1));
        }
    }

    void play(String name) {
        if (!enabled) return;
        Integer id = ids.get(name);
        if (id == null) return;
        if (name.equals("move")) {
            // Fast wheel repeats: keep the ticks from piling up.
            long now = System.currentTimeMillis();
            if (now - lastMove < 45) return;
            lastMove = now;
        }
        pool.play(id, volume, volume, 1, 0, 1f);
    }

    void release() { pool.release(); }

    // ------------------------------------------------------------------ synthesis

    static short[] synth(String n) {
        switch (n) {
            case "move":   return tone(new float[]{1400}, 0.045f, 0.004f, 0.55f, true);
            case "select": return seq(new float[]{880, 1320}, 0.07f, 0.6f);
            case "back":   return seq(new float[]{990, 660}, 0.07f, 0.55f);
            case "start":  return seq(new float[]{660, 880, 1320, 1760}, 0.065f, 0.6f);
            default:       return tone(new float[]{180, 185}, 0.22f, 0.01f, 0.5f, false); // error buzz
        }
    }

    /** One note: summed square-ish partials with a quick attack and exponential decay. */
    static short[] tone(float[] freqs, float secs, float attack, float amp, boolean click) {
        int n = (int) (secs * RATE);
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            float t = i / (float) RATE;
            float env = (t < attack ? t / attack : 1f) * (float) Math.exp(-(t - attack) * (click ? 60 : 9));
            float s = 0;
            for (float f : freqs) {
                double ph = 2 * Math.PI * f * t;
                s += (float) (Math.sin(ph) + 0.3 * Math.sin(3 * ph) + 0.15 * Math.sin(5 * ph));
            }
            s = s / (freqs.length * 1.45f) * env * amp;
            out[i] = (short) (Math.max(-1f, Math.min(1f, s)) * 32767);
        }
        return out;
    }

    /** Notes one after another, each ringing a little into the next. */
    static short[] seq(float[] freqs, float step, float amp) {
        int stepN = (int) (step * RATE), tail = (int) (0.12f * RATE);
        short[] out = new short[stepN * freqs.length + tail];
        for (int k = 0; k < freqs.length; k++) {
            short[] note = tone(new float[]{freqs[k]}, step + 0.12f, 0.003f, amp, false);
            for (int i = 0; i < note.length && k * stepN + i < out.length; i++) {
                int v = out[k * stepN + i] + note[i];
                out[k * stepN + i] = (short) Math.max(-32768, Math.min(32767, v));
            }
        }
        return out;
    }

    static void writeWav(File f, short[] pcm) throws IOException {
        int data = pcm.length * 2;
        byte[] b = new byte[44 + data];
        put(b, 0, "RIFF"); le32(b, 4, 36 + data); put(b, 8, "WAVE");
        put(b, 12, "fmt "); le32(b, 16, 16); le16(b, 20, 1); le16(b, 22, 1);
        le32(b, 24, RATE); le32(b, 28, RATE * 2); le16(b, 32, 2); le16(b, 34, 16);
        put(b, 36, "data"); le32(b, 40, data);
        for (int i = 0; i < pcm.length; i++) le16(b, 44 + i * 2, pcm[i]);
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(b); }
    }

    private static void put(byte[] b, int o, String s) { for (int i = 0; i < 4; i++) b[o + i] = (byte) s.charAt(i); }
    private static void le16(byte[] b, int o, int v) { b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); }
    private static void le32(byte[] b, int o, int v) { le16(b, o, v); le16(b, o + 2, v >> 16); }
}
