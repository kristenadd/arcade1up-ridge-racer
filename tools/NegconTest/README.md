# neGcon Test

A PlayStation program that shows what a PS1 game reads from a neGcon in port 1: every button,
the twist from -100% to +100% with 0 in the middle, and the analog I, II and L buttons.
It's the PlayStation counterpart of the Wheel and Pedal Test (`tools/WheelCalibration`).

`./build.sh` makes `NegconTest.exe` (a PS-X EXE) with Homebrew's `llvm` and `lld`; there is no PlayStation SDK
and nothing to download. The program makes no BIOS calls. The build stops if the compiled code breaks a rule of
the PlayStation's R3000 processor that emulators don't enforce (`src/check.py`).

Install it, then start it from Grid Start: Settings > neGcon Test.

```bash
adb -s 0123456789ABCDEF push NegconTest.exe /storage/1A00-2B45/RetroArch/roms/psx/
```

On the cabinet: wheel = twist, gas = I, brake = II, shift down = L, shift up = R, VIEW = B, LIVE = A,
START = START. The D-pad isn't wired to anything, and L is always 0 or 100% here. START + LIVE exits.

The numbers are what games get, after PCSX ReARMed's steering curve (`pcsx_rearmed_negcon_response`, now
"linear", so none): half of the wheel's range reads 50%, full lock 100%. RAW is the byte itself (twist 0-255, centre 128).
LIVE + VIEW steps through Wheel Bridge's steering responses, which change the twist shown here (half the wheel reads
50% in Linear, 13% in Cubic).
A red bar at the bottom means the port has no controller, or one that isn't a neGcon.
