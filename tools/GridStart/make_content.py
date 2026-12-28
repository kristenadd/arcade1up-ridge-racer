#!/usr/bin/env python3
"""Builds Grid Start's content folder from an art folder.

    make_content.py <art folder> <out folder> [--force]

The art folder has one folder per system, holding logo.png, background.png,
cabinet.png (all optional) and one logo image per game. This copies the images
(shrinking any over 1600 px, since the cabinet has about 1 GB of RAM) and
writes launcher.json, each system.json and each game's sidecar <game>.json.
Existing JSON files are kept unless --force is given, so hand edits survive; the controls
splash's settings (splash_labels.py) are added to those that have none.
"""
import json
import os
import shutil
import struct
import subprocess
import sys
import tempfile
import zlib

import splash_labels

MAX_DIM = 1600

LAUNCHERS = {
    # RetroArch 1.22.2, 32-bit. ROM, LIBRETRO and CONFIGFILE are the extras its
    # RetroActivityFuture reads. ${core} picks the core.
    "retroarch": {
        "package": "com.retroarch.ra32",
        "activity": "com.retroarch.browser.retroactivity.RetroActivityFuture",
        "extras": {
            "ROM": "${rom}",
            "LIBRETRO": "${ra_cores}/${core}_libretro_android.so",
            "CONFIGFILE": "${ra_config}",
        },
        "flags": ["clear_task", "clear_top"],
        "requires": ["${rom}"],
        "vars": {"core": "fbneo", "ext": "zip", "rom": "${romdir}/${set}.${ext}"},
    },
    # Keisho, cabinet build: --es game <set> [--es difficulty <name>].
    # It finds the archive in its own files/roms folder.
    "keisho": {
        "package": "io.github.keisho_emu.keisho",
        "activity": ".KeishoActivity",
        "extras": {"game": "${set}", "difficulty": "${difficulty}"},
        "flags": ["clear_task"],
    },
    # The Ridge Racer cabinet's game app, started the way its stock launcher starts it
    # (com.arcade's c.a.i.g.b.f.e.b): --es game <name> and the game's operator settings
    # as int extras. A setting a game doesn't have is left empty, so it isn't sent.
    "ridge": {
        "package": "com.arcade1up.RidgeRacer_en",
        "activity": "com.unity3d.player.UnityPlayerActivity",
        "action": "android.intent.action.VIEW",
        "extras": {"game": "${game}", "speed": "int:${speed}", "difficulty": "int:${difficulty}",
                   "car": "int:${car}", "rumble": "int:${rumble}"},
        "flags": ["clear_task"],
        # Back to Grid Start with START + LIVE held; the game and the stock launcher close.
        "return": {"packages": ["com.arcade1up.RidgeRacer_en"], "hold": ["START", "LIVE"],
                   "hold_ms": 1000, "close": True},
    },
    # Any installed app, by its launch intent: set ${package}.
    "app": {"package": "${package}"},
}

GLOBAL_VARS = {
    # ${sd} (the SD card), ${internal} (/storage/emulated/0) and ${root} (this
    # folder) are filled in by the launcher.
    "ra_roms": "${sd}/RetroArch/roms",
    "ra_cores": "/data/user/0/com.retroarch.ra32/cores",
    "ra_config": "${internal}/Android/data/com.retroarch.ra32/files/retroarch.cfg",
}

# Calmer steering (needs Wheel Bridge 0.3): full lock turns at half the speed, and gently near
# the centre. wheel_min skips FBNeo's own dead zone, the first fifth of the stick. FBNeo's
# Analog Speed option can't do this: it weakens the gas pedal too.
POLEPOS_CONTROLS = {"name": "Pole Position", "wheel_scale": 0.5, "wheel_curve": 1.5, "wheel_min": 0.19}

# The Final Laps, on the modified MAME 2003-Plus core (downloads/mame2003-plus-android): the wheel steers by
# position and both pedals are analog, on the right stick. The gear is one low/high toggle, on B.
FINALLAP_CONTROLS = {"name": "Final Lap", "gas": [], "brake": [], "shift_up": ["B"], "shift_down": ["B"],
                     "view": ["B"], "wheel_dpad": False, "pedal_stick": True, "rumble": "${rumble}"}
# Final Lap R is on its own FBNeo build (downloads/fbneo-namcofl-android), where the gear is on R.
FINALLAPR_CONTROLS = {**FINALLAP_CONTROLS, "name": "Final Lap R", "shift_up": ["R"], "shift_down": ["R"], "view": ["R"]}

# Konami's WEC Le Mans 24 and Hot Chase, on the same core: the wheel and gas are analog, the brake is on/off
# (button 2, RetroPad A) as in the arcade, and the gear is one low/high toggle on button 3 (RetroPad Y).
KONAMI_CONTROLS = {"name": "Konami", "gas": [], "brake": ["A"], "shift_up": ["Y"], "shift_down": ["Y"],
                   "view": ["Y"], "wheel_dpad": False, "pedal_stick": True}
