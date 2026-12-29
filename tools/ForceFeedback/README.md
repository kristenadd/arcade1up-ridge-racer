# Force feedback on the cabinet

How the wheel motor works, how to drive it from a port, and which ports already have a force to send. The test app in this folder is the working sample; [`WheelMotor.java`](src/com/kaddington/forcefeedback/WheelMotor.java) is the one file to copy into a port.

Worked out on 2026-12-27 from the cabinet's own APKs (`com.fjtech.ComAssistant` 1.2, `com.arcade1up.RidgeRacer_en` 1.0.18) and by running the test app on the cabinet.

## In short

- **Any app can drive the motor.** No root or system signature is needed: bind an exported system service and send it a short text command.
- **It's a vibration motor: it buzzes** (felt on the wheel, 2026-12-27). It has five strengths, 0 (off) to 4, and no direction, so a port can shake the wheel harder or softer but can't make it pull left or right.
- **Android's own vibration, SDL rumble and SDL haptics don't reach it.** Nothing connects them to this service, so a port has to call it itself.

| Checked on the cabinet | Not checked |
|---|---|
| An ordinary app (targetSdk 25) binds the service and sends all five commands; each returns 2, "written to the port" | **How the levels compare**, and which is the weakest that can be felt |
| With the wheel left alone, 0.4 s at each level didn't move its reading from 128: it buzzes and doesn't turn the wheel | Whether changes faster than every 300 ms can be felt |
| Leaving the app sends off before it unbinds | Whether the motor stops by itself if an app dies with it on |

## The path to the motor

```
port → Binder: ISendCommand.sendCommand("A602EF03") → com.fjtech.ComAssistant (system user)
     → /dev/ttyS1, 115200 baud → controller board → motor
```

| | |
|---|---|
| Service | action `com.fjtech.ComAssistant.E3HWService`, package `com.fjtech.ComAssistant`; exported, no permission, starts at boot |
| Interface | `com.fjtech.ComAssistant.ISendCommand`, transaction 1: `int sendCommand(String hex)` |
| Commands | `A602EF00` off, `A602EF01`, `A602EF02`, `A602EF03`, `A602EF04` strongest |
| Answer | always 2 for a hex command, even if the write failed. It says nothing about the motor. |

The service writes whatever hex it's given, unchecked. **Send only those five commands.** The controllers also take calibration writes (`A60FF5`, `A602F6EE`); see [FACTORY_CALIBRATION.md](../WheelCalibration/FACTORY_CALIBRATION.md).

The service shares `ttyS1` with the buttons: it asks for them (`A60100`) every 54 ms and copies the answers to `/dev/umidokey`. Flooding it with motor commands could delay the buttons, so send changes only, not every frame.

## What the stock games do

Read from the game's code, once per frame:

1. The emulated game writes a motor byte at 0x7041 of its I/O memory. The emulator turns it into a force from -1 to 1, in 63 steps each way.
2. The app drops the sign. **The original left and right pull is lost here**, not in the game.
3. The size picks a level:

   | Level | Force above, ROM ids 0 and 1 | Force above, ROM id 2 |
   |---|---|---|
   | 1 | 0.25 | 0.40 |
   | 2 | 0.42 | 0.45 |
   | 3 | 0.50 | 0.60 |
   | 4 | 0.70 | 0.75 |

   Which game has which id wasn't worked out.
4. It sends a level only when it changes, at least 0.3 s after the last change, then once more 0.3 s later.

The `rumble` launch extra turns this on (1) or off (anything else); **without the extra it's on**. The stock settings offer it for Rave Racer and the two Ace Drivers only. Grid Start passes it as "Wheel feedback" ([CABINET_NOTES.md §15](../../CABINET_NOTES.md)).

## Adding it to a port

Copy `WheelMotor.java`, change its package line, and call it from the port's activity:

```java
private WheelMotor motor;

@Override protected void onCreate(Bundle b)  { super.onCreate(b); motor = new WheelMotor(this); }
@Override protected void onResume()          { super.onResume(); if (feedbackOn) motor.open(); }
@Override protected void onPause()           { motor.close(); super.onPause(); }
```

