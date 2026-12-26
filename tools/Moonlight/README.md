# Moonlight for the cabinet

[Moonlight for Android](https://github.com/moonlight-stream/moonlight-android) 12.2, changed so
that the cabinet's wheel, pedals, shifter and buttons, and a USB keyboard's arrows, reach the PC
as **one gamepad**. It streams PC games from a computer running
[Sunshine](https://github.com/LizardByte/Sunshine).

## Controls while streaming

| Cabinet | Gamepad |
|---|---|
| Wheel | left stick, left and right; full lock is about 90° |
| Brake | ZL (left trigger), analog |
| Gas | ZR (right trigger), analog |
| Shift down (lever pushed **up**) | L |
| Shift up (lever pulled **down**) | R |
| START | Start |
| LIVE | Select |
| VIEW | Y, as on an Xbox controller |
| Keyboard arrows | D-pad |
| Keyboard Enter | A |
| Keyboard Backspace or Esc | B |

- The shifter is named by what it does to the gear, as in Wheel and Pedal Test: the gate is
  inverted (`CABINET_NOTES.md` section 2).
- Every other key on the keyboard, and those five with Ctrl, Alt or Windows held, reaches the PC as
  a normal key. So does the mouse.
- **`umidokey2` is ignored everywhere**, in the stream, the menus and the dialogs.
- A real gamepad plugged in as well also acts as gamepad 1.
- **To leave a stream**, hold START + LIVE for a second, until "Let go to leave the stream" shows,
  then let go. The game keeps running on the PC, and choosing it again goes back to it.

## In Moonlight's own screens

| Control | Does |
|---|---|
| Wheel | left and right |
| Shifter | up and down |
| Gas or START | choose |
| Brake | back; from the list of PCs, back to Grid Start |

## The first time

1. The PC needs Sunshine, on the same network. It appears in Moonlight's list by itself.
2. Choose it. Moonlight shows a PIN; type that into Sunshine's web page on the PC (PIN tab).
3. The stream is 1280×720 at 60 fps until changed in Moonlight's settings. The screen is 4:3
   (1280×960), so 720p has bars above and below.

## Building

`./build.sh` makes `Moonlight.apk`. It checks the mapping, fetches Moonlight's source at a fixed
commit into `build/`, applies `cabinet.patch`, adds `src/`, and builds with Gradle.

| File | What it is |
|---|---|
| `src/.../CabinetPad.java` | the mapping itself; `test/` checks it |
| `src/.../CabinetControls.java` | reads `/dev/umidokey3` and `/dev/umidokey`, and feeds the stream or the menus |
| `src/.../WindowKeys.java` | drops `umidokey2` in every window, dialogs included |
| `src/.../CabinetApp.java` | starts the above with the app |
| `cabinet.patch` | the few hooks in Moonlight's own files, the app's ID, 32-bit ARM only, and `targetSdk` 25, without which Android won't let it read the controls |

Moonlight is licensed under the GPL, version 3, and so are the changes here. `logo.png` is drawn
from Moonlight's own artwork.
