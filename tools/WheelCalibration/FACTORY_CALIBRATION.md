# How the factory wheel calibration works

Reverse-engineered from the stock launcher APK (`com.arcade` 1.0.23), classes
`com.test.ridge.RidgeCalibrationWheelActivity` and its base
`com.test.ridge.RidgeCalibrationBaseActivity` (plus `com.test.ridge.tool.SerialHelper`
and `MyFunc`). Nothing here was run against the wheel; it's read from the decompiled code.

This is the reference for anyone adding a real calibration write to
[`tools/WheelCalibration`](.). See the caveat at the end: on this cabinet an ordinary app
can *send* these bytes (through `com.fjtech.ComAssistant`) but can't *read the replies*, so
the two-pass verify below can't be observed by us — only by the stock app.

## Transport

- Serial port **`/dev/ttyS2` at 115200 baud, 8N1**, opened directly with `SerialHelper`
  (a thin wrapper over `android_serialport_api.SerialPort`, the common jni serial lib).
  Only a system app (uid `system`, like `com.arcade`) may open it; see CABINET_NOTES §2.
- A background read thread (`SerialHelper$b.run`) reads the port continuously and delivers
  frames up to `RidgeCalibrationWheelActivity.a(byte[])`.
- All commands are ASCII hex strings. Host→controller commands start with **`A6`**;
  controller→host replies start with **`A7`**.

## Commands

| Command | Meaning |
|---|---|
| `A60100` | keep-alive (sent when nothing else is pending) |
| `A602F211` | request the live wheel/pedal readings |
| `A602F6EE` | "prepare to write" — the controller answers `A7 0E F6 …` |
| `A60FF5` + 24 hex + `FF10` | **write** the 12 calibration bytes; the controller answers `A7 0E F5 …` |

### The sender loop (`RidgeCalibrationBaseActivity$c.run`)

A single thread loops forever (50 ms between sends) and picks one command per pass from
three boolean flags, else the keep-alive:

```
loop every 50 ms:
    if i:  send A602F211      # reading live values
    if j:  send A602F6EE      # asking permission to write
    if k:  g()                # send the write (A60FF5 + data + FF10)
    if not (i or j or k): send A60100   # keep-alive
```

`i` is on while the screen shows live values; `j` and `k` are driven by the verify
handshake below. (`i`, `j`, `k` are fields on the base activity.)

## Live readings

A reading frame is **18 bytes**, formatted by `MyFunc.a(byte[])` as comma-separated hex
(`"A7,02,F2,11,…"`). `RidgeCalibrationWheelActivity.a(byte[])` keeps a frame when it is
18 bytes with `F2` at indices 6 and 10, and reads three **big-endian 16-bit** values at
offsets 12–13, 14–15, 16–17 (wheel, gas, brake), via `b(byte[])`. Each raw value is
**12-bit**; every step below divides it by 16 to get a 0–255 number.

## The seven calibration steps

The on-screen prompts (`RidgeCalibrationWheelActivity.D[]`), in order:

1. Turn the wheel all the way **LEFT**
2. Turn the wheel all the way **RIGHT**
3. Let the wheel return to **CENTER**
4. Press the **BRAKE** down
5. Release the **BRAKE**
6. Press the **GAS** down
7. Release the **GAS**

A step counter `h` (0–6) advances each time the user presses START on a valid reading.
`RidgeCalibrationWheelActivity.b(int wheel, int gas, int brake)` records the current
reading (÷16) into a 12-byte array `g[]`, with per-step clamps and sanity checks. A reading
that fails its check pops a **"Calibration Error!"** dialog and does not advance.