Then every frame, from any thread, one of:

```java
motor.setForce(force);   // -1..1, through the stock thresholds
motor.setLevel(level);   // 0..4, for a game whose motor is only on or off
```

`WheelMotor` does the rest on its own thread: it sends only changes, keeps to `minIntervalMs` (300, like the stock app; off is never delayed), repeats each level once, and turns the motor off after 0.5 s without a call. Keep calling it every frame, even when the level is the same. Off the cabinet `open()` returns false and the calls do nothing.

### From C or C++

San Francisco Rush is the working example, in `~/Projects/Arcade1Up/sanfranciscorush-decomp`:

- **`src/wheel_shake.h`** turns the game's state into one number, 0 to 1, once a tick.
- **`src/main_android.cpp`** stores it in an atomic, with the tick it belongs to. Its `shaker` thread attaches to Java once and calls the activity's `shake(float)`.
- **`RushActivity.java`** opens the motor in `onResume` unless the `rumble` extra is `off` (or 0), closes it in `onPause`, and passes `shake` to `setForce`.
- **`ports/android/sfrush.sh`** compiles `WheelMotor.java` along with the activity.

```cpp
std::atomic<float> s_shake{0}; std::atomic<int> s_shaken{0};       // the game thread stores both each tick
// the relay thread, attached to the VM
const int now = s_shaken; if (now == told && !s_paused) continue;  // the game hasn't moved on: say nothing
told = now; env->CallVoidMethod(activity, shake, jfloat(s_paused ? 0.0f : s_shake.load()));
```

Pass a value on only when the game has ticked. A relay that repeats the last one keeps the motor on if the game hangs, because the 0.5 s cut-off never sees a gap.

### A steering force is not a buzz

An arcade force that pulls the wheel is steady through a bend. Sent as it is, it holds the buzz on: Rush's was above the lowest threshold for 58% of a rough race, and The Rock's for 79%. `wheel_shake.h` sends these instead:

- **Sudden changes in the force:** its distance from its own running average. That catches kerbs, landings and slides.
- **The game's own collision events**, at a fixed strength.
- **A short fade**, so a jolt of one tick lasts long enough to reach the motor.

Three strengths were tried by hand, and Grid Start offers all of them, plus Off. Start from Normal in another port:

| Wheel feedback | `rumble` extra | Gain | Collision | Fade a tick | Motor on, rough driving |
|---|---|---|---|---|---|
| Weak | `weak` | 1 | 0.6 | 0.9 | 6 to 9% |
| **Normal** (default) | `normal` | 1.5 | 0.8 | 0.92 | 13 to 16% |
| Strong | `strong` | 2.5 | 1 | 0.94 | 27 to 28% |

The last column comes from replaying recorded races. In careful driving the motor is on for 1% of the time or less at every strength.

**`minIntervalMs` is 100 here, not 300.** A jolt often starts at level 1 and grows. At 300 many were over before the higher level could be sent: 27 of 59 in one rough race never reached their peak.

### Rules worth keeping

- **Use the game's own signal, and nothing else** (since 2026-12-28, for games still to do). Look for what it sends its motor, seat or drive board. A game without one gets no feedback. Ports finished before then keep the effects they have.
- **Turn it off in `onPause`**, before unbinding. START + LIVE leaves a game through there. A force-stopped or crashed app never sends off.
- **Send 0 in menus, attract mode and pauses.** The original game often leaves its last force set.
- **Offer an on/off setting.** Grid Start can pass it as a launch extra, as it does for Ridge Racer.
- **Scale by feel.** Start from the stock thresholds. If a game is always at 4 or never above 0, change its scale, not the thresholds.

## Which ports have a force to send

Checked against each port's source on 2026-12-28. **Done** means that the port drives the motor and has the Off, Weak, Normal and Strong setting. Only San Francisco Rush and The Rock have had their strength set by hand on the wheel. Rad Mobile, Rad Rally and the RetroArch games other than WEC Le Mans 24, Hot Chase, Chase H.Q., Top Speed, Continental Circus, Super Monaco GP, the four Final Laps, ten PlayStation games and the ten Dreamcast games have no wheel feedback yet.

