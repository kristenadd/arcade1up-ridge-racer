package com.kaddington.gridstart;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loads the launcher's content folder.
 *
 * <pre>
 * GridStart/
 *   launcher.json              global vars and launcher templates
 *   systems/&lt;System&gt;/
 *     system.json              name, order, images, launcher, vars (all optional)
 *     logo.png background.png cabinet.png
 *     &lt;game&gt;.png               a game's logo
 *     &lt;game&gt;.json              the game's sidecar: title, vars, launch, options
 * </pre>
 *
 * A launch is described by a JSON "spec" (package, activity, extras, flags, requires),
 * merged from launcher template → system → game, with ${var} placeholders filled from
 * global vars → system vars → game vars → the chosen option values.
 */
final class Config {
    static final class Option {
        String id, label;
        final List<String> labels = new ArrayList<>();
        final List<String> values = new ArrayList<>();
        final List<JSONObject> valueVars = new ArrayList<>();
        int defaultIndex;
    }

    static final class Game {
        String id, title, subtitle;
        File dir, logo, background;
        int order = 1000;
        boolean hidden;
        String launcher;
        JSONObject vars = new JSONObject();
        JSONObject launch = new JSONObject();
        final List<Option> options = new ArrayList<>();
        /** "ShowSplashscreen", or null if it doesn't say; and the "splash" labels. */
        Boolean showSplash;
        JSONObject splash;
    }

    static final class GameSystem {
        String id, name, subtitle;
        File dir, logo, background, cabinet;
        int order = 1000;
        String launcher;
        JSONObject vars = new JSONObject();
        JSONObject launch = new JSONObject();
        /** Launches straight away instead of opening a game list (e.g. the Ridge Racer launcher). */
        boolean direct;
        /** Keep the cabinet in the panel inside the system too ("cabinet_in_games"), not just on the selector. */
        boolean cabinetInGames;
        /** What the system holds, for the count ("item"): "3 GAMES", or "3 APPS" for "app". */
        String item = "game";

        Boolean showSplash;
        JSONObject splash;

        String count() { return games.size() + " " + item.toUpperCase() + (games.size() == 1 ? "" : "S"); }

        final List<Game> games = new ArrayList<>();
    }

    File root;
    String title = "GRID START";
    boolean sounds = true;
    float soundVolume = 0.8f;
    JSONObject vars = new JSONObject();
    JSONObject launchers = new JSONObject();
    /** The picture under the controls splash, or null if there is none (then no splash is shown). */
    File splashImage;
    boolean showSplash;
    JSONObject splash;
    final List<GameSystem> systems = new ArrayList<>();
    final List<String> warnings = new ArrayList<>();

    static final String[] IMAGE_EXT = {".png", ".jpg", ".jpeg", ".webp"};
    /** "daytona.background.jpg" is shown behind daytona in the games list, in place of the system's background. */
    static final String GAME_BACKGROUND = ".background";
    static final String[] RESERVED = {"logo", "background", "cabinet", "system", "launcher"};

    static Config load(File root, Map<String, String> builtins) throws IOException {
        Config c = new Config();
        c.root = root;
        JSONObject top = readJson(new File(root, "launcher.json"), c.warnings);
        if (top == null) top = new JSONObject();
        c.title = top.optString("title", c.title);
        c.sounds = top.optBoolean("sounds", true);
        c.soundVolume = (float) top.optDouble("sound_volume", 0.8);
        c.vars = top.optJSONObject("vars") != null ? top.optJSONObject("vars") : new JSONObject();
        for (Map.Entry<String, String> e : builtins.entrySet())
            if (!c.vars.has(e.getKey())) put(c.vars, e.getKey(), e.getValue());
        c.launchers = top.optJSONObject("launchers") != null ? top.optJSONObject("launchers") : new JSONObject();

        c.splashImage = image(root, top.optString("splash_image", "splash"));
        c.showSplash = top.optBoolean("ShowSplashscreen", false);
        c.splash = top.optJSONObject("splash");

        File sysDir = new File(root, top.optString("systems_dir", "systems"));
        File[] dirs = sysDir.listFiles();
        if (dirs == null) throw new IOException("No systems folder: " + sysDir);
        for (File d : dirs) {
            if (!d.isDirectory() || d.getName().startsWith(".")) continue;
            GameSystem s = loadSystem(d, c.warnings);
            if (s != null && (s.direct || !s.games.isEmpty())) c.systems.add(s);
        }
        Collections.sort(c.systems, new Comparator<GameSystem>() {
            public int compare(GameSystem a, GameSystem b) {
                return a.order != b.order ? Integer.compare(a.order, b.order) : a.name.compareToIgnoreCase(b.name);
            }
        });
        return c;
    }

