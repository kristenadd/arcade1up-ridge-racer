package com.kaddington.gridstart;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;

import org.json.JSONObject;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;

import java.io.File;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Grid Start: a launcher for the Arcade1Up racing cabinet. Systems first, then a
 * system's games, each with its settings (if it has any) beside it.
 *
 * Content folder: the "root" intent extra, else the first of
 * /storage/emulated/0/GridStart, &lt;SD card&gt;/GridStart and the app's own files dir
 * that holds a launcher.json.
 */
public class MainActivity extends Activity implements LauncherView.Model, CabinetInput.Listener {
    static final String TAG = "GridStart";
    static final int MODE_SYSTEMS = 0, MODE_GAMES = 1;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private LauncherView view;
    private Images images;
    private CabinetInput input;
    private Sounds sounds;
    private SharedPreferences prefs;

    private Config config;
    private String error;
    private int mode = MODE_SYSTEMS, systemIndex, gameIndex, optionRow;
    private String message;
    private final Runnable clearMessage = new Runnable() {
        public void run() { message = null; view.invalidate(); }
    };
    /** Option choices per "system/game", as option id → value index. */
    private final Map<String, Map<String, Integer>> choices = new HashMap<>();
    private long launchedAt;
    /** The controls splash, while it's up: its labels, and what gas or START then starts. */
    private JSONObject splash;
    private Runnable afterSplash;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("gridstart", MODE_PRIVATE);
        images = new Images(ui, new Runnable() { public void run() { view.invalidate(); } });
        view = new LauncherView(this, this, images);
        setContentView(view);
        input = new CabinetInput(ui, this);
        sounds = new Sounds();
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, 1);
        } else {
            reload();
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) { reload(); }

    @Override protected void onResume() {
        super.onResume();
        hideSystemUi();
        input.start();
        input.requireRelease();
        closeSplash();
        ReturnWatcher.stop(this);   // back in front: nothing left to watch
        BridgeLayout.send(this, null);   // and the bridge back to its default layout
        // Back from a game: pick up any edits to the content folder.
        if (config != null && launchedAt != 0) { launchedAt = 0; reload(); }
    }

    @Override protected void onPause() {
        super.onPause();
        input.stop();
        saveState();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        images.shutdown();
        sounds.release();
    }

    @Override public void onWindowFocusChanged(boolean f) { if (f) hideSystemUi(); }

    private void hideSystemUi() {
        view.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    // ------------------------------------------------------------------ loading

    /** At boot, as the home app, Grid Start can start before the SD card is mounted. */
    private final Runnable retryLoad = new Runnable() { public void run() { if (config == null) reload(); } };

    private void reload() {
        ui.removeCallbacks(retryLoad);
        closeSplash();
        Map<String, String> builtins = new LinkedHashMap<>();
        String internal = Environment.getExternalStorageDirectory().getAbsolutePath();
        String sd = findSdCard();
        builtins.put("internal", internal);
        builtins.put("sd", sd != null ? sd : internal);
        File root = findRoot(internal, sd);
        if (root == null) {
            error = "No content folder found. Put GridStart/launcher.json in one of:\n"
                    + "  " + internal + "/GridStart\n"
                    + (sd != null ? "  " + sd + "/GridStart\n" : "")
                    + "  " + appFiles() + "\n"
                    + "(or start with --es root <folder>)";
            config = null;
            view.invalidate();
            ui.postDelayed(retryLoad, 2000);
            return;
        }
        builtins.put("root", root.getAbsolutePath());
        try {
            config = Config.load(root, builtins);
            error = config.systems.isEmpty() ? "No systems in " + root + "/systems" : null;
            for (String w : config.warnings) Log.w(TAG, w);
            if (!config.warnings.isEmpty()) showMessage(config.warnings.get(0));
            restoreState();
            images.get(config.splashImage, LauncherView.W);   // ready before it's needed
            sounds.load(this, root, config.soundVolume, config.sounds);
        } catch (Exception e) {
            Log.e(TAG, "load", e);
            error = "Couldn't load " + root + ":\n" + e.getMessage();
            config = null;
        }
        view.modeChanged();
        view.invalidate();
    }

    private File findRoot(String internal, String sd) {
        String extra = getIntent() != null ? getIntent().getStringExtra("root") : null;
        String[] candidates = {extra, internal + "/GridStart", sd != null ? sd + "/GridStart" : null, appFiles()};
        for (String c : candidates)
            if (c != null && new File(c, "launcher.json").isFile()) return new File(c);
        return null;
    }

    private String appFiles() {
        File f = getExternalFilesDir(null);
        return f != null ? f.getAbsolutePath() : getFilesDir().getAbsolutePath();
    }

    /** The removable card: a /storage/XXXX-XXXX folder that isn't emulated or self. */
    static String findSdCard() {
        File[] vols = new File("/storage").listFiles();
        if (vols == null) return null;
        for (File v : vols) {
            String n = v.getName();
            if (n.equals("emulated") || n.equals("self") || !v.isDirectory()) continue;
            if (n.matches("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) return v.getAbsolutePath();
        }
        return null;
    }

    private void restoreState() {
        systemIndex = clamp(prefs.getInt("system", 0), config.systems.size());
        mode = MODE_SYSTEMS;
        gameIndex = 0;
        if (prefs.getBoolean("inGames", false)) {
            Config.GameSystem s = config.systems.get(systemIndex);
            if (!s.direct && !s.games.isEmpty()) {
                mode = MODE_GAMES;
                gameIndex = clamp(prefs.getInt("game." + s.id, 0), s.games.size());
                selectStartRace();
            }
        }
    }

    private void saveState() {
        if (config == null || config.systems.isEmpty()) return;
        SharedPreferences.Editor e = prefs.edit();
        e.putInt("system", systemIndex);
        e.putBoolean("inGames", mode != MODE_SYSTEMS);
        Config.GameSystem s = config.systems.get(systemIndex);
        if (mode != MODE_SYSTEMS) e.putInt("game." + s.id, gameIndex);
        e.apply();
    }

    // ------------------------------------------------------------------ input

    @Override public void onInput(CabinetInput.Ev e) {
        if (config == null || config.systems.isEmpty()) return;
        if (splash != null) { onSplashInput(e); return; }
        Config.GameSystem s = config.systems.get(systemIndex);
        switch (mode) {
            case MODE_SYSTEMS:
                switch (e) {
                    case LEFT: moveSystem(-1); break;
                    case RIGHT: moveSystem(1); break;
                    case GAS: case START:
                        if (s.direct) launch(s, null);
                        else if (s.games.isEmpty()) { sounds.play("error"); showMessage("No games in " + s.name); }
                        else {
                            sounds.play("select");
                            mode = MODE_GAMES;
                            gameIndex = clamp(prefs.getInt("game." + s.id, 0), s.games.size());
                            selectStartRace();
                            view.modeChanged();
                        }
                        break;
                    default: break;
                }
                break;
            case MODE_GAMES: {
                // The game's settings are live here too: the shifter picks a row, and the
                // wheel changes that setting, or on START RACE moves to another game.
                Config.Game g = s.games.get(gameIndex);
                boolean onSetting = optionRow < g.options.size();
                switch (e) {
                    case LEFT: case RIGHT: {
                        int d = e == CabinetInput.Ev.LEFT ? -1 : 1;
                        if (onSetting) changeSetting(g, g.options.get(optionRow), d); else moveGame(d);
                        break;
                    }
                    case SHIFT_UP: moveRow(g, -1); break;
                    case SHIFT_DOWN: case VIEW: moveRow(g, 1); break;
                    case GAS: case START: launch(s, g); break;
                    case BRAKE:
                        sounds.play("back");
                        if (onSetting) { selectStartRace(); input.requireWheelCentre(); break; }
                        prefs.edit().putInt("game." + s.id, gameIndex).apply();
                        mode = MODE_SYSTEMS;
                        view.modeChanged();
                        break;
                    default: break;
                }
                break;
            }
        }
        // Remember where you are on every move, so a restart (an update, a reboot) comes
        // back to the same system and game, not to the last one launched.
        saveState();
        view.invalidate();
    }

    /** On the controls splash, gas or START starts the game and brake goes back. */
    private void onSplashInput(CabinetInput.Ev e) {
        if (launchedAt != 0) return;   // already on its way
        if (e == CabinetInput.Ev.GAS || e == CabinetInput.Ev.START) afterSplash.run();
        else if (e == CabinetInput.Ev.BRAKE) { sounds.play("back"); closeSplash(); }
    }

    private void closeSplash() {
        splash = null;
        afterSplash = null;
        view.invalidate();
    }

    private void moveSystem(int d) {
        int n = config.systems.size();
        if (n < 2) return;
        systemIndex = (systemIndex + d + n) % n;
        sounds.play("move");
        view.moved(d);
    }

    private void moveGame(int d) {
        Config.GameSystem s = config.systems.get(systemIndex);
        int n = s.games.size();
        if (n < 2) return;
        gameIndex = (gameIndex + d + n) % n;
        selectStartRace();
        sounds.play("move");
        view.moved(d);
    }

    /** START RACE is the row after the last setting (the only row for a game without settings). */
    private void selectStartRace() {
        optionRow = config.systems.get(systemIndex).games.get(gameIndex).options.size();
    }

    private void moveRow(Config.Game g, int d) {
        if (g.options.isEmpty()) return;
        int rows = g.options.size() + 1;
        optionRow = (optionRow + d + rows) % rows;
        // A wheel still turned from the last row mustn't change this one, or switch games.
        input.requireWheelCentre();
        sounds.play("move");
    }

    private void changeSetting(Config.Game g, Config.Option o, int d) {
        Map<String, Integer> ch = choices(g);
        Integer cur = ch.get(o.id);
        int k = (cur == null ? o.defaultIndex : cur) + d;
        if (k < 0 || k >= o.values.size()) return;
        ch.put(o.id, k);
        saveChoices(g);
        sounds.play("move");
    }

    /** Keys: a keyboard or gamepad off the cabinet, and the cabinet's buttons when the raw devices aren't readable. */
    @Override public boolean dispatchKeyEvent(KeyEvent k) {
        int code = k.getKeyCode();
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_MUTE)
            return super.dispatchKeyEvent(k);
        if (k.getAction() != KeyEvent.ACTION_DOWN) return true;
        // umidokey2 only repeats the wheel and pedals as key presses: never use it. The raw
        // reader has the buttons too, so "robot" counts only when that can't be read.
        String dev = deviceName(k);
        if (dev.startsWith("umidokey") || input.alive() && dev.equals("robot")) return true;
        CabinetInput.Ev e = null;
        boolean repeat = k.getRepeatCount() > 0;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT: e = CabinetInput.Ev.LEFT; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: e = CabinetInput.Ev.RIGHT; break;
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_PAGE_UP: e = CabinetInput.Ev.SHIFT_UP; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_PAGE_DOWN: e = CabinetInput.Ev.SHIFT_DOWN; break;
            case KeyEvent.KEYCODE_BUTTON_A: case KeyEvent.KEYCODE_SPACE: case KeyEvent.KEYCODE_Z:
            case KeyEvent.KEYCODE_DPAD_CENTER:
                e = CabinetInput.Ev.GAS; break;
            case KeyEvent.KEYCODE_BUTTON_B: case KeyEvent.KEYCODE_X: case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE: case KeyEvent.KEYCODE_DEL:
                e = CabinetInput.Ev.BRAKE; break;
            case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_BUTTON_START: e = CabinetInput.Ev.START; break;
            case KeyEvent.KEYCODE_BUTTON_C: case KeyEvent.KEYCODE_V: e = CabinetInput.Ev.VIEW; break;
            case KeyEvent.KEYCODE_BUTTON_L1: case KeyEvent.KEYCODE_C: e = CabinetInput.Ev.LIVE; break;
            case KeyEvent.KEYCODE_F5: reload(); return true;
            default: return super.dispatchKeyEvent(k);
        }
        if (repeat && e != CabinetInput.Ev.LEFT && e != CabinetInput.Ev.RIGHT) return true;
        onInput(e);
        return true;
    }

    private static String deviceName(KeyEvent k) {
        InputDevice d = k.getDevice();
        return d != null && d.getName() != null ? d.getName() : "";
    }

    // ------------------------------------------------------------------ launching

    private void launch(final Config.GameSystem s, final Config.Game g) {
        if (launchedAt != 0) return;   // already on its way
        final Config.Resolved r = config.resolve(s, g, g != null ? choices(g) : null);
        if (!r.missing.isEmpty()) {
            sounds.play("error");
            showMessage("Missing:\n" + join(r.missing));
            Log.w(TAG, "missing " + r.missing);
            return;
        }
        if (r.splash == null) { start(s, g, r); return; }
        sounds.play("select");
        splash = r.splash;
        afterSplash = new Runnable() { public void run() { start(s, g, r); } };
        view.invalidate();
    }

    private void start(final Config.GameSystem s, final Config.Game g, final Config.Resolved r) {
        try {
            Intent i = Launch.build(this, r.spec);
            Log.i(TAG, "launch " + (g != null ? s.id + "/" + g.id : s.id) + ": " + Launch.describe(i));
            saveState();
            // The game's control layout (or the default) is in place before it starts.
            BridgeLayout.send(this, r.spec.optJSONObject("controls"), BridgeLayout.isRetroArchGame(r.spec));
            if (r.spec.has("controls")) Log.i(TAG, "controls: " + r.spec.optJSONObject("controls"));
            launchedAt = System.currentTimeMillis();
            sounds.play("start");
            final Intent go = i;
            // Let the start jingle sound before the game takes over the screen and audio.
            ui.postDelayed(new Runnable() {
                public void run() {
                    try {
                        startActivity(go);
                        JSONObject ret = r.spec.optJSONObject("return");
                        if (ret != null) ReturnWatcher.start(MainActivity.this, ret);
                    }
                    catch (Exception ex) { failed(ex, r, s, g); }
                }
            }, 350);
        } catch (Exception ex) {
            failed(ex, r, s, g);
        }
    }

    private void failed(Exception ex, Config.Resolved r, Config.GameSystem s, Config.Game g) {
        Log.e(TAG, "launch", ex);
        launchedAt = 0;
        closeSplash();
        sounds.play("error");
        String why = ex instanceof android.content.ActivityNotFoundException
                ? r.spec.optString("package") + " isn't installed" : ex.getMessage();
        showMessage("Can't start " + (g != null ? g.title : s.name) + ":\n" + why);
    }

    private static String join(java.util.List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (String s : l) { if (sb.length() > 0) sb.append('\n'); sb.append(s); }
        return sb.toString();
    }

    private void showMessage(String m) {
        message = m;
        ui.removeCallbacks(clearMessage);
        ui.postDelayed(clearMessage, 3500);
        view.invalidate();
    }

    // ------------------------------------------------------------------ model

    @Override public Config config() { return config; }
    @Override public int mode() { return mode; }
    @Override public int systemIndex() { return systemIndex; }
    @Override public int gameIndex() { return gameIndex; }
    @Override public int optionRow() { return optionRow; }
    @Override public String message() { return message; }
    @Override public String error() { return error; }
    @Override public JSONObject splash() { return splash; }

    @Override public Map<String, Integer> choices(Config.Game g) {
        String key = g.dir.getName() + "/" + g.id;
        Map<String, Integer> m = choices.get(key);
        if (m == null) {
            m = new HashMap<>();
            for (Config.Option o : g.options) {
                String v = prefs.getString("opt." + key + "." + o.id, null);
                int i = v == null ? -1 : o.values.indexOf(v);
                if (i >= 0) m.put(o.id, i);
            }
            choices.put(key, m);
        }
        return m;
    }

    private void saveChoices(Config.Game g) {
        String key = g.dir.getName() + "/" + g.id;
        SharedPreferences.Editor e = prefs.edit();
        for (Map.Entry<String, Integer> en : choices(g).entrySet()) {
            for (Config.Option o : g.options)
                if (o.id.equals(en.getKey())) e.putString("opt." + key + "." + o.id, o.values.get(en.getValue()));
        }
        e.apply();
    }

    static int clamp(int v, int n) { return v < 0 || v >= n ? 0 : v; }
}
