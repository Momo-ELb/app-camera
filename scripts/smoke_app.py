"""Essaie l'APK livré, optimisé par R8, sur l'émulateur : le test end-to-end ne couvre que la version de débogage.

Installe l'app en français et s'en sert comme un utilisateur : accueil, aides, photo, réglages. Vérifie que la photo est dans
la galerie et qu'aucune erreur n'a fermé l'app. Garde une capture de chaque écran dans e2e/.

Usage : python3 scripts/smoke_app.py out/app/Camera-x.y.z.apk
"""
import re
import subprocess
import sys
import time

PACKAGE = "be.elbejjati.camera"
PICTURES = "content://media/external/images/media"


def adb(*arguments, binary=False):
    result = subprocess.run(["adb", *arguments], capture_output=True, check=False)
    return result.stdout if binary else result.stdout.decode(errors="replace")


def fail(message):
    capture("echec")
    sys.exit(f"::error::{message}")


def capture(name):
    with open(f"e2e/livre-{name}.png", "wb") as target:
        target.write(adb("exec-out", "screencap", "-p", binary=True))


def screen():
    """Contenu de l'écran. Vide tant que l'affichage bouge trop pour être lu."""
    adb("shell", "rm", "-f", "/sdcard/screen.xml")
    adb("shell", "uiautomator", "dump", "/sdcard/screen.xml")
    return adb("shell", "cat", "/sdcard/screen.xml")


def wait_for(words, seconds=60):
    """Attend un texte ou une description qui commence par [words], et rend sa place."""
    end = time.time() + seconds
    pattern = re.compile(rf'(?:text|content-desc)="{re.escape(words)}[^"]*"[^>]*bounds="\[(\d+),(\d+)]\[(\d+),(\d+)]"')
    while time.time() < end:
        found = pattern.search(screen())
        if found:
            return [int(value) for value in found.groups()]
        crash = adb("logcat", "-d", "-s", "AndroidRuntime:E")
        if PACKAGE in crash:
            fail(f"L'app livrée s'est fermée :\n{crash[-3000:]}")
        time.sleep(1)
    fail(f"« {words} » n'est pas apparu en {seconds} s. Écran : {screen()[:1500]}")


def tap(words):
    left, top, right, bottom = wait_for(words)
    adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))


def photos():
    return adb("shell", "content", "query", "--uri", PICTURES, "--projection", "_id:_display_name").count("Row:")


def main():
    adb("uninstall", PACKAGE)
    print(adb("install", sys.argv[1]).strip())
    adb("shell", "cmd", "locale", "set-app-locales", PACKAGE, "--locales", "fr")
    adb("shell", "pm", "grant", PACKAGE, "android.permission.CAMERA")
    adb("logcat", "-c")
    print(adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity").strip())
    wait_for("Autoriser la caméra")
    capture("accueil")
    tap("Autoriser la caméra")
    wait_for("J’ai compris")
    time.sleep(2)
    capture("aides")
    tap("J’ai compris")
    wait_for("Prendre une photo")
    time.sleep(2)
    capture("viseur")
    before = photos()
    tap("Prendre une photo")
    end = time.time() + 30
    while photos() <= before:
        if time.time() > end:
            fail("La photo n'est pas arrivée dans la galerie")
        time.sleep(1)
    tap("Réglages")
    wait_for("Grille")
    capture("reglages")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    adb("shell", "am", "force-stop", PACKAGE)
    start = adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
    wait_for("Prendre une photo")
    time.sleep(3)
    drawn = re.search(r"Fully drawn " + re.escape(PACKAGE) + r"\S*: (\S+)", adb("logcat", "-d", "-s", "ActivityTaskManager:I"))
    print(start.strip())
    print(f"APK livré : photo prise, sans erreur. Première image de la caméra : {drawn.group(1) if drawn else 'non mesurée'} (émulateur).")


if __name__ == "__main__":
    main()