# Wheel feedback for a RetroArch game whose core sends it (wheel_motor.c in downloads/mame2003-plus-android).
# Goes with "controls": {"rumble": "${rumble}"}, as the Wheel Bridge drives the motor.
BRIDGE_RUMBLE = {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                 "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                            {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]}
# Taito's Continental Circus and Top Speed: wheel, gas and brake are analog; the gear toggle is button 4 (RetroPad X).
TAITO_CONTROLS = {"name": "Continental Circus", "gas": [], "brake": [], "shift_up": ["X"], "shift_down": ["X"],
                  "view": ["X"], "wheel_dpad": False, "pedal_stick": True}

# Naomi buttons 1 and 2 (RetroPad B and A) are gear up and gear down, D-pad Down the view button. The gate
# is inverted: the "shift_up" key is the lever pushed up, which shifts DOWN.
INITD_CONTROLS = {"name": "Initial D", "gas": ["R2"], "brake": ["L2"], "shift_up": ["A"], "shift_down": ["B"],
                  "view": ["DOWN"], "wheel_dpad": False, "pedal_stick": False}

KEISHO_DIFF = ["easy", "normal", "hard", "hardest"]
DIFF_LABEL = {"veryeasy": "Very Easy", "easy": "Easy", "normal": "Normal", "hard": "Hard", "hardest": "Hardest",
              "veryhard": "Very Hard"}


def difficulty(values, default="normal"):
    return {
        "id": "difficulty",
        "label": "Difficulty",
        "default": default,
        "values": [{"label": DIFF_LABEL[v], "value": v} for v in values],
    }


# Keisho's Model 1 games hold full speed on the cabinet at twice the original resolution (496x384).
# Its Model 2 games don't (about 30 fps), so they don't offer it. Goes with MODEL1_LAUNCH.
MODEL1_SCALE = {"id": "scale", "label": "Resolution", "default": "1",
                "values": [{"label": "1x", "value": "1"}, {"label": "2x", "value": "2"}]}
MODEL1_LAUNCH = {"extras": {"arguments": "--render-scale ${scale}", "rumble": "${rumble}"}}
# The wheel's motor (Keisho's src/osd/wheel_shake.h). Goes with MODEL1_LAUNCH or MODEL2_LAUNCH.
KEISHO_RUMBLE = {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                 "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                            {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]}
MODEL2_LAUNCH = {"extras": {"rumble": "${rumble}"}}


# Every PS1 game uses a neGcon (set by the PCSX-ReARMed remap's device type): twist and
# I/II come from the analog sticks, so the bridge sends no digital gas or brake, the
# wheel isn't a D-pad. VIEW = B (RetroPad X), LIVE = A, shift down = L, shift up = R. The gate is
# inverted: the "shift_up" key is the lever pushed up, which shifts DOWN.
PS1_CONTROLS = {"name": "PS1 neGcon", "gas": [], "brake": [], "shift_up": ["L"], "shift_down": ["R"],
                "view": ["X"], "live": ["A"], "wheel_dpad": False, "wheel_modes": True}
# The PS1 games that send a controller vibration, on a core that passes it to the wheel's motor
# (downloads/pcsx-rearmed-android). The others send none and stay on the stock core. Destruction
# Derby Raw sends one too, but it doesn't read a neGcon.
PS1_WHEEL_GAMES = {"Colin McRae Rally (USA)", "Colin McRae Rally 2.0 (USA)", "Gran Turismo (USA)",
                   "Gran Turismo 2 (USA) (Arcade Mode)", "Gran Turismo 2 (USA) (Simulation Mode)",
                   "Need for Speed - V-Rally 2 (USA)", "R4 - Ridge Racer Type 4 (USA)", "Rally Cross 2 (USA)",
                   "TOCA 2 - Touring Car Challenge (USA)", "TOCA Championship Racing (USA)", "WipEout 3 (USA)"}
PS1_WHEEL = {"vars": {"core": "pcsx_rearmed_wheel"}, "launch": {"controls": {"rumble": "${rumble}"}},
             "options": [BRIDGE_RUMBLE]}
# Every Dreamcast game here sends its own vibration, and both its cores pass it to the wheel's motor
# (downloads/flycast-lite-android and downloads/flycast-wheel-android).
DREAMCAST_WHEEL_GAMES = {"18 Wheeler - American Pro Trucker (USA)", "Crazy Taxi (USA)", "Crazy Taxi 2 (USA)",
                         "Daytona USA (USA)", "Daytona USA 2001 (Japan)", "f355", "Hydro Thunder",
                         "San Francisco Rush 2049 (USA)", "Sega GT (USA)", "Star Wars - Episode I - Racer (USA)"}
DREAMCAST_WHEEL = {"launch": {"controls": {"rumble": "${rumble}"}}, "options": [BRIDGE_RUMBLE]}

SYSTEMS = {
    "Ridge Racer": {
        "order": 1, "subtitle": "Namco System 22", "launcher": "ridge",
        "vars": {"speed": "", "difficulty": "", "car": "", "rumble": ""},
    },
}

# The stock launcher's operator settings for each game (DipSettingActivity), by its game
# id: 111 RidgeRacer, 112 RidgeRacer2, 113 AceDriver, 114 AceDriverVictoryLap, 115 RaveRacer.
# Values are what it sends; defaults are its own (DIPUtils).
def ridge_opt(oid, label, default, values):
    return {"id": oid, "label": label, "default": str(default),
            "values": [{"label": l, "value": str(v)} for l, v in values]}

RIDGE_SPEED = ridge_opt("speed", "Speed units", 1, [("km/h", 0), ("mph", 1)])
# Difficulty is Easy / Medium / Hard / Expert in every game, as the stock settings screen
# shows it, but each game is sent its own numbers (c.a.i.c.c.g, .h and the DIFFICULTY rows).
DIFF_NAMES = ["Easy", "Medium", "Hard", "Expert"]
def ridge_diff(numbers, default="Easy"):
    return ridge_opt("difficulty", "Difficulty", numbers[DIFF_NAMES.index(default)],
                     list(zip(DIFF_NAMES, numbers)))
DIFF_RR = [1, 4, 5, 7]      # Ridge Racer, Ridge Racer 2 (DIFFICULTY_RIDGE_RACER)
DIFF_RAVE = [1, 3, 5, 7]    # Rave Racer (DIFFICULTY_RIDGE_RACER_FIVE)
DIFF_ACE = [0, 1, 2, 3]     # Ace Driver, Victory Lap (DIFFICULTY)
# Car type has no names in the stock screen. The games count from 0 (the stock screen's
# "1" is the second car, and 8 is the first again), so the values here are 0-7. Each was
# launched on the cabinet and its car looked at (CABINET_NOTES.md section 15).
def ridge_cars(names, values):
    return ridge_opt("car", "Car type", 0, list(zip(names, values)))
# Ridge Racer 2, named as in its Arcade Archives release (the user's list).
RR2_CARS = ridge_cars(["Blue 1", "Yellow 1", "Red 1", "Green 1", "Blue 2", "Yellow 2", "Red 2", "Green 2"], range(8))
# Rave Racer, named as the user listed them. The colours repeat, so the number is part of the name.
RAVE_CARS = ridge_cars(["1 Blue", "2 Yellow", "3 Red", "4 Green", "5 Blue", "6 Yellow", "7 Red", "8 Green"], range(8))
# The Ace Drivers, named as the user listed them. The games keep the two cars of a colour
# together, and all eight work, though the stock screen only offers 1-4.
ACE_CARS = ridge_cars(["Red 1", "Blue 1", "Yellow 1", "Green 1", "Red 2", "Blue 2", "Yellow 2", "Green 2"],
                      [0, 2, 4, 6, 1, 3, 5, 7])
RIDGE_RUMBLE = ridge_opt("rumble", "Wheel feedback", 1, [("On", 1), ("Off", 0)])

RIDGE_GAMES = {
    "Ridge Racer": {"title": "Ridge Racer", "subtitle": "Namco · 1993", "order": 1,
                    "vars": {"game": "RidgeRacer"}, "options": [ridge_diff(DIFF_RR), RIDGE_SPEED]},
    "Ridge Racer 2": {"title": "Ridge Racer 2", "subtitle": "Namco · 1994", "order": 2,
                      "vars": {"game": "RidgeRacer2"}, "options": [ridge_diff(DIFF_RR), RR2_CARS, RIDGE_SPEED]},
    "Rave Racer": {"title": "Rave Racer", "subtitle": "Namco · 1995", "order": 3,
                   "vars": {"game": "RaveRacer"},
                   "options": [ridge_diff(DIFF_RAVE), RAVE_CARS, RIDGE_RUMBLE, RIDGE_SPEED]},
    "Ace Driver": {"title": "Ace Driver", "subtitle": "Namco · 1994", "order": 4,
                   "vars": {"game": "AceDriver"},
                   "options": [ridge_diff(DIFF_ACE), ACE_CARS, RIDGE_RUMBLE, RIDGE_SPEED]},
    "Ace Driver Victory Lap": {"title": "Ace Driver: Victory Lap", "subtitle": "Namco · 1996", "order": 5,
                               "vars": {"game": "AceDriverVictoryLap"},
                               "options": [ridge_diff(DIFF_ACE), ACE_CARS, RIDGE_RUMBLE, RIDGE_SPEED]},
}

SYSTEMS_REST = {
    # "cabinet": "" = no cabinet image in the panel (the logo shows instead), and
    # make_content doesn't copy one.
    "Outrun": {"order": 2, "name": "Out Run", "subtitle": "FBNeo", "launcher": "retroarch", "cabinet_in_games": True,
               "vars": {"romdir": "${ra_roms}/arcade", "core": "fbneo"}},
    # The OutRun 2006 Android port: one game, so its settings show. Like Ridge Racer, Grid Start's
    # ReturnWatcher brings it back when START + LIVE are held for a second.
    "OutRun2006 Coast 2 Coast": {
        "order": 3, "name": "OutRun 2006", "subtitle": "Coast 2 Coast",
        "launch": {"package": "org.outrun.android", "activity": "org.outrun.android.OutRunActivity",
                   "flags": ["clear_task"],
                   "return": {"packages": ["org.outrun.android"],
                              "hold": ["START", "LIVE"], "hold_ms": 1000}},
    },
    # The Sega Model boards share an order, so the name tiebreak lists them 1, 2, 3.
    "Sega Model 1": {"order": 4, "subtitle": "Keisho", "launcher": "keisho"},
    "Sega Model 2": {"order": 4, "subtitle": "Keisho", "launcher": "keisho", "cabinet": ""},
    # Native recompiled ports.
    "Sega Model 3": {"order": 4, "subtitle": "Native port", "launcher": "app"},
    # The native recompiled ports (midv-recomp), an app per game. No clear_task: a game left
    # with the Home button is still running, and picking it again goes back to it.
    "Cruisin' USA": {"order": 5, "name": "Cruis'n", "subtitle": "Midway V-Unit", "launcher": "app",
                     "launch": {"activity": "com.kaddington.midvrecomp.MidvActivity",
                                "extras": {"free_play": "${free_play}", "difficulty": "${difficulty}",
                                           "attract_sound": "1", "volume": "${volume}",
                                           "rumble": "${rumble}"}}},
    "Atari": {"order": 6, "subtitle": "FBNeo / MAME 2003-Plus", "launcher": "retroarch", "cabinet": "",
              "vars": {"romdir": "${ra_roms}/arcade", "core": "fbneo"}},
    # Listed after Atari: the same order, then by name.
    "Konami": {"order": 6, "subtitle": "MAME 2003-Plus", "launcher": "retroarch", "cabinet": "",
               "vars": {"romdir": "${ra_roms}/arcade", "core": "mame2003_plus_wheel"},
               "launch": {"controls": KONAMI_CONTROLS}},
    # It also lists copies of other systems' games (COPIES), so the Final Laps' controls are on the games:
    # on the system they'd be merged into the copies too.
    "Namco": {"order": 6, "subtitle": "FBNeo / MAME 2003-Plus", "launcher": "retroarch", "cabinet": "",
              "vars": {"romdir": "${ra_roms}/arcade", "core": "mame2003_plus_wheel"}},
    "Taito": {"order": 6, "subtitle": "MAME 2003-Plus", "launcher": "retroarch", "cabinet": "",
              "vars": {"romdir": "${ra_roms}/arcade", "core": "mame2003_plus_wheel"}},
    "Naomi": {"order": 7, "subtitle": "Flycast", "launcher": "retroarch",
              "vars": {"romdir": "${ra_roms}/naomi", "core": "flycast"}},
    # Controls, as Dreamcast buttons: gas = R trigger, brake = L trigger, shift up = A, shift down = B,
    # LIVE = X, VIEW = Y. RetroPad B, A, Y, X are the Dreamcast's A, B, X, Y. The shifter gate is
    # inverted: the "shift_up" key is the lever pushed up, which shifts DOWN.
    # Only a keyboard's arrows are the D-pad (RetroArch's own binds). No cabinet control may send it:
    # a wheel that also presses left and right makes the steering jump.
    # Some games differ, after supreme-runout's Flycast Lite remaps (GAMES/ControlRemaps/FlycastLite);
    # RetroArch doesn't apply .rmp button remaps to the Wheel Bridge.
    # Flycast Lite holds full speed where the stock core doesn't (CABINET_NOTES.md section 10).
    "Dreamcast": {"order": 8, "subtitle": "Flycast", "launcher": "retroarch",
                  "vars": {"romdir": "${ra_roms}/dreamcast", "core": "flycast_lite", "ext": "chd"},
                  "launch": {"controls": {"name": "Dreamcast", "gas": ["R2"], "brake": ["L2"],
                                          "shift_up": ["A"], "shift_down": ["B"], "live": ["Y"], "view": ["X"],
                                          "wheel_dpad": False, "pedal_stick": False}}},
    "Playstation": {"order": 9, "name": "PlayStation", "subtitle": "PCSX ReARMed", "launcher": "retroarch",
                    "vars": {"romdir": "${ra_roms}/psx", "core": "pcsx_rearmed", "ext": "chd"},
                    "launch": {"controls": PS1_CONTROLS}},
    # PC games streamed from a computer running Sunshine (tools/Moonlight). It reads the controls itself and
    # sends the PC one gamepad. No "return" block: holding START + LIVE leaves the stream for Moonlight's own
    # list, and the brake goes back from there. Same order as Settings, so by name it's just before it.
    "Moonlight": {"order": 10, "subtitle": "PC game streaming", "launcher": "app", "direct": True, "cabinet": "",
                  "vars": {"package": "com.kaddington.moonlight.unofficial"},
                  "launch": {"activity": "com.limelight.PcView", "flags": ["clear_task"]}},
    # Everything that isn't a game: RetroArch's menu, the stock launcher, the wheel test.
    "Settings": {"order": 10, "subtitle": "Cabinet tools", "launcher": "app", "item": "app"},
}
SYSTEMS.update(SYSTEMS_REST)

# Art that belongs to another system: (art folder, image) -> (system, item). The image becomes
# that item's logo; an image of the item's own name in the system's folder wins.
MOVED = {("Retroarch", "logo"): ("Settings", "RetroArch"),
         ("Ridge Racer", "Arcade1Up Launcher"): ("Settings", "Arcade1Up Launcher")}
# Art folders that aren't a system any more, only a source for MOVED.
NOT_SYSTEMS = {"Retroarch"}

# Art that comes with this repo rather than from the art folder: (system, file).
TOOLS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
OWN_ART = [("Settings", os.path.join(TOOLS, "NegconTest", "negcon test.png")),
           ("Settings", os.path.join(TOOLS, "ForceFeedback", "force feedback test.png")),
           ("Moonlight", os.path.join(TOOLS, "Moonlight", "logo.png"))]

# Logos drawn on white or a painted-on checkerboard rather than a transparent background. The
# background is cleared from the image's edges and from these points (fractions of its size),
# which are the holes the edges don't reach. The third value is the outline's grey level.
CUTOUT = {("Settings", "logo"): ([(0.5, 0.5)], 95),
          ("Settings", "wheel test"): ([(0.5, 0.2), (0.27, 0.68), (0.73, 0.68)], 0)}

# The wheel's motor, in the Cruis'n system's games (midv-recomp, pc/src/input/wheel_shake.h).
CRUISN_RUMBLE = {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                 "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                            {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]}


# The V-Unit games' operator settings: difficulty as in their service menus (0-9, Off Road Challenge
# 0-10), each with its own factory value; the game's own volume in percent of its scale.
def vunit_options(normal, top=9):
    names = {0: "0 (easiest)", normal: f"{normal} (normal)", top: f"{top} (hardest)"}
    return [{"id": "free_play", "label": "Free play", "default": "1",
             "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
            {"id": "difficulty", "label": "Difficulty", "default": str(normal),
             "values": [{"label": names.get(n, str(n)), "value": str(n)} for n in range(top + 1)]},
            {"id": "volume", "label": "Volume", "default": "90",
             "values": [{"label": f"{v}%", "value": str(v)} for v in range(100, 30, -10)]},
            CRUISN_RUMBLE]


# Both Daytona USA 2 apps share their activity class and options.
def daytona2(edition, order, package):
    return {"title": "Daytona USA 2 " + edition, "subtitle": "Sega · 1998 · native port", "order": order,
            "launcher": "app", "vars": {"package": package},
            "launch": {"activity": "local.daytona2.recomp.DaytonaActivity",
                       "extras": {"difficulty": "${difficulty}", "free_play": "${free_play}", "rumble": "${rumble}"},
                       "flags": ["clear_task"]},
            "options": [
                {"id": "difficulty", "label": "Difficulty", "default": "1",
                 "values": [{"label": "Easy", "value": "0"}, {"label": "Normal", "value": "1"},
                            {"label": "Hard", "value": "2"}, {"label": "Hardest", "value": "3"}]},
                {"id": "free_play", "label": "Free play", "default": "1",
                 "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                 "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                            {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
            ]}


# Both Side by Side apps (sidebyside-recomp) share their activity class and options. Only the first has wheel feedback.
def side_by_side(title, year, package, rumble=False):
    extras = {"difficulty": "${difficulty}", "free_play": "${free_play}"}
    options = [
        {"id": "difficulty", "label": "Difficulty", "default": "1",
         "values": [{"label": "Easy", "value": "0"}, {"label": "Normal", "value": "1"},
                    {"label": "Hard", "value": "2"}, {"label": "Hardest", "value": "3"}]},
        {"id": "free_play", "label": "Free play", "default": "1",
         "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
    ]
    if rumble:
        extras["rumble"] = "${rumble}"
        options.append({"id": "rumble", "label": "Wheel feedback", "default": "normal",
                        "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                                   {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]})
    extras["resolution"] = "${resolution}"
    options.append({"id": "resolution", "label": "Resolution", "default": "native",
                    "values": [{"label": "1x (arcade)", "value": "1"}, {"label": "2x", "value": "2"},
                               {"label": "Native", "value": "native"}]})
    return {"title": title, "subtitle": f"Taito · {year} · native port", "order": year,
            "launcher": "app", "vars": {"package": package},
            "launch": {"activity": "com.kaddington.sidebyside.SbsActivity", "extras": extras},
            "options": options,
            "splash": {"start": "Start / decide / change view", "view": "Change view", "live": "Coin",
                       "lever_up": "Shift down", "lever_down": "Shift up", "quit": "Press START + LIVE to quit"}}


# Arcade games, by image name. "set" when the ROM set differs from the image name.
GAMES = {
    "Ridge Racer": RIDGE_GAMES,
    "Sega Model 1": {
        "vr": {"title": "Virtua Racing", "subtitle": "Sega · 1992", "order": 1,
               "options": [difficulty(KEISHO_DIFF), MODEL1_SCALE, KEISHO_RUMBLE], "launch": MODEL1_LAUNCH},
        "vf": {"title": "Virtua Formula", "subtitle": "Sega · 1993", "order": 2,
               "vars": {"set": "vformula"}, "options": [difficulty(KEISHO_DIFF), MODEL1_SCALE, KEISHO_RUMBLE],
               "launch": MODEL1_LAUNCH},
    },
    "Sega Model 2": {
        "daytona": {"title": "Daytona USA", "subtitle": "Sega · 1994", "order": 1, "options": [difficulty(KEISHO_DIFF), KEISHO_RUMBLE], "launch": MODEL2_LAUNCH},
        "srally": {"title": "Sega Rally Championship", "subtitle": "Sega · 1995", "order": 2,
                   "vars": {"set": "srallyc"}, "options": [difficulty(KEISHO_DIFF), KEISHO_RUMBLE], "launch": MODEL2_LAUNCH},
        "indy500": {"title": "INDY 500", "subtitle": "Sega · 1995", "order": 3,
                    "options": [difficulty(["veryeasy"] + KEISHO_DIFF), KEISHO_RUMBLE], "launch": MODEL2_LAUNCH},
        "stcc": {"title": "Sega Touring Car Championship", "subtitle": "Sega · 1996", "order": 4,
                 "options": [difficulty(KEISHO_DIFF), KEISHO_RUMBLE], "launch": MODEL2_LAUNCH},
        "Super GT 24h": {"title": "Super GT 24h", "subtitle": "Jaleco · 1996", "order": 5,
                         "vars": {"set": "sgt24h"}, "options": [difficulty(KEISHO_DIFF), KEISHO_RUMBLE], "launch": MODEL2_LAUNCH},
        # Its test menu's top level is VERY HARD, not HARDEST.
        "overrev": {"title": "Over Rev", "subtitle": "Jaleco · 1997", "order": 6,
                    "options": [difficulty(["easy", "normal", "hard", "veryhard"]), KEISHO_RUMBLE], "launch": MODEL2_LAUNCH},
    },
    "Sega Model 3": {
        # Daytona USA 2 as native recompiled ports (an app each), launched directly.
        "Daytona USA 2 - Battle on the Edge": daytona2("Battle on the Edge", 1, "local.daytona2.battle"),
        "Daytona USA 2 Power Edition": daytona2("Power Edition", 2, "local.daytona2.recomp"),
        # Sega Rally 2 as a native recompiled port (segarally2-decomp).
        "Sega Rally 2": {
            "title": "Sega Rally 2", "subtitle": "Sega · 1998 · native port", "order": 4,
            "launcher": "app", "vars": {"package": "local.srally2.recomp"},
            "launch": {"activity": ".RallyActivity",
                       "extras": {"difficulty": "${difficulty}", "free_play": "${free_play}",
                                  "rumble": "${rumble}"},
                       "flags": ["clear_task"]},
            "options": [
                {"id": "difficulty", "label": "Difficulty", "default": "2",
                 "values": [{"label": "Very easy", "value": "0"}, {"label": "Easy", "value": "1"},
                            {"label": "Normal", "value": "2"}, {"label": "Hard", "value": "3"},
                            {"label": "Very hard", "value": "4"}]},
                {"id": "free_play", "label": "Free play", "default": "1",
                 "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                 "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                            {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
            ]},
        # Dirt Devils as a native recompiled port (dirtdevils-decomp). Its test menu has difficulties 0 to 15.
        "Dirt Devils": {
            "title": "Dirt Devils", "subtitle": "Sega · 1998 · native port", "order": 5,
            "launcher": "app", "vars": {"package": "local.dirtdvls.recomp"},
            "launch": {"activity": ".DirtActivity",
                       "extras": {"difficulty": "${difficulty}", "free_play": "${free_play}",
                                  "rumble": "${rumble}"},
                       "flags": ["clear_task"]},
            "options": [
                {"id": "difficulty", "label": "Difficulty", "default": "8",
                 "values": [{"label": "Very easy", "value": "0"}, {"label": "Easy", "value": "4"},
                            {"label": "Normal", "value": "8"}, {"label": "Hard", "value": "12"},
                            {"label": "Very hard", "value": "15"}]},
                {"id": "free_play", "label": "Free play", "default": "1",
                 "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                 "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                            {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
            ]},
        # Emergency Call Ambulance as a native recompiled port (emergencycallambulance-decomp).
        "Emergency Call Ambulance": {
            "title": "Emergency Call Ambulance", "subtitle": "Sega · 1999 · native port", "order": 6,
            "launcher": "app", "vars": {"package": "local.eca.recomp"},
            "launch": {"activity": ".AmbulanceActivity",
                       "extras": {"difficulty": "${difficulty}", "free_play": "${free_play}",
                                  "rumble": "${rumble}"},
                       "flags": ["clear_task"]},
            "options": [
                {"id": "difficulty", "label": "Difficulty", "default": "2",
                 "values": [{"label": "Very easy", "value": "0"}, {"label": "Easy", "value": "1"},
                            {"label": "Normal", "value": "2"}, {"label": "Hard", "value": "3"},
                            {"label": "Very hard", "value": "4"}]},
                {"id": "free_play", "label": "Free play", "default": "1",
                 "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                 "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                            {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
            ]},
        # Le Mans 24 as a native recompiled port (lemans24-decomp). Its difficulties go from 0 to 15.
        "Le Mans 24": {
            "title": "Le Mans 24", "subtitle": "Sega · 1997 · native port", "order": 7,
            "launcher": "app", "vars": {"package": "local.lemans24.recomp"},
            "launch": {"activity": ".LeMansActivity",
                       "extras": {"difficulty": "${difficulty}", "free_play": "${free_play}",
                                  "rumble": "${rumble}"},
                       "flags": ["clear_task"]},
            "options": [
                {"id": "difficulty", "label": "Difficulty", "default": "7",
                 "values": [{"label": "Very easy", "value": "0"}, {"label": "Easy", "value": "3"},
                            {"label": "Normal", "value": "7"}, {"label": "Hard", "value": "11"},
                            {"label": "Very hard", "value": "15"}]},
                {"id": "free_play", "label": "Free play", "default": "1",
                 "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                 "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                            {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
            ]},
        # Scud Race Plus as a native recompiled port (scudrace-recomp).
        "Scud Race": {
            "title": "Scud Race Plus", "subtitle": "Sega · 1997 · native port", "order": 3,
            "launcher": "app", "vars": {"package": "local.scudrace.recomp"},
            "launch": {"activity": ".ScudActivity",
                       "extras": {"difficulty": "${difficulty}", "free_play": "${free_play}", "rumble": "${rumble}"},
                       "flags": ["clear_task"]},
            "options": [
                {"id": "difficulty", "label": "Difficulty", "default": "1",
                 "values": [{"label": "Easy", "value": "0"}, {"label": "Normal", "value": "1"},
                            {"label": "Hard", "value": "2"}, {"label": "Hardest", "value": "3"}]},
                {"id": "free_play", "label": "Free play", "default": "1",
                 "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                 "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                            {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
            ]},
    },
    "OutRun2006 Coast 2 Coast": {
        # No art of its own: it shows the system's logo.
        "outrun2006": {"title": "OutRun 2006", "subtitle": "Sega · 2006 · native port", "logo": "logo.png",
                       "launch": {"extras": {"rumble": "${rumble}"}},
                       "options": [
                           {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                            "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                                       {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
                       ]},
    },
    "Outrun": {
        # Out Run runs as a native port (its own app, cannonball-dx), at a full 60 fps.
        "outrun": {"title": "Out Run", "subtitle": "Sega · 1986 · native port", "order": 1,
                   "logo": "outrun.png", "launcher": "app",
                   "vars": {"package": "io.github.cannonballdx"},
                   "launch": {"activity": ".CannonBallActivity",
                              "extras": {"difficulty": "${difficulty}", "free_play": "${free_play}",
                                         "timer": "${timer}", "transmission": "${transmission}",
                                         "rumble": "${rumble}"},
                              "flags": ["clear_task"]},
                   "options": [
                       difficulty(KEISHO_DIFF),
                       {"id": "free_play", "label": "Free play", "default": "1",
                        "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                       {"id": "timer", "label": "Timer", "default": "1",
                        "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                       {"id": "transmission", "label": "Transmission", "default": "manual",
                        "values": [{"label": "Manual", "value": "manual"}, {"label": "Automatic", "value": "auto"}]},
                       {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                        "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                                   {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
                   ]},
        # Turbo OutRun runs as a native port (its own app, turbo-outrun-recomp), at a full 60 fps. The entry
        # keeps the art's name, toutrun3; the region picks the ROM set.
        "toutrun3": {"title": "Turbo Out Run", "subtitle": "Sega · 1989 · native port", "order": 2,
                     "logo": "toutrun3.png", "launcher": "app",
                     "vars": {"package": "io.github.turbooutrun"},
                     "launch": {"activity": ".TurboOutRunActivity",
                                "extras": {"set": "${region}", "free_play": "${free_play}",
                                           "difficulty": "${difficulty}", "resolution": "${resolution}",
                                           "rumble": "${rumble}"},
                                "flags": ["clear_task"]},
                     "options": [
                         {"id": "region", "label": "Region", "default": "toutrun",
                          "values": [{"label": "World", "value": "toutrun"},
                                     {"label": "World, cockpit 0107", "value": "toutrun3"},
                                     {"label": "World, cockpit 0106", "value": "toutrun2"},
                                     {"label": "World, deluxe", "value": "toutrun1"},
                                     {"label": "Japan", "value": "toutrunj"},
                                     {"label": "Japan, cockpit", "value": "toutrunj1"}]},
                         difficulty(KEISHO_DIFF),
                         {"id": "free_play", "label": "Free play", "default": "1",
                          "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                         # 2x keeps the detail the board drops from distant cars and scenery, at a full 60 fps
                         {"id": "resolution", "label": "Resolution", "default": "2",
                          "values": [{"label": "1x", "value": "1"}, {"label": "2x", "value": "2"}]},
                         # the game's own signal, which only the World and Japan regions have
                         {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                          "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                                     {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
                     ]},
        # Power Drift runs as a native port (its own app, powerdrift-recomp), at a full 60 fps;
        # MAME 2003-Plus reached 57-61.
        "pdrift": {"title": "Power Drift", "subtitle": "Sega · 1988 · native port", "order": 4,
                   "logo": "pdrift.png", "launcher": "app",
                   "vars": {"package": "io.github.powerdrift"},
                   "launch": {"activity": ".PowerDriftActivity",
                              "extras": {"set": "${version}", "free_play": "${free_play}",
                                         "difficulty": "${difficulty}", "resolution": "${resolution}",
                                         "rumble": "${rumble}"},
                              "flags": ["clear_task"]},
                   "options": [
                       {"id": "version", "label": "Version", "default": "pdrift",
                        "values": [{"label": "World, Rev A", "value": "pdrift"}, {"label": "World", "value": "pdrifta"},
                                   {"label": "World, earlier", "value": "pdrifte"},
                                   {"label": "Japan, Rev A", "value": "pdriftja"},
                                   {"label": "Japan, Rev B", "value": "pdriftjb"}]},
                       {"id": "free_play", "label": "Free play", "default": "1",
                        "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                       difficulty(KEISHO_DIFF),
                       # 3x misses 60 fps on the cabinet (55-59), so it isn't offered
                       {"id": "resolution", "label": "Resolution", "default": "2",
                        "values": [{"label": "2x (sharper)", "value": "2"}, {"label": "1x (original)", "value": "1"}]},
                       {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                        "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                                   {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
                   ]},
        # Rad Mobile runs as a native port (its own app).
        "radm": {"title": "Rad Mobile", "subtitle": "Sega · 1990 · native port", "order": 5,
                 "logo": "radm.png", "launcher": "app",
                 "vars": {"package": "io.github.radmobile"},
                 "launch": {"activity": ".RadMobileActivity",
                            "extras": {"region": "${region}", "free_play": "${free_play}",
                                       "difficulty": "${difficulty}", "resolution": "${resolution}"},
                            "flags": ["clear_task"]},
                 "options": [
                     {"id": "region", "label": "Version", "default": "world",
                      "values": [{"label": "World (km/h)", "value": "world"}, {"label": "US (mph)", "value": "us"}]},
                     {"id": "free_play", "label": "Free play", "default": "1",
                      "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                     {"id": "difficulty", "label": "Difficulty", "default": "8",
                      "values": [{"label": {4: "4 (easiest)", 8: "8 (normal)", 12: "12 (hardest)"}.get(n, str(n)),
                                  "value": str(n)} for n in range(4, 13)]},
                     # 3x drops to about 50 fps in a race on the cabinet, so it isn't offered
                     {"id": "resolution", "label": "Resolution", "default": "1",
                      "values": [{"label": "Arcade", "value": "1"}, {"label": "2x (sharper distance)", "value": "2"}]},
                 ]},
        # Rad Rally runs as a native port (its own app, radrally-recomp), at a full 60 fps;
        # FBNeo reached 37-56.
        "radr": {"title": "Rad Rally", "subtitle": "Sega · 1991 · native port", "order": 6,
                 "logo": "radr.png", "launcher": "app",
                 "vars": {"package": "io.github.radrally"},
                 "launch": {"activity": ".RadRallyActivity",
                            "extras": {"set": "${region}", "free_play": "${free_play}",
                                       "difficulty": "${difficulty}", "resolution": "${resolution}"},
                            "flags": ["clear_task"]},
                 "options": [
                     {"id": "region", "label": "Region", "default": "radr",
                      "values": [{"label": "World (km/h)", "value": "radr"}, {"label": "US (mph)", "value": "radru"},
                                 {"label": "Japan", "value": "radrj"}]},
                     {"id": "free_play", "label": "Free play", "default": "1",
                      "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                     {"id": "difficulty", "label": "Difficulty", "default": "8",
                      "values": [{"label": {1: "1 (easiest)", 8: "8 (normal)", 16: "16 (hardest)"}.get(n, str(n)),
                                  "value": str(n)} for n in range(1, 17)]},
                     # 2x shows more of the detail in distant objects; 3x is too slow on the cabinet
                     {"id": "resolution", "label": "Resolution", "default": "1",
                      "values": [{"label": "1x (original)", "value": "1"}, {"label": "2x (sharper)", "value": "2"}]},
                 ]},
        # OutRunners runs as a native recompiled port (its own app), at full speed;
        # FBNeo only reached 40-41 fps.
        "orunners": {"title": "OutRunners", "subtitle": "Sega · 1992 · native port", "order": 3,
                     "logo": "orunners.png", "launcher": "app",
                     "vars": {"package": "io.github.cheviman.outrunners"},
                     "launch": {"activity": ".OutRunnersActivity",
                                "extras": {"free_play": "${free_play}", "difficulty": "${difficulty}",
                                           "time": "${time}", "region": "${region}",
                                           "resolution": "${resolution}", "rumble": "${rumble}"},
                                "flags": ["clear_task"]},
                     "options": [
                         {"id": "region", "label": "Region", "default": "world",
                          "values": [{"label": "World (km/h)", "value": "world"}, {"label": "USA (mph)", "value": "usa"},
                                     {"label": "Japan", "value": "japan"}]},
                         {"id": "resolution", "label": "Resolution", "default": "1",
                          "values": [{"label": "Original", "value": "1"}, {"label": "2x", "value": "2"}]},
                         {"id": "free_play", "label": "Free play", "default": "1",
                          "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                         {"id": "difficulty", "label": "Difficulty", "default": "4",
                          "values": [{"label": name, "value": str(n)} for n, name in enumerate(
                              ["Easiest", "Easier", "Easy", "Normal", "Hard", "Harder", "Very Hard", "Hardest"], 1)]},
                         {"id": "time", "label": "Time limit", "default": "0",
                          "values": [{"label": l, "value": v} for l, v in
                                     [("-5 s", "-5"), ("-3 s", "-3"), ("Normal", "0"), ("+3 s", "3"), ("+5 s", "5")]]},
                         {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                          "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                                     {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
                     ]},
        # The decrypted set: full speed with FBNeo's Cyclone CPU core, which its own options file
        # turns on (CABINET_NOTES.md section 17), on our own build of FBNeo
        # (downloads/fbneo-sega16-android), which drives the wheel's motor. The pedals are digital.
        # The lever pulled down shifts up.
        "smgp": {"title": "Super Monaco GP", "subtitle": "Sega · 1989", "order": 7,
                 "vars": {"set": "smgpd", "core": "fbneo_sega16"},
                 "launch": {"controls": {"name": "Super Monaco GP", "gas": ["R2"], "brake": ["L2"],
                                         "shift_up": ["L"], "shift_down": ["R"], "view": [],
                                         "wheel_dpad": False, "pedal_stick": False, "rumble": "${rumble}"}},
                 "options": [BRIDGE_RUMBLE]},
    },
    "Settings": {
        # RetroArch with no core or ROM opens its menu, using the cabinet's config.
        "RetroArch": {
            "title": "RetroArch", "subtitle": "Menu", "order": 1,
            "launch": {"package": "com.retroarch.ra32",
                       "activity": "com.retroarch.browser.retroactivity.RetroActivityFuture",
                       "action": "android.intent.action.MAIN",
                       "extras": {"CONFIGFILE": "${ra_config}"},
                       "flags": ["clear_task", "clear_top"]}},
        # The cabinet's own launcher, at the activity it starts from as HOME.
        # clear_task: start it fresh each time rather than stacking another home screen.
        "Arcade1Up Launcher": {
            "title": "Arcade1Up Launcher", "subtitle": "The cabinet's own menu", "order": 2,
            "launch": {"package": "com.arcade", "activity": "com.arcade.activity.legal.LegalActivity",
                       "flags": ["clear_task"],
                       # Grid Start's ReturnWatcher: how to get back from a launcher it can't change.
                       "return": {"packages": ["com.arcade", "com.arcade1up.RidgeRacer_en"],
                                  "hold": ["START", "LIVE"], "hold_ms": 1000,
                                  "brake_on": ["com.arcade/.activity.RacerGameHomeActivity"],
                                  "close": True}}},
        # tools/WheelCalibration: a live test of the wheel (degrees), pedals (percent), their raw values and buttons.
        # It exits on START + LIVE itself; the return block is the backup.
        "wheel test": {
            "title": "Wheel and Pedal Test", "subtitle": "Wheel, pedals and buttons", "order": 3,
            "launch": {"package": "com.kaddington.wheelcalibration", "activity": ".MainActivity",
                       "flags": ["clear_task"],
                       "return": {"packages": ["com.kaddington.wheelcalibration"],
                                  "hold": ["START", "LIVE"], "hold_ms": 1500, "close": True}}},
        # tools/NegconTest: a PlayStation program that shows what a PS1 game reads from the neGcon.
        # It runs like any PS1 game, with their controls, so START + LIVE quits it.
        "negcon test": {
            "title": "neGcon Test", "subtitle": "PlayStation twist, I, II and buttons", "order": 4,
            "launcher": "retroarch",
            "vars": {"romdir": "${ra_roms}/psx", "core": "pcsx_rearmed", "set": "NegconTest", "ext": "exe"},
            "launch": {"controls": PS1_CONTROLS}},
        # tools/ForceFeedback: tries the wheel motor. It exits on START + LIVE itself, turning the motor
        # off; the return block is the backup, with a longer hold so the app gets there first.
        "force feedback test": {
            "title": "Force Feedback Test", "subtitle": "The wheel motor's five strengths", "order": 5,
            "launch": {"package": "com.kaddington.forcefeedback", "activity": ".MainActivity",
                       "flags": ["clear_task"],
                       "return": {"packages": ["com.kaddington.forcefeedback"],
                                  "hold": ["START", "LIVE"], "hold_ms": 1500, "close": True}}},
    },
    "Cruisin' USA": {
        "crusnusa": {"title": "Cruis'n USA", "subtitle": "Midway · 1994", "order": 1,
                     "vars": {"package": "com.kaddington.midvrecomp.usa"}, "options": vunit_options(5)},
        "crusnwld": {"title": "Cruis'n World", "subtitle": "Midway · 1996", "order": 2,
                     "vars": {"package": "com.kaddington.midvrecomp.world"}, "options": vunit_options(3)},
        "crusnexo": {"title": "Cruis'n Exotica", "subtitle": "Midway · 1999", "order": 3,
                     "vars": {"package": "com.kaddington.midvrecomp.exotica"}, "options": vunit_options(5)},
        "offroadc": {"title": "Off Road Challenge", "subtitle": "Midway · 1997", "order": 4,
                     "vars": {"package": "com.kaddington.midvrecomp.offroad"}, "options": vunit_options(5, 10)},
        # The native California Speed (midv-recomp, pc/calspeed). The difficulties are named as in the game's own settings.
        # 30 is what the arcade board managed in races.
        "California Speed": {
            "title": "California Speed", "subtitle": "Atari · 1998 · native port", "order": 5,
            "vars": {"package": "com.kaddington.midvrecomp.calspeed"},
            "launch": {"extras": {"fps": "${fps}", "resolution": "${resolution}"}},
            "options": [
                {"id": "free_play", "label": "Free play", "default": "1",
                 "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                {"id": "difficulty", "label": "Difficulty", "default": "3",
                 "values": [{"label": f"{n} ({name})", "value": str(n)} for n, name in enumerate(
                     ["easiest", "easier", "medium", "medium hard", "harder", "hardest"], 1)]},
                {"id": "fps", "label": "Frame rate", "default": "60",
                 "values": [{"label": "60 fps", "value": "60"}, {"label": "30 fps (arcade)", "value": "30"}]},
                {"id": "resolution", "label": "Resolution", "default": "native",
                 "values": [{"label": "1x (arcade)", "value": "1"}, {"label": "2x", "value": "2"},
                            {"label": "Native", "value": "native"}]},
                CRUISN_RUMBLE,
            ]},
    },
    "Atari": {
        "polepos": {"title": "Pole Position", "subtitle": "Namco / Atari · 1982", "order": 1,
                    "launch": {"controls": POLEPOS_CONTROLS}},
        "polrpos2": {"title": "Pole Position II", "subtitle": "Namco / Atari · 1983", "order": 2, "vars": {"set": "polepos2"},
                     "launch": {"controls": POLEPOS_CONTROLS}},
        # The modified core steers by wheel position and has an analog gas pedal (downloads/mame2003-plus-android).
        "roadblst": {"title": "RoadBlasters", "subtitle": "Atari · 1987", "order": 3, "vars": {"core": "mame2003_plus_dial"},
                     # Gas is the right stick (analog), the gun A, the special weapon Y. The game has no brake.
                     "launch": {"controls": {"name": "RoadBlasters", "gas": [], "brake": [], "view": ["A"],
                                             "shift_up": ["Y"], "shift_down": ["Y"],
                                             "wheel_dpad": False, "pedal_stick": True}}},
        # Hard Drivin' and Race Drivin' run as a native port (one app for both, harddrivin-decomp).
        "harddriv": {"title": "Hard Drivin'", "subtitle": "Atari · 1989 · native port", "order": 4,
                     "logo": "harddriv.png", "launcher": "app",
                     "vars": {"package": "io.github.harddrivin"},
                     "launch": {"activity": ".HardDrivinActivity",
                                "extras": {"set": "harddriv", "free_play": "${free_play}",
                                           "difficulty": "${difficulty}", "original": "${original}",
                                           "rumble": "${rumble}"},
                                "flags": ["clear_task"]},
                     "options": [
                         {"id": "free_play", "label": "Free play", "default": "1",
                          "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                         {"id": "difficulty", "label": "Difficulty", "default": "medium",
                          "values": [{"label": "Easy", "value": "easy"}, {"label": "Medium", "value": "medium"},
                                     {"label": "Hard", "value": "hard"}, {"label": "Very hard", "value": "very_hard"}]},
                         {"id": "original", "label": "Frame rate", "default": "0",
                          "values": [{"label": "Smooth", "value": "0"}, {"label": "Original", "value": "1"}]},
                         {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                          "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                                     {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
                     ]},
        "racedriv": {"title": "Race Drivin'", "subtitle": "Atari · 1990 · native port", "order": 5,
                     "logo": "racedriv.png", "launcher": "app",
                     "vars": {"package": "io.github.harddrivin"},
                     "launch": {"activity": ".HardDrivinActivity",
                                "extras": {"set": "racedriv", "free_play": "${free_play}",
                                           "difficulty": "${difficulty}", "original": "${original}",
                                           "rumble": "${rumble}"},
                                "flags": ["clear_task"]},
                     "options": [
                         {"id": "free_play", "label": "Free play", "default": "1",
                          "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                         {"id": "difficulty", "label": "Difficulty", "default": "medium",
                          "values": [{"label": "Easy", "value": "easy"}, {"label": "Medium", "value": "medium"},
                                     {"label": "Hard", "value": "hard"}, {"label": "Very hard", "value": "very_hard"}]},
                         {"id": "original", "label": "Frame rate", "default": "0",
                          "values": [{"label": "Smooth", "value": "0"}, {"label": "Original", "value": "1"}]},
                         {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                          "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                                     {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
                     ]},
        # The native San Francisco Rush (sanfranciscorush-decomp). The difficulties are those of the game's own settings.
        # 30 is what the arcade board showed.
        "San Francisco Rush Extreme Racing": {
            "title": "San Francisco Rush", "subtitle": "Atari · 1996 · native port", "order": 7, "launcher": "app",
            "vars": {"package": "com.kaddington.sfrush"},
            "launch": {"activity": ".RushActivity",
                       "extras": {"free_play": "${free_play}", "difficulty": "${difficulty}",
                                  "fps": "${fps}", "resolution": "${resolution}",
                                  "rumble": "${rumble}"}},
            "options": [
                {"id": "free_play", "label": "Free play", "default": "1",
                 "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                {"id": "difficulty", "label": "Difficulty", "default": "2",
                 "values": [{"label": "Easy", "value": "1"}, {"label": "Medium", "value": "2"},
                            {"label": "Hard", "value": "3"}]},
                {"id": "fps", "label": "Frame rate", "default": "60",
                 "values": [{"label": "60 fps", "value": "60"}, {"label": "30 fps (arcade)", "value": "30"}]},
                {"id": "resolution", "label": "Resolution", "default": "native",
                 "values": [{"label": "1x (arcade)", "value": "1"}, {"label": "2x", "value": "2"},
                            {"label": "Native", "value": "native"}]},
                {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                 "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                            {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
            ]},
        # The Rock edition, from the same project. Its difficulty is the time allowed, two of the game's eight steps apart.
        "San Francisco Rush The Rock": {
            "title": "San Francisco Rush: The Rock", "subtitle": "Atari · 1997 · native port", "order": 8, "launcher": "app",
            "vars": {"package": "com.kaddington.sfrushrk"},
            "launch": {"activity": ".RushActivity",
                       "extras": {"free_play": "${free_play}", "difficulty": "${difficulty}",
                                  "fps": "${fps}", "resolution": "${resolution}",
                                  "rumble": "${rumble}"}},
            "options": [
                {"id": "free_play", "label": "Free play", "default": "1",
                 "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                {"id": "difficulty", "label": "Difficulty", "default": "2",
                 "values": [{"label": "Easy", "value": "1"}, {"label": "Medium", "value": "2"},
                            {"label": "Hard", "value": "3"}]},
                {"id": "fps", "label": "Frame rate", "default": "60",
                 "values": [{"label": "60 fps", "value": "60"}, {"label": "30 fps (arcade)", "value": "30"}]},
                {"id": "resolution", "label": "Resolution", "default": "native",
                 "values": [{"label": "1x (arcade)", "value": "1"}, {"label": "2x", "value": "2"},
                            {"label": "Native", "value": "native"}]},
                {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                 "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                            {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
            ]},
    },
    # In order of release: "order" is the year, and games of the same year go by title.
    "Namco": {
        "Final Lap": {"title": "Final Lap", "subtitle": "Namco · 1987", "order": 1987, "vars": {"set": "finallap"},
                      "launch": {"controls": FINALLAP_CONTROLS}, "options": [BRIDGE_RUMBLE]},
        "Final Lap 2": {"title": "Final Lap 2", "subtitle": "Namco · 1990", "order": 1990, "vars": {"set": "finalap2"},
                        "launch": {"controls": FINALLAP_CONTROLS}, "options": [BRIDGE_RUMBLE]},
        # The World Rev C set, renamed to what MAME 2003-Plus calls it (CABINET_NOTES.md section 17).
        "Final Lap 3": {"title": "Final Lap 3", "subtitle": "Namco · 1992", "order": 1992, "vars": {"set": "finalp3a"},
                        "launch": {"controls": FINALLAP_CONTROLS}, "options": [BRIDGE_RUMBLE]},
        # Stock FBNeo and MAME 2003-Plus don't have its board (Namco System FL); needs namcoc75.zip beside it.
        "Final Lap R": {"title": "Final Lap R", "subtitle": "Namco · 1993", "order": 1993,
                        "vars": {"set": "finalapr", "core": "fbneo_namcofl"}, "launch": {"controls": FINALLAPR_CONTROLS},
                        "options": [BRIDGE_RUMBLE]},
        # Dirt Dash runs as a native port (its own app, namco22-decompile's docs/ANDROID.md), at the panel's rate.
        "Dirt Dash": {"title": "Dirt Dash", "subtitle": "Namco · 1995 · native port", "order": 1995,
                      "launcher": "app", "vars": {"package": "com.kaddington.dirtdash"},
                      "launch": {"activity": "com.kaddington.namco22.GameActivity",
                                 "extras": {"difficulty": "${difficulty}", "free_play": "${free_play}",
                                            "rumble": "${rumble}"},
                                 "flags": ["clear_task"]},
                      # The game's own operator settings: difficulty A-D (B from the factory), and free play.
                      "options": [
                          {"id": "difficulty", "label": "Difficulty", "default": "1",
                           "values": [{"label": "Easy", "value": "0"}, {"label": "Normal", "value": "1"},
                                      {"label": "Hard", "value": "2"}, {"label": "Hardest", "value": "3"}]},
                          {"id": "free_play", "label": "Free play", "default": "1",
                           "values": [{"label": "On", "value": "1", "vars": {"coin": ""}},
                                      {"label": "Off", "value": "0", "vars": {"coin": "Insert coin (2 to play)"}}]},
                          {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                           "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                                      {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
                      ],
                      "splash": {"gas": "Gas / start", "start": "View / select", "view": "View / select", "live": "${coin}"}},
    },
    "Konami": {
        "WEC Le Mans 24": {"title": "WEC Le Mans 24", "subtitle": "Konami · 1986", "order": 1986, "vars": {"set": "wecleman"},
                           # The core sends the shaking to the Wheel Bridge (0.5), which drives the motor.
                           "launch": {"controls": {"rumble": "${rumble}"}}, "options": [BRIDGE_RUMBLE]},
        "Hot Chase": {"title": "Hot Chase", "subtitle": "Konami · 1988", "order": 1988, "vars": {"set": "hotchase"},
                      "launch": {"controls": {"rumble": "${rumble}"}}, "options": [BRIDGE_RUMBLE]},
        # GTI Club as a native port (gticlub-decomp). LIVE is the handbrake as well as the coin.
        "GTI Club": {
            "title": "GTI Club", "subtitle": "Konami · 1996 · native port", "order": 1996,
            "launcher": "app", "vars": {"package": "com.kaddington.gticlub"},
            "launch": {"activity": ".GtiActivity",
                       "extras": {"free_play": "${free_play}", "difficulty": "${difficulty}", "gears": "${gears}",
                                  "fps": "${fps}", "resolution": "${resolution}", "rumble": "${rumble}"}},
            "options": [
                {"id": "difficulty", "label": "Difficulty", "default": "2",
                 "values": [{"label": "Easy", "value": "1"}, {"label": "Medium", "value": "2"},
                            {"label": "Hard", "value": "3"}]},
                {"id": "gears", "label": "Gears", "default": "auto",
                 "values": [{"label": "Automatic", "value": "auto"}, {"label": "Manual", "value": "manual"}]},
                {"id": "free_play", "label": "Free play", "default": "1",
                 "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                 "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                            {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
                {"id": "fps", "label": "Frame rate", "default": "60",
                 "values": [{"label": "60 fps", "value": "60"}, {"label": "30 fps (arcade)", "value": "30"}]},
                {"id": "resolution", "label": "Resolution", "default": "native",
                 "values": [{"label": "1x (arcade)", "value": "1"}, {"label": "2x", "value": "2"},
                            {"label": "Native", "value": "native"}]},
            ],
            "splash": {"start": "Start / change view", "view": "Start / change view", "live": "Handbrake / coin",
                       "lever_up": "Shift down", "lever_down": "Shift up", "quit": "Press START + LIVE to quit"}},
        # Thrill Drive as a native port (thrilldrive-decomp). Its test menu has difficulties 1 to 8.
        "Thrill Drive": {
            "title": "Thrill Drive", "subtitle": "Konami · 1998 · native port", "order": 1998,
            "launcher": "app", "vars": {"package": "com.kaddington.thrilldrive"},
            "launch": {"activity": ".ThrillActivity",
                       "extras": {"difficulty": "${difficulty}", "free_play": "${free_play}",
                                  "rumble": "${rumble}", "resolution": "${resolution}"}},
            "options": [
                {"id": "difficulty", "label": "Difficulty", "default": "4",
                 "values": [{"label": {1: "1 (easiest)", 4: "4 (factory)", 8: "8 (hardest)"}.get(n, str(n)),
                             "value": str(n)} for n in range(1, 9)]},
                {"id": "free_play", "label": "Free play", "default": "1",
                 "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                {"id": "rumble", "label": "Wheel feedback", "default": "normal",
                 "values": [{"label": "Off", "value": "off"}, {"label": "Weak", "value": "weak"},
                            {"label": "Normal", "value": "normal"}, {"label": "Strong", "value": "strong"}]},
                {"id": "resolution", "label": "Resolution", "default": "native",
                 "values": [{"label": "1x (arcade)", "value": "1"}, {"label": "2x", "value": "2"},
                            {"label": "Native", "value": "native"}]},
            ],
            # The system's splash labels both ways of the lever as one, so "shifter" is cleared here.
            "splash": {"start": "Start / change view", "view": "Start / change view", "live": "Handbrake / coin",
                       "shifter": "", "lever_up": "Shift down", "lever_down": "Shift up",
                       "quit": "Press START + LIVE to quit"}},
    },
    "Taito": {
        # MAME's buttons 1-4 (RetroPad B, A, Y, X) are gas, brake, turbo and the low/high gear toggle.
        "Chase HQ": {"title": "Chase H.Q.", "subtitle": "Taito · 1988", "order": 1, "vars": {"set": "chasehq"},
                     "launch": {"controls": {"name": "Chase H.Q.", "gas": ["B"], "brake": ["A"],
                                             "shift_up": ["X"], "shift_down": ["X"], "view": ["Y"],
                                             "wheel_dpad": False, "pedal_stick": False, "rumble": "${rumble}"}},
                     "options": [BRIDGE_RUMBLE]},
        "Continental Circus": {"title": "Continental Circus", "subtitle": "Taito · 1987", "order": 2,
                               "vars": {"set": "contcirc"},
                               "launch": {"controls": {**TAITO_CONTROLS, "rumble": "${rumble}"}},
                               "options": [BRIDGE_RUMBLE]},
        # VIEW is the nitro (button 3, RetroPad Y).
        "Top Speed": {"title": "Top Speed", "subtitle": "Taito · 1987", "order": 3, "vars": {"set": "topspeed"},
                      "launch": {"controls": {**TAITO_CONTROLS, "name": "Top Speed", "view": ["Y"], "rumble": "${rumble}"}},
                      "options": [BRIDGE_RUMBLE]},
        "Side by Side": side_by_side("Side by Side", 1996, "com.kaddington.sidebyside", rumble=True),
        "Side by Side 2": side_by_side("Side by Side 2", 1997, "com.kaddington.sidebyside2"),
    },
    "Dreamcast": {
        # Flycast Lite draws none of its on-screen text, so it has the stock core, with wheel feedback.
        "18 Wheeler - American Pro Trucker (USA)": {
            "title": "18 Wheeler - American Pro Trucker", "subtitle": "USA",
            "vars": {"set": "18 Wheeler - American Pro Trucker (USA)", "core": "flycast_wheel"}},
        # Shift up is Dreamcast A and shift down is X. VIEW is B (back in the menus, picks a driver assist
        # in a race). LIVE is D-pad Down, which nothing else sends: the main menu is a vertical list.
        "f355": {"title": "F355 Challenge", "subtitle": "Passione Rossa · USA",
                 "vars": {"set": "F355 Challenge - Passione Rossa (USA)"},
                 "launch": {"controls": {"name": "F355 Challenge", "shift_up": ["Y"], "shift_down": ["B"],
                                         "live": ["DOWN"], "view": ["A"]}}},
        # Boost is Dreamcast A: the lever pulled down, and LIVE as well.
        "Hydro Thunder": {"title": "Hydro Thunder", "subtitle": "USA",
                          "vars": {"set": "Hydro Thunder (USA) (Rev 1)"},
                          "launch": {"controls": {"name": "Hydro Thunder", "live": ["B"]}}},
        # Only what differs from the system's controls. Crazy Taxi needs nothing: the lever pushed up is
        # Dreamcast B (Drive) and down is A (Reverse), as in crazytaxi.rmp.
        # starep1.rmp: thrust is Dreamcast A, brake is X, and the red shifter button is the R trigger
        # (here VIEW). LIVE is Y, since the brake has X. Its shifter is the D-pad; here it isn't.
        "Star Wars - Episode I - Racer (USA)": {
            "title": "Star Wars - Episode I - Racer", "subtitle": "USA",
            "vars": {"set": "Star Wars - Episode I - Racer (USA)"},
            "launch": {"controls": {"name": "Episode I Racer", "gas": ["B"], "brake": ["Y"],
                                    "live": ["X"], "view": ["R2"]}}},
    },
    "Naomi": {
        # Flycast reads Crazy Taxi's Drive/Reverse gears from D-pad Up/Down: the shifter
        # sends those, and the wheel no longer does.
        # It runs on Flycast Lite (supreme-runout's Flycast, built for Android and sped up for the cabinet):
        # a steady 63.6 fps, where the stock Flycast core drew 37-52.
        # The pedals send only R2/L2: Lite takes A + B (the default gas + brake) as its service shortcut
        # and hides the brake while it's held.
        "crzytaxi": {"title": "Crazy Taxi", "subtitle": "Sega · 1999",
                     "vars": {"core": "flycast_lite"},
                     "launch": {"controls": {"name": "Crazy Taxi", "gas": ["R2"], "brake": ["L2"], "shift_up": ["UP"], "shift_down": ["DOWN"],
                                             "view": [], "wheel_dpad": False}}},
        # The rest are hidden (2026-12-26): the owner wants only Crazy Taxi here. Their ROMs stay on the SD card.
        # The stock core: Flycast Lite leaves out the map and other flat pictures, as in the Dreamcast version.
        # Naomi buttons 1-3 (RetroPad B, A, Y) are the horn, low/high gear and reverse; D-pad Down is the view.
        # The core forces free play, so LIVE needn't be the coin.
        "18 Wheeler - American Pro Trucker (USA)": {
            "title": "18 Wheeler - American Pro Trucker", "subtitle": "Sega · 2000", "hidden": True,
            "vars": {"set": "18wheelr"},
            "launch": {"controls": {"name": "18 Wheeler", "gas": ["R2"], "brake": ["L2"], "shift_up": ["A"], "shift_down": ["Y"],
                                    "view": ["DOWN"], "live": ["B"], "wheel_dpad": False, "pedal_stick": False}}},
        # Naomi 2, which Flycast Lite doesn't have. The discs are <romdir>/initdexp/gds-0025a.chd and
        # initdv2j/gds-0027.chd (initdv2e, the export version 2, is a clone of initdv2j).
        "Initial D Arcade Stage": {
            "title": "Initial D Arcade Stage", "subtitle": "Sega · 2002", "hidden": True,
            "vars": {"set": "initdexp"}, "launch": {"controls": INITD_CONTROLS}},
        "Initial D Arcade Stage v2": {
            "title": "Initial D Arcade Stage Ver. 2", "subtitle": "Sega · 2002", "hidden": True,
            "vars": {"set": "initdv2e"}, "launch": {"controls": INITD_CONTROLS}},
        # Hidden: it needs several linked Naomi boards. Flycast Lite stops at "Looking for master" (f355 and
        # f355twin), and the stock core's Android build doesn't start either set.
        "f355": {"title": "F355 Challenge", "subtitle": "Sega · 1999", "hidden": True},
    },
}

# Games listed in a second system as well: system -> [(their own system, game, order there)].
COPIES = {
    "Namco": [("Atari", "polepos", 1982), ("Atari", "polrpos2", 1983),
              ("Ridge Racer", "Ridge Racer", 1993), ("Ridge Racer", "Ridge Racer 2", 1994),
              ("Ridge Racer", "Ace Driver", 1994), ("Ridge Racer", "Rave Racer", 1995),
              ("Ridge Racer", "Ace Driver Victory Lap", 1996)],
    "Atari": [("Cruisin' USA", "California Speed", 6)],
}

REGIONS = ("(USA)", "(Japan)", "(Europe)")


def console_game(stem):
    """'Gran Turismo 2 (USA) (Arcade Mode)' → title 'Gran Turismo 2 (Arcade Mode)', subtitle 'USA'."""
    title, sub = stem, ""
    for r in REGIONS:
        if r in title:
            title = title.replace(r, "").replace("  ", " ").strip()
            sub = r.strip("()")
    # The ROM file is named like the image: <romdir>/<image name>.<ext>
    return {"title": title, "subtitle": sub, "vars": {"set": stem}}


def copy_image(src, dst):
    shutil.copy2(src, dst)
    out = subprocess.run(["sips", "-g", "pixelWidth", "-g", "pixelHeight", dst], capture_output=True, text=True).stdout
    dims = [int(l.split()[-1]) for l in out.splitlines() if "pixel" in l]
    if dims and max(dims) > MAX_DIM:
        subprocess.run(["sips", "-Z", str(MAX_DIM), dst], capture_output=True)


def cut_out(src, dst, holes, outline):
    """Writes src to dst as a PNG with its light background made transparent."""
    with tempfile.TemporaryDirectory() as tmp:
        bmp = os.path.join(tmp, "i.bmp")
        # By way of a JPEG, since sips can't write a BMP from an image with a palette.
        jpg = os.path.join(tmp, "i.jpg")
        for args in (["jpeg", "-s", "formatOptions", "100", src, "--out", jpg], ["bmp", jpg, "--out", bmp]):
            subprocess.run(["sips", "-s", "format", *args], capture_output=True, check=True)
        with open(bmp, "rb") as f:
            d = f.read()
    start, w, h, bpp = (struct.unpack_from("<I", d, 10)[0], *struct.unpack_from("<ii", d, 18),
                        struct.unpack_from("<H", d, 28)[0])
    n, stride, flip, h = bpp // 8, (w * bpp // 8 + 3) & ~3, h > 0, abs(h)
    px = []
    for y in range(h):
        row = start + (h - 1 - y if flip else y) * stride
        px += [(d[i + 2], d[i + 1], d[i]) for i in range(row, row + w * n, n)]
    def near(i):
        x = i % w
        return [j for j, ok in ((i - 1, x > 0), (i + 1, x < w - 1), (i - w, i >= w), (i + w, i < w * (h - 1))) if ok]
    todo = [i for i in range(w * h) if i < w or i >= w * (h - 1) or i % w in (0, w - 1)]
    todo += [int(fy * h) * w + int(fx * w) for fx, fy in holes]
    clear = set()
    while todo:
        i = todo.pop()
        if i not in clear and min(px[i]) >= 225:
            clear.add(i)
            todo += near(i)
    out = [(*p, 255) for p in px]
    for i in clear:
        out[i] = (outline, outline, outline, 0)
    # The blended pixels along the edge: the outline's grey, as opaque as they are dark.
    edge = clear
    for _ in range(3):
        edge = {j for i in edge for j in near(i)} - clear
        for i in edge:
            grey = sum(px[i]) / 3
            if grey > outline + 8:
                out[i] = (outline, outline, outline, max(0, min(255, round(255 * (255 - grey) / (255 - outline)))))
    raw = b"".join(b"\0" + bytes(v for p in out[y * w:(y + 1) * w] for v in p) for y in range(h))
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    with open(dst, "wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
                + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))


def write_json(path, data, force):
    if os.path.exists(path) and not force:
        return False
    with open(path, "w") as f:
        json.dump(data, f, indent=2, ensure_ascii=False)
        f.write("\n")
    return True


def move_item(src, out, folder, stem, system, item, force):
    """Puts <folder>/<stem>'s image in <system> as <item>, unless the system's folder has its own."""
    def art(name, stem):
        paths = [os.path.join(src, name, stem + e) for e in (".png", ".jpg", ".jpeg", ".webp")]
        return next((p for p in paths if os.path.isfile(p)), None)
    image = art(folder, stem)
    if not image or art(system, item):
        return
    odir = os.path.join(out, "systems", system)
    os.makedirs(odir, exist_ok=True)
    logo = item + os.path.splitext(image)[1]
    copy_image(image, os.path.join(odir, logo))
    write_json(os.path.join(odir, item + ".json"), dict(GAMES[system][item], logo=logo), force)


def merged(a, b):
    """b laid over a, objects merging at every level, as Grid Start merges a game's launch over its system's."""
    return {**a, **{k: merged(a[k], v) if isinstance(v, dict) and isinstance(a.get(k), dict) else v
                    for k, v in b.items()}}


def copy_games(out, force):
    """Lists the COPIES in their second systems: images, and a sidecar with its own system's settings."""
    for system, games in COPIES.items():
        odir = os.path.join(out, "systems", system)
        if not os.path.isdir(odir):
            continue
        for home, stem, order in games:
            hdir = os.path.join(out, "systems", home)
            images = [f for f in (os.listdir(hdir) if os.path.isdir(hdir) else [])
                      if os.path.splitext(f)[0] in (stem, stem + ".background") and not f.endswith(".json")]
            logo = next((f for f in images if os.path.splitext(f)[0] == stem), None)
            if not logo:
                continue
            for f in images:
                shutil.copy2(os.path.join(hdir, f), os.path.join(odir, f))
            meta, game = SYSTEMS[home], dict(GAMES[home][stem], order=order, logo=logo)
            game.setdefault("launcher", meta["launcher"])
            for key in ("vars", "launch"):
                both = merged(meta.get(key, {}), game.get(key, {}))
                if both:
                    game[key] = both
            splash_labels.add_copy(home, stem, game)
            write_json(os.path.join(odir, stem + ".json"), game, force)
        print(f"{system}: {len(games)} games from other systems")


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    force = "--force" in sys.argv
    if len(args) != 2:
        sys.exit(__doc__)
    src, out = args
    os.makedirs(os.path.join(out, "systems"), exist_ok=True)
    write_json(os.path.join(out, "launcher.json"),
               {"title": "GRID START", "vars": GLOBAL_VARS, "launchers": LAUNCHERS}, force)
    # Moonlight's art is all in this repo, so it needs no art folder.
    for sysname in sorted({*os.listdir(src), "Moonlight"}):
        sdir = os.path.join(src, sysname)
        if not (os.path.isdir(sdir) or sysname == "Moonlight") or sysname.startswith("."):
            continue
        for (folder, stem), (system, item) in MOVED.items():
            if folder == sysname:
                move_item(src, out, folder, stem, system, item, force)
        if sysname in NOT_SYSTEMS:
            continue
        odir = os.path.join(out, "systems", sysname)
        os.makedirs(odir, exist_ok=True)
        meta = dict(SYSTEMS.get(sysname, {"launcher": "retroarch"}))
        write_json(os.path.join(odir, "system.json"), meta, force)
        known = GAMES.get(sysname, {})
        n = 0
        files = {fn: os.path.join(sdir, fn) for fn in os.listdir(sdir)} if os.path.isdir(sdir) else {}
        for system, path in OWN_ART:
            if system == sysname:
                files.setdefault(os.path.basename(path), path)
        for fn in sorted(files):
            stem, ext = os.path.splitext(fn)
            if ext.lower() not in (".png", ".jpg", ".jpeg", ".webp"):
                continue
            if stem == "cabinet" and meta.get("cabinet") == "":
                continue   # this system shows no cabinet
            if (sysname, stem) in MOVED:
                continue
            if ext.lower() != ".png" and stem + ".png" in files:
                continue   # the same picture in another format
            if (sysname, stem) in CUTOUT:
                source, fn = fn, stem + ".png"
                cut_out(files[source], os.path.join(odir, fn), *CUTOUT[sysname, stem])
            else:
                copy_image(files[fn], os.path.join(odir, fn))
            if stem in ("logo", "background", "cabinet") or meta.get("direct"):
                continue
            if stem.endswith(".background"):
                continue   # a game's own background, not a game
            game = dict(known.get(stem) or console_game(stem))
            if sysname == "Playstation" and stem in PS1_WHEEL_GAMES:
                game = merged(game, PS1_WHEEL)
            if sysname == "Dreamcast" and stem in DREAMCAST_WHEEL_GAMES:
                game = merged(game, DREAMCAST_WHEEL)
            game.setdefault("logo", fn)
            write_json(os.path.join(odir, stem + ".json"), game, force)
            n += 1
        for stem, game in known.items():   # a game with no picture of its own shows the system's logo
            if game.get("logo") == "logo.png":
                write_json(os.path.join(odir, stem + ".json"), game, force)
                n += 1
        print(f"{sysname}: {n} games" + (" (starts directly)" if meta.get("direct") else ""))
    copy_games(out, force)
    splash_labels.label(out)


if __name__ == "__main__":
    main()
