#!/usr/bin/env python3
"""What each game's controls do, for Grid Start's controls splash.

    splash_labels.py <content folder>

adds ShowSplashscreen and the "splash" labels to a content folder's JSON files (launcher.json,
system.json and the games'), and touches nothing else in them. A file that already has either
keeps its own. make_content.py ends by doing the same.

Labels: steering, gas, brake, start, view, live, lever_up, lever_down (or shifter, one label for
both), quit, note. A game's labels are laid over its system's, and those over launcher.json's.
"" leaves a control unlabelled. logo_outline: true puts a pale edge around a logo that gets lost
in the blue sky.
"""
import json
import os
import sys

# The shifter works like a sequential gearbox: pulled down shifts up. A few games don't.
TOP = {"steering": "Steering", "gas": "Gas", "brake": "Brake", "start": "Start",
       "lever_up": "Shift down", "lever_down": "Shift up", "quit": "Hold START + LIVE to quit"}
COIN = {"live": "Insert coin"}
ARCADE = {"view": "Change view", **COIN}
LOW_HIGH = {"lever_up": "Low gear", "lever_down": "High gear"}
HIGH_LOW = {"lever_up": "High gear", "lever_down": "Low gear"}
RETROARCH = {"quit": "Press START + LIVE to quit"}
TAXI = {"lever_up": "Drive", "lever_down": "Reverse"}

# System: (ShowSplashscreen, labels). None = as launcher.json says.
SYSTEMS = {
    "Ridge Racer": (False, {}),     # the game app shows its own
    "Settings": (False, {}),        # not games
    "Sega Model 1": (None, ARCADE),
    "Sega Model 2": (None, ARCADE),
    "Sega Model 3": (None, ARCADE),
    "Cruisin' USA": (None, ARCADE),
    "Outrun": (None, COIN),
    "OutRun2006 Coast 2 Coast": (None, {"view": "Change view", "live": "Y button", "lever_up": "Shift up",
                                        "lever_down": "Shift down", "logo_outline": True}),
    # What a button does is up to the PC game, so these name the gamepad's.
    "Moonlight": (None, {"steering": "Left stick", "gas": "ZR", "brake": "ZL", "start": "Start", "live": "Select",
                         "view": "Y button", "lever_up": "L (shift down)", "lever_down": "R (shift up)",
                         "quit": "Hold START + LIVE to leave a stream"}),
    "Atari": (None, COIN),
    "Konami": (None, {**RETROARCH, "live": "", "view": "Change gear", "shifter": "Change gear",
                      "lever_up": "", "lever_down": ""}),
    "Taito": (None, {**RETROARCH, "live": ""}),
    "Naomi": (None, RETROARCH),
    # What the console's buttons do differs by game, so these name the button.
    "Dreamcast": (None, {**RETROARCH, "view": "Y button", "live": "X button",
                         "lever_up": "B button", "lever_down": "A button"}),
    "Playstation": (None, {**RETROARCH, "view": "B button", "live": "A button",
                           "lever_up": "Shift down (L)", "lever_down": "Shift up (R)"}),
}

POLEPOS = {**RETROARCH, "view": "Change gear", "lever_up": "Change gear", "lever_down": ""}
FINALLAP = {**RETROARCH, "start": "Start, then gas", "live": "", "view": "Change gear", "shifter": "Change gear",
            "lever_up": "", "lever_down": ""}
INITD = {"view": "Change view"}
DRIVIN = {"start": "Ignition key (hold)", "view": "Abort"}
WIPEOUT = {"lever_up": "L button", "lever_down": "R button"}

