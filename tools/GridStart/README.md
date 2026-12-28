# Grid Start

A launcher for the Arcade1Up Ridge Racer cabinet. It follows the stock launcher's
layout and controls (a carousel along the bottom, a panel on the right where the
leaderboard sits, and wheel, gas and brake to drive it), with its own look. All
artwork comes from the content folder.

**Status:** installed on the cabinet and set as its home app (2026-12-20).
[Installing on a cabinet](#installing-on-a-cabinet) walks through the whole
setup, from a stock cabinet to booting into Grid Start.

## Controls

| Screen | Wheel | Gas | Brake | START | Shifter / VIEW |
|---|---|---|---|---|---|
| Systems | choose | open the system (or start it, for a system that starts directly) | — | same as gas | — |
| Games, on **START RACE** | choose | start the game (its controls splash first) | back to systems | same as gas | move to the game's settings |
| Games, on a setting | change the value | same as on START RACE | back to START RACE | same as gas | move between rows |
| Game controls (the splash) | — | start the game | back | start the game | — |

- The wheel steps once as it passes about a fifth of its turn, then repeats,
  faster the further it's turned.
- A game's settings are beside it in the list, with **START RACE** selected each time
  you move to another game. So gas shows the splash and gas again starts, on the last
  settings. A game with its splash off starts on the first press.
- After the shifter changes row, the wheel has to come back to the centre before it
  counts, so a wheel still turned from a setting doesn't switch games.
- When it comes back from a game, every control has to be let go once before
  anything counts, so a pedal still held from the game does nothing.
- Choices are remembered: the last system and game, and each game's settings.

### Sounds

| Sound | Plays when |
|---|---|
| `move` | the wheel moves the selection, a setting changes, or the shifter changes row (a short tick; fast wheel repeats are kept at least 45 ms apart) |
| `select` | gas opens a system or a game's controls splash |
| `back` | brake goes back |
| `start` | a game starts (the launch waits 350 ms so it can be heard) |
| `error` | a ROM is missing or the app isn't installed |

They're synthesized when the launcher starts. To replace one, put
`sounds/<name>.wav` (or `.ogg`) in the content folder. `launcher.json` sets
`"sound_volume"` (0 to 1, default 0.8) and `"sounds": false` turns them off.

Grid Start reads the wheel, pedals and buttons straight from `/dev/umidokey3`
and `/dev/umidokey`, like Keisho and the stock launcher do. It always ignores the key
presses of `umidokey2`, which only repeat the wheel and pedals. Off the cabinet it
uses keys instead: arrows to choose, Space or Z for gas, Esc or X for brake,
Enter for START, Up/Down for the shifter, V for VIEW. F5 reloads the content
folder.

## Content folder

Grid Start looks for `launcher.json` in, in order: the `root` intent extra,
`/storage/emulated/0/GridStart`, `<SD card>/GridStart`, then its own
`Android/data/com.kaddington.gridstart/files`. It rereads the folder each time
a game exits.

```
GridStart/
  launcher.json                 global vars and launcher templates
  splash.png                    the controls splash's picture (make_splash.py)
  systems/
    Sega Model 2/
      system.json               this system: name, order, launcher, vars
      logo.png                  the system's logo
      background.png            shown behind everything
      cabinet.png               shown in the panel on the system selector (otherwise the logo is)
      daytona.png               a game's logo …
      daytona.json              … and its sidecar
      daytona.background.jpg    shown behind that game in the games list, in place of the system's
```

Every image in a system's folder other than logo, background, cabinet and
`<game>.background` is a game. A sidecar is optional, and so is everything in it.

A game can be in two systems. `COPIES` in `make_content.py` lists them: Namco also has Atari's Pole
Positions and the Ridge Racer system's games, and Atari has California Speed from Cruis'n. Each copy has its own images and sidecar, which carry its
own system's launcher, vars, controls and splash labels, and the cabinet remembers its options separately.
Namco is sorted by year of release (`order` is the year).

`make_content.py <art folder> <out folder>` builds this folder from a folder of
images laid out the same way (one subfolder per system): it copies the images, shrinks
any over 1600 px, and writes the JSON files. It keeps existing JSON files
unless given `--force`.

### system.json

```json
{
  "name": "Sega Model 2",          // default: the folder name
  "subtitle": "Keisho",            // under the name
  "order": 2,                      // systems sort by order, then name
  "launcher": "keisho",            // a template in launcher.json
  "vars": { "romdir": "..." },
  "launch": { ... },               // merged over the template
  "direct": true,                  // no game list: gas starts the system itself
  "cabinet": "",                   // no cabinet image: the panel shows the logo
  "cabinet_in_games": true,        // keep the cabinet inside the system too
  "item": "app"                    // what it holds, for the count: "3 APPS" (default "game")
}
```

The right-hand panel shows the system's cabinet image only on the system
selector. Inside a system (its game list and a game's settings) it shows the
system's logo, name and number of games, as it does for a system with no
cabinet. A system with `"cabinet_in_games": true` keeps its cabinet in the
panel inside the system as well. Out Run is set up this way.

### A game's sidecar (`<game>.json`)

```json
{
  "title": "Sega Rally Championship",
  "subtitle": "Sega · 1995",
  "order": 2,
  "logo": "srally.png",            // default: <game>.png
  "background": "srally.jpg",      // default: <game>.background.<png|jpg|webp>, else the system's
  "hidden": false,
  "launcher": "keisho",            // default: the system's
  "vars": { "set": "srallyc" },    // default set: the file name
  "launch": { ... },               // merged over the system's
  "options": [
    {
      "id": "difficulty",          // the chosen value becomes ${difficulty}
      "label": "Difficulty",
      "default": "normal",
      "values": [
        { "label": "Easy", "value": "easy" },
        { "label": "Hard", "value": "hard", "vars": { "core": "other" } }
      ]
    }
  ]
}
```

An option's value fills `${<option id>}`, and the value's own `vars` fill in
more. That covers any change an option makes to the launch: an extra, a core,
a ROM, a config file.

### The controls splash (`ShowSplashscreen`)

Before a game starts, Grid Start can show the cabinet's "GAME CONTROLS" picture with the
game's logo and what each control does. Gas or START starts the game, brake goes back.

```json
{
  "title": "Turbo Out Run",
  "ShowSplashscreen": true,
  "splash": {
    "view": "Turbo",
    "live": "Insert coin",
    "lever_up": "Low gear",
    "lever_down": "High gear"
  }
}
```

- Both keys work in `launcher.json`, a `system.json` and a game's sidecar. For
  `ShowSplashscreen`, the game's wins over its system's, and that over `launcher.json`'s
  (missing everywhere = no splash). `launcher.json` turns it on; the Ridge Racer system
  turns it off, because that app shows its own, and so does Settings.
- `splash` labels are merged the same way, one by one, so a game only lists what differs.
  `""` leaves a control without a label or pointer line.
- Labels can hold `${variables}`, including the chosen options, and `\n` for a new line. They
  wrap and shrink to fit.
- With no `splash.png`, no splash is shown.

| Label | Points to |
|---|---|
| `start`, `view`, `live` | the three buttons |
| `steering`, `gas`, `brake` | the wheel and pedals |
| `lever_up`, `lever_down` | the shifter, pushed up and pulled down. Most games shift **up** when it's pulled **down** |
| `shifter` | the shifter, one label for both ways (used instead of the two above) |
| `quit` | the yellow line under the wheel |
| `note` | a line of anything else, under that |
| `logo_outline` | not a label: `true` puts a pale edge around a logo that gets lost in the blue sky |

`splash_labels.py` holds the labels for every game. `make_content.py` adds them to the JSON
files that have none, and `python3 splash_labels.py <content folder>` does only that, to a
folder that already exists. A `splash` that's already in a file is left as it is.

**The picture** comes from the cabinet's own APKs. The Ridge Racer app has five finished
pictures (1280×960, in its Unity data), one per game. `make_splash.py` takes one and paints
out the logo, labels and lines, using the same scene without them from the stock launcher:

```bash
python3 -m venv /tmp/splash && /tmp/splash/bin/pip install UnityPy pillow numpy opencv-python-headless
/tmp/splash/bin/python tools/GridStart/make_splash.py APKs/from-cabinet/ridgegame-system.apk \
    APKs/from-cabinet/com.arcade-V1.0.23.apk tools/GridStart/content/GridStart/splash.png
```

It's Arcade1Up's and Namco's artwork, so like the rest of the content folder it isn't in git.

### Launch specs

`launcher.json`'s `launchers` hold the templates. The template, then the system's
`launch`, then the game's are merged (objects merge key by key, anything else
replaces), then every `${var}` is filled in.

```json
{
  "package": "com.retroarch.ra32",
  "activity": "com.retroarch.browser.retroactivity.RetroActivityFuture",
  "action": "android.intent.action.VIEW",   // optional
  "data": "file://${rom}",                  // optional
  "categories": [],                         // optional
  "extras": { "ROM": "${rom}", "LIBRETRO": "${ra_cores}/${core}_libretro_android.so" },
  "flags": ["clear_task", "clear_top"],
  "requires": ["${rom}"],
  "vars": { "core": "fbneo" }               // defaults, under the system's and game's
}
```

- Extras: a string that comes out empty is left out. `"int:${var}"` is sent as
  an int extra, or left out if `${var}` is empty, for apps that read numbers
  (the Ridge Racer games' settings).
- Without `activity`, the package's own launch intent is used.
- An `activity` starting with `.` is relative to the package.
- An extra that comes out as an empty string is left out, so Keisho starts with
  no difficulty when a game has no difficulty option.
- JSON numbers and booleans in `extras` become int and boolean extras.
- `flags`: `clear_task`, `clear_top`, `single_top`, `no_history`,
  `exclude_from_recents`, `no_animation`, `reset_task`.
- `requires`: files that must exist. If one doesn't, Grid Start names it and
  doesn't launch.
- Each launch is logged under the tag `GridStart` as the equivalent `am start`
  command.

Variables, lowest priority first:

| Source | Variables |
|---|---|
| Built in | `${internal}` (`/storage/emulated/0`), `${sd}` (the SD card, else internal), `${root}` (the content folder) |
| `launcher.json` `vars` | `ra_roms`, `ra_cores`, `ra_config` |
| The template's `vars` | for example `core`, `ext`, `rom` |
| Built in, per system | `${system}` (folder name), `${system_dir}` |
| `system.json` `vars` | for example `romdir`, `core` |
| Built in, per game | `${game}` and `${set}` (the file name), `${title}` |
| The sidecar's `vars` | for example `set` |
| The chosen options | `${<option id>}` and each value's `vars` |

### The templates

| Template | Starts | Uses |
|---|---|---|
| `retroarch` | RetroArch 1.22.2 (32-bit) | `${core}`, `${rom}` = `${romdir}/${set}.${ext}` |
| `keisho` | Keisho's cabinet build: `--es game ${set} --es difficulty ${difficulty}` | Keisho finds the archive in the ROM folder set in its `keisho.ini` |
| `app` | any app's launch intent | `${package}` |

The **Settings** system holds what isn't a game: RetroArch's menu, the cabinet's
own launcher (`com.arcade/.activity.legal.LegalActivity`, the activity it starts
from as HOME, with `clear_task` so each launch starts it fresh) and Wheel and
Pedal Test (`tools/WheelCalibration`). The stock wheel calibration lives inside
the Arcade1Up Launcher (its settings, or hold START + LIVE on the legal screen at
start-up).

### Per-game controls (`controls`)

RetroArch 1.22.2 applies no remaps to Network RetroPad input, which is how the
Wheel Bridge sends the cabinet's controls to RetroArch. So when a game's core
wants the pedals or gears on other buttons, the launch spec carries a
`controls` block instead. Grid Start sends it to the Wheel Bridge just before
the game starts. With no block, it sends the default layout, and when Grid
Start comes back to the front, it resets the bridge to the default.

```json
"controls": {
  "name": "Power Drift (MAME)",
  "gas": ["R"], "brake": ["L"],
  "shift_up": ["B"], "shift_down": ["B"], "view": ["B"],
  "wheel_dpad": false,
  "pedal_stick": true
}
```

- `gas`, `brake`, `shift_up`, `shift_down`, `view`, `live`: the RetroPad buttons each
  control sends (`B Y SELECT START UP DOWN LEFT RIGHT A X L R L2 R2 L3 R3`).
  `[]` sends nothing.
- `wheel_dpad`: whether turning the wheel past half-lock sends D-pad Up/Down.
- `pedal_stick`: whether the pedals also move the right stick's Y axis (gas up,
  brake down).
- `wheel_scale`, `wheel_curve`, `wheel_min` (Wheel Bridge 0.3): tone down the
  steering for one game. `wheel_scale` (0-1) is how much of the stick full lock
  gives; a `wheel_curve` above 1 is gentler near the centre; `wheel_min` is the
  stick value just off centre, to skip a core's own dead zone. Defaults: 1, 1, 0.
- `rumble` (Wheel Bridge 0.5): wheel feedback, `off`, `weak`, `normal` or `strong`, for
  games whose core sends it (so far WEC Le Mans 24, Hot Chase, Chase H.Q., Top Speed,
  Continental Circus, Super Monaco GP, the Final Laps, ten PlayStation games and the ten Dreamcast games).
- `wheel_modes` (Wheel Bridge 0.4): `true` lets LIVE + VIEW step through the steering
  responses while the game runs, with the new one's name shown at the top of the screen: Linear, Gentle, Quadratic,
  Cubic, then Linear and Gentle with smoothing. The choice is remembered and shared by every
  game that has this on. Default: false. The list is in `tools/WheelBridge/src/.../WheelMode.java`.
- A key that's missing keeps the default value: gas `A+R2`, brake `B+L2`, shift
  up `R`, shift down `L`, VIEW `R`, LIVE `SELECT`, `wheel_dpad` true, `pedal_stick` true.
- START can't be changed, and LIVE + START always opens RetroArch's menu,
  whatever LIVE sends on its own (`live` needs Wheel Bridge 0.2). While the menu
  is open, the bridge uses the default layout so the wheel can move through it. Close the menu with LIVE + START again; if
  you close it with "Resume" instead, the bridge doesn't notice until the next
  LIVE + START.
- When Grid Start launched the game in RetroArch (a launch spec with a `ROM`
  extra), LIVE + START quits RetroArch back to Grid Start instead: the bridge
  sends L3 + R, RetroArch's quit combo (`input_quit_gamepad_combo = "5"`), and
  not Start + Select. When RetroArch was opened on its own (the RetroArch tile),
  LIVE + START opens RetroArch's menu as usual.

| Where | Layout | Why |
|---|---|---|
| Dreamcast (`system.json`) | gas `R2`, brake `L2`, lever down (shift up) `B`, lever up (shift down) `A`, LIVE `Y`, VIEW `X`, no wheel D-pad | the Dreamcast's triggers, A, B, X and Y; only a keyboard's arrows are the D-pad |
| Dreamcast `f355.json` | lever down `B` (shift up), lever up `Y` (shift down), VIEW `A`, LIVE `DOWN` | the game's shift buttons are the Dreamcast's A and X; LIVE moves down its vertical menus |
| Dreamcast `Hydro Thunder.json` | LIVE `B` | boost is the Dreamcast's A, which lever down already sends |
| PlayStation (`system.json`) | gas and brake `[]`, lever down (shift up) `R`, lever up (shift down) `L`, VIEW `X`, LIVE `A`, no wheel D-pad, `wheel_modes` (LIVE + VIEW changes the steering response) | the neGcon reads twist and I/II from the sticks; neGcon A and B are RetroPad A and X |
| Atari `roadblst.json` | gas and brake `[]` (gas is the right stick), VIEW `A`, shifter `Y`, no wheel D-pad | `mame2003_plus_dial` reads the gas from the right stick; the gun is A and the special weapon Y, so the default gas (A + R2) fired the gun |
| Namco's Final Laps (on each game, since the system also lists games with other controls) | gas and brake `[]` (both are the right stick), shifter and VIEW `B`, no wheel D-pad | `mame2003_plus_wheel` reads both pedals from the right stick; the gear is one low/high toggle on B |
| Namco `Final Lap R.json` | the same, but shifter and VIEW `R` | `fbneo_namcofl` has the gear on R |
| Taito `Chase HQ.json` | gas `B`, brake `A`, shifter `X`, VIEW `Y` (turbo), no wheel D-pad or pedal stick | MAME's buttons 1 to 4; the pedals are on/off, as in the game's driver |
| Konami (`system.json`) | gas `[]` (the right stick), brake `A`, shifter and VIEW `Y`, no wheel D-pad | `mame2003_plus_wheel` reads the gas from the right stick; the brake is on/off and the gear one low/high toggle |
| Taito `Continental Circus.json` | gas and brake `[]` (both are the right stick), shifter and VIEW `X`, no wheel D-pad | the same core; the gear is one low/high toggle on X |
| Taito `Top Speed.json` | the same, but VIEW `Y` | Y is the nitro |
| Outrun `smgp.json` | gas `R2`, brake `L2`, lever down (shift up) `R`, lever up (shift down) `L`, no wheel D-pad or pedal stick | `fbneo_sega16`'s Super Monaco GP (`smgpd`, which needs its own `config/FinalBurn Neo/smgpd.opt` for full speed); the pedals are on/off |
| Naomi `crzytaxi.json` | shift up `UP`, shift down `DOWN`, no wheel D-pad | Flycast reads Drive/Reverse from D-pad Up/Down |
| Naomi, 18 Wheeler | gas `R2`, brake `L2`, lever up `A` (low/high), lever down `Y` (reverse), VIEW `DOWN`, LIVE `B` (horn), no wheel D-pad or pedal stick | the Naomi's buttons 2, 3 and 1; free play is on, so LIVE needn't be the coin |
| Naomi, both Initial D games | gas `R2`, brake `L2`, lever up `A` (gear down), lever down `B` (gear up), VIEW `DOWN`, no wheel D-pad or pedal stick | the Naomi's buttons 2 and 1, and D-pad Down for the view |

The bridge's status screen and log (`adb logcat -s WheelBridge`) show the layout
in effect.

### Getting back from an app Grid Start can't change (`return`)

A launch spec can carry a `return` block. After launching it, Grid Start runs a
small service (`ReturnWatcher`) that watches the controls and the app in front,
and brings Grid Start back. It stops when Grid Start is in front again.

```json
"return": {
  "packages": ["com.arcade", "com.arcade1up.RidgeRacer_en"],
  "hold": ["START", "LIVE"], "hold_ms": 1000,
  "brake_on": ["com.arcade/.activity.RacerGameHomeActivity"],
  "close": true
}
```

- `packages`: the apps it watches. Outside them it does nothing.
- `hold`: buttons held together for `hold_ms` anywhere in those apps
  (`START`, `LIVE`, `VIEW`, `SHIFT_UP`, `SHIFT_DOWN`).
- `brake_on`: screens (activities) where pressing brake returns. The press has
  to start on that screen, so a brake still held from a race or from backing
  out of a settings screen doesn't count.
- `close`: once Grid Start is back in front, end the `packages`' processes
  (`killBackgroundProcesses`, which works on background apps, system apps
  included). The stock launcher and Ridge Racer use it so neither the stock launcher nor the game
  stays in memory.

On the stock launcher, brake on its home screen or START + LIVE held for a second
returns. The stock settings screens are separate activities, so brake still
backs out of them; only the account pop-ups (login, verification code, log
out) sit on the home screen itself, so brake there also returns.

It needs two permissions Android only grants over ADB:

```bash
adb shell appops set com.kaddington.gridstart GET_USAGE_STATS allow
adb shell appops set com.kaddington.gridstart SYSTEM_ALERT_WINDOW allow
```

Usage access tells it which app is in front; "display over other apps" lets it
open Grid Start from the background on Android 10. It logs each screen change
under the tag `GridStart`.

## Installing on a cabinet

These steps take a stock Arcade1Up Ridge Racer cabinet to one that boots into
Grid Start, with RetroArch (arcade, Naomi, Dreamcast, PlayStation), Keisho
(Sega Model 2) and the stock Ridge Racer launcher behind it. Commands run on the
Mac from the repository root (`~/Projects/Arcade1Up/RidgeRacer`) unless they say
otherwise.

### What you need

- **On the Mac:**
  - The Android SDK in `~/Library/Android/sdk`, with platform-tools (`adb`),
    build-tools 36.0.0 and the android-34 platform.
  - JDK 17 (`/usr/libexec/java_home -v 17` must find it).
  - Python 3.
  - A micro-USB cable to the cabinet's board.
- **For the cabinet:**
  - A USB keyboard and a mouse, for the few screens the wheel can't drive.
  - A microSD card. This guide uses a 119 GB FAT32 card mounted as portable
    storage at `/storage/1A00-2B45`.
  - Your own ROMs, BIOS files and artwork.

A shell function saves typing, and makes sure every command goes to the cabinet
even if an emulator is also connected:

```bash
cab() { ~/Library/Android/sdk/platform-tools/adb -s 0123456789ABCDEF "$@"; }
```

(`0123456789ABCDEF` is the serial this cabinet reports. Check yours with
`adb devices`. In zsh, a variable like `ADB="adb -s …"` doesn't work, so use a
function.)

### 1. Turn on USB debugging

1. Plug in the keyboard. Press **Windows + N** to open the notification shade,
   then click the gear to open Android's Settings.
2. **About (tablet or phone) → Build number**: click it seven times to unlock Developer
   options.
3. **System → Developer options → USB debugging**: on.
4. Connect the micro-USB cable. Accept the "Allow USB debugging" prompt on the
   cabinet, then check from the Mac:

   ```bash
   adb devices        # 0123456789ABCDEF  device
   ```

### 2. Install the Wheel Bridge

RetroArch can't read the wheel and pedals, because they're only on
`/dev/umidokey3`. The Wheel Bridge reads them and sends them, with the buttons,
to RetroArch's Network RetroPad as player 1.

```bash
tools/WheelBridge/build.sh
cab install -r tools/WheelBridge/WheelBridge.apk
cab shell am start -n com.kaddington.wheelbridge/.MainActivity
```

- Open it once by hand like this. After that it starts by itself at every boot.
- On its status screen, press **each pedal all the way down once**. It learns
  each pedal's range from the deepest press it sees, and remembers it.

Its mapping is in `CABINET_NOTES.md` §5:
- wheel = left stick X, gas and brake = right stick Y;
- LIVE = Select, START = Start, LIVE + START = RetroArch menu, or quit back to Grid Start for a
  game Grid Start launched (see "Per-game controls");
- shifter = R/L;
- the wheel past half-lock = D-pad Up/Down, for RetroArch's menus.

### 3. Install RetroArch and its settings

RetroArch 1.22.2, 32-bit build. The cabinet's Android only runs 32-bit apps.

```bash
cab install -r downloads/retroarch-1.22.2/RetroArch_ra32.apk
cab shell monkey -p com.retroarch.ra32 1
```

1. On the first start, Android shows a permission review: click **Confirm**.
2. Let RetroArch reach its menu, then close it.
3. Copy the cabinet's settings, controller profiles, remaps and core options
   from `retroarch-config/cabinet-2026-12-20/`. Stop RetroArch first, because
   it rewrites `retroarch.cfg` when it exits:

```bash
R=retroarch-config/cabinet-2026-12-20
cab shell am force-stop com.retroarch.ra32
cab push $R/retroarch.cfg /storage/emulated/0/Android/data/com.retroarch.ra32/files/retroarch.cfg
cab shell mkdir -p /storage/emulated/0/RetroArch
cab push $R/autoconfig /storage/emulated/0/RetroArch/
cab push $R/config /storage/emulated/0/RetroArch/
```

What that sets up:

| File | Does |
|---|---|
| `retroarch.cfg` | Network RetroPad on for player 1 (port 55400), LIVE + START opens the menu, touch overlay off, controller/remap/override notifications off, vsync and threaded video on at the panel's 63.65 Hz, audio latency 192 ms, ROM browser at `/storage/1A00-2B45/RetroArch/roms`, BIOS in `/storage/emulated/0/RetroArch/system` |
| `autoconfig/` (`robot.cfg`, `umidokey2.cfg`) | profiles for the cabinet's own input devices that bind nothing, so they don't double up with the bridge |
| `config/remaps/PCSX-ReARMed/PCSX-ReARMed.rmp` | every PS1 game uses a **neGcon** (the remap only sets the controller type; the buttons come from Grid Start's PS1 `controls`) |
| `config/PCSX-ReARMed/PCSX-ReARMed.opt` | neGcon steering linear, no dead zone: twist follows the wheel directly |
| `config/FlycastLite/Hydro Thunder (USA) (Rev 1).opt` | `FlycastLite.opt` with per-triangle transparency sorting, for the spray and reflections |
| `config/Flycast/Flycast.opt` | Flycast's faster settings (sound DSP off, frame skip, no filtering) |
| `config/FinalBurn Neo/FinalBurn Neo.opt` | FBNeo's core options |

If your SD card has a different ID, change `rgui_browser_directory` in
`retroarch.cfg` before pushing it. Grid Start finds the card itself.

### 4. Install the cores

The cores are in `downloads/cores-armeabi-v7a/`. They're the libretro
buildbot's nightly 32-bit builds, from
`http://buildbot.libretro.com/nightly/android/latest/armeabi-v7a/<core>_libretro_android.so.zip`.
RetroArch keeps cores in its private folder, so it has to install them itself:

```bash
cab shell mkdir -p /storage/emulated/0/Download/retroarch-cores
cab push downloads/cores-armeabi-v7a/. /storage/emulated/0/Download/retroarch-cores/
```

Then in RetroArch, go to **Main Menu → Load Core → Install or Restore a Core**,
open `Download/retroarch-cores`, and install each core in turn:

| Core | Used for |
|---|---|
| `fbneo` | Out Run, Turbo Out Run, Rad Mobile, Pole Position I and II |
| `mame2003_plus` | none since 2026-12-25 (Hard Drivin' and Race Drivin' are a native port, `io.github.harddrivin`) |
| `mame2003_plus_dial` | RoadBlasters (built by `downloads/mame2003-plus-android/build.sh`) |
| `mame2003_plus_wheel` | Final Lap 1, 2 and 3, Chase H.Q., Continental Circus, Top Speed, WEC Le Mans 24, Hot Chase (built by the same script) |
| `fbneo_sega16` | Super Monaco GP, with wheel feedback (built by `downloads/fbneo-sega16-android/build.sh`; same options and saves as `fbneo`) |
| `fbneo_namcofl` | Final Lap R (built by `downloads/fbneo-namcofl-android/build.sh`; needs `namcoc75.zip` beside `finalapr.zip`) |
| `flycast` | Naomi (18 Wheeler, Initial D Arcade Stage 1 and 2) |
| `flycast_wheel` | 18 Wheeler on the Dreamcast, with wheel feedback (built by `downloads/flycast-wheel-android/build.sh`) |
| `flycast_lite` | Naomi (Crazy Taxi) and the other Dreamcast games (built by `downloads/flycast-lite-android/build.sh`) |
| `pcsx_rearmed` | PlayStation games without wheel feedback, neGcon Test |
| `pcsx_rearmed_wheel` | The PlayStation games with wheel feedback, `PS1_WHEEL_GAMES` in `make_content.py` (built by `downloads/pcsx-rearmed-android/build.sh`; same options, remap and saves as `pcsx_rearmed`) |

### 5. Copy BIOS files and ROMs

BIOS files go in internal storage. Android doesn't let RetroArch write outside
its own folder on a portable SD card, so its system folder stays internal:

```bash
B=/path/to/your/bios      # PS1 .bin files, and Flycast's files in dc/
cab shell mkdir -p /storage/emulated/0/RetroArch/system/dc
cab push $B/*.bin /storage/emulated/0/RetroArch/system/        # PS1: scph1001.bin, scph5500–5502.bin, …
cab push $B/dc/. /storage/emulated/0/RetroArch/system/dc/      # Flycast: dc_boot.bin, naomi.zip, …
```

ROMs go on the SD card, one folder per system. The names must match what Grid
Start expects (see "Content folder" above):

```bash
L=/path/to/your/roms      # with Arcade/, Naomi/, Dreamcast/ and PS1/ folders
S=/storage/1A00-2B45/RetroArch/roms
cab shell mkdir -p $S/arcade $S/naomi $S/dreamcast $S/psx
cab push $L/Arcade/. $S/arcade/
cab push $L/Naomi/. $S/naomi/
cab push $L/Dreamcast/. $S/dreamcast/
cab push $L/PS1/. $S/psx/
```

| Folder | Holds | Named |
|---|---|---|
| `arcade/` | MAME/FBNeo sets | by set: `outrun.zip`, `crusnusa.zip`, … |
| `naomi/` | Naomi sets, with GD-ROM discs in a folder named for the parent set | `crzytaxi.zip`, `18wheelr.zip`, `initdexp.zip` + `initdexp/gds-0025a.chd`, `initdv2e.zip` + `initdv2j/gds-0027.chd`, `naomi2.zip` |
| `dreamcast/` | discs | like the game's image: `Crazy Taxi (USA).chd` |
| `psx/` | discs | like the game's image: `Ridge Racer (USA).chd` |

### 6. Keisho (Sega Model 2), optional

Keisho is built in its own repository. Its install steps, and where its ROMs go,
are in `Keisho/android/arcade1up/Arcade1Up.md`. Grid Start starts it with
`--es game <set> --es difficulty <choice>`. The Model 1 games also have a
Resolution option, 1x or 2x, sent as `--es arguments "--render-scale <1|2>"`.
The Model 2 games don't: at 2x they run at about 30 fps on the cabinet.

### 7. Build Grid Start and its content

```bash
tools/GridStart/build.sh
python3 tools/GridStart/make_content.py /path/to/your/art tools/GridStart/content/GridStart
```

- `build.sh` builds `tools/GridStart/GridStart.apk` with the SDK tools alone,
  with no Gradle.
- `make_content.py` copies the art and writes the JSON files. It keeps any JSON
  you've edited by hand unless you pass `--force`.
- To add a game, drop its logo into the system's folder of the art folder and
  run `make_content.py` again.

### 8. Install Grid Start

```bash
cab push tools/GridStart/content/GridStart/. /storage/emulated/0/GridStart/
cab install -r -g tools/GridStart/GridStart.apk
cab shell appops set com.kaddington.gridstart GET_USAGE_STATS allow
cab shell appops set com.kaddington.gridstart SYSTEM_ALERT_WINDOW allow
cab shell am start -n com.kaddington.gridstart/.MainActivity
```

- **Content folder:** it goes in internal storage, so Grid Start finds it at
  boot without waiting for the SD card.
- **Storage permission:** `-g` grants it, but because Grid Start targets an old
  Android version, the first start still shows a permission review. Click
  **Confirm**. The wheel doesn't drive Android's own screens.
- **The two `appops` lines** are for the watcher that brings Grid Start back from
  the stock Ridge Racer launcher (see "Getting back…" above). Usage access shows
  which app is in front, and "display over other apps" lets Grid Start open
  itself from the background.

### 9. Make it the home app

```bash
cab shell cmd package set-home-activity com.kaddington.gridstart/.MainActivity
cab reboot
```

After the reboot the cabinet should come up in Grid Start, and the Home button
should bring it back too. Nothing on the cabinet needs the stock launcher at
boot: the hardware service (`com.fjtech.ComAssistant`) and the Wheel Bridge
each start themselves.

### 10. Check it

| Try | Expect |
|---|---|
| Wheel, gas and brake in Grid Start | the carousel moves, systems open, brake goes back, with sounds |
| Settings > Arcade1Up Launcher | the stock launcher starts; brake on its home screen, or holding START + LIVE for a second, comes back |
| Out Run | steering, pedals and VIEW gear shift work, and LIVE + START opens RetroArch's menu |
| A PlayStation game | neGcon steering and analog pedals, shift down/up on L/R, VIEW on B, LIVE on A |
| Settings > RetroArch | RetroArch's menu, driven by the wheel and pedals |
| Settings > Wheel and Pedal Test | the wheel in degrees, the pedals in percent, their raw `/dev/umidokey3` values and every button, live; START + LIVE held for a second comes back |
| Settings > neGcon Test | twist, I and II in percent and the neGcon buttons, live, as PS1 games read them; START + LIVE quits (`tools/NegconTest`) |
| Settings > Force Feedback Test | the shifter steps the wheel motor through five strengths; START + LIVE held for a second turns it off and comes back (`tools/ForceFeedback`) |

Known limits:
- **Naomi and Dreamcast:** Flycast is held back by the CPU on this chip. Crazy
  Taxi runs at about 37–52 fps.
- **Game speed:** with vsync on, games run about 6% fast, because the panel's
  only refresh rate is 63.65 Hz.

### Updating

| Changed | Run |
|---|---|
| Grid Start's code | `tools/GridStart/build.sh` then `cab install -r -g tools/GridStart/GridStart.apk` |
| Art or JSON | `make_content.py` again, then the `cab push … /storage/emulated/0/GridStart/` line; Grid Start rereads the folder whenever a game exits (or press F5 on a keyboard) |
| The splash's labels | edit `splash` in the game's JSON on the cabinet, or in the content folder and push it |
| RetroArch settings | stop RetroArch with `cab shell am force-stop com.retroarch.ra32` before pushing anything into its folders |

### Undoing it

```bash
cab shell cmd package set-home-activity com.arcade/.activity.legal.LegalActivity   # stock launcher back as home
cab uninstall com.kaddington.gridstart
cab shell rm -r /storage/emulated/0/GridStart
```

The stock launcher (`com.arcade`) and the Ridge Racer game are never modified.
Copies of the original APKs are in `APKs/` all the same.