| Port | What's there | Work |
|---|---|---|
| **San Francisco Rush, The Rock** | `k_last_swforce`, -127 to 127, and the game's collision events (`src/wheel_shake.h`) | **Done** 2026-12-27; strength set by hand on the wheel |
| **Dirt Dash** | The surface kick and the jumps of the sideways pull, two of the terms the game adds up into its steering force (`dd_shake` in `dirtdash/src/dd_game.c`) | **Done** 2026-12-27; tested from the log, strength not yet judged by hand |
| **California Speed** | The game's own force, -127 to 127, and the jolts it gives the wheel (native port, midv-recomp `pc/calspeed`; `pc/src/input/wheel_shake.h`) | **Done** 2026-12-27; strength not yet judged by hand |
| **OutRunners** | Port D bit 4 of the first I/O chip, on off the road and in crashes; the car's state tells the two apart (`ports/android/wheel.c`) | **Done** 2026-12-27; Weak 1 and 2, Normal 2 and 3, Strong 3 and 4 (off the road, crash); tested from the log, strength not yet judged by hand |
| **Out Run** (Cannonball) | Effects made from game state: crashes, traffic, rough ground, gears, tyre slip (`src/main/android/wheel_shake.hpp`) | **Done** 2026-12-27; tested from the log, strength not yet judged by hand |
| **OutRun 2006** | The C2C Xbox vibration, `w.vibration.left` / `.right`, 0 to 0.75 (`race_player_car.cpp`), as jolts (`android/source/wheel_shake.hpp`) | **Done** 2026-12-27; strength not yet judged by hand |
| **Scud Race** | The drive board's own rumble, strong for a hit and weak for rough driving, 0 when cruising, so no filter is needed (`ScudActivity.java`, `shake`) | **Done** 2026-12-27; strength not yet judged by hand |
| **Cruis'n USA, World, Exotica, Off Road Challenge** | `wheel_motor`, a signed byte, and the hits, landings and ground read from the game's memory (midv-recomp, `pc/src/input/wheel_shake.h`) | **Done** 2026-12-27; strength not yet judged by hand |
| **Hard Drivin', Race Drivin'** | Rough ground and crashes from the game's sound commands, knocks from the road's own force before the game adds its spring and friction (`src/port/wheel_shake.h`) | **Done** 2026-12-27; tested from the log, strength not yet judged by hand |
| **GTI Club** | The byte the game sends its wheel motor (`Board::motor`): its sudden changes, and a thump when a collision begins (`src/shake.h`) | **Done** 2026-12-27; strength not yet judged by hand |
| **Thrill Drive** | The byte the game sends its wheel motor: its sudden changes, and the shudder in bit 5 (`src/wheel_shake.h`) | **Done** 2026-12-27; no check by hand recorded |
| **Power Drift** | The upright's own wheel motor, on or off: port H bit 1, not port D, which tilts the moving cabinet (`pd_wheel_motor()`, `src/core/core.cpp`) | **Done** 2026-12-27, with `setLevel` 2, 3 or 4; strength not yet judged by hand |
| **Keisho** (Daytona, Sega Rally, INDY 500, STCC, Super GT 24h, Over Rev, Virtua Racing, Virtua Formula) | The bytes each game sends its drive board, as jolts; for the two Virtua games, crashes from drops in the car's speed (`src/osd/wheel_shake.cpp`) | **Done** 2026-12-27; strength not yet judged by hand |
| **Daytona USA 2** (Battle on the Edge and Power Edition) | The game's own drive board program: hits up to 0.8, fading over about 11 fields, grass and slides up to 0.45, and 0 in clean driving, the menus and the attract mode, so no filter is needed (`DaytonaActivity.java`, `shake`; the same strengths as Scud Race) | **Done** 2026-12-28; strength not yet judged by hand |
| **Le Mans 24** | `controls.rumble` values, not always 0: strong is 0.32 at a hit, then fades over 15 to 20 fields; weak is 0.16 at the start, on grass and on kerbs. Weak also comes in single fields all through a race, which are filtered out (`src/app/wheel_shake.h`) | **Done** 2026-12-27; strength not yet judged by hand |
| **Dirt Devils** | The game's own drive board program, once the engine's checksum for it is changed, and the car's speed for crashes, as jolts (`src/app/wheel_shake.h`) | **Done** 2026-12-27; strength not yet judged by hand |
| **Sega Rally 2** | The game's own drive board program, once the engine's checksum for it is changed (`tools/wasm2cpp.cpp`), and the car's speed for crashes, as jolts (`src/app/wheel_shake.h`) | **Done** 2026-12-27; strength not yet judged by hand |
| **Emergency Call Ambulance** | Sudden changes in the byte the game sends its drive board, and the ambulance's speed for crashes (`src/app/wheel_shake.h`) | **Done** 2026-12-27; strength not yet judged by hand |
| **Rad Mobile, Rad Rally** | Only lamps and coin counters found on the output ports | None, unless a real signal turns up |
| **Turbo OutRun** | `tor_wheel_motor()`: the game's own on/off signal, bit 5 of the output port at 0x20, in the World and Japan versions only. The cockpit versions send nothing and the deluxe one moves the cabinet | **Done** 2026-12-27: levels 1, 2 and 4; strength not yet judged by hand |
| **WEC Le Mans 24** (MAME 2003-Plus) | The game's vibration motor, bit 4 of `$140031`, with its counters for a knock (`$4049a`) and a crash (`$40448`), sent to the Wheel Bridge (`wecleman_vibration_w` in `downloads/mame2003-plus-android/wheel-games.patch`) | **Done** 2026-12-28; strength not yet judged by hand |
| **Hot Chase** (MAME 2003-Plus) | What the game's own vibration goes by: `$61078` = 4 in a crash, bits 0-1 of `$6107f` off the road, only while the car moves (`hotchase_interrupt` in the same patch). Its vibration switch, DSW 2-5, stays off | **Done** 2026-12-28; strength not yet judged by hand |
| **Chase H.Q.** and **Top Speed** (MAME 2003-Plus) | The flags behind their moving cockpits' codes: a collision (bit 5 of `$10040f`, `$40410f`), a crash (bit 7 of `$100425`, `$404125`) and each side off the road (bits 1-2 of `$10a048`, `$402844`), only while a player races (`wheel_motor_taito.c` in the same patch) | **Done** 2026-12-28; strength not yet judged by hand |
| **Continental Circus** (MAME 2003-Plus) | The game's own flags: a hit (bit 1 of `$83572`), the grass (bit 0) and blowing up (bit 0 of `$83574`), only while a player races (`wheel_motor_contcirc` in the same patch) | **Done** 2026-12-28; strength not yet judged by hand |
| **Super Monaco GP** (FBNeo) | The byte the game sends its own wheel motor, `$140003`: the low four bits of `$80`-`$bf` say what shakes it, from a kerb to a crash (`SmgpWheelWrite` in `downloads/fbneo-sega16-android/super-monaco-gp.patch`) | **Done** 2026-12-28; strength not yet judged by hand |
| **Final Lap 1, 2, 3** (MAME 2003-Plus) and **R** (FBNeo) | The byte the games send the deluxe machine's moving seat: bit 6, on while the car spins or has a wheel off the road (`finallap_wheel_motor` in `wheel-games.patch`, `DrvFrame` in `downloads/fbneo-namcofl-android/namco-system-fl.patch`). On or off, so one strength | **Done** 2026-12-28; strength not yet judged by hand |
| **RoadBlasters** (MAME 2003-Plus) | The game sends none: its outputs are only picture, sound, LEDs and coin counters (checked 2026-12-28) | **None to add** |
| **Pole Position I and II** (FBNeo) | The games send none: their outputs are only picture, sound, the start light and the coin counter (checked 2026-12-28) | **None to add** |
| **PlayStation** (PCSX ReARMed): Colin McRae Rally 1 and 2.0, Gran Turismo 1 and 2, R4, Rally Cross 2, TOCA 1 and 2, V-Rally 2, WipEout 3 | The vibration each game works out for a DualShock: the large motor's strength, 0 to 255, or 110 when only the small motor, which is on or off, runs (`wheel_ps1.c` in `downloads/pcsx-rearmed-android/wheel-feedback.patch`) | **Done** 2026-12-28; strength not yet judged by hand |
| **Destruction Derby Raw** (PCSX ReARMed) | Sends DualShock vibration once Options > Controllers > Vibration is on (it starts off), but its menu ignores the neGcon that the wheel is | **Not done**: needs a DualShock setup of its own |
| **Other PlayStation games**: Destruction Derby 1 and 2, Motor Toon Grand Prix, Rage Racer, Rally Cross, Ridge Racer, Ridge Racer Revolution, V-Rally, WipEout, WipEout XL | No vibration sent, and none ever set up the motors (checked 2026-12-28; Destruction Derby 2 only in its menus, the two Ridge Racers only up to the start) | **None to add** |
| **Dreamcast** (Flycast Lite; 18 Wheeler on Flycast): 18 Wheeler, Crazy Taxi 1 and 2, Daytona USA, Daytona USA 2001, F355 Challenge, Hydro Thunder, San Francisco Rush 2049, Sega GT, Star Wars Episode I Racer | What each game sends the controller's vibration pack: a strength of 0 to 7, how long and how it fades (`UpdateVibration` in `downloads/flycast-lite-android/wheel-feedback.patch` and `downloads/flycast-wheel-android/wheel-feedback.patch`). Five of them have a Vibration option of their own that starts off; the core turns it on | **Done** 2026-12-28; strength not yet judged by hand |
| **Crazy Taxi, the Naomi arcade game** (Flycast Lite) | The game sends none: nothing on its board outputs, and only two start-up bytes on the MIDI port that Naomi wheel motors use (checked 2026-12-28) | **None to add** |
| **Other RetroArch games** | RetroArch sends rumble to Android, which doesn't reach the motor | Change the core to call `wheel_motor_force`: see below |