    static GameSystem loadSystem(File d, List<String> warnings) {
        GameSystem s = new GameSystem();
        s.id = d.getName();
        s.dir = d;
        JSONObject j = readJson(new File(d, "system.json"), warnings);
        if (j == null) j = new JSONObject();
        s.name = j.optString("name", s.id);
        s.subtitle = j.optString("subtitle", "");
        s.order = j.optInt("order", 1000);
        s.logo = image(d, j.optString("logo", "logo"));
        s.background = image(d, j.optString("background", "background"));
        s.cabinet = image(d, j.optString("cabinet", "cabinet"));
        s.launcher = j.optString("launcher", null);
        if (j.optJSONObject("vars") != null) s.vars = j.optJSONObject("vars");
        if (j.optJSONObject("launch") != null) s.launch = j.optJSONObject("launch");
        s.direct = j.optBoolean("direct", false);
        s.showSplash = flag(j, "ShowSplashscreen");
        s.splash = j.optJSONObject("splash");
        s.item = j.optString("item", s.item);
        s.cabinetInGames = j.optBoolean("cabinet_in_games", false);
        if (s.direct) return s;

        // Every image that isn't a system image is a game; every .json beside it describes it.
        Map<String, Game> byId = new LinkedHashMap<>();
        File[] files = d.listFiles();
        if (files == null) return s;
        for (File f : files) {
            String n = f.getName();
            if (n.startsWith(".")) continue;
            String stem = stem(n), low = n.toLowerCase();
            if (isReserved(stem) || stem.endsWith(GAME_BACKGROUND)) continue;
            if (low.endsWith(".json")) {
                JSONObject gj = readJson(f, warnings);
                if (gj == null) continue;
                Game g = byId.get(stem);
                if (g == null) { g = new Game(); g.id = stem; g.dir = d; byId.put(stem, g); }
                applyGame(g, gj, d);
            } else if (isImage(low)) {
                Game g = byId.get(stem);
                if (g == null) { g = new Game(); g.id = stem; g.dir = d; byId.put(stem, g); }
                if (g.logo == null) g.logo = f;
            }
        }
        for (Game g : byId.values()) {
            if (g.title == null) g.title = g.id;
            if (g.background == null) g.background = image(d, g.id + GAME_BACKGROUND);
            if (!g.hidden) s.games.add(g);
        }
        Collections.sort(s.games, new Comparator<Game>() {
            public int compare(Game a, Game b) {
                return a.order != b.order ? Integer.compare(a.order, b.order) : a.title.compareToIgnoreCase(b.title);
            }
        });
        return s;
    }

