# Arcade1Up Ridge Racer cabinet: Grid Start and emulation setup

Tools and notes for running more racing games on the Arcade1Up Ridge Racer
cabinet (MediaTek MT8168, Android 10, 32-bit), driven by its own wheel, pedals
and shifter.

| Part | What it is |
|---|---|
| [`tools/GridStart`](tools/GridStart/README.md) | **Grid Start**, a configurable launcher used as the cabinet's home app. Systems, then games, then per-game settings, all described by JSON files next to the artwork. It launches RetroArch, Keisho (Sega Model 2) and the stock Ridge Racer launcher, and gets you back from it. **Start here: its README has the full install guide.** |
| [`tools/WheelBridge`](tools/WheelBridge) | Reads the analog wheel and pedals from `/dev/umidokey3`, and the buttons from `/dev/umidokey`, and sends them to RetroArch's Network RetroPad as player 1. |
| [`tools/WheelCalibration`](tools/WheelCalibration) | Wheel Test: shows the wheel in degrees (±90°), the pedals in percent, the raw `/dev/umidokey3` values underneath, and every button, live. (Folder named historically; the app is a tester, not a calibrator.) |
| [`tools/WheelCalibration/FACTORY_CALIBRATION.md`](tools/WheelCalibration/FACTORY_CALIBRATION.md) | How the stock wheel calibration works: the serial protocol, the 12-byte layout, and the write/verify handshake. |
| [`tools/ForceFeedback`](tools/ForceFeedback/README.md) | How to drive the wheel motor from any app, with a test app and a `WheelMotor.java` to copy into a port. |
| [`tools/WheelTest`](tools/WheelTest) | A small app that shows the raw input devices, for checking the controls. |
| [`tools/Moonlight`](tools/Moonlight/README.md) | Moonlight for the cabinet: streams PC games, with the wheel, pedals, buttons and a keyboard's arrows as one gamepad. |
| [`tools/NegconTest`](tools/NegconTest) | neGcon Test: a PlayStation program that shows the twist, I, II and every neGcon button as a PS1 game reads them. |
| [`retroarch-config`](retroarch-config) | RetroArch 1.22.2 settings, controller profiles, remaps (PS1 neGcon, Crazy Taxi gears) and core options, as installed on the cabinet. |
| [`CABINET_NOTES.md`](CABINET_NOTES.md) | What was learned about the hardware, the input devices, the stock software and each emulator. |

Not included: the stock Arcade1Up software, RetroArch and its cores, ROMs, BIOS
files and game artwork. Bring your own; the install guide says where each goes.

The apps build with the Android SDK command-line tools and JDK 17, without
Gradle (`tools/<app>/build.sh`).
