# Arcade1Up Ridge Racer cabinet: hardware, software and adding games

Section 0 is a porting guide: the hardware, what software can run on it, and measured performance. It was read from the cabinet itself on 2026-12-20. Sections 1–3 began as static analysis of `APKs/1.0.18/ridge.apk` and `APKs/1.0.18/ridgegame.apk`, before ADB access. Items still marked **(verify)** in them were never checked on the cabinet. The later sections were worked out on the cabinet.

---

## 0. Porting guide: the hardware and what it can run

### At a glance

| | |
|---|---|
| SoC | MediaTek **MT8168B** (`ro.board.platform=mt8168`, board `tb8168p1_bsp`, model `P71`) |
| CPU | 4 × ARM **Cortex-A53** (r0p4), one cluster, all cores identical. They're ARMv8-A cores, but the kernel and userland are **32-bit**. |
| Clock | Available steps 1.834 / 1.917 / 2.001 GHz, but every core runs at **1.834 GHz**, even under full load. Governor `schedutil`; `scaling_max_freq` isn't writable without root. |
| GPU | ARM **Mali-G52 MC2** (Bifrost), driver r20p0 |
| Graphics APIs | **OpenGL ES 3.2** with AEP, EGL 1.4, **Vulkan 1.1** (level 1, compute) |
| RAM | **935 MB** total; about **400 MB available** with Grid Start and the Wheel Bridge running; 514 MB zram swap |
| Internal storage | `/data` 1.6 GB, about **650 MB free** |
| SD card | 119 GB FAT32, portable storage at `/storage/1A00-2B45` |
| Display | **1280×960** (4:3), density 213, one mode only: **63.65 Hz** |
| Audio | Primary output **48 kHz**, HAL buffer 1024 frames (21 ms) |
| OS | Android **10** (SDK 29), build `GT08_V1.0.14`, `user`, security patch 2020-09-05, kernel 4.14.141 `armv7l`, SELinux **Enforcing**, no root |
| I/O | USB host (a keyboard and mouse work), Wi-Fi, Bluetooth / BLE, an `eth0` interface, a touchscreen-capable input stack (no panel is fitted) |

### CPU: what a build must target

- **32-bit ARM only.** `ro.product.cpu.abilist=armeabi-v7a,armeabi`; `abilist64` is empty, `ro.zygote=zygote32`, and the kernel reports `armv7l`. AArch64 code can't run at all, so build `armeabi-v7a` (A32/T32). Android's ART tunes for `cortex-a53`.
- **Instruction set extensions** (`/proc/cpuinfo`): `neon vfpv3 vfpv4 vfpd32 idiva idivt lpae tls`, plus the ARMv8 extensions in AArch32: `aes pmull sha1 sha2 crc32`. NEON SIMD is available; hardware integer divide exists in both ARM and Thumb.
- **Single-thread speed is the limit for any one thread.** A Cortex-A53 is an in-order core, and at 1.834 GHz one core is roughly a 2014-era budget-phone core. Any single thread that needs more than one such core falls behind. But splitting the work across all four cores, with the busy threads pinned to their own cores, goes a long way. That's how Keisho runs Model 1 and 2 at full speed without a recompiler (see "Measured performance").
- **No big.LITTLE.** All four cores are the same speed, so it doesn't matter which core a thread lands on.
- **JIT and dynamic recompilers work.** Apps may map executable memory. Flycast's SH4 dynarec and PCSX ReARMed's ARM dynarec both run, and RetroArch loads cores as executable files from its own data folder (`avc: granted { execute }` for `app_data_file`).
- **No hardware performance counters or CPU frequency statistics** are readable without root (`cpufreq/stats` doesn't exist). For profiling use timing, `top -H`, or simpleperf if the build allows it.

### GPU

- **Mali-G52 MC2** at an unknown clock: GPU frequency files aren't exposed.
- `GLES: ARM, Mali-G52 MC2, OpenGL ES 3.2 v1.r20p0-01rel0`, `libGLES_mali.so`, `vulkan.mt8168.so`.
- `android.hardware.vulkan.version=4198400` (Vulkan 1.1), `vulkan.level=1`, `vulkan.compute`, `opengles.aep`.
- So far the GPU hasn't been the bottleneck. In every slow case measured, a CPU thread was pinned at 96–100% and the Mali threads (`mali-cmar-backe`) stayed under 7%. 3D-heavy ports (Model 2/3, Naomi) should still measure GPU time separately.

### Memory

- `MemTotal` is 957,696 kB. With the system, Grid Start and the Wheel Bridge running, `MemAvailable` is about 400 MB.
- There's 514 MB of zram swap, and `lmkd` kills background apps under pressure.
- Flycast running Crazy Taxi used about 340 MB resident and pushed the system into swap. **Plan for 300 MB or less in a native process.** A port that needs more than about 350 MB will thrash or be killed. This is what rules out Sega Model 3.
- Java heap limit: `heapgrowthlimit=128m` (`heapsize=256m` with `largeHeap`). Native allocations don't count against it.
- Keep an eye on whatever is left in the background. Keisho, RetroArch and the stock launcher each hold their memory until Android kills them.

### Storage

- **Internal storage** (`/storage/emulated/0`) has about 650 MB free, so it suits configs, saves and small content. Grid Start's content folder lives there.
- **The SD card** (`/storage/1A00-2B45`) is FAT32, so no single file can be over 4 GB. Any app can read it with `READ_EXTERNAL_STORAGE`. Apps can only write to their own `Android/data/<package>/` folder there; ADB can write anywhere.
- ROMs and discs go on the SD card (`RetroArch/roms/...`). Keisho's are in its own `Android/data/io.github.keisho_emu.keisho/files/roms` on the card (it's refused access to a shared folder there), set by `model1_rom_dir` and `model2_rom_dir` in its `files/keisho.ini`.

### Display and timing

- The panel has **one mode: 1280×960 at 63.65 Hz**. Nothing can switch it to 60 Hz.
- **With vsync** (smooth), a 60 Hz game runs about **6% fast**, and its emulation costs 6% more CPU per second. RetroArch, for example, needs `video_refresh_rate = 63.650005` and `audio_max_timing_skew` of at least 0.07 so the audio can follow.
- **Without vsync**, games run at their own speed, but about 1 frame in 16 is shown twice. That's the uneven pacing PS1 Ridge Racer showed before vsync went on.
- **Full speed here means a steady 63.6 fps.**
- The panel is 4:3, which suits most arcade and console games of the era with no scaling tricks.

### Audio

- The primary output is 48 kHz with a 1024-frame HAL buffer.
- OpenSL ES works (RetroArch's `opensl` driver).
- When games are paced by audio (vsync off), RetroArch needed `audio_latency = 192` ms to avoid crackling, so allow for deep buffers.

### Controls: how a port reads the cabinet

- **Analog:** `/dev/umidokey3` returns 4 bytes per read: brake, gas, wheel, 0.
  - Pedals rest at 255; lower values mean pressed, and the fully-pressed value varies, so learn the minimum.
  - Wheel: 0 = full left, 128 = centre, 255 = full right. The ends are reached at about 90°; the wheel turns further, but nothing reports it (section 13).
- **Buttons:** `/dev/umidokey`, P1 as a 16-bit little-endian word: START `0x0020`, shift up `0x0040`, VIEW `0x0080`, LIVE `0x0200`, shift down `0x4000`.
- **Who can read them:** apps with `targetSdkVersion` 25 or lower, which run in the `untrusted_app_25` SELinux domain. Higher targets are refused. Grid Start, the Wheel Bridge and Keisho all target 25 for this reason.
- **Key events:** the same controls also arrive as ordinary key events, digital only, from the `umidokey2` and `robot` devices (§4). The buttons on `robot` are enough for menus; `umidokey2` is not to be used (next item).
- **Games must explicitly ignore `umidokey2`.** It repeats the wheel as D-pad left/right and gas/brake as A/B, so a game that accepts its events gets digital steering and pedals on top of the analog values from `/dev/umidokey3`. Not binding it isn't enough, because an engine's default gamepad or keyboard mapping can still pick it up. Filter by device name (`event.getDevice().getName()`) and consume the event, so Android doesn't turn an unhandled A/B into its fallback select/back key. Never use it, in menus either (the owner's rule since 2026-12-26). For RetroArch, see §5.
- **No virtual gamepad:** apps can't write `/dev/uinput`. RetroArch gets the analog controls through the Wheel Bridge's Network RetroPad, and a port can read the devices directly.
- Details are in §2, §4 and §5.

### Fitting in with Grid Start

- Grid Start is the home app. It starts a port with an explicit intent: `package`/`activity` plus string, int or boolean extras from the game's JSON (Keisho, for example, takes `--es game <set> --es difficulty <level>`).
- To exit, a port finishes its activity, and Android returns to Grid Start.
- For apps that don't exit on their own, Grid Start's `return` watcher can bring it back on a held button combination.
- Grid Start's per-game `controls` block only matters for RetroArch, because it sets the Wheel Bridge's layout. A port that reads the devices itself can ignore it.

### Measured performance (2026-12-19/20)

Measured on the cabinet. "Full speed" means 63.6 fps with vsync on, or 60 fps when paced by audio.