    static void applyGame(Game g, JSONObject j, File dir) {
        g.title = j.optString("title", g.title);
        g.subtitle = j.optString("subtitle", null);
        g.order = j.optInt("order", g.order);
        g.hidden = j.optBoolean("hidden", false);
        g.launcher = j.optString("launcher", null);
        if (j.has("logo")) {
            File f = new File(dir, j.optString("logo"));
            if (f.isFile()) g.logo = f;
        }
        if (j.has("background")) {
            File f = new File(dir, j.optString("background"));
            if (f.isFile()) g.background = f;
        }
        if (j.optJSONObject("vars") != null) g.vars = j.optJSONObject("vars");
        if (j.optJSONObject("launch") != null) g.launch = j.optJSONObject("launch");
        g.showSplash = flag(j, "ShowSplashscreen");
        g.splash = j.optJSONObject("splash");
        JSONArray opts = j.optJSONArray("options");
        if (opts == null) return;
        for (int i = 0; i < opts.length(); i++) {
            JSONObject o = opts.optJSONObject(i);
            if (o == null) continue;
            Option op = new Option();
            op.id = o.optString("id", "option" + i);
            op.label = o.optString("label", op.id);
            JSONArray vals = o.optJSONArray("values");
            if (vals == null) continue;
            for (int k = 0; k < vals.length(); k++) {
                Object v = vals.opt(k);
                if (v instanceof JSONObject) {
                    JSONObject vo = (JSONObject) v;
                    String value = vo.optString("value", "");
                    op.values.add(value);
                    op.labels.add(vo.optString("label", value));
                    op.valueVars.add(vo.optJSONObject("vars"));
                } else {
                    op.values.add(String.valueOf(v));
                    op.labels.add(String.valueOf(v));
                    op.valueVars.add(null);
                }
            }
            if (op.values.isEmpty()) continue;
            String def = o.optString("default", null);
            op.defaultIndex = def == null ? 0 : Math.max(0, op.values.indexOf(def));
            g.options.add(op);
        }
    }

    // ---------------------------------------------------------------- launch resolution

    /** A spec ready to turn into an Intent: every ${var} filled in. */
    static final class Resolved {
        JSONObject spec;
        Map<String, String> vars;
        /** The controls splash's labels, or null to start without one. */
        JSONObject splash;
        final List<String> missing = new ArrayList<>();
    }

    /**
     * @param choices option id → chosen index (may be empty)
     */
    Resolved resolve(GameSystem s, Game g, Map<String, Integer> choices) {
        String lname = g != null && g.launcher != null ? g.launcher : s.launcher;
        if (g != null && g.launch.has("launcher")) lname = g.launch.optString("launcher");
        if (lname == null && s.launch.has("launcher")) lname = s.launch.optString("launcher");
        JSONObject spec = new JSONObject();
        if (lname != null) {
            JSONObject t = launchers.optJSONObject(lname);
            if (t == null) warnings.add("Unknown launcher '" + lname + "'");
            else merge(spec, t);
        }
        merge(spec, s.launch);
        if (g != null) merge(spec, g.launch);

        Map<String, String> v = new HashMap<>();
        addAll(v, vars);
        // The spec's own "vars" (from the launcher template) are defaults the system and game override.
        if (spec.optJSONObject("vars") != null) addAll(v, spec.optJSONObject("vars"));
        v.put("system", s.id);
        v.put("system_dir", s.dir.getAbsolutePath());
        addAll(v, s.vars);
        if (g != null) {
            v.put("game", g.id);
            v.put("set", g.id);
            v.put("title", g.title);
            addAll(v, g.vars);
            for (Option op : g.options) {
                Integer idx = choices != null ? choices.get(op.id) : null;
                int i = idx == null || idx < 0 || idx >= op.values.size() ? op.defaultIndex : idx;
                v.put(op.id, op.values.get(i));
                if (op.valueVars.get(i) != null) addAll(v, op.valueVars.get(i));
            }
        }
        // Vars may refer to other vars: fill them in a few passes.
        for (int pass = 0; pass < 4; pass++)
            for (Map.Entry<String, String> e : v.entrySet()) e.setValue(fill(e.getValue(), v));

        spec.remove("vars");
        Resolved r = new Resolved();
        r.vars = v;
        r.spec = (JSONObject) fillAll(spec, v);
        // The game says whether it has a splash, else its system, else launcher.json.
        boolean show = g != null && g.showSplash != null ? g.showSplash
                : s.showSplash != null ? s.showSplash : showSplash;
        if (show && splashImage != null) {
            JSONObject labels = new JSONObject();
            merge(labels, splash);
            merge(labels, s.splash);
            if (g != null) merge(labels, g.splash);
            r.splash = (JSONObject) fillAll(labels, v);
        }
        JSONArray req = r.spec.optJSONArray("requires");
        if (req != null)
            for (int i = 0; i < req.length(); i++) {
                String p = req.optString(i, "");
                if (!p.isEmpty() && !new File(p).exists()) r.missing.add(p);
            }
        return r;
    }

