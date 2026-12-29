#!/usr/bin/env python3
"""Développe des rafales RAW publiées par Google avec le moteur de l'app, à côté du résultat de Google.

Usage : compare_hdrplus.py <develop_burst> <dossier de sortie> [nombre de rafales, ou leurs noms]

Les rafales viennent du jeu de données HDR+ (Hasinoff et al., « Burst photography for high dynamic range and low-light imaging on
mobile cameras », SIGGRAPH Asia 2016), sous licence CC BY-SA 4.0 : https://hdrplusdata.org. Elles datent de 2016 et 2017.
Les images côte à côte sont des œuvres dérivées, sous la même licence.
"""
import json
import pathlib
import subprocess
import sys
import tempfile
import urllib.parse
import urllib.request

import cv2
import numpy as np
import rawpy
import tifffile

BUCKET = "hdrplusdata"
ROOT = "20171106_subset"
MOST_FRAMES = 8


def listing(prefix, delimiter="/"):
    """Dossiers et fichiers du jeu de données sous ce préfixe."""
    folders, files, token = [], [], ""
    while True:
        query = urllib.parse.urlencode({"prefix": prefix, "delimiter": delimiter, "maxResults": 1000, **({"pageToken": token} if token else {})})
        with urllib.request.urlopen(f"https://storage.googleapis.com/storage/v1/b/{BUCKET}/o?{query}") as answer:
            page = json.load(answer)
        folders += page.get("prefixes", [])
        files += [item["name"] for item in page.get("items", [])]
        token = page.get("nextPageToken", "")
        if not token:
            return folders, files


def fetch(name, folder):
    path = pathlib.Path(folder) / pathlib.PurePosixPath(name).name
    urllib.request.urlretrieve(f"https://storage.googleapis.com/{BUCKET}/{urllib.parse.quote(name)}", path)
    return path