GAMES = {
    ("Sega Model 3", "Sega Rally 2"): {"live": "Handbrake"},
    ("Cruisin' USA", "offroadc"): {"start": "Start / Nitro"},
    ("Cruisin' USA", "California Speed"): {"live": "Coin / radio"},
    ("Outrun", "outrun"): {"view": "Change view", **LOW_HIGH},
    ("Outrun", "toutrun3"): {"view": "Turbo", **LOW_HIGH},
    ("Outrun", "orunners"): {"view": "DJ (music)", "lever_up": "Shift up", "lever_down": "Shift down"},
    ("Outrun", "pdrift"): HIGH_LOW,
    ("Outrun", "radm"): {"view": "Lights", "shifter": "Wiper"},
    ("Outrun", "radr"): HIGH_LOW,
    ("Outrun", "smgp"): {**RETROARCH, "view": "", "live": ""},
    ("Taito", "Chase HQ"): {"view": "Turbo", "shifter": "Change gear", "lever_up": "", "lever_down": ""},
    ("Taito", "Continental Circus"): {"start": "Start, then gas", "view": "Change gear", "shifter": "Change gear",
                                      "lever_up": "", "lever_down": "", "logo_outline": True},
    ("Taito", "Top Speed"): {"view": "Nitro", "shifter": "Change gear", "lever_up": "", "lever_down": "",
                             "logo_outline": True},
    ("Atari", "polepos"): POLEPOS,
    ("Atari", "polrpos2"): POLEPOS,
    ("Namco", "Final Lap"): FINALLAP,
    ("Namco", "Final Lap 2"): FINALLAP,
    ("Namco", "Final Lap 3"): FINALLAP,
    ("Namco", "Final Lap R"): FINALLAP,
    ("Atari", "roadblst"): {**RETROARCH, "brake": "", "view": "Fire", "shifter": "Special weapon"},
    ("Atari", "harddriv"): DRIVIN,
    ("Atari", "racedriv"): DRIVIN,
    ("Atari", "San Francisco Rush Extreme Racing"): {"start": "Start / reset car", "view": "Change view / more cars", "live": "Coin / music",
                                      "lever_up": "Shift down / reverse", "lever_down": "Shift up"},
    ("Atari", "San Francisco Rush The Rock"): {"start": "Start / reset car", "view": "Change view / more cars / mirror track", "live": "Coin / music",
                                               "lever_up": "Shift down / reverse", "lever_down": "Shift up"},
    ("Naomi", "crzytaxi"): {**COIN, **TAXI},
    ("Naomi", "18 Wheeler - American Pro Trucker (USA)"):
        {"view": "Change view", "live": "Horn", "lever_up": "Low / high", "lever_down": "Reverse"},
    ("Naomi", "Initial D Arcade Stage"): INITD,
    ("Naomi", "Initial D Arcade Stage v2"): INITD,
    ("Dreamcast", "Crazy Taxi (USA)"): TAXI,
    ("Dreamcast", "Star Wars - Episode I - Racer (USA)"): {"gas": "Thrust", "view": "R trigger", "live": "Y button"},
    ("Dreamcast", "f355"): {"view": "Back / pick assist", "live": "Menu down", "lever_up": "Shift down",
                            "lever_down": "Shift up"},
    ("Dreamcast", "Hydro Thunder"): {"view": "Change view", "live": "Boost", "lever_up": "Back (menus)",
                                     "lever_down": "Boost"},
    ("Playstation", "WipEout (USA)"): WIPEOUT,
    ("Playstation", "Wipeout XL (USA)"): WIPEOUT,
    ("Playstation", "WipEout 3 (USA)"): WIPEOUT,
}


def add(data, show, labels):
    """Adds what's missing to a file's data. True if that changed it."""
    before = len(data)
    if show is not None:
        data.setdefault("ShowSplashscreen", show)
    if labels:
        data.setdefault("splash", dict(labels))
    return len(data) != before


def add_launcher(data):
    return add(data, True, TOP)


def add_system(name, data):
    return add(data, *SYSTEMS.get(name, (None, {})))


def add_game(system, stem, data):
    return add(data, None, GAMES.get((system, stem)))


def add_copy(system, stem, data):
    """For a game also listed in another system: its own system's settings and labels, then its own."""
    show, labels = SYSTEMS.get(system, (None, {}))
    return add(data, show, {**labels, **GAMES.get((system, stem), {})})


def update(path, change):
    with open(path, encoding="utf-8") as f:
        data = json.load(f)
    if change(data):
        with open(path, "w", encoding="utf-8") as f:
            json.dump(data, f, indent=2, ensure_ascii=False)
            f.write("\n")
        print("labelled", path)


def label(root):
    update(os.path.join(root, "launcher.json"), add_launcher)
    systems = os.path.join(root, "systems")
    for name in sorted(os.listdir(systems)):
        folder = os.path.join(systems, name)
        if not os.path.isdir(folder):
            continue
        for fn in sorted(os.listdir(folder)):
            stem, ext = os.path.splitext(fn)
            if ext != ".json" or fn.startswith("."):
                continue
            if stem == "system":
                update(os.path.join(folder, fn), lambda d: add_system(name, d))
            else:
                update(os.path.join(folder, fn), lambda d: add_game(name, stem, d))


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    label(sys.argv[1])
