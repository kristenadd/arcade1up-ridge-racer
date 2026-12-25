#!/usr/bin/env python3
"""Makes Grid Start's controls splash (splash.png) from the cabinet's own APKs.

    make_splash.py <ridgegame.apk> <com.arcade.apk> <out.png> [--originals <folder>]

The Ridge Racer game app shows a "GAME CONTROLS" picture before each of its five games, with
the game's logo and the control labels painted in. This takes the plain Ridge Racer one out of
the app's Unity data and paints the logo, the labels and their pointer lines away, so Grid
Start can draw any game's in their place (SplashView.java, which has the matching positions).

What was behind the logo and labels comes from the stock launcher, which has the same scene
with nothing on it (icon_racer_game_background.png), matched to the splash's darker colours.

Needs: pip install UnityPy pillow numpy opencv-python-headless
--originals also saves the five pictures as they are in the app.
"""
import io
import os
import sys
import zipfile

import cv2
import numpy as np
import UnityPy
from PIL import Image

UNITY_DATA = "assets/bin/Data/data.unity3d"
SPLASH = "Ride-Racer_Game-Controls_v2"      # sic
BACKDROP = "icon_racer_game_background.png"
W, H = 1280, 960

# Painted over with the backdrop: x0, y0, x1, y1.
BACKDROP_AREAS = [
    (190, 95, 775, 328),      # the logo and its shadow
    (184, 348, 362, 412),     # START's label and line
]
# Lettering on the dark, nearly plain lower part, where only the letters are filled in from
# around them. Down here the splash is too dark to match the backdrop's colours to it.
LETTERING = [
    (1170, 552, 1252, 568),   # the shifter's "Up / Down"
    (540, 814, 900, 836),     # the note
    (648, 760, 792, 788),     # STEERING
    (906, 790, 984, 856),     # BRAKE and GAS, and their lines
]
# Pointer lines over the console and pedals, filled in from the pixels above and below them.
LINES = [(360, 399, 413, 405.5), (974, 801, 1073, 796.5), (985, 844, 1121, 838)]


def controls_pictures(apk):
    env = UnityPy.load(zipfile.ZipFile(apk).read(UNITY_DATA))
    pics = {}
    for o in env.objects:
        if o.type.name == "Texture2D":
            t = o.read()
            if "Game-Controls" in t.m_Name:
                pics[t.m_Name] = t.image.convert("RGB")
    return pics


def backdrop(apk):
    z = zipfile.ZipFile(apk)
    name = next(n for n in z.namelist() if n.endswith("/" + BACKDROP))
    return Image.open(io.BytesIO(z.read(name))).convert("RGB")


def blur(a, s):
    return cv2.GaussianBlur(a, (0, 0), s)


def match(clean, splash, known):
    """The backdrop in the splash's colours: a gain and offset for each row, from the pixels that
    are plain backdrop in both, then what's left over spread smoothly into the painted areas."""
    out = np.zeros_like(splash)
    for c in range(3):
        fit = np.zeros((H, 2))
        for y in range(H):
            rows = slice(max(0, y - 6), y + 7)
            k = known[rows]
            if k.sum() < 200:
                fit[y] = fit[y - 1] if y else (1, 0)
                continue
            x, t = clean[rows, :, c][k], splash[rows, :, c][k]
            var = x.var()
            gain = ((x * t).mean() - x.mean() * t.mean()) / var if var > 4 else 0
            fit[y] = gain, t.mean() - gain * x.mean()
        fit = cv2.GaussianBlur(fit, (1, 31), 5)
        out[:, :, c] = clean[:, :, c] * fit[:, :1] + fit[:, 1:]
    k = known.astype(np.float64)
    left = (splash - out) * k[..., None]
    weight = blur(k, 25)
    return out + blur(left, 25) / np.maximum(weight, 1e-3)[..., None]


def main():
    args = sys.argv[1:]
    originals = None
    if "--originals" in args:
        i = args.index("--originals")
        originals = args[i + 1]
        del args[i:i + 2]
    if len(args) != 3:
        sys.exit(__doc__)
    game, launcher, dest = args
    pics = controls_pictures(game)
    if originals:
        os.makedirs(originals, exist_ok=True)
        for name, im in pics.items():
            im.save(os.path.join(originals, name + ".png"))
    splash = np.asarray(pics[SPLASH], np.float64)
    clean = np.asarray(backdrop(launcher).resize((W, H)), np.float64)

    paint = np.zeros((H, W))
    for x0, y0, x1, y1 in BACKDROP_AREAS:
        paint[y0:y1, x0:x1] = 1
    known = cv2.dilate(paint, np.ones((9, 9))) == 0
    known[:, :182] = False          # the Arcade1Up strip
    known[315:, 345:1140] = False   # the console and wheel (and their shadow), and below
    known[470:] = False             # nothing is painted over with the backdrop this far down
    known[25:70, 525:800] = False   # GAME CONTROLS
    known[210:330, 930:1125] = False   # power and volume
    filled = match(clean, splash, known)
    soft = np.clip(blur(paint, 1.5), 0, 1)
    soft[paint > 0] = np.maximum(soft[paint > 0], 0.999)
    soft[331:, 364:1125][:340] = 0       # never over the console
    out = splash * (1 - soft[..., None]) + filled * soft[..., None]

    out = np.clip(out, 0, 255).astype(np.uint8)
    letters = np.zeros((H, W), np.uint8)
    for x0, y0, x1, y1 in LETTERING:
        area = out[y0:y1, x0:x1].astype(int).max(axis=2)
        around = cv2.medianBlur(area.astype(np.uint8), 31).astype(int)
        letters[y0:y1, x0:x1] = (area > around + 10) * 255
    letters = cv2.dilate(letters, np.ones((7, 7)))
    letters[:549, 1170:] = 0     # not the shifter's icon
    letters[790:856, 985:] = 0   # nor the pedals
    out = cv2.inpaint(out, letters, 5, cv2.INPAINT_TELEA)
    for x0, y0, x1, y1 in LINES:
        for x in range(int(x0), int(x1) + 1):
            y = round(y0 + (y1 - y0) * (x - x0) / (x1 - x0))
            top, bottom = out[y - 4, x].astype(float), out[y + 4, x].astype(float)
            for i in range(-3, 4):
                out[y + i, x] = top + (bottom - top) * (i + 4) / 8
    Image.fromarray(out).save(dest, optimize=True)
    print("wrote", dest)


if __name__ == "__main__":
    main()