    static final Pattern VAR = Pattern.compile("\\$\\{([A-Za-z0-9_.\\-]+)\\}");

    static String fill(String s, Map<String, String> v) {
        if (s == null || s.indexOf("${") < 0) return s;
        Matcher m = VAR.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String val = v.get(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(val == null ? "" : val));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static Object fillAll(Object o, Map<String, String> v) {
        try {
            if (o instanceof String) return fill((String) o, v);
            if (o instanceof JSONObject) {
                JSONObject src = (JSONObject) o, out = new JSONObject();
                Iterator<String> it = src.keys();
                while (it.hasNext()) { String k = it.next(); out.put(k, fillAll(src.get(k), v)); }
                return out;
            }
            if (o instanceof JSONArray) {
                JSONArray src = (JSONArray) o, out = new JSONArray();
                for (int i = 0; i < src.length(); i++) out.put(fillAll(src.get(i), v));
                return out;
            }
        } catch (Exception ignored) {
        }
        return o;
    }

    /** Deep-merges b into a: objects merge, everything else (arrays too) replaces. */
    static void merge(JSONObject a, JSONObject b) {
        if (b == null) return;
        try {
            Iterator<String> it = b.keys();
            while (it.hasNext()) {
                String k = it.next();
                Object bv = b.get(k), av = a.opt(k);
                if (bv instanceof JSONObject && av instanceof JSONObject) {
                    JSONObject copy = new JSONObject(av.toString());
                    merge(copy, (JSONObject) bv);
                    a.put(k, copy);
                } else if (bv instanceof JSONObject) {
                    a.put(k, new JSONObject(bv.toString()));
                } else {
                    a.put(k, bv);
                }
            }
        } catch (Exception ignored) {
        }
    }

    /** A true/false setting, or null if it isn't there. */
    static Boolean flag(JSONObject j, String k) { return j.has(k) ? (Boolean) j.optBoolean(k) : null; }

    static void addAll(Map<String, String> m, JSONObject o) {
        if (o == null) return;
        Iterator<String> it = o.keys();
        while (it.hasNext()) { String k = it.next(); m.put(k, o.optString(k, "")); }
    }

    static void put(JSONObject o, String k, String v) {
        try { o.put(k, v); } catch (Exception ignored) { }
    }

    // ---------------------------------------------------------------- files

    static JSONObject readJson(File f, List<String> warnings) {
        if (!f.isFile()) return null;
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int n = 0;
            while (n < b.length) { int r = in.read(b, n, b.length - n); if (r < 0) break; n += r; }
            return new JSONObject(new String(b, 0, n, Charset.forName("UTF-8")));
        } catch (Exception e) {
            warnings.add(f.getName() + ": " + e.getMessage());
            return null;
        }
    }

    static File image(File dir, String name) {
        File f = new File(dir, name);
        if (f.isFile()) return f;
        for (String ext : IMAGE_EXT) {
            f = new File(dir, name + ext);
            if (f.isFile()) return f;
        }
        return null;
    }

    static boolean isImage(String lowName) {
        for (String ext : IMAGE_EXT) if (lowName.endsWith(ext)) return true;
        return false;
    }

    static boolean isReserved(String stem) {
        for (String r : RESERVED) if (r.equalsIgnoreCase(stem)) return true;
        return false;
    }

    static String stem(String n) {
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }
}