| What | Emulated hardware | Result | CPU |
|---|---|---|---|
| Stock Ridge Racer (Unity + Namco's own System 22 emulator) | Namco System 22 | full speed | — |
| FBNeo: Out Run, Turbo Out Run | Sega OutRun (2 × 68000 + Z80) | **63.6, full speed** | main thread 72–79% of a core |
| PCSX ReARMed (dynarec): Ridge Racer | PlayStation | **63.6, full speed** | about 50% of a core in total |
| MAME 2003-Plus: Power Drift | Sega Y Board (3 × 68000) | 57–61 | 96% |
| FBNeo: Power Drift | Sega Y Board | 46–55 | 100% |
| FBNeo: OutRunners, Rad Rally, Rad Mobile | Sega System 32 (NEC V60) | 36–56 | 96–100% |
| MAME 2003-Plus: the same three | Sega System 32 | 30–53 | 100% |
| Flycast (SH4 dynarec): Crazy Taxi | Sega Naomi | 37–52 | `Flycast-emu` thread at 100%. 63.6 with the modified Flycast Lite, see §10 |
| **Keisho** (interpreter, tuned for this cabinet): Daytona USA, Sega Rally, Virtua Racing | Sega Model 2 and Model 1 | **full speed**. Unthrottled, Daytona runs about 80 fps; Sega Rally and Virtua Racing well above 60 (57.5 needed) | all four cores (see below) |
| Keisho: INDY 500, Sega Touring Car Championship | Model 2B / 2C | **near full speed**. INDY 500 about 62 unthrottled in a race, slowest second 58. Over a 3-minute run, INDY 500 drops about 4 frames and STCC about 8, all in their heaviest scenes | all four cores |
| FBNeo: Daytona USA | Sega Model 2 (interpreted) | about 30, half speed | 91% plus 3 helpers at about 28% |

What this means for a port:
- **One interpreted 68000-class CPU** plus sound fits comfortably in one core.
- **Three 68000s or a V60** use a whole core and fall 5–40% short. Frame skip (FBNeo's "Auto") recovers speed by not drawing frames, since drawing is about half the work on these boards.
- **Dynarecs:** a dynarec'd 33 MHz-class CPU (the PS1) fits easily. A dynarec'd 200 MHz SH4 (Naomi and Dreamcast) doesn't quite.
- **Model 1 and Model 2 run at full speed with an interpreter. How you build the emulator matters more than the chip.**
  - FBNeo's generic Model 2 driver manages about 30 fps. Keisho reaches full speed on the same four A53 cores, with no recompiler.
  - Keisho's cabinet build gets there by spreading the work over all four cores:
    - each frame is emulated while the GPU draws the previous one;
    - the emulation thread and the GL thread each have a core of their own;
    - sound, geometry and 2D composition run on worker threads;
    - the busy-wait loops of the main CPU and DSPs are skipped.
  - It's also compiled for the Cortex-A53 (`-mtune=cortex-a53`, Thumb-2) with profile-guided optimisation, which gains about 20%. Without that profile, Daytona drops from about 74 fps to 57, just under the 57.5 it needs.
  - Details are in Keisho's `android/arcade1up/Arcade1Up.md` ("How it reaches full speed").
  - The lesson for any heavy port: the single-thread limit above is a limit for **one thread**. An emulator that puts sound, geometry and drawing on their own threads, and pins its busiest threads to separate cores, can use the whole chip.
  - **Model 3 couldn't run, because it doesn't fit in memory.** The cabinet leaves about 400 MB available (see "Memory"), less than Model 3 emulation needs. Keisho's notes add a second obstacle: Model 3 needs a JIT, and Keisho has none for 32-bit ARM. Even with a JIT, memory would still rule it out.
- **Memory** is the other hard limit. Keep a native port under about 300 MB.

---

## 1. What each APK is

### `ridge.apk`: the cabinet's launcher/OS shell
| | |
|---|---|
| Package | `com.arcade`, version `V1.0.18` (code 202109221) |
| Runs as | `android:sharedUserId="android.uid.system"`, so it is signed with the platform key and runs as **system**. It's built `debuggable=true`. |
| Role | It is the **HOME app** (intent category `HOME`), so it's the first thing you see at boot. The entry activity is `com.arcade.activity.legal.LegalActivity`, which leads to `RacerGameHomeActivity`. |
| Powerful permissions | `INSTALL_PACKAGES`, `REBOOT`, `MASTER_CLEAR`, `INTERACT_ACROSS_USERS`, `RECEIVE_BOOT_COMPLETED` |
| Native lib | `libyzvs.so` (the generic "umido" emulator core shared across Arcade1Up Android cabinets) |

It's a generic Arcade1Up/"umido" launcher that's been reused across cabinets, and it has a lot of leftover code:
- **Leftover Simpsons Bowling assets**: `assets/ArcadeBowling/` (`simpbowl.zip`, `.chd`, nvram, cfg). The method `checkMAMERoms` copies these to `/mnt/sdcard/ArcadeBowling/` and launches an external MAME package, `umido.androidemu.mame/.EmulatorActivity`. That's the same platform family as the Simpsons cabinets.
- Hooks for SNES/NES/MD/GBA emulator APKs (`umido.androidemu.snes`, `snes.apk`, `nes.apk`, `md.apk`, `/mnt/sdcard/arcade/rom/`, `/mnt/sdcard/arcade/snes/`). These look dead on this model.
- An online account system: login, leaderboards, "Live" matchmaking sockets, and a coin/purchase API that is authenticated through `/dev/swdevice`.
- **Self-update**: it downloads `/mnt/sdcard/arcade/update/update_aes.aes`, decrypts it to `update_uaes.apk` and installs it silently through `PackageSessionUtils.install`. It updates the Ridge Racer game APK the same way (`checkVersion` / `rrApkUrl`).
- Factory test screens (`com.test.*`): key test, wheel/pedal calibration, SD card, USB-A, Wi-Fi, mic and color tests. From the home screen, holding certain P1/P2 button combos at boot opens them (raw mask `0x8020/0x20` opens the Wi-Fi test and `0x4020/0x20` opens the factory test).
- It can open stock Android screens: `com.android.tv.settings` (Network, Language), `com.mediatek.engineermode.EngineerMode` and `com.echo.update.service.Setting` (system update). So the board is **MediaTek** running Android TV (leanback), Android 9 era.

### `ridgegame.apk`: the five Namco games
| | |
|---|---|
| Package | `com.arcade1up.RidgeRacer_en`, version `1.0.18` |
| Engine | **Unity 2019.4.15f1**, IL2CPP, armeabi-v7a (32-bit ARM) |
| Emulator | `libSys22Plugin.so` is a **custom Namco System 22 emulator** that exports `Sys22Plugin_SetRom`, `UpdateFrame`, `SetInputAnalog/Switch`, `GetForceFeedback` and similar. The CPU and sound run in native code, and Unity draws the polygons and sprites (`Sys22Polygon`, `Sys22Sprite`). Sound uses `libaudioplugin_Quattro.so` (`QuattroPlugin_*`). |
| ROMs | They're bundled inside `assets/bin/Data/data.unity3d` (108 MB) and loaded from Unity resources (`Roms/<name>_prog`, `_point`, `_wave`, `_data`). They aren't loose MAME-style ROM sets, and there are checksum guards (`check_sum_rr`, `check_sum_rv`, `check_sum_ad`). |
| Games | `RidgeRacer`, `RidgeRacer2`, `AceDriver`, `AceDriverVictoryLap`, `RaveRacer` (launcher IDs 111 to 115) |

**How the launcher starts a game:** it calls `startActivity` on `com.arcade1up.RidgeRacer_en/com.unity3d.player.UnityPlayerActivity` with these extras:
`game` (one of the five names above), `speed`, `difficulty` (both from the DIP settings screen), `user_id`, `user_token`. There's also an `attract` extra.
The game sends broadcasts `com.arcade1up.ridgeracer_en.start` / `.stop` back to the launcher.

**Takeaway:** the game APK is a sealed, single-purpose player. Its emulator only runs System 22 games and the ROMs are baked into the Unity bundle, so **it can't be reused to run other games**. New games need their own emulator or app.

---

## 2. How the controls work

There are three separate hardware paths.

### a) Buttons → normal Android key events ✅ (any app can see these)
From the key-test screen (`RidgeEngTestKeyActivity.dispatchKeyEvent`):

| Cabinet control | Android keycode |
|---|---|
| START | `KEYCODE_ENTER` (66) or `KEYCODE_BUTTON_START` (108) |
| VIEW | `KEYCODE_BUTTON_C` (98) |
| LIVE | `KEYCODE_BUTTON_L1` (102) |
| Volume rocker | `KEYCODE_VOLUME_UP` (24) / `KEYCODE_VOLUME_DOWN` (25) |
| Shifter, up | `KEYCODE_DPAD_UP` (19) |
| Shifter, down | `KEYCODE_DPAD_DOWN` (20) (it's a spring-return 2-way lever: release = centre) |
| Menu left/right | `KEYCODE_DPAD_LEFT/RIGHT` (21/22) (the menu uses these to scroll; most likely generated from the wheel) |
| DIP/operator menu | `KEYCODE_MEDIA_PLAY_PAUSE` (85) or `BUTTON_C` while a racing tile is focused |

**The shifter gate is inverted, like a car's sequential shifter.** The keycodes/bits above
are named by lever *direction*, but the gear action is the opposite: push the lever **down**
(`DPAD_DOWN` / `0x4000`, the "shift down" input) to **shift up**, and push **up**
(`DPAD_UP` / `0x0040`, the "shift up" input) to **shift down** — just like pulling back to
upshift in a real car. So when a game expects gear-up/gear-down, map its **up-shift to the
lever-down input** and its **down-shift to the lever-up input**. (Grid Start's Wheel and
Pedal Test labels its SHIFT UP / SHIFT DOWN boxes by this gear action, not the lever.)

The same buttons are also readable as a raw 4-byte bitmask from **`/dev/umidokey`** (P1 16-bit LE, P2 16-bit LE).

### b) Wheel, gas and brake → raw device only ⚠️ (this is the hard part)
The analog controls **don't seem to be exposed as an Android joystick**. Both the calibration screen and the Unity game open **`/dev/umidokey3`** with `FileInputStream` and read **3 bytes** in a loop (about every 16 ms):

| Byte | Meaning | Range |
|---|---|---|
| 0 | **Brake** | 0–255 |
| 1 | **Gas** | 0–255 |
| 2 | **Wheel** | 0–255, centre ≈ 128 (calibration checks for <8 at full left and >248 at full right) |

The Unity game reads the same file (`GameInputGamePad`, `/dev/umidokey3`), turns it into `steer`/`gas`/`brake` and feeds `Sys22Plugin_SetInputAnalog`.
Because the Unity game is a normal (non-system) app and can still open this file, **`/dev/umidokey3` is probably world-readable (verify)**.

Emulators like RetroArch and MAME4droid only read standard Android `MotionEvent` joystick axes, so **out of the box they'll see the buttons but not the wheel or pedals.**

### c) Wheel MCU and force feedback → serial + a system service
- **Two serial ports are involved (corrected 2026-12-27).** Calibration uses `/dev/ttyS2`, opened directly by the stock launcher. The motor and the buttons use **`/dev/ttyS1`**, which is the only port `com.fjtech.ComAssistant` opens.
- The wheel controller MCU sits on serial **`/dev/ttyS2` at 115200 baud**. It uses hex commands with an `A6` prefix:
  - `A602F211`: ask for the raw wheel and pedal readings (12-bit)
  - `A602F6EE`: sent just before the calibration write, and answered `A7 0E F6 FF…`. It may erase the old calibration, so don't send it by accident either
  - `A60FF5…`: **write calibration to the MCU** (don't send this by accident)
    (the full write protocol: [tools/WheelCalibration/FACTORY_CALIBRATION.md](tools/WheelCalibration/FACTORY_CALIBRATION.md))
  - `A60100`: periodic keep-alive
  - **Stock calibration screen** (`com.test.ridge.RidgeCalibrationWheelActivity`, read from the 1.0.23 APK on 2026-12-22; nothing was sent). It asks for wheel left, right, centre, then brake down, up, gas down, up, dividing each raw reading by 16. The reply is 18 bytes with `F2` at 6 and 10, then wheel, gas and brake as big-endian 16-bit numbers. It then sends `A602F6EE`, and after an all-`FF` answer sends `A60FF5` + 12 bytes + `FF10`; success is `A7 0E F5 FF…`. The bytes: wheel min (at least 8), centre − 4, centre + 4, wheel max (at most 248); gas min, 128, 128, gas max; brake min, 128, 128, brake max (pedal min at least 8, max at most 248).
  - The screen isn't exported, so another app can't open it. The launcher's settings open it, and so should holding START + LIVE (raw `0x220`) on the legal screen at start-up, which lasts about 2 s (*from the code, not tried*). Reach it through Grid Start's Settings > Arcade1Up Launcher tile (its settings, or the legal-screen shortcut).
  - **Our own calibration app can't work without root or a system signature (tried 2026-12-22).** The type rules in `vendor_sepolicy.cil` allow `untrusted_app_25` to write `/dev/ttyS2`, but the MLS rule for `chr_file` writes also needs the app and the device at the same level. Installed apps run at `s0:c512,c768`, the port is `s0` and isn't an `mlstrustedobject`, so opening it for writing is denied (reading isn't, but the controller only answers when asked). `com.arcade` can because it runs as the system user (uid 1000). The force-feedback service `com.fjtech.ComAssistant/.E3HWService` is `exported=true` with no `android:permission` guard (checked in the 1.0.23 APK and `dumpsys`, 2026-12-22), and it runs as the system user, so any app can bind it and call its AIDL `int sendCommand(String hex)`. **That is not a way to calibrate**, as first thought here: the service writes to `/dev/ttyS1`, not to the calibration port (corrected 2026-12-27).

  **Tried 2026-12-22 (`tools/WheelCalibration`, read-only).** A plain `untrusted_app_25`
  binds the service with no SELinux denial and is listed as a client of it alongside the
  game. The AIDL, read from the 1.0.23 service APK:
    - `ISendCommand` (`"com.fjtech.ComAssistant.ISendCommand"`): code 1 `int sendCommand(String hex)`,
      code 2 `void registerListener(IOnNewCommandArrivedListener)`, code 3 `unregisterListener`.
    - `IOnNewCommandArrivedListener`: code 1 (two-way) `void onNewCommandArrived(String hex)`.
    - `sendCommand("A602F211")` returned **2** (its code for "sent a raw hex command":
      `sendCommandService` does `uartConnect.SendData(HexToByteArr(hex))` and returns 2;
      "YM01" returns 1). So the bytes reach the port through the system service.
    - Our listener registered fine, and `DispRecData` does broadcast — but only for one frame
      type. **Nothing came back** to `A602F211`, even with the stock screen's keep-alive
      handshake (`A60100` x2 then `A602F211`, ~60 ms, 33 probes): 33 sent, 0 replies.
    - **Why (`E3HWService.DispRecData`):** it broadcasts to listeners only when the inbound
      bytes are the ASCII string `"YM01"`. Otherwise it wants an `A7..10..` frame, 53+ hex
      chars: the **button state**, which it writes to `/dev/umidokey`. An `A602F211` reply
      would match neither. And the request went to `ttyS1`, while the stock calibration
      screen sends it to `ttyS2`, so there may have been no reply at all.
  So through this service we can only write, and only to `ttyS1`: right for the motor, wrong
  for calibration. Don't send `A60FF5` this way; what the board on `ttyS1` does with it is unknown.

  **Note for a backup:** `A602F211` asks for live wheel/pedal *positions*, not the stored
  calibration table. The stock screen never reads that table back (it only overwrites with
  `A60FF5`), so there may be no command that returns it. A true controller-side backup needs
  such a read-back command, which hasn't been found. `tools/WheelCalibration` keeps a
  timestamped log (its own saved calibrations and any controller replies) at
  `getExternalFilesDir()/calibration-log.txt` as the last-known-good history. The attempt only ever had the readings request in it, and nothing was sent. `tools/WheelCalibration` now reads `/dev/umidokey3` instead, and its calibration only applies to its own screen: it changes no game.
  - **`/dev/umidokey3` is already the controller's *calibrated* output**, not a raw sensor feed: the MCU takes the raw sensors, applies the stored calibration (the `A60FF5` bytes), and emits normalized 0-255 values. The stock calibration screen does **not** measure `umidokey3`; it reads the **raw 12-bit sensors straight off the MCU over `/dev/ttyS2`** (`A602F211` → an 18-byte `A7..` frame, ÷16), because you can't compute a calibration from already-calibrated numbers. (It opens `umidokey3` too, but only to drive the on-screen slider.) The 2026-12-22 backup proves the split: it stored the gas *pressed* endpoint as `139` — the real physical limit — not `0`.
  - So `tools/WheelCalibration` (which only has `umidokey3`) measures an already-normalized signal: a freshly calibrated cabinet reads ~0/255 at the extremes and 128 at centre regardless, and the app's own walk-through can only trim small residual offsets on top of the controller calibration — it is **not** a substitute for the stock/controller one. Confirmed 2026-12-23: after a stock calibration, the app read 0,255,128 (wheel), 2/254 (brake), 0/255 (gas) — full range on every control.
- Force feedback goes through a separate system app that isn't in these APKs, **`com.fjtech.ComAssistant`**, service `com.fjtech.ComAssistant.E3HWService`. The AIDL interface is `com.fjtech.ComAssistant.ISendCommand`:
  - `int sendCommand(String hex)`, `registerListener(IOnNewCommandArrivedListener)`, `unregisterListener(...)`
  - The rumble strength commands are `A602EF00` (off) up to `A602EF04` (strongest).
  - Any app can bind it the same way the game does (`setAction("com.fjtech.ComAssistant.E3HWService")`, `setPackage("com.fjtech.ComAssistant")`). *Checked 2026-12-27.*
  - **How to add it to a port: [tools/ForceFeedback/README.md](tools/ForceFeedback/README.md)**, with a sample app; §20 has the summary.

---

## 3. Plan for adding more racing games

### Phase 0: Get in and back up (do this before changing anything)
1. **Get ADB.** Try the rear **micro-USB** port with a data cable: `adb devices`. If it doesn't show up:
   - The launcher's settings screen opens **Android TV Settings** and **MediaTek EngineerMode**. Either one may get you to *About → Build number ×7 → Developer options → USB debugging*.
   - A USB keyboard in the USB-A port may help with navigation.
   - Check how the Simpsons softmod gets its foothold. It's the same "umido" launcher family, so the same trick (for example an update file or an SD card file the launcher picks up) may well apply here.
2. **Inventory and back up:**
   ```
   adb shell getprop ro.build.fingerprint
   adb shell pm list packages -f
   adb shell ls -l /dev/umidokey* /dev/ttyS2 /dev/uinput
   adb shell getevent -lp            # is the wheel an input device after all?
   adb shell dumpsys input
   adb pull $(adb shell pm path com.fjtech.ComAssistant | cut -d: -f2)
   ```
   Pull every Arcade1Up/umido/fjtech APK. If root becomes possible, also dump the `boot`/`system` partitions.
3. **Stop auto-updates** from overwriting your changes: keep the cabinet off Wi-Fi, or block the update host. The launcher installs updates silently as system.

### Phase 1: Choose what to run
The SoC is 32-bit ARM (armeabi-v7a), probably a modest MediaTek TV chip. Set expectations to match:

| Tier | Examples | Emulator | Expected |
|---|---|---|---|
| 2D/sprite-scaler arcade racers | Out Run, Super Hang-On, Power Drift, Chase H.Q., Pole Position II, Final Lap, Rad Mobile, Continental Circus | MAME4droid / RetroArch (FBNeo, MAME 2003-Plus) | Runs well |
| PS1 racers | Ridge Racer Type 4, Rage Racer, Gran Turismo 1/2, Wipeout, Need for Speed | RetroArch PCSX ReARMed / DuckStation (needs arm64? check) | Usually good on v7 with PCSX ReARMed |
| N64 / Saturn / Dreamcast | Mario Kart 64, Daytona USA (Saturn), Crazy Taxi (DC) | Mupen64Plus-Next, Yabause, Flycast | Hit or miss; test first |
| 3D arcade (Model 2, System 22 in MAME) | Daytona USA arcade, Sega Rally | MAME/Model 2 | Probably too slow on this hardware |

Use ROMs/discs that you own.

### Phase 2: Fix the controls (pick one)

**Option A: hardware USB HID encoder (no root, the most reliable).** 
Wire the existing wheel potentiometer and pedal pots in parallel (or through a Y-harness) to an **Arduino Pro Micro / Leonardo** running a USB-joystick sketch, or to a ready-made analog USB encoder. Plug it into the rear USB-A port. Android sees a standard gamepad with X/Y/Z axes, and every emulator works with it. This doesn't touch the original wiring, so Ridge Racer keeps working. Rumble won't work in the other games.

**Option B: software bridge using a virtual gamepad (needs root, or a platform-signed app).**
A small background service reads `/dev/umidokey3` (3 bytes) plus `/dev/umidokey`, then creates a virtual joystick through **`/dev/uinput`** (wheel → ABS_X, gas → ABS_RZ/ABS_GAS, brake → ABS_Z/ABS_BRAKE, buttons → BTN_*). Every app would see a normal gamepad. It can also bind `ComAssistant.ISendCommand` to forward rumble (`A602EF0x`). This only works if you can get write access to `/dev/uinput` (root, or a vendor build that leaves it open). **(verify `ls -l /dev/uinput`)**

**Option C: patch an open-source emulator to read the raw device (no root).**
Fork RetroArch's Android input driver (or MAME4droid) and add a reader for `/dev/umidokey3` that injects those values as analog axis 0/1/2. It's unprivileged and works if the device file is world-readable, but you have to maintain a fork, and it only fixes that one emulator.

**Recommendation:** start with **B** if Phase 0 gets you root. If not, go with **A**. C is a fallback.

### Phase 3: Launcher integration
The racing home screen hard-codes the five games. Getting a sixth tile into `com.arcade` would mean re-signing a system app, so don't plan on that. Instead:
1. Install a frontend (for example ES-DE, Daijishou or a simple custom launcher) that works well with a wheel and buttons.
2. Either:
   - **Keep the Arcade1Up launcher as HOME.** Then you need a way to jump out of it (for example a long-press handler, or the leftover `umido.androidemu.mame` hook: an app that uses that package name is launched by `checkMAMERoms`. That's hacky.)
   - **Make the frontend HOME** (`adb shell cmd package set-home-activity <frontend>/<activity>`) and add a "Ridge Racer collection" entry that starts `com.arcade/.activity.legal.LegalActivity`. You can also launch individual games directly:
     ```
     adb shell am start -n com.arcade1up.RidgeRacer_en/com.unity3d.player.UnityPlayerActivity --es game RaveRacer --ei speed 0 --ei difficulty 0
     ```
     **(verify that the game accepts a launch without `user_id`/`user_token`)**
3. Map the cabinet buttons in the frontend: START = Enter/Start, VIEW = C, LIVE = L1, shifter = D-pad up/down, wheel → left/right (needs Option A or B for analog).

### Phase 4: Test and harden
- Calibrate the wheel deadzone/sensitivity for each emulator.
- Make sure exiting a game always returns to the frontend (map a hotkey such as START + VIEW).
- Keep a restore path: the original APKs in this folder, plus `adb shell cmd package set-home-activity com.arcade/.activity.legal.LegalActivity`.

---

## 4. Findings from the cabinet

**2026-12-19, micro-USB plugged into the Mac:**
- The cabinet shows up as USB device **`P71`** from manufacturer `alps`, VID `0x0e8d` (MediaTek), PID `0x2008`. Its serial number is `0123456789ABCDEF`, which is the generic MTK default.
- It exposes **only an MTP interface** (class ff/ff/00) and **no ADB interface**, and `adb devices` is empty. So the micro-USB port is the right one, but **USB debugging is off**.
- MTP is active, so the shared storage (`/sdcard`) should be browsable from a computer with an MTP client.

**2026-12-19, ADB enabled** (Settings via keyboard: Win+N → gear → Build number ×7 → USB debugging):
- **Board:** MediaTek **MT8168B**, 4× Cortex-A53, but the userland is **32-bit only** (`armeabi-v7a`). RAM is about **1 GB**. Android **10** (SDK 29), `user` build, SELinux **Enforcing**, no `su`.
- **The firmware is signed with the public AOSP *test-keys*.** The `com.arcade` launcher's cert SHA-1 is `27196e38…3dfa`, which is the well-known AOSP `platform` test key. So an app we build can be signed with the public AOSP platform key and run as `android.uid.system` (the same as the launcher), and Android would accept it as a legitimate platform app.
- Installed versions: launcher `com.arcade` **V1.0.23** (newer than the 1.0.18 in this folder; it lives in `/data/app`). Game `com.arcade1up.RidgeRacer_en` 1.0.18 lives in `/system/app/ridgegame`. The force-feedback service `com.fjtech.ComAssistant` lives in `/product/priv-app/uartservice`. **Backups were pulled to `APKs/from-cabinet/`.**
- The external MAME/umido emulator packages are **not** installed.
- **Input devices** (`getevent -lp`):
  - `robot` (`event1`): all the cabinet buttons, as gamepad keys (BTN_GAMEPAD/EAST/C/NORTH/WEST/Z/TL/TR2/START/THUMBR, plus ENTER, UP, DOWN, VOL±, BACK, media keys).
  - `umidokey2` (`event3`): digital wheel left/right only (`KEY_LEFT/RIGHT`), used for menus.
  - **There are no analog axes anywhere.** That confirms the wheel, gas and brake are only available through `/dev/umidokey3`.
- **Who can read or write what:**

  | Device | Unix perms | SELinux: allowed to read | ADB shell |
  |---|---|---|---|
  | `/dev/umidokey3` (wheel/pedals) | `0777` | `untrusted_app`, `platform_app`, `priv_app`, `system_app` | **denied** |
  | `/dev/umidokey` (buttons) | `0777` | same as above | denied |
  | `/dev/uinput` | `0660 system:net_bt_admin`, label `uhid_device` | shell, bluetooth (not apps) | **allowed** (shell is in group 3001) |
  | `/dev/uhid` | `0660 uhid:uhid` | shell, bluetooth | **allowed** (shell is in group 3011) |
  | `/dev/ttyS2` (wheel MCU) | `0777` | apps can read it; only system apps can write (§2c) | denied |

  What this means:
  - **Any ordinary app can read the wheel and pedals.** No root is needed.
  - **Only the ADB shell user can create a virtual gamepad** (through uinput/uhid). An app can't.

**2026-12-19, live test with `tools/WheelTest` (an ordinary app, `untrusted_app_25`, no root):**

`/dev/umidokey3` returns **4 bytes per read**, whatever count you ask for:

| Byte | Control | At rest | Range seen | Direction |
|---|---|---|---|---|
| 0 | Brake | 255 | 0–255 | **Lower = pressed** (inverted) |
| 1 | Gas | 255 | 111–255 (probably not floored in the test) | **Lower = pressed** (inverted) |
| 2 | Wheel | 128 | 0 (full left) – 255 (full right) | Left = low |
| 3 | ? | 0 | always 0 | Unknown (perhaps motor/shifter state; unused so far) |

Android key events (input device in brackets):

| Control | Keycode | Device | `/dev/umidokey` P1 bit |
|---|---|---|---|
| Wheel turned left / right | `DPAD_LEFT` / `DPAD_RIGHT` (21/22) | `umidokey2` | — |
| Gas pressed | `BUTTON_A` (96) | `umidokey2` | — |
| Brake pressed | `BUTTON_B` (97) | `umidokey2` | — |
| START | `ENTER` (66) | `robot` | `0x0020` |
| Shifter up | `DPAD_UP` (19) | `robot` | `0x0040` |
| Shifter down | `DPAD_DOWN` (20) | `robot` | `0x4000` |
| VIEW | `BUTTON_C` (98) | `robot` | `0x0080` |
| LIVE | `BUTTON_L1` (102) | `robot` | `0x0200` |
| Volume up / down | `VOLUME_UP/DOWN` (24/25) | `robot` | — |

So **every control already reaches Android as a digital button**, gas and brake included (as A/B). The only thing missing is the *analog* values, and ordinary apps can read those from `/dev/umidokey3`.

## 5. Wheel Bridge: analog wheel and pedals → RetroArch (`tools/WheelBridge`)

**What it does:** a background app (a foreground service, so Android doesn't kill it, plus a status screen) reads `/dev/umidokey3` about every 4 ms. It sends the values to **RetroArch's Network RetroPad** as **player 1** at `127.0.0.1:55400`. It starts automatically at boot.

**Mapping:**
| Cabinet | RetroPad (player 1) |
|---|---|
| Wheel | **Left stick X** (centre 128 = 0, deadzone ±2 raw units) |
| Gas | **Right stick Y, up** (negative) |
| Brake | **Right stick Y, down** (positive) |

How it behaves:
- **Pedal range** is learned automatically. The lowest value seen counts as fully pressed, and it's saved. Floor each pedal once.
- The buttons don't go through the bridge; RetroArch gets them as normal input from the `robot`/`umidokey2` devices.
- **RetroArch only uses a network stick value when it's non-zero.** So with the wheel centred and the pedals released, RetroArch falls back to local input, and nothing conflicts.

**Protocol, checked against RetroArch's own source** (`input/input_driver.h` / `input_driver.c` at commit `3b655c0`, 2026-12-19):
- The message is `struct remote_message { int port; int device; int index; int id; uint16_t state; }`, which is **20 bytes** with padding. It's sent in host byte order (little-endian), and RetroArch byte-swaps if needed.
- The UDP port is `network_remote_base_port` (default **55400**) + user index.
- Analog messages: `device=5` (RETRO_DEVICE_ANALOG), `index` 0/1 = left/right stick, `id` 0/1 = X/Y. The value is stored as int16.
- Android builds are compiled with `-DHAVE_NETWORKGAMEPAD`. The settings are `network_remote_enable`, `network_remote_enable_user_p1` and `network_remote_base_port`.

**Verified on the cabinet:** the service runs as `untrusted_app_25` and reads the device. A test UDP receiver on 55400 got correctly formed 20-byte packets (`device=5 index=0 id=0` and `device=5 index=1 id=1`).

**RetroArch setup (once it's installed):**
1. Settings → Network → **Network Gamepad / Remote RetroPad** → On. Turn on **User 1 Remote Enable** and leave **Base port** at 55400. Keep **first sender only** at its default; our sender is always 127.0.0.1.
2. Per core (Quick Menu → Controls), map the game's accelerator to **Right Analog Y−** and the brake to **Right Analog Y+**, if the core exposes analog pedals. For cores that only take buttons for gas and brake, use the cabinet's existing A (gas) and B (brake) buttons instead.

**Rebuild and reinstall:**
```
tools/WheelBridge/build.sh
adb install -r tools/WheelBridge/WheelBridge.apk
```
**Logs:** `adb logcat -s WheelBridge`. **Remove:** `adb uninstall com.kaddington.wheelbridge`.

The test app `com.kaddington.wheeltest` is still installed. Remove it with `adb uninstall com.kaddington.wheeltest`.

### Cabinet control layout (bridge v2: buttons as well as analog)

The bridge also reads the raw button bitmask from `/dev/umidokey` and sends **every player-1 control** over the Network RetroPad. This avoids a problem with the local input: Android splits the cabinet's buttons across two devices (`robot` and `umidokey2`), which RetroArch would otherwise treat as two different players.

| Cabinet | RetroPad (P1) | In RetroArch menus |
|---|---|---|
| LIVE | **Select** (insert coin in arcade cores) | — |
| START | **Start** | — |
| **LIVE + START** | Start+Select combo → **opens the RetroArch menu** (`input_menu_toggle_gamepad_combo = "4"`) | toggles the menu |
| Gas, past 25% (hysteresis 25%/15%) | **A** | **OK** (`menu_swap_ok_cancel_buttons = "false"`) |
| Brake, past 25% | **B** | **Back** |
| VIEW | **Y** | — |
| Shifter up / down | **D-pad Up / Down** | move up/down |
| Wheel | **Left stick X** (analog) | — |
| Gas / brake (analog) | **Right stick Y** (gas = up, brake = down) | — |

How it works:
- **Raw bits** (P1 word of `/dev/umidokey`): START `0x0020`, shifter up `0x0040`, VIEW `0x0080`, LIVE `0x0200`, shifter down `0x4000`.
- **Button messages** are `device=1` (RETRO_DEVICE_JOYPAD) with `id` = RetroPad button id. They're sent when they change, plus every 200 ms.
- **RetroArch source** (`input_driver.c`): remote buttons feed `input_pad_buttons_other_sources()`, which feeds the menu-combo check, so LIVE+START works for the menu. Remote analog only overrides local input when it's non-zero.
- **Rate limit.** **RetroArch 1.22.2 reads only ONE network-RetroPad message per frame**: a single `recvfrom()` per poll (checked in the `v1.22.2` tag's `input_driver.c`). Development builds (master) drain up to 64. The first version of bridge v2 resent every button 5×/s, which overflowed RetroArch's socket and caused drops. The bridge now sends **at most one message per 20 ms**, and only values that changed. Buttons go first, then wheel and pedals alternate. When idle it refreshes one non-zero value every 500 ms. Measured idle traffic is 0 after the first 18 messages; `rx_queue` stays 0 with 0 drops. Worst case, wheel and pedals moving together each update at about 25 Hz. If a game runs well under 60 fps, RetroArch drains more slowly and the controls can lag. A future RetroArch release (or a nightly build) removes that limit.
- **Never bind `umidokey2` in a game.** It repeats the wheel as D-pad left/right key presses (and gas/brake as A/B), which fights the analog steering from `/dev/umidokey3`. Keep its empty profile (next item): without it RetroArch falls back to a default mapping. RetroArch 1.22.2 takes keyboard arrows only from a keyboard-only device (`android_input.c`, `handle_hotplug`); `umidokey2` and `robot` report keyboard + gamepad, so their arrow keys don't count as the keyboard's. Leave `input_android_physical_keyboard` empty.
- **Fallback silenced:** `retroarch-config/autoconfig/{umidokey2,robot}.cfg` are profiles that bind nothing, so RetroArch stops showing "not configured, using fallback". They're in `/storage/emulated/0/RetroArch/autoconfig/` (top level and `android/`), and `joypad_autoconfig_dir` points there. Side effect: RetroArch's bundled profiles for other gamepads are no longer used. A USB pad plugged in later would need its own profile or manual binds.
- **Touch overlay off:** `input_overlay_enable = "false"`.
- **FBNeo racing inputs** (`src/burner/libretro/retro_input.cpp`): Accelerator → **R2**, Brake → **L2** (an analog trigger, falling back to the digital button), Gear Shift / Shift Up → **R**, Shift Down → **L**, Steering (`x-axis`) → **left stick X**. Network RetroPad analog only covers the two sticks, not the triggers, so the pedals reach FBNeo as digital R2/L2 (full press).
- **Bridge v4, current layout (2026-12-19):**

  | Cabinet | RetroPad (P1) | In games (FBNeo racers) | In RetroArch menus |
  |---|---|---|---|
  | Wheel | left stick X (analog) | steering | — |
  | Wheel turned past 50% left / right (off below 35%) | D-pad Up / Down | (unused by the racers so far) | **move up / down** |
  | Gas, past 25% | A + R2 | accelerate | OK |
  | Brake, past 25% | B + L2 | brake | Back |
  | Shifter up / down | R / L | Gear Shift (Out Run toggles on R) / Shift Down | page-scroll |
  | VIEW | R | gear shift | — |
  | LIVE | Select | coin | — |
  | START | Start | start | — |
  | LIVE + START | Start+Select | opens the RetroArch menu | closes the menu |
  | LIVE + START, game launched by Grid Start | L3+R | quits RetroArch (`input_quit_gamepad_combo = "5"`) | — |

  - Shifter-down (L) does nothing in Out Run, since its gear is a single toggle on R.
  - This was unit-checked on the Mac with `buttonsFor()`/`wheelDirFor()`, including the hysteresis. **Confirmed on the cabinet: the wheel navigates menus, and the shifter changes gear in Out Run.**
  - **History of the shifter mapping:**
    - Up/Down (menu nav) worked in menus but gave no gears.
    - Up+R / Down+L broke the menus, because menu L/R and L2/R2 are hardcoded to `MENU_ACTION_SCROLL_UP/DOWN` in 1.22.2 `menu/menu_driver.c`, with no setting to disable them. "Swap scroll buttons" only switches between page and letter scrolling.
    - RetroArch per-game remaps can't fix this either: in 1.22.2, `input_state_device()` returns Network RetroPad buttons directly, and the remap mapper only reads the local joypad's state.
  - **Long-term:** the user wants a frontend that doesn't use RetroArch. This bridge only feeds RetroArch's Network RetroPad, so a non-RetroArch frontend or standalone emulator will need a different route: either a virtual gamepad (uinput/uhid, which is allowed for the ADB shell user) or a USB HID joystick board.
- The bridge polls RetroArch's `GET_STATUS` on UDP 55355 and would switch to separate layouts (menu: no R2/L2; game: shifter = R/L, VIEW = Y). But **the 1.22.2 Android build doesn't include the command interface**: its `Android.mk` lacks `-DHAVE_COMMAND`, so `network_cmd_enable` is neither read nor written. The bridge sees "no reply" and uses the combined layout above. `network_cmd_enable/port` are set in the config anyway, for a future RetroArch build.
- **Audio:** the cabinet display runs at **63.65 Hz** (`dumpsys display`). With vsync on, video sync at 63.65 fights audio sync at 60, and dynamic rate control (±0.5%) can't cover a 6% gap. Out Run measured about 57 fps with choppy music. Fix: `video_vsync = "false"`, so audio sync paces the games (`audio_sync = "true"`, `audio_latency = "128"`). Expect possible slight tearing.
- **Out Run (FBNeo) confirmed working, 2026-12-19:** gas, brake, steering, and VIEW as gear shift. With vsync off it runs at a steady 60 fps (max frame 17.8 ms). RetroArch's main thread uses about 64% of one core, and the CPU runs at 1.83 GHz (schedutil). There was still occasional audio skipping, so `audio_latency` went from 128 to **192** ms. If skipping persists, the next steps are 256 ms, or FBNeo's frameskip core option for that game. **Confirmed on the cabinet: audio is smooth at 192 ms.**
- **Per-game tuning still to do:** whether each core wants accelerate on A or R2, gears on Up/Down or L/R, and whether it can use the right-stick analog pedals. Set it per core in *Quick Menu → Controls → Port 1 Controls* and save a **core remap file**.

## 6. RetroArch install (2026-12-19)

- **APK:** RetroArch **1.22.2 stable**, `RetroArch_ra32.apk` (the 32-bit build), package `com.retroarch.ra32`, from `buildbot.libretro.com/stable/1.22.2/android/`.
  - SHA-256 `9e964f53…f803f`; signer `O=Libretro`.
  - A copy is in `downloads/retroarch-1.22.2/`.
- **First run:** Android shows a *Review permissions* screen (storage), which has to be approved at the cabinet.
- **Config:** `/storage/emulated/0/Android/data/com.retroarch.ra32/files/retroarch.cfg`.
  - Originals and edited copies are in `retroarch-config/`.
  - **Stop RetroArch before pushing an edited config** (`adb shell am force-stop com.retroarch.ra32`), because RetroArch rewrites the file when it exits.
- **Changed settings:**
  - `network_remote_enable = "true"`
  - `network_remote_enable_user_p1 = "true"` (base port is already 55400)
  - `rgui_browser_directory = "/storage/1A00-2B45/RetroArch/roms"`
- **Verified:** after a relaunch, RetroArch (uid 10091) holds UDP socket `0.0.0.0:55400`, and its receive queue stays at 0 while the bridge sends. So RetroArch is reading the bridge's packets.
- Cores are installed from `http://buildbot.libretro.com/nightly/android/latest/armeabi-v7a/` (the default updater URL).

**SD card:** 119 GB, FAT32 (`vfat`), mounted as portable storage at **`/storage/1A00-2B45`**.
- It may hold other files of your own. Leave anything outside `RetroArch/` and `Android/` alone.
- Games go in **`/storage/1A00-2B45/RetroArch/roms/`**.
- FAT32 can't hold files over 4 GB, which is fine for PS1 and arcade games.
- Android doesn't let apps write to a portable SD card outside their own folder, so RetroArch's saves, states and BIOS stay in internal storage at `/storage/emulated/0/RetroArch/{saves,states,system}`.
- Internal storage has about 1.3 GB free.

## 7. Checking ROM sets, and FBNeo on Model 2

**How sets are checked:** by CRC against each core's own DAT: FBNeo (libretro `master`) and MAME 2003-Plus (`metadata/mame2003-plus.xml`, which is cut off at the end and has to be parsed leniently). A set loads as-is only if every ROM in it, or in its parent or BIOS set, matches. The same game often needs a different set for each core. For example:
- FBNeo's Rad Mobile and Rad Rally sets fail MAME 2003-Plus's check, and the reverse is also true.
- Cruis'n USA/World, Hard Drivin', Race Drivin' and Off Road Challenge are only in MAME 2003-Plus. (Grid Start launches a native port of the two Drivin' games since 2026-12-25.)
- RoadBlasters needs `atarisy1.zip` for FBNeo but loads as-is in MAME 2003-Plus.
- FBNeo's Daytona USA needs the `model1io.zip` BIOS beside it.

**The cores have to be installed from a folder on the cabinet**, because it has no internet: push the `.so` files to `/storage/emulated/0/Download/retroarch-cores/`, then in RetroArch use *Load Core → Install or Restore a Core*.

**Daytona USA (FBNeo, Model 2), measured 2026-12-19:** it was launched from ADB with `am start -n com.retroarch.ra32/com.retroarch.browser.retroactivity.RetroActivityFuture --es ROM <zip> --es LIBRETRO /data/user/0/com.retroarch.ra32/cores/fbneo_libretro_android.so --es CONFIGFILE <cfg>`.
- It runs at about **30 fps, roughly half speed.** The emulation thread pegs one core at 91% (1.83 GHz), and three helper threads sit at about 28% each.
- **Why:** FBNeo's Model 2 driver (`src/burn/drv/sega/d_model2.cpp`) **interprets** every chip: the i960 main CPU, the MB86233/MB86235/SHARC geometry DSPs, and the 68000/Z80/SCSP sound. Its only speed-up is a helper thread (`thready.h`). FBNeo's dynarec framework (`src/cpu/drc`) has just a MIPS3 front end and only x64 and IR-interpreter back ends, so there's **no JIT on ARM**.
- **Verdict:** Model 2 isn't playable on this 32-bit Cortex-A53 with FBNeo, and frameskip can't help because the CPU emulation is the bottleneck. Keisho, built for this cabinet, runs Model 1 and 2 at full speed instead (see §0).

## 8. Questions from the teardown, and their answers

These were open before ADB access. All but one have since been answered on the cabinet (details in §4 and §0).

1. **Does `getevent -lp` list a joystick device for the wheel?** No. There are no analog axes anywhere. `umidokey2` gives only digital wheel left/right, and `robot` gives the buttons. The analog wheel and pedals exist only on `/dev/umidokey3`. *Answered.*
2. **What are the permissions on `/dev/umidokey3` and `/dev/uinput`?**
   - `/dev/umidokey3` and `/dev/umidokey` are `0777`. SELinux lets apps read them only from the `untrusted_app_25` domain, that is apps with targetSdk 25 or lower; the ADB shell is denied.
   - `/dev/uinput` and `/dev/uhid` are writable by the ADB shell but not by apps, so no app can create a virtual gamepad.
   - *Answered.*
3. **Is `com.fjtech.ComAssistant` installed, and can a third-party app bind its service?** **Yes (2026-12-22):** `.E3HWService` is exported with no permission. It's installed (`/product/priv-app/uartservice`), it starts itself at boot (`StartupReceiver`), and its `E3HWService` runs. A third-party app can bind `ISendCommand` and send the motor commands (2026-12-27, `tools/ForceFeedback`, §20). *Answered.* Never send it `A60FF5`, the MCU calibration write (§2).
4. **Is the micro-USB port ADB? Is ADB enabled by default?** Yes, the micro-USB port is ADB, but it's off by default. Turn it on with a USB keyboard: Win+N → Settings gear → Build number ×7 → Developer options → USB debugging. *Answered.*
5. **Is the SoC arm64-capable or 32-bit only?** The Cortex-A53 cores are ARMv8, but the kernel and userland are 32-bit only (`armeabi-v7a`, `armv7l`), with about 1 GB of RAM. *Answered* (§0).

## 9. Grid Start: a launcher of our own (`tools/GridStart`, 2026-12-20)

A launcher laid out and driven like the stock one (carousel along the bottom, a panel on the right where the leaderboard sits; wheel to choose, gas to select, brake to go back), with its own look. It lists systems first, then a system's games, each with its settings (if it has any) live beside it: the shifter picks a row, the wheel changes it, and on START RACE the wheel moves between games. [tools/GridStart/README.md](tools/GridStart/README.md) has the controls, the content folder and the JSON formats.

- **Package** `com.kaddington.gridstart`, targetSdk 25, so it can read `/dev/umidokey3` and `/dev/umidokey` itself (it doesn't need the Wheel Bridge). Not a HOME app yet.
- **Content** is built from an art folder (one subfolder per system) by `make_content.py` into `tools/GridStart/content/GridStart` (21 MB: 8 systems, 49 games). Each system has a `system.json`; each game has a sidecar `<game>.json` with its title, vars, launch overrides and options.
- **Launching:** templates in `launcher.json`. `keisho` sends `--es game <set> --es difficulty <option>` (Keisho's cabinet interface in `Keisho/android/arcade1up/Arcade1Up.md`); `retroarch` sends ROM/LIBRETRO/CONFIGFILE; the Ridge Racer system starts `com.arcade/.activity.legal.LegalActivity` directly. A game whose `requires` file is missing names it and doesn't launch.
- **Checked on an emulator only** (Pixel 9 AVD at 1280×960, density 213): every screen draws, choices and settings are remembered, the Keisho intent comes out as above, the missing-ROM check works. **Not installed on the cabinet:** Keisho is still being tested there.
- **Expected gaps on the cabinet:** Naomi, Dreamcast and PlayStation have no ROMs or cores yet (Flycast, PCSX ReARMed), so those games show "Missing". Power Drift's set is incomplete. Whether the Keisho `requires` check can see Keisho's own `Android/data` folder is untested, so Keisho games have no `requires`.


## 10. ROMs, cores and tuning (2026-12-20)

- **ROMs** sit on the SD card in `RetroArch/roms/{arcade,naomi,dreamcast,psx}`, plus `mame2003/` for sets that only MAME 2003-Plus accepts under a name FBNeo also uses.
- **BIOS:** PS1 `scph*.bin` and `PSXONPSP660.bin` in `/storage/emulated/0/RetroArch/system/`, Flycast's set (`dc_boot.bin`, `naomi.zip` and the rest) in `system/dc/`.
- **Cores added:** `flycast` and `pcsx_rearmed` (armeabi-v7a buildbot nightlies, in `downloads/cores-armeabi-v7a`), installed with Install or Restore a Core.
- **Video pacing (`retroarch.cfg`):** `video_vsync = true`, `video_threaded = true`, `video_refresh_rate = 63.650005` (the panel's only mode), `audio_max_timing_skew = 0.07`. With vsync off, PS1 Ridge Racer showed 45–48 fps with 47 ms gaps; with this, a steady 63.6 fps. Games run about 6% fast. The old config is in the scratchpad as `retroarch.cfg.before-vsync`; check Out Run's audio, which is why vsync was turned off before.
- **Flycast is CPU-bound:** Crazy Taxi (Naomi) runs 37–52 fps with the `Flycast-emu` thread at 100% of one core. `Flycast.opt` now has the DSP off, auto frame skip "some", no anisotropic filtering or mipmapping, per-strip alpha sorting. Underclocking the SH4 to 160 MHz didn't help and was reverted.
- **Crazy Taxi (Naomi) uses Flycast Lite since 2026-12-23** (`flycast_lite`): supreme-runout's older, patched Flycast, built for Android by `downloads/flycast-lite-android/build.sh` (in git with its patch, unlike the rest of `downloads/`; the built cores are not). It has no forced free play option. Its pedals must send only R2/L2, because A + B is its service shortcut. The Dreamcast games followed on 2026-12-24, see below.
- **Dreamcast games on Flycast Lite and the stock core (2026-12-24, 640x480).** Sound on time is the real speed; the fps is what reaches the 63.6 Hz panel, so a 30 fps game shows about 31. Both cores got the same presses, except where noted. **Since then Grid Start runs the Dreamcast games on Lite, except 18 Wheeler, which stays on the stock core (since 2026-12-28 `flycast_wheel`, the same version with wheel feedback).**

  | Game | Lite: sound, fps while driving | Stock: sound, fps while driving |
  |---|---|---|
  | Crazy Taxi | 99-100% (one 5 s at 94%), 63 | 77-89%, 29-61 |
  | Crazy Taxi 2 | 99-100%, 59-64 | 81-87%, 31-57 (demo only, never reached driving) |
  | Daytona USA | 99-100%, 57-64 | 77-84%, 26-57 |
  | Daytona USA 2001 | 99-100%, 58-64 | not run (same engine as Daytona USA) |
  | Rush 2049 | 99-100%, 63, short dips to 22-50 | 71-79%, 38-51 |
  | Star Wars Episode I Racer (30 fps game) | 99-100%, 30-31 | not run |
  | Sega GT (30 fps game) | 98-100%, 31, menus only | not run |
  | 18 Wheeler (30 fps game) | 72-100%, 18-35, **no on-screen text, map, timer or speedometer** | 72-84%, 21-27, picture complete |

  F355 Challenge and Hydro Thunder were added on 2026-12-26, on Lite: F355 62-63.6 fps while driving, Hydro Thunder (a 30 fps game) 31-32 in a race. Hydro Thunder's spray and reflections were dark blocks with the shared `per-strip` transparency sorting, so it has its own options, `config/FlycastLite/Hydro Thunder (USA) (Rev 1).opt`, a copy of `FlycastLite.opt` with `reicast_alpha_sorting = "per-triangle (normal)"`, at the same speed.

  18 Wheeler's missing text is in the unmodified Lite too, so it isn't from `cabinet-speed.patch`. Sega Rally 2 showed a black screen at 9 fps on Lite (stock not tried) and was deleted on 2026-12-24.
- **Dreamcast memory cards:** the stock core shares `system/dc/vmu_save_A1.bin` between games; Lite keeps one per game in `saves/FlycastLite/<game>.A1.bin` (`reicast_per_content_vmus`). Saves don't carry over between the cores by themselves; the Daytona USA and Crazy Taxi saves were copied to Lite's cards on 2026-12-24. The Daytonas ask "Create game data?" with No selected: the wheel moves it to Yes.
- **Dreamcast controls (2026-12-24):** gas R trigger, brake L trigger, lever down (shift up) A, lever up (shift down) B, LIVE X, VIEW Y. Apart from LIVE in F355 Challenge, no cabinet control sends the D-pad, only a keyboard's arrows. Star Wars Racer differs (gas A, brake X, LIVE Y, VIEW R trigger), and so do F355 Challenge (lever down A = shift up, lever up X = shift down, VIEW B = back and assist select, LIVE D-pad Down for its vertical menus) and Hydro Thunder (LIVE A = boost, as well as lever down). The layouts are in `make_content.py`; LIVE needs the `live` key of Wheel Bridge 0.2.
- **Flycast Lite at full speed (2026-12-23):** Crazy Taxi holds the panel's 63.6 fps with 100% of the audio on time, in the demo and while driving. The unmodified Lite drew about 40 fps in the same scenes and the stock core 37–52. What limited it was the render thread: each draw call costs 15–20 µs in the Mali driver, and there were 700–900 per frame. The changes are in `downloads/flycast-lite-android/cabinet-speed.patch` (applied by `build.sh`; the build before them is in `previous-build/`):
  - Polygons with the same drawing state are merged into one draw call, only where that can't change the picture. Polygons that are off screen or face away are left out.
  - Display lists are parsed on a thread of their own, and up to 3 frames can be queued, so a slow frame no longer means a dropped one (at the cost of up to a few frames of delay when the queue fills).
  - Only the vertices that get drawn are uploaded, in drawing order. Vertices 0–3 must stay the background's: `DrawModVols()` darkens the shadows with them.
  - Checked by drawing demo frames both ways: identical apart from at most 8 pixels per frame along seams. Build with `CABFLAGS="-DCABPROF -DCABCOMPARE"` to repeat that (log tag CABCMP), or with `CABFLAGS=-DCABPROF` for timings.
  - Five-minute run (demo and driving): no crash; RetroArch grew from 309 to 345 MB, mostly when a game started. One hitch of 120–140 ms remains, right after choosing the driver, when the city loads.
  - Tried without gain: sampler objects, a texture copy per wrap mode.
- **More Naomi games (2026-12-25), ROMs on the SD card.** Since 2026-12-26 Grid Start shows only Crazy Taxi in Naomi, at the owner's request: the others' JSON files got `"hidden": true`. **On 2026-12-28 18 Wheeler and both Initial D games were deleted from the cabinet, at the owner's request** (ROMs, discs, entries, artwork and saves), and work on them stopped; the table keeps what was found. `naomi2.zip` and `segadimm.zip` are still there. The Dreamcast 18 Wheeler stays. Tried with injected input; the real wheel, pedals and shifter are not tried yet.

  | Game | Set | Core | Result |
  |---|---|---|---|
  | 18 Wheeler | `18wheelr` | stock | picture complete, 22-23 fps driving; low/high, reverse and view checked. Lite leaves out the map and flat pictures, as on the Dreamcast |
  | Initial D Arcade Stage | `initdexp` (English) | stock (Naomi 2, which Lite doesn't have) | 63 fps in menus, 22-24 in a race; 430 MB in RAM, with 193 MB of swap in use |
  | Initial D Arcade Stage Ver. 2 | `initdv2e` (English; disc in `initdv2j/`) | stock | menus work; 22 fps in the pre-race scene, driving not measured |
  | F355 Challenge | `f355`, `f355twin` | none | **doesn't run**: Lite stops at "Looking for master" (it wants more linked Naomi boards), the stock core's Android build doesn't start it. Its entry is `hidden` |
  | Wave Runner GP | `wrungp` | Lite boots it | not in Grid Start: no artwork, and its controls (handlebar, roll, pitch) aren't mapped |

  The stock core forces free play, so these need no coin. They take about 45 s to reach the title.
- **Crazy Taxi remap** (`config/remaps/Flycast/crzytaxi.rmp`): the bridge's wheel-as-D-pad Up/Down was changing gear, so Up/Down are unmapped and shift up (R) = Up (Drive), shift down (L) = Down (Reverse).
- **PS1 neGcon for every game** (`config/remaps/PCSX-ReARMed/PCSX-ReARMed.rmp`, `input_libretro_device_p1 = 773`): wheel = twist, gas = I and brake = II (analog right stick Y; the bridge's digital A/B/R2/L2 are unmapped so they can't force full throttle or brake), shift up and VIEW (R) = A, shift down (L) = B, D-pad Up/Down unmapped. `PCSX-ReARMed.opt`: `pcsx_rearmed_negcon_response = "cubic"` (linear and quadratic were too twitchy); back to `"linear"`, the default with no curve, at the owner\'s request on 2026-12-24.

## 11. Grid Start installed on the cabinet (2026-12-20)

- Content in `/storage/emulated/0/GridStart` (moved from the SD card the same day; 9 systems, including the RetroArch menu tile and Race Drivin'); APK installed with `-g`, plus `appops` `GET_USAGE_STATS` and `SYSTEM_ALERT_WINDOW` for the return watcher. First launch shows Android's legacy permission review (Confirm).
- **Back from the stock Ridge Racer launcher, confirmed working:** brake pressed fresh on `com.arcade/.activity.RacerGameHomeActivity`, or START + LIVE held 1 s anywhere in `com.arcade` or `com.arcade1up.RidgeRacer_en`. Configured by the `return` block in `systems/Ridge Racer/system.json` (see the Grid Start README). The stock settings screens (`setting/SettingsActivity`, `dipsetting/DipSettingActivity`) are separate activities, found with `dexdump -d` on `APKs/from-cabinet/com.arcade-V1.0.23.apk`, so brake still backs out of them. The account dialogs (login, verify code, confirm, bind app) are drawn on the home activity, so brake on those also returns.
- Ridge Racer now launches with `clear_task`, so the stock launcher starts fresh instead of stacking home screens.
- REA's Android decompiler needs `REA_JADX_MCP_JAR` (jadx-headless-mcp 0.7.1); without it, `dexdump` from the SDK build-tools gives the bytecode.
- **Grid Start is HOME** (`cmd package set-home-activity com.kaddington.gridstart/.MainActivity`); the Home button brings it up. Restore the stock launcher with `cmd package set-home-activity com.arcade/.activity.legal.LegalActivity`. `com.arcade` has no boot receiver; `ComAssistant` (`StartupReceiver`) and the Wheel Bridge (`BootReceiver`) start at boot by themselves.

## 12. Out Run system performance (2026-12-20)

Measured on the cabinet in each game's attract demo, with vsync on at 63.65 Hz, threaded video, and run-ahead, rewind, shaders and frame delay off. A game at full speed shows a steady 63.6 fps. Method: SurfaceFlinger `--latency` on RetroArch's layer over 4 × 5 s, plus `top -H`; checked with RetroArch's own counter (`fps_show`).

| Game | Board | FBNeo | MAME 2003-Plus | Used |
|---|---|---|---|---|
| Out Run | Sega OutRun | 63.6, main thread ~72% | — | FBNeo |
| Turbo Out Run | Sega OutRun | 63.6, ~79% | — | FBNeo |
| Power Drift | Y Board | 46–55, 100% | 57–61, 96% | MAME 2003-Plus until 2026-12-22 |
| Power Drift (native port, `io.github.powerdrift`, powerdrift-recomp) | — | **60, full speed** | — | Grid Start launches the port (2026-12-22). Free play is the port's own: the game has none |
| OutRunners | System 32 | 40–41, 97% | 35–38 | FBNeo |
| OutRunners (native recompiled port, `io.github.cheviman.outrunners`) | — | **full speed** | — | Grid Start launches the port (2026-12-21) |
| Rad Rally | System 32 | 37–56, 97% | 31–53 (`roms/mame2003/radr.zip`) | FBNeo until 2026-12-22 |
| Rad Rally (native port, `io.github.radrally`, radrally-recomp) | — | **60, full speed** | — | Grid Start launches the port (2026-12-22). Its 2x resolution option also holds 60 in attract mode; 3x runs at about 42 (2026-12-26) |
| Hard Drivin', Race Drivin' (native port, `io.github.harddrivin`, harddrivin-decomp) | — | **60, full speed** (demo driving) | — | Grid Start launches the port (2026-12-25), with free play and difficulty as options. The board's thread is kept off core 0, which takes the display, GPU and USB interrupts |
| Rad Mobile | System 32 | 36–47, 97% | ~30 (`roms/mame2003/radm.zip`) | FBNeo |

Without frame skip, only the two OutRun-board games reach full speed. The other four are limited by one A53 core emulating the main CPUs (the System 32's NEC V60, the Y Board's three 68000s), with drawing about half the work. Tried without effect:
- FBNeo at 44.1 kHz, interpolation off, 16-bit colour;
- MAME 2003-Plus at 22 kHz;
- Power Drift with vsync off, which recovers the 6% from the 63.65 Hz panel: RetroArch's counter still showed ~56 fps while racing.

**Power Drift quick tests (2026-12-21, MAME 2003-Plus, attract demo, 6 × 2.5 s SurfaceFlinger samples):**

| Change | fps |
|---|---|
| Baseline | ~60, main thread 100% |
| Sound off (RetroArch audio off, 8 kHz, sound Z80 at 25%) | ~61 |
| Sub-CPUs X and Y at 75% | 58–60 |
| All three 68000s at 75% | 60–62 |
| **All three 68000s at 50%** | **63.6 steady** |

Sound costs little. At 50% (`mame2003-plus_pdrift_cpu_clock_scale`, `_2`, `_3`) the game was flickery and broken in a real race: the CPUs need more than half their clock, so the frame rate only rose because work was being dropped. The clocks are back at 100%. Underclocking isn't a way to full speed; what's left is a faster 68000 core (Cyclone) or drawing on a second core.

**FBNeo with Cyclone (2026-12-21):** the installed FBNeo core already includes Cyclone, the ARM-assembly 68000 core, behind the core option `fbneo-cyclone` (off by default). Power Drift on FBNeo, measured the same way: Cyclone off 48–59 fps, main thread ~97%. With Cyclone on, Power Drift never starts: a black screen with the main thread at 100%. The option is back to `disabled`.

**Threaded drawing in MAME 2003-Plus (2026-12-21):** Power Drift used a custom build (until the native port replaced it, 2026-12-22), `mame2003_plus_mt_libretro_android.so`. It isn't in this repo; without it, set Power Drift's `core` back to `mame2003_plus`.
- The change is in the Y Board driver (`src/drivers/segaybd.c`). The sprite layer and the rotation pass are each split into 8 bands, drawn by the main thread and three helpers. The 16B sprite pass stays on the main thread because it writes to sprite RAM as it draws.
- Attract demo: 63.6 fps, drawing 2.7–3.4 ms per frame, against 56–63 fps and 4.9–7.3 ms on one core.
- In a race: drawing 3.7–4.8 ms and 15.5–18.1 ms per frame. Full speed at 63.6 fps needs 15.7 ms, so the sound broke up.
- Keeping the helpers spinning between passes made it slower. Drawing the sprites early isn't possible, because the game writes sprite RAM until the end of every frame.
- `config/MAME 2003-Plus/pdrift.cfg` turns vsync off and sets the refresh rate to 60 for this game, so a frame has 16.7 ms. Vsync off alone still ran at 63.6 fps. Whether this clears up the sound in a race is not confirmed yet.
- Installing a custom core: Android won't let RetroArch load one from shared storage or `/data/local/tmp`. Put it in RetroArch's `downloads` folder and use Load Core > Install or Restore a Core.

FBNeo `fbneo-frameskip-type = "Auto"` brings all four to 60–63.6 by not drawing some frames, but frame skip isn't wanted. All test option files were removed.

The MAME 2003-Plus runs of Rad Mobile and Rad Rally used that core's own sets, which FBNeo can't use, so they were kept apart in `RetroArch/roms/mame2003/`.

## 13. Per-game control layouts (2026-12-20)

**RetroArch 1.22.2 doesn't remap Network RetroPad buttons.** `input_driver.c` (`input_state_device`, tag `v1.22.2`) returns a remote button straight to the core ("Don't process binds if input is coming from Remote RetroPad"), and remote analog sticks override local ones. So the `.rmp` button remaps from §10 never applied to the cabinet:
- the PS1 remap's button changes did nothing; only its device type (neGcon, `773`) took effect;
- the Crazy Taxi remap did nothing.

**Fix:** the Wheel Bridge takes a per-game layout (`BridgeService.Layout`). It's sent as a `com.kaddington.wheelbridge.LAYOUT` intent with extra `layout` (JSON), and an intent without the extra resets it. Grid Start sends a launch spec's `controls` block before starting the game and resets the bridge when it comes back to the front. The format is in the Grid Start README. LIVE + START toggles a "menu open" flag that switches back to the default layout, so the wheel still drives RetroArch's menu.

- **Power Drift on MAME 2003-Plus (confirmed on the cabinet: gas, brake, steering and shifter all work):** gas and brake didn't work before this. The core's default "RetroPad" layout binds Pedal 1 to button 6 (= R) and Pedal 2 to button 5 (= L), on/off only. It assigns no analog axis by default. The Gear Shift is `IPT_BUTTON1 | IPF_TOGGLE` (= B). Its layout: gas R, brake L, shifter and VIEW B.
- **PS1:** gas and brake send no digital buttons, so I/II follow the right stick. Otherwise the bridge's A/R2 and B/L2 would have forced full throttle and made the brake accelerate (neGcon I also reads B). The wheel isn't a D-pad. Since 2026-12-24: shift down (lever up) = L, shift up (lever down) = R, VIEW = B (RetroPad X), LIVE = A. Before that, the shifter was A/B and VIEW was A.
- **PS1 steering responses (Wheel Bridge 0.4, built 2026-12-24; on the cabinet since 2026-12-28 as part of 0.5, NOT yet tried there):** with `wheel_modes` in the layout, LIVE + VIEW steps through Linear, Gentle (power 1.5), Quadratic, Cubic, and Linear and Gentle with a 60 ms low-pass filter, and shows the name in a toast. Half the wheel gives 50, 35, 25 and 13%. It's done in the bridge because the core only takes its own `negcon_response` from its options menu or file; that option must stay "linear" or the two curves multiply. If one button goes down before the other, the game sees that one briefly. `adb shell am start-foreground-service -n com.kaddington.wheelbridge/.BridgeService -a com.kaddington.wheelbridge.NEXT_WHEEL_MODE` does the same as the buttons.
- **Crazy Taxi:** shift up = Up (Drive), shift down = Down (Reverse), no wheel D-pad.
- **Pole Position I and II (FBNeo), installed 2026-12-24, starts fine, steering not yet judged in a race:** the steering was far too sensitive. Their layout now has `wheel_scale` 0.5, `wheel_curve` 1.5 and `wheel_min` 0.19 (Wheel Bridge 0.3), which halves the turn rate at full lock (calculated: 3.96 to 1.95 counts per frame) and softens it in between. FBNeo's Analog Speed option doesn't work for this: the gas pedal is scaled too, so 50% gives about half throttle. If it needs tuning, change `wheel_scale` first.
- **RoadBlasters controls, 2026-12-24:** VIEW A (gun), shifter Y (special weapon, not tried with the real shifter), LIVE coin, no brake in the game. The default layout fired with the gas pedal and drove with VIEW. Gas is analog, through the right stick (`pedal_stick`): half a pedal held 071 on the cabinet and full gas passed 099, with injected input.
- **RoadBlasters steering, 2026-12-24:** the stock core treats the wheel as left/right buttons on a spinning dial, so the car stayed turned after the wheel was centred. `downloads/mame2003-plus-android/` has a patch and build script for a core that makes RoadBlasters' wheel an `IPT_PADDLE` (wheel position = steering position) and adds the right stick to the default Pedal 1. With injected input the car straightened on centring from both sides; not yet judged with the real wheel. It's installed next to the stock core as `mame2003_plus_dial`; to go back, set RoadBlasters' `core` to `mame2003_plus` and its gas to `["R"]`. The replaced files are in `cabinet-backup-2026-12-24/` there.
- **neGcon Test, 2026-12-24:** `tools/NegconTest`, a PS1 program at `RetroArch/roms/psx/NegconTest.exe`, started from Settings with the PS1 layout. Checked on the cabinet with injected input: full lock reads -100/+100, half the stick 13% (the core's cubic curve, on at the time; linear gives 50%), half pedals 50%, full 100%; every button lights its own; START + LIVE's quit combo returns to Grid Start. Tried with the real wheel (twist reached 100% both ways); not on a real PlayStation.
- **Full lock reads at 90°, but the wheel turns further (2026-12-24, a limit of the sensor):** recalibrating didn't change it. The stock calibration screen logs the controller's replies (tag `SerialHelperTAG`), so its run is on record: raw 12-bit wheel sensor 0 at the left stop, 4092 at the right, 2120 at centre, and `A7 0E F5 FF…` (saved). The sensor's whole range is used up by 90°, and the calibration was already at its widest (8 / 248). No software can report the rest; it would take a different sensor or gearing. The launcher crashed as the calibration screen closed, after the save.
- **Wheel and Pedal Test, 2026-12-24:** shows degrees and percent with `/dev/umidokey3`'s own bytes underneath (RAW), and no dead zone. Full lock is now labelled 90°, as measured by eye; the old 120° was an assumption.
- **umidokey2 in our own apps (2026-12-26):** Grid Start drops every key event from it, whether or not the raw devices can be read, and so do the Wheel Bridge's status screen (in the source, not yet on the cabinet) and Wheel and Pedal Test. Android can report one of its keys as held at rest.
- **umidokey2 in RetroArch (2026-12-24):** RetroArch sees it as a gamepad with nothing bound. A virtual pad with the same name, pressing its button and left arrow, did nothing in RoadBlasters (MAME 2003-Plus) or Pole Position (FBNeo). The adb shell isn't allowed to write to the real `/dev/input/event3`.
- **Free play, attract sound and USA settings (2026-12-24), for the five games still on FBNeo and MAME:**
  - Pole Position I and II: core options `fbneo-dipswitch-<set>-Coin_A` "Free Play", `-Demo_Sounds` "On", `-Speed_Unit` "mph" in `config/FinalBurn Neo/FinalBurn Neo.opt`. The Pole Position II ROM is the Japanese set, so its text stays Japanese; the USA one is `polepos2a`, whose ROMs aren't on the cabinet.
  - RoadBlasters, Hard Drivin', Race Drivin': set in the games' own service menus and saved in `nvram/*.nv`. Free Play is the last choice under **Bonus Adder** on the Coin Options page, not under Coin Mode. RoadBlasters has Music In Attract Mode (on). The Drivin' games have no attract sound setting; both were already on miles per hour.
  - (Hard Drivin' and Race Drivin' are a native port since 2026-12-25: free play and difficulty are options in Grid Start, and the MAME `.nv` files are no longer used.)
  - Race Drivin' asked for control calibration on every start because it had never been saved. It's now calibrated (wheel 256-3840, brake 4080). Its manual shifter isn't properly calibrated.
  - Service mode is F2 on a keyboard and is remembered, so turn it off before quitting. The `.nv` files are only written on a normal quit, not when RetroArch is force-stopped. Copies are in `downloads/mame2003-plus-android/cabinet-settings-2026-12-24/`.
- The Flycast remap was removed; the PCSX-ReARMed remap now only sets the device type.

## 14. LIVE + START exit, quieter startup, OutRun 2006 (2026-12-20)

- **LIVE + START quits RetroArch for games Grid Start launched.** Grid Start sets `quit_on_exit` on the `com.kaddington.wheelbridge.LAYOUT` intent when it starts a RetroArch launch spec with a `ROM` extra; it's false for the RetroArch tile and when Grid Start comes back to the front. With it set, the bridge sends L3 + R while LIVE + START are held, instead of Start + Select, and RetroArch's quit combo (`input_quit_gamepad_combo = "5"`, L3 + R) exits. `quit_press_twice = "false"` so one press is enough. Without it, LIVE + START is still the menu combo.
- **RetroArch's UDP command port doesn't answer here.** `network_cmd_enable = "true"` and port 55355 are set, but `GET_STATUS` and `VERSION` sent from the cabinet's shell get no reply, so the bridge's RetroArch status (`raState`) stays unknown. A first try that sent `QUIT`/`CLOSE_CONTENT` there did nothing. The gamepad combos work because RetroArch checks them on Network RetroPad input.
- RetroArch notifications off: `notification_show_autoconfig`, `notification_show_autoconfig_fails`, `notification_show_remap_load`, `notification_show_config_override_load` (the "umidokey2 configured" and remap/override popups). `menu_show_load_content_animation = "false"` hides the game-and-core banner shown when a game starts.
- MAME 2003-Plus: `mame2003-plus_skip_disclaimer` and `mame2003-plus_skip_warnings` enabled, so the disclaimer and the "this game doesn't work properly" screens are skipped (`config/MAME 2003-Plus/MAME 2003-Plus.opt`).
- **OutRun 2006: Coast 2 Coast** (the `org.outrun.android` port, `.OutRunActivity`) is its own system after Out Run, with one game (since 2026-12-27, so its Wheel feedback setting shows; it started directly before). Grid Start's ReturnWatcher brings Grid Start back when START + LIVE are held for a second while it's in front.
- **Returning from Ridge Racer closes both apps.** The Ridge Racer return block has `"close": true`: after bringing Grid Start back, ReturnWatcher calls `ActivityManager.killBackgroundProcesses` for `com.arcade` and `com.arcade1up.RidgeRacer_en` (at 1.2 s and again 2.5 s later). Grid Start can't force-stop apps, but this works on background processes even though `com.arcade` runs as uid 1000 (checked with `am kill com.arcade`, which makes the same call).

## 15. The Ridge Racer games started directly (2026-12-20)

The Ridge Racer system in Grid Start lists the five games, in this order: Ridge Racer, Ridge Racer 2, Rave Racer, Ace Driver, Ace Driver: Victory Lap. The stock launcher is in the Settings system at the end of the list, with RetroArch's menu, Wheel Test (`tools/WheelCalibration`, which replaced `tools/WheelTest` on the cabinet) and Factory Calibration. Each game starts the way the stock launcher starts it (`com.arcade`, `c.a.i.g.b.f.e.b`):

- `com.arcade1up.RidgeRacer_en/com.unity3d.player.UnityPlayerActivity`, action `VIEW`, `FLAG_ACTIVITY_NEW_TASK`.
- `--es game` `RidgeRacer`, `RidgeRacer2`, `AceDriver`, `AceDriverVictoryLap` or `RaveRacer`. These are game ids 111–115 in that order (`c.a.i.g.b.f.e.t`).
- `--ei speed`: speed units, 0 = km/h, 1 = mph (the settings screen shows "km/h"/"mph").
- The operator settings, as int extras, by game id. Names and ranges were read from the stock settings screen on the cabinet (stepping each value, then putting it back without saving) and from its label code (`c.a.i.c.c.g`, `.h`, and the `DIFFICULTY` rows):

  | Game (id) | difficulty: Easy / Medium / Hard / Expert | car type | rumble |
  |---|---|---|---|
  | Ridge Racer (111) | 1 / 4 / 5 / 7 | — | — |
  | Ridge Racer 2 (112) | 1 / 4 / 5 / 7 | 1–8 | — |
  | Rave Racer (115) | 1 / 3 / 5 / 7 | 1–8 | 1 on, 0 off |
  | Ace Driver (113), Victory Lap (114) | 0 / 1 / 2 / 3 | 1–4 | 1 on, 0 off |

  Car type has no names in the stock screen; it shows the number. **The games count cars from 0**, so the stock screen's 1 is the second car, and 8 gives the same car as 0. Checked on 2026-12-22 by launching every value 0–8 in each game and looking at the car (in Rave Racer, at the color of the player's dot on the course map, as the car itself is never shown):

  | Value | 0 (and 8) | 1 | 2 | 3 | 4 | 5 | 6 | 7 |
  |---|---|---|---|---|---|---|---|---|
  | Ridge Racer 2 | Blue 1 | Yellow 1 | Red 1 | Green 1 | Blue 2 | Yellow 2 | Red 2 | Green 2 |
  | Rave Racer | 1 Blue | 2 Yellow | 3 Red | 4 Green | 5 Blue | 6 Yellow | 7 Red | 8 Green |
  | Ace Driver, Victory Lap | Red 1 | Red 2 | Blue 1 | Blue 2 | Yellow 1 | Yellow 2 | Green 1 | Green 2 |

  The names are the user's; Ridge Racer 2's cars wear the numbers 1–8 in this order. The Ace Drivers accept all eight, though the stock screen only offers 1–4 for them. Grid Start sends 0–7. The stock launcher also sends `user_id` and `user_token` (its online account, for leaderboards); Grid Start doesn't. Grid Start's defaults match what the cabinet's stock settings were set to on 2026-12-20: mph, Easy, car 1, feedback on, except that car type now starts at 0, the first car.
- Returning: START + LIVE held for a second brings Grid Start back, and the game app is closed. "Arcade1Up Launcher" opens the stock launcher as before (brake on its home screen, or START + LIVE).
- **Stock launcher carousel showing only Ridge Racer:** once, after a long uptime with many restarts, its game carousel held only Ridge Racer, so the wheel had nothing to move to. A reboot brought the other games back. Closing it on return wasn't the cause (checked with `am kill`).

## 16. The controls splash (2026-12-25)

- The Ridge Racer game app's "GAME CONTROLS" screens are five whole 1280×960 textures in `assets/bin/Data/data.unity3d`: `Ride-Racer_`, `Ride-Racer-2_`, `Rave-Racer_`, `Ace-Driver_` and `Victory-Lap-_Game-Controls_v2` (sic). The logo and labels are part of the picture.
- The same scene without anything on it is `icon_racer_game_background.png` in `com.arcade`, in brighter colours.
- Grid Start uses them for a splash of its own before the other games (`tools/GridStart/make_splash.py`, README "The controls splash"). **Installed on the cabinet 2026-12-25**: opening it, brake, and starting Race Drivin' from it work there with injected keys; not yet tried with the real pedals. The labels were added to the cabinet's own JSON files, which hold games the Mac's content folder lacks; the files before that are in `tools/GridStart/content/cabinet-json-before-splash-2026-12-25/`.
- The labels come from each port's README or source and the `controls` layouts, not from trying each control in each game. Three ports read the lever the other way round from the rest: Power Drift and Rad Rally (up = high gear) and OutRunners (up = shift up). OutRun 2006 sends R1 for up and L1 for down, taken here as shift up and down.

## 17. Final Lap, Super Monaco GP and Chase H.Q. (2026-12-25)

Tested on the cabinet with injected input and screenshots, not yet with the real wheel. Full speed is the panel's 63.6 fps.

| Game | FBNeo | MAME 2003-Plus | Grid Start uses |
|---|---|---|---|
| Final Lap | about 37 fps | 63.6, racing | `mame2003_plus_wheel` |
| Final Lap 2 | about 37 fps | 63.6, racing | `mame2003_plus_wheel` |
| Final Lap 3 | 35-43 fps | 63.6, racing (as `finalp3a`) | `mame2003_plus_wheel` |
| Final Lap R | no driver in the stock core; 63.6 on our build, racing | no driver | `fbneo_namcofl` |
| Super Monaco GP | **63.6** with the decrypted set and Cyclone; 50-55 otherwise | 54-56 in a race | `fbneo_sega16` (our build, since 2026-12-28), set `smgpd` |
| Chase H.Q. | mostly 63.6, dips to 61, one CPU core full | 63.6, about 60% of a core | `mame2003_plus_wheel` |

- **ROM sets:** the supplied Final Lap 1, 2 and 3 zips each lacked one or two shared chips (`sys2c65c.bin` a5b2a4ff, `lh5762.6n` 90db1bf6), all present in the other zips, so the cabinet has completed copies. MAME 2003-Plus's own `finalap3` is the Japanese set; the supplied World one runs there under the name `finalp3a` (three graphics checksums differ from its list, and it looks right).
- **Super Monaco GP needs a decrypted set plus FBNeo's Cyclone CPU core.** Grid Start runs `smgpd` (World, Rev B), and `config/FinalBurn Neo/smgpd.opt`, a copy of `FinalBurn Neo.opt` with `fbneo-cyclone = "enabled"`, turns Cyclone on for that game only. It held 63.6 fps for a whole qualifying lap and in the demo's race with other cars, at 86-89% of a core. Without Cyclone the same set does 54. Cyclone gives a black screen on the encrypted `smgp`.
  - All 13 added versions run. Decrypted, with Cyclone, 63.6 fps: `smgpd`, `smgp5d`, `smgp6d`, `smgpjd`, `smgpu1d`, `smgpu2d`. Encrypted, 49-55 fps: `smgp5`, `smgp6`, `smgpj`, `smgpja`, `smgpu`, `smgpu1`, `smgpu2`. The US ones show km/h too.
  - MAME 2003-Plus has only `smgp`, and wants the two decrypted chips from `smgpd.zip` inside `smgp.zip`; the cabinet's `smgp.zip` has them added. FBNeo's `smgpd` also needs `smgp.zip` beside it. The other versions aren't on the cabinet.
- **Final Lap R (added 2026-12-26)** runs on Namco System FL, which neither stock core emulates, so it has its own small FBNeo core, `fbneo_namcofl`: `downloads/fbneo-namcofl-android/` has the patch (a new driver, `d_namcofl.cpp`, on FBNeo's existing chips) and build script. The stock `fbneo` core is untouched.
  - ROMs: `finalapr.zip` (World, Rev B) with `namcoc75.zip` beside it. The other three sets, `finalapr1`, `finalaprj` and `finalaprj1`, also race on the Mac build; they aren't on the cabinet.
  - Speed: without a screen it ran at 44 fps at first and 88-100 now, slowest race frame 11.9 ms of the panel's 15.7. In RetroArch the game's clock ran 7.80 s in 7.32 s, which is the full 63.6, with the emulation thread at 72% of a core. The gain came from working out the C75's timers only when one is due, a tighter i960 loop, and skipping both chips' waiting loops (about 65% of what they ran). Pictures and sound were byte-identical to the slow build in a race and the demo.
  - Differences from stock FBNeo: no analog dead zone (stock ignores the first fifth of the wheel and pedals), both pedals on the right stick, START is a coin plus the gas, and the sound is 4x louder, since the game mixes far below the others.
  - The gear is one low/high toggle on RetroPad R (B on the other Final Laps).
  - Free play is on: test menu setting, saved in `saves/FinalBurn Neo/fbneo/finalapr.fs` (copy: `finalapr-freeplay.fs`).
  - Tested on the cabinet with injected input: steering both ways, gas, brake, gear, START + LIVE. Not yet with the real wheel, and the sound hasn't been heard, only measured.
- **`mame2003_plus_wheel`** (`downloads/mame2003-plus-android/wheel-games.patch`, applied after `dial-steering.patch`): the stock core steers the Final Laps as a dial, so Final Lap was all-or-nothing and Final Lap 3 never re-centred. The wheel is now a paddle. Final Lap's centre is 0x7f; Final Lap 2 and 3 read it as signed, with 0 straight ahead, and spin on the grid if given 0x7f. Both pedals are analog on the right stick.
- **Chase H.Q.:** the patch makes the gear button change gear on each press, starting in low. Holding it was the only way before. Standing starts: 195 km/h in low against 37 in high after the same time. Turbo and brake work.
- `finalap2.nv` and `finalp3a.nv`, the factory settings from the ROM zips, were added to MAME 2003-Plus's `nvram` folder.
- **Free play:** START alone starts all five; no coin is needed.
  - Super Monaco GP has a real free play setting: `fbneo-dipswitch-smgpd-Coin_A` and `Coin_B`, both "Free Play (if coin ... too) or 1C/1C", in `smgpd.opt`. It shows FREE PLAY.
  - The Final Laps and Chase H.Q. have none, so `mame2003_plus_wheel` inserts a coin itself when START is pressed, then presses START half a second later. Their screens still say "insert coin". The Final Laps then wait for the gas pedal.
- **Demo sound**, measured by running the cores without a screen, since the cabinet's volume was down:
  - Chase H.Q.: always on.
  - Final Lap 3: ATTRACT SOUND in the test menu, now on, saved in `finalp3a.nv` (byte 7). The music plays during the race demo, about 45 to 55 seconds in.
  - Super Monaco GP: ADVERTIZE SOUND in the test menu, now on, saved in `saves/FinalBurn Neo/fbneo/smgpd.fs`. Hold START to open the menu; START moves, holding it selects, the lever changes.
  - Final Lap and Final Lap 2: no such setting in their menus, and silent for the 45 seconds measured.
- Grid Start has new Namco and Taito systems, after Atari. Super Monaco GP is last under Out Run.

### WEC Le Mans 24, Hot Chase, Continental Circus and Top Speed (2026-12-27)

All four run on `mame2003_plus_wheel`, started from Grid Start: the first two in a new Konami system, the others in Taito. Tested on the cabinet with injected input and screenshots, not yet with the real wheel, and the sound was measured, not heard.

| Game | Set | In RetroArch, racing | Emulation thread | Controls |
|---|---|---|---|---|
| WEC Le Mans 24 | `wecleman` | 63.6 fps | about half a core | analog gas, on/off brake |
| Hot Chase | `hotchase` | 63.6 fps | about half a core | analog gas, on/off brake |
| Continental Circus | `contcirc` | 63.6 fps | about 70% | analog gas and brake |
| Top Speed | `topspeed` | 63.6 fps | 69-82% | analog gas and brake, VIEW is the nitro |

- The first three were measured in RetroArch before the core was tuned (below), so they have more room now. One Top Speed run of several had seven frames shown late, averaging 63.46; the repeats had none. Only the start of each game was raced, not the later stages.
- **ROM sets:** the supplied `wecleman.zip` (program chips `602g08`/`602g11`, its self test says 2.01) and `contcirc.zip` (`b33-xx.ic26`, e7c1d1fa) are other revisions than the core's, which refuses them. The patch lists the supplied chips instead, so the older `wecleman` and `contcirc` sets no longer load.
- **Pedals:** Continental Circus and Top Speed read each pedal as three bits of Gray code, eight steps, which the stock core left as separate buttons. WEC Le Mans is at full throttle from half the pedal's range and Hot Chase ignores the first quarter, so both are scaled to use the whole pedal.
- **Settings:** WEC Le Mans and Hot Chase are on free play and mph, set as the driver's defaults. Continental Circus and Top Speed have neither setting, so START also inserts the coin; they show km/h. After START, Continental Circus waits for the gas.
- **Gear:** the core saved a toggled gear on quitting, so a game left in high started the next race in high. All the games on this core now start in their default gear. Service Mode is still remembered.
- **Tuned build:** `-O3 -mcpu=cortex-a53` made Top Speed about 20% faster (without a screen, 99th percentile frame 13.1 to 10.4 ms, of the panel's 15.7). Sampled frames of seven games on this core were identical before and after.
- Hot Chase's power-on test takes about 18 seconds; START does nothing until it's over.
- The core before this is in `downloads/mame2003-plus-android/cabinet-backup-2026-12-27/`.
- **WEC Le Mans 24 wheel feedback (2026-12-28):** the core sends the game's knocks and crashes to the Wheel Bridge 0.5, which drives the wheel's motor; Grid Start has Off, Weak, Normal and Strong (`tools/ForceFeedback/README.md`, "RetroArch games"). On the cabinet, with injected input: brushing the verge gave level 2 and a crash level 4 falling to 0 on Normal, still 63.6 fps, and the motor went off when the game was killed in a crash. Not yet judged by hand. The core, bridge (0.3) and entry before this are in `downloads/mame2003-plus-android/cabinet-backup-2026-12-28/`.
- **Hot Chase wheel feedback (2026-12-28):** same route and settings. The game has its own switch for "Steering and Seat Vibration" (DSW 2-5), off in this core; it stays off, because it also makes the game send extra commands, and the core reads the state the game goes by instead: `$61078` = 4 in a crash, bits 0-1 of `$6107f` for a side of the car off the road, `$120000` = 5 in a player's race. On the cabinet, with injected input: off the road gave level 2 and a crash level 4 falling to 0 on Normal, level 1 off the road on Weak, nothing on Off, still 63.6 fps. Not yet judged by hand, and Weak wasn't seen in a crash. The core and entry before this are in `before-hot-chase` in the same backup folder.
- **Chase H.Q. and Top Speed wheel feedback (2026-12-28):** same route and settings, both through `wheel_motor_taito`, as they share an engine. Neither has a vibration output; their Deluxe cabinets send codes to a motor board (`$e00021` and `$900021`: `a` crash, `5` knock, `7` off the road), and Chase H.Q. sends none in its upright setting, so the core reads the flags behind the codes. On the cabinet, with injected input: off the road gave level 2, a knock level 3 and a crash in Top Speed level 4 falling away on Normal, nothing on Off, still 63.6 fps, and the motor went off when the game was closed. Neither demo shakes the wheel (5.5 minutes of each on the Mac). Not yet judged by hand, and ramming the criminal's car wasn't reached: it sets the same flags as other traffic. The core, entries and Top Speed's old logo are in `before-chase-hq-top-speed` in the same backup folder.
- **Continental Circus wheel feedback (2026-12-28):** same route and settings, through `wheel_motor_contcirc`. It's older than Chase H.Q. and has flags of its own, in the second 68000's memory: `$83572` bit 1 a hit, bit 0 on the grass, `$83574` bit 0 blowing up, `$845b4` the speed, and `$84564` bit 5 only while a player races (the demo has bit 4). The first hit makes the car smoke, another before a pit stop blows it up. On the cabinet, with injected input: grass gave level 2 on Normal, 3 on Strong; hits gave level 4 on Strong; nothing on Off; still 63.6 fps, and the motor went off when the game was closed. The demo never shakes the wheel (5.5 minutes on the Mac). Not yet judged by hand. The core and entry before this are in `before-continental-circus` in the same backup folder.
- **Super Monaco GP wheel feedback (2026-12-28):** same route and settings, but on its own small FBNeo core, `fbneo_sega16` (`downloads/fbneo-sega16-android/`: patch and build script). The stock `fbneo` core is untouched. The new one is also called FinalBurn Neo inside, so it uses the same `smgpd.opt` and `smgpd.fs`.
  - The game drives a steering wheel motor of its own through `$140003` (first I/O chip, port B), which FBNeo ignores. In a race it sends, in turns, `$40`-`$7f` (how stiff the wheel is) and `$80`-`$bf`: bits 4-5 are the wheel's weight in a bend, and the low four what shakes it. 1-4 a wheel on the kerb or grass, 5 and 6 a wall, 7 a gear change or rough ground, 8 and 9 another car, `$a` a spin or crash. The demo sends none of either.
  - On the cabinet, with injected input: jolts at level 2 to 3 on Normal, 3 to 4 on Strong, 1 to 2 on Weak, nothing on Off; the motor went off when the game was closed. 63.6 fps in the qualifying lap and in the demo's race, the emulation thread at 83% of a core. On the Mac, races with other cars gave every kind, and 5.5 minutes of the demo gave none. Not yet judged by hand.
  - Backup of the entry, options and save: `cabinet-before-2026-12-28` in the core's folder.
- **Final Lap 1, 2, 3 and R wheel feedback (2026-12-28):** same route and settings, on the cores they already had (`mame2003_plus_wheel` and `fbneo_namcofl`). It is the games' own signal and nothing else.
  - Every frame they give their I/O chip a byte for the deluxe machine's moving seat (MOTION in the test menus of 1, 2 and 3), which the chip sends out on its serial line: shared RAM byte `$34` (`$460068` to the 68000) in 1, 2 and 3, and `$7000` (`$3028b000` to the i960) in Final Lap R. Bit 6 is set while the car spins or has a wheel off the road; bits 0-5 tilt the seat with the car's acceleration; bit 7 is on in a race. That bit 6 shakes the seat is read from what sets it: the seat's own board isn't dumped.
  - So the wheel has one steady strength, on or off. Bumping a car without spinning gives nothing, and the bit stays on when the car has stopped off the road.
  - On the cabinet, with injected input, in all four: level 2 on Normal, 3 on Strong, 1 on Weak, nothing on Off, off when the game was closed, 63.6 fps. On the Mac, 5.5 minutes of each demo gave none. Not yet judged by hand.
  - Backup of the cores, entries and saves: `before-final-lap` in `cabinet-backup-2026-12-28`, in the MAME core's folder.
- **RoadBlasters has no wheel feedback signal (checked 2026-12-28):** nothing was added, and its core and entry are unchanged.
  - Every output the emulator's board map lists, and writes to most of the unmapped addresses, were logged on the Mac for 150 seconds each of the demo and three driven games. All of it is accounted for: graphics banks and sound reset (`$860000`), sound commands (`$FE0000`), the speech chip and its pitch (6522 port B, bit 4), two LEDs and two coin counters (`$1824`-`$1827`).
  - The words found in the program ROMs name tests for sound, switches, steering and the screen, none for a motor. A collector's pinout of the board shows a coin counter as the only output besides picture and sound.
  - Not read: Atari's cockpit manual and schematics, which weren't available as text.
- **Pole Position I and II have no wheel feedback signal (checked 2026-12-28):** nothing was added, and their core and entries are unchanged.
  - Logged on the Mac for 150 seconds each of the demo and four kinds of driving, with crashes and grass: the control latch (`$A000`-`$A007`), the engine sound writes, writes the main CPU's map doesn't cover, and the output pins of the I/O and noise chips, which run their real programs in FBNeo. All of it is accounted for: picture, sound, CPU and pedal control, wheel and switch reading, the coin counter and the start light (51XX port P, bits 3 and 1).
  - Crashes and skids reach only the noise chip (54XX), as sound. The test menu words found in the ROMs are for sound, steering, pedals and shifter, none for a motor.
  - Not read: the cockpit manuals and schematics, which weren't available.
- **PlayStation wheel feedback (2026-12-28):** ten games (11 discs) pass on their own controller vibration: Colin McRae Rally 1 and 2.0, Gran Turismo 1 and 2, R4, Rally Cross 2, TOCA 1 and 2, V-Rally 2 and WipEout 3. Same route and settings, on their own core, `pcsx_rearmed_wheel` (`downloads/pcsx-rearmed-android/`: patch and build script). It is the same version as the stock `pcsx_rearmed` (r26 `e18c574`), which stays installed for the other games. Both are called PCSX-ReARMed inside, so they share options, the neGcon remap and saves.
  - **The wheel is still a neGcon**, and a real one has no motors, so the disc decides how the core gets the signal (`wheel_ps1.c`): Colin McRae 1 and 2.0, Gran Turismo, Rally Cross 2, both TOCAs and WipEout 3 send it once the neGcon also takes the DualShock's commands. That can't be on for all: R4 and V-Rally 2 then stop reading the controls.
  - Gran Turismo 2 works the strength out but doesn't send it to a neGcon, so it's read from memory (`$a9272` small motor, `$a9274` large, both discs). R4 and V-Rally 2 check the controller's type first; that check is changed in the game's code in memory (`$4bc28`, `$4bd00`, `$4bdb8`; `$4fa5c`) and the strength read from `$f3c01`-`$f3c02` and `$d67c0`-`$d67c1`. These are for the US discs only.
  - The large motor's strength goes to the wheel as it is. The small motor is only on or off, and counts as 110 of 255.
  - On the cabinet, with injected input from save states, in all 11: the motor ran in the race and 63.6 fps. In R4, level 2 showed on Normal and 3 on Strong; the levels on Weak and Off were not logged. On the Mac, R4, V-Rally 2, Gran Turismo 2 and Colin McRae 2.0 stopped shaking when paused, and the games left on the stock core drew the same pictures on both cores. Not yet judged by hand.
  - **Destruction Derby Raw** has a signal too (its own Vibration option, off at first), but its menu ignored the neGcon on the Mac and START and gas on the cabinet. It needs a DualShock setup of its own, so nothing was changed.
  - The other ten games never set up a controller's motors: Destruction Derby 1 and 2, Motor Toon Grand Prix, Rage Racer, Rally Cross, Ridge Racer, Ridge Racer Revolution, V-Rally, WipEout and WipEout XL. Destruction Derby 2 was only seen in its menus, and the two Ridge Racers only up to the start.
  - **Crash in Colin McRae Rally 2.0, not from this change:** a few seconds after loading a race save state, the emulator sometimes stopped (SIGSEGV in its translated code): 2 of 16 starts on this core and 1 of 15 on the stock one, which hit the same address as one of those two. Not seen in the other games, which had one or two runs each. Not known whether it happens without a save state.
  - Backup of the entries, options, remap and saves: `cabinet-before-2026-12-28` in the core's folder. To go back, restore the entries; the stock core is untouched.
- **Dreamcast wheel feedback (2026-12-28):** all ten games pass on what they send the controller's vibration pack. Same route and settings. Nine are on `flycast_lite`, which now has `wheel-feedback.patch` after the speed one. 18 Wheeler is on a new core, `flycast_wheel` (`downloads/flycast-wheel-android/`: patch and build script), the same version as the stock `flycast` (v2.7-124, `ec8e714`), which stays installed. Both are called Flycast inside, so they share options and the memory card.
  - **The pack has to be plugged in:** `reicast_enable_purupuru = "enabled"` in both files in `config/FlycastLite/`. It takes the place of the second, empty memory card; saves stay on the first. The stock core's options had it already.
  - **Five games have a Vibration option that starts off**, and send nothing until it's on. The core turns it on in the game's memory, once two words of the game's code match, so the memory cards aren't changed: Daytona USA `$28dac1`, Daytona USA 2001 (Japan) `$28b7f1`, Sega GT `$2a3bc0` (0 off, 1 Engine, 2 Shock; 0 becomes Shock), Star Wars Racer bit 4 of `$147f7c`, 18 Wheeler `$274180` (and `$1d8e30`, what its menu shows). Turning it off in the game's menu doesn't last: use Grid Start's setting. If one of these games is saved, its card may then hold the option as on.
  - The strength is the pack's 0 to 7 as 0 to 255, with the length and fade the game asks for. Every game was seen to drive the motor on Normal with injected input: levels 1 to 4 in most, 1 to 3 in Daytona USA, 1 and 2 in Star Wars Racer.
  - Checked from Grid Start: Rush 2049 and Daytona USA at 63.6 fps; 18 Wheeler 22-24 fps, the same as on the stock core; Off sends nothing (Daytona USA); the motor stops on leaving (Rush 2049). Naomi Crazy Taxi, which shares Flycast Lite, is still at 63.6 fps. The saves were unchanged afterwards. Not yet judged by hand.
  - Backup of the core, options, entries and saves: `cabinet-before-2026-12-28` in `downloads/flycast-lite-android/`. To go back, reinstall that core and restore the options and entries.
- **Naomi Crazy Taxi has no wheel feedback signal (checked 2026-12-28).** Its board outputs and the sound chip's MIDI port, where other Naomi games drive a wheel motor, were logged through whole drives, also with an emulated motor board answering: only two start-up bytes. So there's nothing to pass on, and no setting in Grid Start.

## 18. A background for each game in Grid Start (2026-12-25)

- Every game but OutRun 2006 (its demo is a video) has its own picture behind it in the games list: `<game>.background.jpg`, 1280×960, beside its JSON on the cabinet and in the local `content/` folder. README "content" has the format. The shade over these is lighter than over a system's background.
- Most are the attract mode, taken from the cabinet's screen or by running the core without one, cropped where there was text or a logo.
- Where the demo is covered in text, the shot is from the start of a race instead:
  - **The five Ridge Racer launcher games:** they wait at their controls screen for START (`input keyevent 66`), then for the real gas pedal, which injected keys can't press. So these came from MAME on the Mac, with a Lua script pressing the gas and blanking most of the text layer (`textram`).
  - **OutRunners and Rad Rally:** from their ports' desktop builds, which play a control script and write chosen frames.
  - **Crazy Taxi (Naomi), Hydro Thunder and Star Wars Racer:** on the cabinet, with buttons and gas injected through RetroArch's Network RetroPad.
- To replace one, copy a new `<game>.background.jpg` over it.

## 19. Moonlight (2026-12-26)

- `tools/Moonlight` builds Moonlight for Android 12.2 with the cabinet's controls inside it, as `com.kaddington.moonlight.unofficial`. Its README has the mapping, the menus and the first-time pairing. Grid Start has it as a system of its own, just before Settings.
- **Why a modified build:** an app can't create a virtual gamepad here (§4), so nothing outside Moonlight can hand it the analog wheel and pedals. Stock Moonlight would see only the key events, `umidokey2`'s included.
- **`targetSdk` 25**, down from 36, for the raw devices.
- **`umidokey2` has to be dropped in two places.** `StreamView` takes keys before the window does (`onKeyPreIme`), so a filter on the window alone misses them during a stream.
- **Leaving a stream** happens when START + LIVE are let go, not while they're held: START is also an Enter key press from `robot`, which would choose something in the next screen.
- **Tested on the cabinet:** the menus, a settings dialog, and the Grid Start tile, splash and return. Left, Up, Enter, Esc and Down from a virtual keyboard named `umidokey2` did nothing in a menu or a dialog, where the same kind of keys from another name worked. **Not yet tried:** a stream (it needs pairing with a PC first), and the real wheel and pedals.

## 20. Force feedback (2026-12-27)

[tools/ForceFeedback/README.md](tools/ForceFeedback/README.md) is the guide: the protocol, what the stock games do, how to add it to a port, and what each port already has to send.

- **Any app can drive the wheel motor** through `com.fjtech.ComAssistant`: `A602EF00` (off) to `A602EF04`, five strengths with no direction. The path is `/dev/ttyS1`, not the calibration port `/dev/ttyS2`.
- **`tools/ForceFeedback`** (`com.kaddington.forcefeedback`) is a test app, installed on the cabinet, in Grid Start under Settings > Force Feedback Test. Its `WheelMotor.java` is the file to copy into a port.
- **Tested on the cabinet:** binding, all five commands, and off being sent on leaving the app. The wheel's reading stayed at 128 at every level, and a hand on it feels a buzz: it's a vibration motor. **Not yet compared:** how the levels differ.
- **The stock games** throw away the force's direction, change level at most every 0.3 s, and have feedback on unless `rumble` is passed as something other than 1.
- **First ports with it:** San Francisco Rush and The Rock, with a Wheel feedback option in Grid Start: Off, Weak, Normal or Strong. Their steering force would hold the buzz on through bends, so they send its sudden changes and the game's collisions. All three strengths were tried by hand; Normal is the one that feels good.