### RetroArch games

A core can't bind the motor's service, so it sends how hard to shake to the Wheel Bridge (0.5 or later), which drives the motor:

- **Core:** call `wheel_motor_force(0 to 255)` once a frame during a race (`wheel_motor.c`, in `wheel-games.patch` for MAME 2003-Plus, `super-monaco-gp.patch` for FBNeo and a `wheel-feedback.patch` each for PCSX ReARMed, Flycast Lite and Flycast). It sends 4 bytes over UDP to `127.0.0.1:55410`: `W`, `M`, 1, force.
- **Wheel Bridge:** `MotorLink.java` receives them. `WheelShake.java` applies the strength and the fade: weak 0.6 and 0.9, normal 0.8 and 0.92, strong 1 and 0.94. If the game stops sending, the motor goes off.
- **Grid Start:** give the game `"launch": {"controls": {"rumble": "${rumble}"}}` and the `BRIDGE_RUMBLE` option in `make_content.py`. The bridge holds the motor only while a game with this setting runs.

Some of the finished ports make effects from game state instead: a short knock at 3 or 4 for a collision, 1 or 2 while off the road or on a kerb, and 1 while skidding. New ones don't.

## The test app

In Grid Start: Settings > Force Feedback Test.

| Control | Does |
|---|---|
| Shifter down / up | stronger / weaker |
| VIEW | pattern: Hold, Gas pedal, Pulse, Bump, Sweep |
| START | shortest time between changes: 300, 200, 100, 50 ms |
| LIVE | off |
| START + LIVE, held | exit |

It always starts with the motor off. To build and install it:

```bash
tools/ForceFeedback/build.sh
```

```bash
adb install -r tools/ForceFeedback/ForceFeedback.apk
```

One timed pulse from a computer, at most 3 seconds, 1 second after the command:

```bash
adb shell am start -n com.kaddington.forcefeedback/.MainActivity --ei level 2 --ei ms 400
```

The wheel's reading before, during and after it is logged, as is each change of level:

```bash
adb logcat -s ForceFeedback WheelMotor
```

**Still to find out with a hand on the wheel:** how the levels compare; whether Pulse at 100 and 50 ms still feels like separate knocks (if so, lower `minIntervalMs`); and whether Bump, 0.15 s long, can be felt at level 1.