def shaded(raw, shading):
    """Valeurs du capteur de 0 à 1, noir retiré et coins éclaircis, comme les donne le Xperia."""
    pixels = raw.raw_image_visible.astype(np.float32)
    pattern = raw.raw_pattern
    black = np.array(raw.black_level_per_channel, np.float32)
    height, width = pixels.shape
    for y in range(2):
        for x in range(2):
            color = pattern[y][x]
            plane = (pixels[y::2, x::2] - black[color]) / (raw.white_level - black[color])
            if shading is not None:
                # Quatre cartes : rouge, vert des lignes rouges, vert des lignes bleues, bleu.
                index = {0: 0, 2: 3}.get(color if color != 3 else 1, None)
                if index is None:
                    index = 1 if 0 in pattern[y] else 2
                plane = plane * cv2.resize(shading[..., index], (plane.shape[1], plane.shape[0]), interpolation=cv2.INTER_LINEAR)
            pixels[y::2, x::2] = plane
    return pixels[: height // 4 * 4, : width // 4 * 4]


def shading_map(path):
    """Éclaircissement des coins : rouge, les deux verts, bleu, sur une petite grille."""
    values = tifffile.imread(path).astype(np.float32)
    return np.moveaxis(values, 0, -1) if values.shape[0] == 4 else values


def light(image, share=50):
    """Lumière que montre l'image, en linéaire : la médiane, ou une autre part des pixels."""
    small = cv2.cvtColor(cv2.resize(image, None, fx=0.125, fy=0.125, interpolation=cv2.INTER_AREA), cv2.COLOR_BGR2GRAY)
    return (np.percentile(small, share) / 255) ** 2.2


def develop(tool, burst, folder, out):
    _, files = listing(f"{ROOT}/bursts/{burst}/")
    reference = int(fetch(next(n for n in listing(f"{ROOT}/results_20171023/{burst}/")[1] if n.endswith("reference_frame.txt")), folder).read_text())
    google = cv2.imread(str(fetch(f"{ROOT}/results_20171023/{burst}/final.jpg", folder)))
    matrix = np.loadtxt(fetch(f"{ROOT}/bursts/{burst}/rgb2rgb.txt", folder), delimiter=None if "," not in (folder / "rgb2rgb.txt").read_text() else ",").reshape(-1)[:9]
    frames = sorted(n for n in files if n.endswith(".dng"))
    order = [reference] + [i for i in range(len(frames)) if i != reference]
    order = order[:1] + sorted(order[1:], key=lambda i: abs(i - reference))[: MOST_FRAMES - 1]
    lines, gains, size, flip, pattern = [], None, None, 0, ""
    for rank, index in enumerate(order):
        path = fetch(frames[index], folder)
        maps = [n for n in files if n.endswith(".tiff") and pathlib.PurePosixPath(n).stem.split("_N")[-1] == path.stem.split("_N")[-1]]
        shading = shading_map(fetch(maps[0], folder)) if maps else None
        with rawpy.imread(str(path)) as raw:
            pixels = shaded(raw, shading)
            if rank == 0:
                balance = np.array(raw.camera_whitebalance[:3], np.float32)
                gains, size, flip = balance / balance[1], pixels.shape, raw.sizes.flip
                pattern = "".join("RGBG"[raw.raw_pattern[y][x]] for y in range(2) for x in range(2))
        (np.clip(pixels, 0, 1) * 65535 + 0.5).astype("<u2").tofile(folder / f"{rank}.raw")
        path.unlink()
        lines.append(f"1 {folder / f'{rank}.raw'}")
    listing_file = folder / "rafale.txt"
    listing_file.write_text(f"{size[1]} {size[0]} {pattern} 0 65535 2e-4 1e-6\n" + " ".join(map(str, gains)) + "\n" + " ".join(map(str, matrix)) + "\n" + "\n".join(lines) + "\n")
    # Google sous-expose pour garder le ciel : on cherche l'exposition qui donne la même clarté moyenne, pour ne comparer que le reste.
    gain = 1.0
    for _ in range(6):
        done = subprocess.run([tool, listing_file, folder / "sortie.ppm", "auto", "naturel", f"gain={gain:.3f}"], capture_output=True, text=True, check=True)
        ours = cv2.imread(str(folder / "sortie.ppm"))
        gap = light(google) / light(ours)
        if abs(gap - 1) < 0.04:
            break
        gain = float(np.clip(gain * gap**1.6, 0.05, 24))
    turn = {3: cv2.ROTATE_180, 5: cv2.ROTATE_90_COUNTERCLOCKWISE, 6: cv2.ROTATE_90_CLOCKWISE}.get(flip)
    if turn is not None:
        ours = cv2.rotate(ours, turn)
    print(f"{burst} : {len(order)} images, exposition ×{gain:.2f} ; {done.stdout.strip()}", flush=True)
    for name, image in (("Google", google), ("app", ours)):
        levels = " ".join(f"{255 * light(image, share) ** (1 / 2.2):.0f}" for share in (1, 5, 25, 50, 75, 95, 99))
        vivid = cv2.cvtColor(cv2.resize(image, None, fx=0.125, fy=0.125, interpolation=cv2.INTER_AREA), cv2.COLOR_BGR2LAB).astype(np.float32)[..., 1:] - 128
        print(f"    {name:6} niveaux à 1, 5, 25, 50, 75, 95, 99 % : {levels} ; couleur {np.hypot(vivid[..., 0], vivid[..., 1]).mean():.1f}", flush=True)
    height = 900
    pair = [cv2.resize(image, (round(image.shape[1] * height / image.shape[0]), height), interpolation=cv2.INTER_AREA) for image in (google, ours)]
    cv2.imwrite(str(out / f"{burst}.jpg"), np.concatenate([pair[0], np.full((height, 12, 3), 255, np.uint8), pair[1]], 1), [cv2.IMWRITE_JPEG_QUALITY, 80])
    # Le milieu à taille réelle : le détail et le bruit ne se jugent pas sur une image réduite.
    crops = []
    for image in (google, ours):
        y, x = image.shape[0] // 2, image.shape[1] // 2
        crops.append(image[y - 300 : y + 300, x - 400 : x + 400])
    if all(crop.shape == (600, 800, 3) for crop in crops):
        cv2.imwrite(str(out / f"{burst}-detail.jpg"), np.concatenate([crops[0], np.full((600, 12, 3), 255, np.uint8), crops[1]], 1), [cv2.IMWRITE_JPEG_QUALITY, 85])


def main():
    tool, out = pathlib.Path(sys.argv[1]).resolve(), pathlib.Path(sys.argv[2])
    out.mkdir(parents=True, exist_ok=True)
    wanted = sys.argv[3:] or ["6"]
    if wanted[0].isdigit():
        folders, _ = listing(f"{ROOT}/bursts/")
        names = [folder.rstrip("/").split("/")[-1] for folder in folders]
        # Réparties sur tout le jeu : jour, contre-jour, intérieur et nuit s'y suivent.
        wanted = [names[int((i + 0.5) * len(names) / int(wanted[0]))] for i in range(int(wanted[0]))]
    for burst in wanted:
        with tempfile.TemporaryDirectory() as folder:
            develop(tool, burst, pathlib.Path(folder), out)


if __name__ == "__main__":
    main()