| Step `h` | Captures | Writes | Clamp / check |
|---|---|---|---|
| 0 LEFT | wheel ÷16 | `g[0]` | at least 8: a reading above 8 is kept as it is |
| 1 RIGHT | wheel ÷16 | `g[3]` | at most 248: a reading below 248 is kept as it is |
| 2 CENTER | wheel ÷16 = c | `g[1]=c−4`, `g[2]=c+4` | need `g[0]>0`, `c−4>0`, `c+4>0` |
| 3 BRAKE down | brake ÷16 | `g[8]`, `g[9]=128`, `g[10]=128` | force **≥ 8**; error if ≥ 248 |
| 4 BRAKE up | brake ÷16 | `g[11]` | force **≤ 248**; error if < 8 |
| 5 GAS down | gas ÷16 | `g[4]`, `g[5]=128`, `g[6]=128` | force **≥ 8**; error if ≥ 248 |
| 6 GAS up | gas ÷16 | `g[7]` | force **≤ 248**; error if < 8 |

### The 12-byte calibration block `g[]`

```
index:  0    1      2      3      4    5    6    7     8    9   10   11
field: Wmin  Wc-4   Wc+4   Wmax   Gmin 128  128  Gmax  Bmin 128  128  Bmax
        └─────── wheel ───────┘   └────── gas ──────┘  └───── brake ─────┘
```

- **Wheel:** left end, a ±4 dead-band around centre, right end. The ends are wherever the wheel
  was held when START was pressed, limited to 8 / 248. Holding it short of the stops makes every
  game read full lock early. (Corrected 2026-12-24 from the 1.0.23 bytecode, `b(III)V`; this
  page used to say the ends were always pinned to 8 / 248.)
- **Gas / brake:** min (pressed) and max (released) with two fixed `128` mid-bytes; min is
  floored to ≥ 8 and max capped to ≤ 248.

## Writing and the two-pass verify (`c(byte[])` + the sender flags)

When the user presses START on the final "save" prompt, the app runs a two-pass handshake.
Replies are 18-byte `A7,0E,…` frames; `c(byte[])` checks byte 0 = `A7`, byte 1 = `0E`,
byte 2 = `F6` or `F5`, and that an `FF` terminator byte follows. A counter `E` tracks the
pass (0 → 1 → 2).

```
1. set j=true                 → sender starts sending A602F6EE
2. reply "A7 0E F6 … FF"      → if E==0: j=false, E=1, k=true
3. k=true → g() sends          A60FF5 + <24 hex = g[0..11]> + FF10
4. reply "A7 0E F5 … FF"      → if E==1: k=false, E=2, show "update successful"
```

So: ask permission (`F6EE` → `A7 0E F6`), then write (`A60FF5…FF10` → `A7 0E F5`), then
report success. `g()` builds the write string as `"A60FF5" + MyFunc.b(g) + "FF10"`, where
`MyFunc.b` is uppercase hex of the 12 bytes.

The write is **persistent and global**: it reprograms the wheel controller's MCU, so it
affects every game (the Ridge Racer games, the native ports, and the Wheel Bridge's input
to RetroArch), not just one app.

## Reaching it

- The calibration screen (`com.test.ridge.RidgeCalibrationWheelActivity`) is **not
  exported**, so another app can't launch it. The stock launcher opens it from its settings,
  and holding **START + LIVE** on the launcher's legal screen (~2 s at start-up) also opens
  it (`LegalActivity.o0`). Reach the launcher through Grid Start's **Settings → Arcade1Up
  Launcher** tile.

## What this means for our own tool

- We can **send** `A60FF5 + g[] + FF10` through the exported `com.fjtech.ComAssistant`
  service without the platform key (CABINET_NOTES §2), so an in-app calibration write is
  technically possible.
- We **cannot read the replies** through that service — it only forwards `YM01` frames — so
  we can't observe the `A7 0E F6` / `A7 0E F5` acks, and we can't read the current `g[]`
  back to make a before-write backup. A write would be fire-and-forget, judged only by feel.
- Our [`tools/WheelCalibration`](.) tool is a **live tester only** — it reads
  `/dev/umidokey3` (the controller's already-calibrated 0-255 output) and shows the
  wheel in degrees and the pedals in percent, with the raw values underneath. It does **not** calibrate or send any `A6` write; the
  real calibration is this stock one. (We found an ordinary app can read `/dev/ttyS2`, but
  only the calibrated `A7 10` stream — the raw `A7 02 F2` replies are consumed by
  ComAssistant before we can see them, so a read-back of the raw sensors isn't available.)
