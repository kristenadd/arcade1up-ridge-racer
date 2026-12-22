#!/usr/bin/env python3
"""Builds Grid Start's content folder from an art folder.

    make_content.py <art folder> <out folder> [--force]

The art folder has one folder per system, holding logo.png, background.png,
cabinet.png (all optional) and one logo image per game. This copies the images
(shrinking any over 1600 px, since the cabinet has about 1 GB of RAM) and
writes launcher.json, each system.json and each game's sidecar <game>.json.
Existing JSON files are kept unless --force is given, so hand edits survive.
"""
import json
import os
import shutil
import subprocess
import sys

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

KEISHO_DIFF = ["easy", "normal", "hard", "hardest"]
DIFF_LABEL = {"veryeasy": "Very Easy", "easy": "Easy", "normal": "Normal", "hard": "Hard", "hardest": "Hardest"}


def difficulty(values, default="normal"):
    return {
        "id": "difficulty",
        "label": "Difficulty",
        "default": default,
        "values": [{"label": DIFF_LABEL[v], "value": v} for v in values],
    }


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
    "Sega Model 2": {"order": 2, "subtitle": "Keisho", "launcher": "keisho", "cabinet": ""},
    "Outrun": {"order": 3, "name": "Out Run", "subtitle": "FBNeo", "launcher": "retroarch", "cabinet_in_games": True,
               "vars": {"romdir": "${ra_roms}/arcade", "core": "fbneo"}},
    # The OutRun 2006 Android port, started directly. Like Ridge Racer, Grid Start's
    # ReturnWatcher brings it back when START + LIVE are held for a second.
    "OutRun2006 Coast 2 Coast": {
        "order": 4, "name": "OutRun 2006", "subtitle": "Coast 2 Coast", "direct": True,
        "launch": {"package": "org.outrun.android", "activity": "org.outrun.android.OutRunActivity",
                   "flags": ["clear_task"],
                   "return": {"packages": ["org.outrun.android"],
                              "hold": ["START", "LIVE"], "hold_ms": 1000}},
    },
    # The native recompiled ports (midv-recomp), an app per game. No clear_task: a game left
    # with the Home button is still running, and picking it again goes back to it.
    "Cruisin' USA": {"order": 5, "name": "Cruis'n", "subtitle": "Midway V-Unit", "launcher": "app",
                     "launch": {"activity": "com.kaddington.midvrecomp.MidvActivity",
                                "extras": {"free_play": "${free_play}", "difficulty": "${difficulty}",
                                           "attract_sound": "1"}}},
    "Atari": {"order": 6, "subtitle": "FBNeo / MAME 2003-Plus", "launcher": "retroarch", "cabinet": "",
              "vars": {"romdir": "${ra_roms}/arcade", "core": "fbneo"}},
    "Naomi": {"order": 7, "subtitle": "Flycast", "launcher": "retroarch",
              "vars": {"romdir": "${ra_roms}/naomi", "core": "flycast"}},
    "Dreamcast": {"order": 8, "subtitle": "Flycast", "launcher": "retroarch",
                  "vars": {"romdir": "${ra_roms}/dreamcast", "core": "flycast", "ext": "chd"}},
    # Every PS1 game uses a neGcon (set by the PCSX-ReARMed remap's device type): twist and
    # I/II come from the analog sticks, so the bridge sends no digital gas or brake, the
    # shifter is neGcon A (shift up) and B (RetroPad X), and the wheel isn't a D-pad.
    "Playstation": {"order": 9, "name": "PlayStation", "subtitle": "PCSX ReARMed", "launcher": "retroarch",
                    "vars": {"romdir": "${ra_roms}/psx", "core": "pcsx_rearmed", "ext": "chd"},
                    "launch": {"controls": {"name": "PS1 neGcon", "gas": [], "brake": [],
                                            "shift_up": ["A"], "shift_down": ["X"], "view": ["A"],
                                            "wheel_dpad": False}}},
    # RetroArch with no core or ROM opens its menu, using the cabinet's config.
    "Retroarch": {
        "order": 10, "name": "RetroArch", "subtitle": "Menu", "direct": True,
        "launch": {"package": "com.retroarch.ra32",
                   "activity": "com.retroarch.browser.retroactivity.RetroActivityFuture",
                   "action": "android.intent.action.MAIN",
                   "extras": {"CONFIGFILE": "${ra_config}"},
                   "flags": ["clear_task", "clear_top"]},
    },
    # The cabinet's own launcher, at the activity it starts from as HOME.
    # clear_task: start it fresh each time rather than stacking another home screen.
    "Arcade1Up Launcher": {
        "order": 11, "subtitle": "The cabinet's own menu", "direct": True,
        "launch": {"package": "com.arcade", "activity": "com.arcade.activity.legal.LegalActivity",
                   "flags": ["clear_task"],
                   # Grid Start's ReturnWatcher: how to get back from a launcher it can't change.
                   "return": {"packages": ["com.arcade", "com.arcade1up.RidgeRacer_en"],
                              "hold": ["START", "LIVE"], "hold_ms": 1000,
                              "brake_on": ["com.arcade/.activity.RacerGameHomeActivity"],
                              "close": True}},
    },
}
SYSTEMS.update(SYSTEMS_REST)

