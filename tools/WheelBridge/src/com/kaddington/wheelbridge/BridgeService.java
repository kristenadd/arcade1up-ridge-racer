package com.kaddington.wheelbridge;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.FileInputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Reads the Ridge Racer cabinet's analog controls from /dev/umidokey3 and forwards them
 * to RetroArch's "Network RetroPad" (network remote) over UDP on localhost.
 *
 * /dev/umidokey3 returns 4 bytes per read:
 *   [0] brake  255 = released, lower = pressed
 *   [1] gas    255 = released, lower = pressed
 *   [2] wheel  0 = full left, 128 = centre, 255 = full right
 *   [3] unknown (always 0 so far)
 *
 * RetroArch wire format (input/input_driver.h, struct remote_message), host byte order:
 *   int port; int device; int index; int id; uint16_t state;  -> sizeof == 20 on ARM
 * Sent to 127.0.0.1:(network_remote_base_port + user), default 55400 for player 1.
 * RETRO_DEVICE_ANALOG = 5, index 0 = left stick, 1 = right stick, id 0 = X, 1 = Y.
 * RetroArch only uses a remote analog value when it is non-zero, so local input still
 * works when the wheel is centred / pedals released.
 *
 * Mapping (player 1 RetroPad):
 *   wheel -> left stick X
 *   gas   -> right stick Y up   (negative); past 25%: A (menu OK) + R2 (accelerate)
 *   brake -> right stick Y down (positive); past 25%: B (menu back) + L2 (brake)
 *   LIVE  -> Select (coin)      START -> Start     LIVE+START -> RetroArch menu combo
 *   (when Grid Start launched the game, LIVE+START instead sends L3+R, RetroArch's quit combo)
 *   shifter up -> R (shift up)   shifter down -> L (shift down)   VIEW -> R
 *   wheel past 50% left/right -> D-pad Up/Down (menu navigation)
 *   (see buttonsFor() for how this changes if RetroArch's GET_STATUS is available)
 * Buttons come from /dev/umidokey (4 bytes, P1 bitmask in the first 16-bit LE word).
 */
public class BridgeService extends Service {
    static final String TAG = "WheelBridge";
    static final String CHANNEL = "bridge";

    static final int RETRO_DEVICE_ANALOG = 5;
    static final int MSG_SIZE = 20;

    // Live state, read by MainActivity for display.
    static volatile boolean running;
    static volatile int rawBrake = -1, rawGas = -1, rawWheel = -1, rawExtra = -1;
    static volatile int outWheel, outPedals;
    static volatile long packetsSent, reads;
    static volatile String lastError;
    static volatile int gasFloor = 255, brakeFloor = 255; // lowest value seen = fully pressed

    // Tunables
    static final int WHEEL_CENTRE = 128;
    static final int WHEEL_DEADZONE = 2;      // raw units either side of centre
    static final int PEDAL_DEADZONE = 6;      // raw units below rest before it counts
    static final int PEDAL_MIN_TRAVEL = 60;   // assume at least this much travel before auto-range kicks in

    private Thread worker;
    private MotorLink motorLink;
    private int port = 55400;

    @Override public IBinder onBind(Intent i) { return null; }

    /** Grid Start sends this with the game's layout (extra "layout", JSON), or without it to reset. */
    static final String ACTION_LAYOUT = "com.kaddington.wheelbridge.LAYOUT";

    /** The same as LIVE + VIEW, for trying it over adb. */
    static final String ACTION_NEXT_WHEEL_MODE = "com.kaddington.wheelbridge.NEXT_WHEEL_MODE";

    /** Index in WheelMode.ALL; kept between games and restarts. */
    static volatile int wheelMode;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Toast toast;

    /** Steps to the next steering response and shows its name over the game. */
    private void nextWheelMode() {
        Layout l = activeLayout();
        if (!l.wheelModes) { Log.i(TAG, "wheel mode: not used by layout " + l.name); return; }
        final int n = (wheelMode + 1) % WheelMode.ALL.length;
        wheelMode = n;
        getSharedPreferences("bridge", MODE_PRIVATE).edit().putInt("wheelMode", n).apply();
        final WheelMode m = WheelMode.ALL[n];
        Log.i(TAG, "wheel mode: " + m.name);
        ui.post(() -> {
            TextView t = new TextView(this);
            t.setText("Steering " + (n + 1) + "/" + WheelMode.ALL.length + ": " + m.name + "\n" + m.detail);
            t.setTextSize(TypedValue.COMPLEX_UNIT_PX, getResources().getDisplayMetrics().heightPixels / 24f);
            t.setTextColor(Color.WHITE);
            t.setGravity(Gravity.CENTER);
            t.setBackgroundColor(0xD0000000);
            t.setPadding(40, 20, 40, 20);
            if (toast != null) toast.cancel();
            toast = new Toast(this);
            toast.setView(t);
            toast.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, 40);
            toast.setDuration(Toast.LENGTH_SHORT);
            toast.show();
        });
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, buildNotification());
        if (intent != null && ACTION_LAYOUT.equals(intent.getAction())) {
            setLayout(intent.getStringExtra("layout"));
            quitOnExit = intent.getBooleanExtra("quit_on_exit", false);
            if (motorLink == null) motorLink = new MotorLink(this);
            motorLink.set(gameLayout == null ? null : gameLayout.rumble);
            Log.i(TAG, "LIVE+START: " + (quitOnExit ? "quit RetroArch" : "RetroArch menu"));
        }
        SharedPreferences p = getSharedPreferences("bridge", MODE_PRIVATE);
        if (!running) wheelMode = Math.floorMod(p.getInt("wheelMode", 0), WheelMode.ALL.length);
        if (intent != null && ACTION_NEXT_WHEEL_MODE.equals(intent.getAction())) nextWheelMode();
        port = p.getInt("port", 55400);
        gasFloor = p.getInt("gasFloor", 255);
        brakeFloor = p.getInt("brakeFloor", 255);
        if (worker == null || !worker.isAlive()) {
            running = true;
            worker = new Thread(this::loop, "wheelbridge");
            worker.start();
            new Thread(this::statusLoop, "wheelbridge-status").start();
            Log.i(TAG, "started, sending to 127.0.0.1:" + port);
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        if (motorLink != null) motorLink.stop();
        if (worker != null) worker.interrupt();
        saveFloors();
        super.onDestroy();
    }

    private Notification buildNotification() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Wheel Bridge", NotificationManager.IMPORTANCE_MIN));
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        return b.setContentTitle("Wheel Bridge running")
                .setContentText("Wheel & pedals -> RetroArch network gamepad")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setOngoing(true)
                .build();
    }

    private void saveFloors() {
        getSharedPreferences("bridge", MODE_PRIVATE).edit()
                .putInt("gasFloor", gasFloor).putInt("brakeFloor", brakeFloor).apply();
    }

    static int wheelToAxis(int raw) {
        int d = raw - WHEEL_CENTRE;
        if (Math.abs(d) <= WHEEL_DEADZONE) return 0;
        // 0..127 on the left, 0..127 on the right
        float f = d < 0 ? d / 128f : d / 127f;
        return clamp(Math.round(f * 32767));
    }

    /** 0.0 (released) .. 1.0 (fully pressed). Pedals rest at 255 and go down when pressed. */
    static float pedal(int raw, int floor) {
        int travel = 255 - raw;
        if (travel <= PEDAL_DEADZONE) return 0f;
        int full = Math.max(255 - floor, PEDAL_MIN_TRAVEL);
        return Math.min(1f, (travel - PEDAL_DEADZONE) / (float) (full - PEDAL_DEADZONE));
    }

    static int clamp(int v) { return Math.max(-32767, Math.min(32767, v)); }

    // Cabinet button bits in /dev/umidokey (P1 16-bit little-endian), measured with WheelTest.
    static final int RAW_START = 0x0020, RAW_SHIFT_UP = 0x0040, RAW_VIEW = 0x0080,
            RAW_LIVE = 0x0200, RAW_SHIFT_DOWN = 0x4000;
    // libretro RetroPad button ids
    static final int RP_B = 0, RP_Y = 1, RP_SELECT = 2, RP_START = 3, RP_UP = 4, RP_DOWN = 5, RP_A = 8;
    static final int RETRO_DEVICE_JOYPAD = 1;
    static final float PEDAL_ON = 0.25f, PEDAL_OFF = 0.15f; // digital gas/brake with hysteresis

    static volatile int rawButtons = -1, outButtons;

    static final int RP_L = 10, RP_R = 11, RP_L2 = 12, RP_R2 = 13, RP_L3 = 14;
    /** RetroArch's quit combo, input_quit_gamepad_combo = "5" (L3 + R). Nothing else sends L3. */
    static final int QUIT_COMBO = 1 << RP_L3 | 1 << RP_R;

    /** RetroArch state from GET_STATUS: 0 = unknown (no reply), 1 = no game loaded, 2 = game loaded. */
    static final int ST_UNKNOWN = 0, ST_MENU = 1, ST_GAME = 2;
    static volatile int raState = ST_UNKNOWN;
    static volatile String status = "unknown";

    /** Wheel-as-D-pad for menus: on past 50% of full lock, off below 35% (hysteresis). */
    static final int WHEEL_MENU_ON = 16384, WHEEL_MENU_OFF = 11468;

    // ------------------------------------------------------------------ per-game layouts

    /**
     * A game's control layout: which RetroPad buttons each cabinet control sends while
     * that game runs. RetroArch 1.22.2 applies no remaps to Network RetroPad buttons
     * (input_driver.c, "Don't process binds if input is coming from Remote RetroPad"),
     * so a game whose core wants the pedals or gears elsewhere is set up here instead.
     * Grid Start sends the layout when it launches the game and clears it on return.
     *
     * JSON, every key optional (missing = the default layout's value):
     *   { "name": "PS1 neGcon",
     *     "gas": ["R2"], "brake": ["L2"], "shift_up": ["A"], "shift_down": ["X"], "view": ["A"],
     *     "live": ["SELECT"],
     *     "wheel_dpad": false,      wheel past half-lock = D-pad Up/Down
     *     "pedal_stick": true,      pedals also on right stick Y (gas up, brake down)
     *     "wheel_scale": 0.5,       steering at full lock, as a part of the stick's range
     *     "wheel_curve": 1.5,       above 1: gentler near the centre
     *     "wheel_min": 0.19,        stick value just off centre, to skip a core's own dead zone
     *     "rumble": "normal",       wheel feedback, for cores that send it (MotorLink): off, weak, normal, strong
     *     "wheel_modes": true }     LIVE + VIEW steps through the steering responses in WheelMode
     * Buttons: B Y SELECT START UP DOWN LEFT RIGHT A X L R L2 R2 L3 R3.
     * START is fixed, and LIVE + START always sends RetroArch's menu (or quit) combo,
     * whatever LIVE sends on its own, so it always opens RetroArch's menu;
     * while the menu is open (toggled by that combo) the default layout applies.
     */
    static final class Layout {
        String name = "default";
        int gas = 1 << RP_A | 1 << RP_R2, brake = 1 << RP_B | 1 << RP_L2;
        int shiftUp = 1 << RP_R, shiftDown = 1 << RP_L, view = 1 << RP_R;
        int live = 1 << RP_SELECT;
        boolean wheelDpad = true, pedalStick = true, wheelModes = false;
        double wheelScale = 1, wheelCurve = 1, wheelMin = 0;
        String rumble = "off";
    }

    static final Layout DEFAULT_LAYOUT = new Layout();
    static volatile Layout gameLayout;       // null = no game layout set
    /**
     * LIVE + START: true (Grid Start launched the game) sends L3 + R, RetroArch's quit
     * combo, so it exits back to Grid Start; false (RetroArch opened on its own) sends
     * Start + Select, RetroArch's menu combo. RetroArch 1.22.2 doesn't answer on its UDP
     * command port here, so the combos are the way in: it checks them on Network
     * RetroPad input, unlike hotkey binds.
     */
    static volatile boolean quitOnExit;
    static volatile boolean menuOpen;        // flipped by LIVE + START while a game layout is set

    static final String[] RP_NAMES = {"B", "Y", "SELECT", "START", "UP", "DOWN", "LEFT", "RIGHT",
            "A", "X", "L", "R", "L2", "R2", "L3", "R3"};

    static Layout parseLayout(JSONObject j) {
        Layout l = new Layout();
        l.name = j.optString("name", "game");
        l.gas = mask(j, "gas", l.gas);
        l.brake = mask(j, "brake", l.brake);
        l.shiftUp = mask(j, "shift_up", l.shiftUp);
        l.shiftDown = mask(j, "shift_down", l.shiftDown);
        l.view = mask(j, "view", l.view);
        l.live = mask(j, "live", l.live);
        l.wheelDpad = j.optBoolean("wheel_dpad", l.wheelDpad);
        l.pedalStick = j.optBoolean("pedal_stick", l.pedalStick);
        l.wheelModes = j.optBoolean("wheel_modes", l.wheelModes);
        l.wheelScale = range(j.optDouble("wheel_scale", l.wheelScale), 0, 1);
        l.wheelCurve = range(j.optDouble("wheel_curve", l.wheelCurve), 0.25, 4);
        l.wheelMin = range(j.optDouble("wheel_min", l.wheelMin), 0, 0.9);
        l.rumble = j.optString("rumble", l.rumble);
        return l;
    }

    static double range(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }

    /** The steering a game gets: wheelMin just off centre, rising to wheelMin + (1 - wheelMin) * wheelScale. */
    static int steer(int axis, Layout l) {
        if (axis == 0 || (l.wheelScale == 1 && l.wheelCurve == 1 && l.wheelMin == 0)) return axis;
        double turn = Math.pow(Math.abs(axis) / 32767.0, l.wheelCurve) * l.wheelScale;
        int out = clamp((int) Math.round((l.wheelMin + (1 - l.wheelMin) * turn) * 32767));
        return axis < 0 ? -out : out;
    }

    private static int mask(JSONObject j, String key, int def) {
        JSONArray a = j.optJSONArray(key);
        if (a == null) return def;
        int m = 0;
        for (int i = 0; i < a.length(); i++) {
            String n = a.optString(i).toUpperCase();
            for (int id = 0; id < RP_NAMES.length; id++) if (RP_NAMES[id].equals(n)) m |= 1 << id;
        }
        return m;
    }

    static String describe(Layout l) {
        return l.name + ": gas=" + names(l.gas) + " brake=" + names(l.brake) + " shift up=" + names(l.shiftUp)
                + " down=" + names(l.shiftDown) + " view=" + names(l.view) + " live=" + names(l.live)
                + (l.wheelDpad ? " wheel=D-pad" : "") + (l.pedalStick ? " pedals=stick" : "")
                + (l.wheelScale != 1 || l.wheelCurve != 1 || l.wheelMin != 0
                   ? " wheel scale=" + l.wheelScale + " curve=" + l.wheelCurve + " min=" + l.wheelMin : "")
                + (l.wheelModes ? " wheel mode=" + WheelMode.ALL[wheelMode].name : "");
    }

    static String names(int m) {
        StringBuilder sb = new StringBuilder();
        for (int id = 0; id < RP_NAMES.length; id++)
            if ((m & 1 << id) != 0) sb.append(sb.length() > 0 ? "+" : "").append(RP_NAMES[id]);
        return sb.length() > 0 ? sb.toString() : "-";
    }

    private void setLayout(String json) {
        menuOpen = false;
        if (json == null || json.trim().isEmpty()) {
            gameLayout = null;
            Log.i(TAG, "layout: default");
            return;
        }
        try {
            gameLayout = parseLayout(new JSONObject(json));
            Log.i(TAG, "layout: " + describe(gameLayout));
        } catch (Exception e) {
            gameLayout = null;
            Log.w(TAG, "bad layout " + json, e);
        }
    }

    /** The layout in effect: the game's, unless none is set or RetroArch's menu is open. */
    static Layout activeLayout() {
        Layout g = gameLayout;
        return g == null || menuOpen ? DEFAULT_LAYOUT : g;
    }

    /** RetroPad buttons under a game layout (the default layout keeps buttonsFor below). */
    static int buttonsFor(int raw, boolean gasOn, boolean brakeOn, int wheelDir, Layout l) {
        int b = 0;
        if ((raw & RAW_START) != 0) b |= 1 << RP_START;
        if ((raw & RAW_LIVE) != 0) b |= l.live;
        if ((raw & RAW_VIEW) != 0) b |= l.view;
        if ((raw & RAW_SHIFT_UP) != 0) b |= l.shiftUp;
        if ((raw & RAW_SHIFT_DOWN) != 0) b |= l.shiftDown;
        if (l.wheelDpad && wheelDir < 0) b |= 1 << RP_UP;
        if (l.wheelDpad && wheelDir > 0) b |= 1 << RP_DOWN;
        if (gasOn) b |= l.gas;
        if (brakeOn) b |= l.brake;
        return b;
    }

    /**
     * RetroPad button bitmask from the raw cabinet buttons, pedal and wheel positions.
     * FBNeo's racing mapping (retro_input.cpp): Accelerator -> R2, Brake -> L2,
     * Gear Shift / Shift Up -> R, Shift Down -> L, Steering -> left stick X.
     *
     * RetroArch 1.22.2 hardcodes L/R and L2/R2 to page-scroll its menus and has no way to
     * tell the bridge whether a menu is open, so the shifter cannot double as menu
     * up/down. Instead the wheel navigates menus:
     *   wheel turned left (past 50%) = D-pad Up, right = D-pad Down
     *   shifter up = R (shift up), shifter down = L (shift down)
     *   gas = A (menu OK) + R2 (accelerate), brake = B (menu back) + L2 (brake)
     *   VIEW = R (also gear shift), LIVE = Select (coin), START = Start
     * ST_MENU (only if a RetroArch with GET_STATUS reports no game): no L/R/L2/R2 at all.
     * ST_GAME (same, game loaded): no wheel-as-D-pad, VIEW = Y.
     *
     * @param wheelDir -1 = wheel past the menu threshold to the left, +1 = right, 0 = neither
     */
    static int buttonsFor(int raw, boolean gasOn, boolean brakeOn, int wheelDir, int st) {
        int b = 0;
        boolean game = st == ST_GAME, menu = st == ST_MENU;
        if ((raw & RAW_START) != 0) b |= 1 << RP_START;
        if ((raw & RAW_LIVE) != 0) b |= 1 << RP_SELECT;       // coin; LIVE+START = menu combo
        if ((raw & RAW_VIEW) != 0) b |= game ? 1 << RP_Y : 1 << RP_R;
        if (!menu && (raw & RAW_SHIFT_UP) != 0) b |= 1 << RP_R;     // shift up
        if (!menu && (raw & RAW_SHIFT_DOWN) != 0) b |= 1 << RP_L;   // shift down
        if (!game && wheelDir < 0) b |= 1 << RP_UP;
        if (!game && wheelDir > 0) b |= 1 << RP_DOWN;
        if (gasOn) b |= 1 << RP_A | (menu ? 0 : 1 << RP_R2);
        if (brakeOn) b |= 1 << RP_B | (menu ? 0 : 1 << RP_L2);
        return b;
    }

    /** Next wheel-as-D-pad direction from the steering axis value, with hysteresis. */
    static int wheelDirFor(int axis, int prev) {
        if (prev < 0) return axis < -WHEEL_MENU_OFF ? -1 : 0;
        if (prev > 0) return axis > WHEEL_MENU_OFF ? 1 : 0;
        return axis <= -WHEEL_MENU_ON ? -1 : axis >= WHEEL_MENU_ON ? 1 : 0;
    }

    /** Polls RetroArch's network command interface (UDP 55355) for GET_STATUS. */
    private void statusLoop() {
        byte[] buf = new byte[1024];
        byte[] q = "GET_STATUS".getBytes();
        while (running) {
            try (DatagramSocket s = new DatagramSocket()) {
                s.setSoTimeout(300);
                InetAddress lo = InetAddress.getByName("127.0.0.1");
                while (running) {
                    s.send(new DatagramPacket(q, q.length, lo, 55355));
                    String st;
                    try {
                        DatagramPacket p = new DatagramPacket(buf, buf.length);
                        s.receive(p);
                        st = new String(buf, 0, p.getLength()).trim();
                    } catch (java.net.SocketTimeoutException e) {
                        st = "no reply (RetroArch closed or network commands off)";
                    }
                    int ns = st.startsWith("GET_STATUS PLAYING") || st.startsWith("GET_STATUS PAUSED") ? ST_GAME
                            : st.startsWith("GET_STATUS CONTENTLESS") ? ST_MENU : ST_UNKNOWN;
                    if (ns != raState || !st.equals(status)) Log.i(TAG, "status: " + st);
                    raState = ns; status = st;
                    Thread.sleep(500);
                }
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                if (!t.toString().equals(status)) Log.i(TAG, "status: " + t);
                status = t.toString(); raState = ST_UNKNOWN;
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
            }
        }
    }

    /**
     * RetroArch 1.22.2 reads ONE network-RetroPad message per frame (input_driver.c,
     * a single recvfrom() per poll), so anything faster than ~60 msgs/s queues up and
     * every control starts to lag. Send at most one message per SLOT_MS, only for values
     * that differ from what RetroArch already holds: buttons first, then wheel and
     * pedals alternately. When idle, refresh one non-zero value every IDLE_REFRESH_MS
     * so RetroArch recovers its state after a restart.
     */
    static final long SLOT_MS = 20;            // <= 50 msgs/s, under RetroArch's ~60/s drain
    static final long IDLE_REFRESH_MS = 500;
    static final int F_WHEEL = 16, F_PEDALS = 17, FIELDS = 18;

    private void loop() {
        byte[] in = new byte[8], kin = new byte[8];
        ByteBuffer msg = ByteBuffer.allocate(MSG_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        int[] want = new int[FIELDS], held = new int[FIELDS];   // held = what RetroArch has
        boolean gasOn = false, brakeOn = false, wheelNext = true, comboHeld = false, modeHeld = false;
        double steered = 0;
        long lastSteer = System.nanoTime();
        int wheelDir = 0;
        int refresh = 0;
        long lastSlot = 0, lastRefresh = 0, lastFloorSave = System.currentTimeMillis(), lastLog = 0;
        while (running) {
            try (FileInputStream dev = new FileInputStream("/dev/umidokey3");
                 FileInputStream keys = new FileInputStream("/dev/umidokey");
                 DatagramSocket sock = new DatagramSocket()) {
                InetAddress lo = InetAddress.getByName("127.0.0.1");
                lastError = null;
                java.util.Arrays.fill(held, Integer.MIN_VALUE); // unknown: send everything once
                while (running) {
                    int n = dev.read(in, 0, in.length);
                    if (n < 3) { lastError = "short read " + n; Thread.sleep(16); continue; }
                    reads++;
                    int brake = in[0] & 0xff, gas = in[1] & 0xff, wheel = in[2] & 0xff;
                    rawBrake = brake; rawGas = gas; rawWheel = wheel; rawExtra = n >= 4 ? in[3] & 0xff : -1;
                    if (gas < gasFloor) gasFloor = gas;
                    if (brake < brakeFloor) brakeFloor = brake;

                    int kn = keys.read(kin, 0, kin.length);
                    int raw = kn >= 2 ? (kin[0] & 0xff) | ((kin[1] & 0xff) << 8) : 0;
                    rawButtons = raw;

                    float g = pedal(gas, gasFloor), br = pedal(brake, brakeFloor);
                    gasOn = gasOn ? g > PEDAL_OFF : g >= PEDAL_ON;
                    brakeOn = brakeOn ? br > PEDAL_OFF : br >= PEDAL_ON;
                    int wAxis = wheelToAxis(wheel);
                    wheelDir = wheelDirFor(wAxis, wheelDir);
                    // LIVE + START opens and closes RetroArch's menu; while it's open the
                    // default layout applies, so the wheel can move through it.
                    boolean combo = (raw & (RAW_LIVE | RAW_START)) == (RAW_LIVE | RAW_START);
                    if (combo && !comboHeld && gameLayout != null && !quitOnExit) {
                        menuOpen = !menuOpen;
                        Log.i(TAG, "menu " + (menuOpen ? "open: default layout" : "closed: " + gameLayout.name));
                    }
                    if (combo && !comboHeld && quitOnExit) Log.i(TAG, "LIVE+START: quit combo");
                    comboHeld = combo;
                    Layout lay = activeLayout();
                    // LIVE + VIEW: next steering response. Neither reaches the game until both are let go.
                    int pair = raw & (RAW_LIVE | RAW_VIEW);
                    if (!modeHeld && !combo && lay.wheelModes && pair == (RAW_LIVE | RAW_VIEW)) {
                        modeHeld = true;
                        nextWheelMode();
                    } else if (pair == 0) modeHeld = false;
                    int pressed = modeHeld ? raw & ~(RAW_LIVE | RAW_VIEW) : raw;
                    int btn = lay == DEFAULT_LAYOUT ? buttonsFor(pressed, gasOn, brakeOn, wheelDir, raState)
                            : buttonsFor(pressed, gasOn, brakeOn, wheelDir, lay);
                    // Only the quit combo while it's held: Start + Select would open the menu.
                    if (combo && quitOnExit) btn = QUIT_COMBO;
                    // Whatever LIVE sends in this game, the menu combo needs Select.
                    else if (combo) btn |= 1 << RP_SELECT;
                    for (int id = 0; id < 16; id++) want[id] = (btn >> id) & 1;
                    long tick = System.nanoTime();
                    WheelMode mode = WheelMode.ALL[lay.wheelModes ? wheelMode : 0];
                    steered = mode.smooth(steered, mode.shape(steer(wAxis, lay)), (tick - lastSteer) / 1e6);
                    lastSteer = tick;
                    want[F_WHEEL] = clamp((int) Math.round(steered));
                    want[F_PEDALS] = lay.pedalStick ? clamp(Math.round((br - g) * 32767)) : 0;
                    outWheel = want[F_WHEEL]; outPedals = want[F_PEDALS]; outButtons = btn;

                    long now = System.currentTimeMillis();
                    if (now - lastSlot >= SLOT_MS) {
                        int f = -1;
                        for (int id = 0; id < 16 && f < 0; id++) if (want[id] != held[id]) f = id;
                        if (f < 0) {
                            boolean w = want[F_WHEEL] != held[F_WHEEL], pd = want[F_PEDALS] != held[F_PEDALS];
                            if (w && pd) { f = wheelNext ? F_WHEEL : F_PEDALS; wheelNext = !wheelNext; }
                            else if (w) f = F_WHEEL;
                            else if (pd) f = F_PEDALS;
                        }
                        if (f < 0 && now - lastRefresh >= IDLE_REFRESH_MS) {
                            lastRefresh = now;
                            for (int k = 0; k < FIELDS && f < 0; k++) {
                                int c = (refresh + k) % FIELDS;
                                if (want[c] != 0) f = c;
                            }
                            refresh = f < 0 ? 0 : f + 1;
                        }
                        if (f >= 0) {
                            if (f == F_WHEEL) send(sock, lo, msg, RETRO_DEVICE_ANALOG, 0, 0, want[f]);
                            else if (f == F_PEDALS) send(sock, lo, msg, RETRO_DEVICE_ANALOG, 1, 1, want[f]);
                            else send(sock, lo, msg, RETRO_DEVICE_JOYPAD, 0, f, want[f]);
                            held[f] = want[f];
                            lastSlot = now;
                        }
                    }
                    if (now - lastFloorSave > 10000) { saveFloors(); lastFloorSave = now; }
                    if (now - lastLog > 2000) {
                        lastLog = now;
                        Log.i(TAG, "raw b/g/w=" + brake + "/" + gas + "/" + wheel
                                + String.format(" keys=0x%04x", raw)
                                + " out wheel=" + want[F_WHEEL] + " pedals=" + want[F_PEDALS]
                                + String.format(" buttons=0x%04x", btn) + " sent=" + packetsSent);
                    }
                    Thread.sleep(4);
                }
            } catch (InterruptedException e) {
                break;
            } catch (Throwable t) {
                lastError = t.toString();
                Log.e(TAG, "bridge loop", t);
                try { Thread.sleep(1000); } catch (InterruptedException e) { break; }
            }
        }
        // Release anything held so nothing stays pressed in RetroArch (paced like normal).
        try (DatagramSocket sock = new DatagramSocket()) {
            InetAddress lo = InetAddress.getByName("127.0.0.1");
            for (int f = 0; f < FIELDS; f++) {
                if (held[f] == 0) continue;
                if (f == F_WHEEL) send(sock, lo, msg, RETRO_DEVICE_ANALOG, 0, 0, 0);
                else if (f == F_PEDALS) send(sock, lo, msg, RETRO_DEVICE_ANALOG, 1, 1, 0);
                else send(sock, lo, msg, RETRO_DEVICE_JOYPAD, 0, f, 0);
                Thread.sleep(SLOT_MS);
            }
        } catch (Throwable ignored) { }
        Log.i(TAG, "stopped");
    }

    private void send(DatagramSocket sock, InetAddress lo, ByteBuffer msg,
                      int device, int index, int id, int value) throws Exception {
        msg.clear();
        msg.putInt(0);                    // port (unused by RetroArch; user comes from the UDP port)
        msg.putInt(device);               // 1 = JOYPAD, 5 = ANALOG
        msg.putInt(index);                // analog: 0 = left stick, 1 = right stick
        msg.putInt(id);                   // joypad: button id; analog: 0 = X, 1 = Y
        msg.putShort((short) value);      // button 0/1, or int16 axis value
        msg.putShort((short) 0);          // struct padding to 20 bytes
        sock.send(new DatagramPacket(msg.array(), MSG_SIZE, lo, port));
        packetsSent++;
    }
}