# Images in one system's art folder that are a system of their own: the image becomes that
# system's logo, over the folder's background. A folder with the system's name wins.
OWN_SYSTEM = {("Ridge Racer", "Arcade1Up Launcher"): "Arcade1Up Launcher"}

# The V-Unit games' operator settings: difficulty as in their service menus (0-9, Off Road Challenge
# 0-10), each with its own factory value.
def vunit_options(normal, top=9):
    names = {0: "0 (easiest)", normal: f"{normal} (normal)", top: f"{top} (hardest)"}
    return [{"id": "free_play", "label": "Free play", "default": "1",
             "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
            {"id": "difficulty", "label": "Difficulty", "default": str(normal),
             "values": [{"label": names.get(n, str(n)), "value": str(n)} for n in range(top + 1)]}]


# Arcade games, by image name. "set" when the ROM set differs from the image name.
GAMES = {
    "Ridge Racer": RIDGE_GAMES,
    "Sega Model 2": {
        "daytona": {"title": "Daytona USA", "subtitle": "Sega · 1994", "order": 1, "options": [difficulty(KEISHO_DIFF)]},
        "srally": {"title": "Sega Rally Championship", "subtitle": "Sega · 1995", "order": 2,
                   "vars": {"set": "srallyc"}, "options": [difficulty(KEISHO_DIFF)]},
        "indy500": {"title": "INDY 500", "subtitle": "Sega · 1995", "order": 3,
                    "options": [difficulty(["veryeasy"] + KEISHO_DIFF)]},
        "stcc": {"title": "Sega Touring Car Championship", "subtitle": "Sega · 1996", "order": 4,
                 "options": [difficulty(KEISHO_DIFF)]},
        "vr": {"title": "Virtua Racing", "subtitle": "Sega · 1992 · Model 1", "order": 5, "options": [difficulty(KEISHO_DIFF)]},
    },
    "Outrun": {
        "outrun": {"title": "Out Run", "subtitle": "Sega · 1986", "order": 1},
        "toutrun3": {"title": "Turbo Out Run", "subtitle": "Sega · 1989", "order": 2},
        # MAME 2003-Plus reads Power Drift's pedals as R (Pedal 1) and L (Pedal 2), on/off,
        # and its gear as a toggle on B; the Wheel Bridge sends them there for this game.
        # mame2003_plus_mt: MAME 2003-Plus with the Y Board drawing split across all four
        # cores (see CABINET_NOTES §12), installed via RetroArch's "Install or Restore a Core".
        "pdrift": {"title": "Power Drift", "subtitle": "Sega · 1988", "order": 3, "vars": {"core": "mame2003_plus_mt"},
                   "launch": {"controls": {"name": "Power Drift (MAME)", "gas": ["R"], "brake": ["L"],
                                           "shift_up": ["B"], "shift_down": ["B"], "view": ["B"],
                                           "wheel_dpad": False}}},
        # Rad Mobile runs as a native port (its own app).
        "radm": {"title": "Rad Mobile", "subtitle": "Sega · 1990 · native port", "order": 4,
                 "logo": "radm.png", "launcher": "app",
                 "vars": {"package": "io.github.radmobile"},
                 "launch": {"activity": ".RadMobileActivity",
                            "extras": {"region": "${region}", "free_play": "${free_play}",
                                       "difficulty": "${difficulty}"},
                            "flags": ["clear_task"]},
                 "options": [
                     {"id": "region", "label": "Version", "default": "world",
                      "values": [{"label": "World (km/h)", "value": "world"}, {"label": "US (mph)", "value": "us"}]},
                     {"id": "free_play", "label": "Free play", "default": "1",
                      "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                     {"id": "difficulty", "label": "Difficulty", "default": "8",
                      "values": [{"label": {4: "4 (easiest)", 8: "8 (normal)", 12: "12 (hardest)"}.get(n, str(n)),
                                  "value": str(n)} for n in range(4, 13)]},
                 ]},
        "radr": {"title": "Rad Rally", "subtitle": "Sega · 1991", "order": 5},
        # OutRunners runs as a native recompiled port (its own app), at full speed;
        # FBNeo only reached 40-41 fps.
        "orunners": {"title": "OutRunners", "subtitle": "Sega · 1992 · native port", "order": 6,
                     "logo": "orunners.png", "launcher": "app",
                     "vars": {"package": "io.github.cheviman.outrunners"},
                     "launch": {"activity": ".OutRunnersActivity",
                                "extras": {"free_play": "${free_play}", "difficulty": "${difficulty}",
                                           "time": "${time}", "region": "${region}"},
                                "flags": ["clear_task"]},
                     "options": [
                         {"id": "region", "label": "Region", "default": "world",
                          "values": [{"label": "World (km/h)", "value": "world"}, {"label": "USA (mph)", "value": "usa"},
                                     {"label": "Japan", "value": "japan"}]},
                         {"id": "free_play", "label": "Free play", "default": "1",
                          "values": [{"label": "On", "value": "1"}, {"label": "Off", "value": "0"}]},
                         {"id": "difficulty", "label": "Difficulty", "default": "4",
                          "values": [{"label": name, "value": str(n)} for n, name in enumerate(
                              ["Easiest", "Easier", "Easy", "Normal", "Hard", "Harder", "Very Hard", "Hardest"], 1)]},
                         {"id": "time", "label": "Time limit", "default": "0",
                          "values": [{"label": l, "value": v} for l, v in
                                     [("-5 s", "-5"), ("-3 s", "-3"), ("Normal", "0"), ("+3 s", "3"), ("+5 s", "5")]]},
                     ]},
    },
    "Cruisin' USA": {
        "crusnusa": {"title": "Cruis'n USA", "subtitle": "Midway · 1994", "order": 1,
                     "vars": {"package": "com.kaddington.midvrecomp.usa"}, "options": vunit_options(5)},
        "crusnwld": {"title": "Cruis'n World", "subtitle": "Midway · 1996", "order": 2,
                     "vars": {"package": "com.kaddington.midvrecomp.world"}, "options": vunit_options(3)},
        "offroadc": {"title": "Off Road Challenge", "subtitle": "Midway · 1997", "order": 3,
                     "vars": {"package": "com.kaddington.midvrecomp.offroad"}, "options": vunit_options(5, 10)},
    },
    "Atari": {
        "polepos": {"title": "Pole Position", "subtitle": "Namco / Atari · 1982", "order": 1},
        "polrpos2": {"title": "Pole Position II", "subtitle": "Namco / Atari · 1983", "order": 2, "vars": {"set": "polepos2"}},
        "roadblst": {"title": "RoadBlasters", "subtitle": "Atari · 1987", "order": 3, "vars": {"core": "mame2003_plus"}},
        "harddriv": {"title": "Hard Drivin'", "subtitle": "Atari · 1989", "order": 4, "vars": {"core": "mame2003_plus"}},
        "racedriv": {"title": "Race Drivin'", "subtitle": "Atari · 1990", "order": 5, "vars": {"core": "mame2003_plus"}},
    },
    "Naomi": {
        # Flycast reads Crazy Taxi's Drive/Reverse gears from D-pad Up/Down: the shifter
        # sends those, and the wheel no longer does.
        "crzytaxi": {"title": "Crazy Taxi", "subtitle": "Sega · 1999",
                     "launch": {"controls": {"name": "Crazy Taxi", "shift_up": ["UP"], "shift_down": ["DOWN"],
                                             "view": [], "wheel_dpad": False}}},
    },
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


def write_json(path, data, force):
    if os.path.exists(path) and not force:
        return False
    with open(path, "w") as f:
        json.dump(data, f, indent=2, ensure_ascii=False)
        f.write("\n")
    return True


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    force = "--force" in sys.argv
    if len(args) != 2:
        sys.exit(__doc__)
    src, out = args
    os.makedirs(os.path.join(out, "systems"), exist_ok=True)
    write_json(os.path.join(out, "launcher.json"),
               {"title": "GRID START", "vars": GLOBAL_VARS, "launchers": LAUNCHERS}, force)
    for sysname in sorted(os.listdir(src)):
        sdir = os.path.join(src, sysname)
        if not os.path.isdir(sdir) or sysname.startswith("."):
            continue
        odir = os.path.join(out, "systems", sysname)
        os.makedirs(odir, exist_ok=True)
        meta = dict(SYSTEMS.get(sysname, {"launcher": "retroarch"}))
        write_json(os.path.join(odir, "system.json"), meta, force)
        known = GAMES.get(sysname, {})
        n = 0
        for fn in sorted(os.listdir(sdir)):
            stem, ext = os.path.splitext(fn)
            if ext.lower() not in (".png", ".jpg", ".jpeg", ".webp"):
                continue
            if stem == "cabinet" and meta.get("cabinet") == "":
                continue   # this system shows no cabinet
            own = OWN_SYSTEM.get((sysname, stem))
            if own:
                if not os.path.isdir(os.path.join(src, own)):
                    own_dir = os.path.join(out, "systems", own)
                    os.makedirs(own_dir, exist_ok=True)
                    write_json(os.path.join(own_dir, "system.json"), dict(SYSTEMS[own]), force)
                    copy_image(os.path.join(sdir, fn), os.path.join(own_dir, "logo.png"))
                    bg = os.path.join(sdir, "background.png")
                    if os.path.isfile(bg):
                        copy_image(bg, os.path.join(own_dir, "background.png"))
                continue
            copy_image(os.path.join(sdir, fn), os.path.join(odir, fn))
            if stem in ("logo", "background", "cabinet") or meta.get("direct"):
                continue
            game = dict(known.get(stem) or console_game(stem))
            game.setdefault("logo", fn)
            write_json(os.path.join(odir, stem + ".json"), game, force)
            n += 1
        print(f"{sysname}: {n} games" + (" (starts directly)" if meta.get("direct") else ""))


if __name__ == "__main__":
    main()
