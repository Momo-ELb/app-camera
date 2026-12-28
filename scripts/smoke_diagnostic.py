"""Essaie l'APK livré, optimisé par R8, sur l'émulateur : le test end-to-end ne couvre que la version de débogage.

Installe l'app et la lance comme un utilisateur : passe les gestes, pose le téléphone, attend la fin du diagnostic et vérifie
qu'aucune erreur n'a fermé l'app.

Usage : python3 scripts/smoke_diagnostic.py out/diagnostic/Diagnostic-camera-x.y.z.apk
"""
import re
import subprocess
import sys
import time

PACKAGE = "be.elbejjati.camera.diagnostic"
LIMIT_SECONDS = 25 * 60


def adb(*arguments):
    return subprocess.run(["adb", *arguments], capture_output=True, text=True, errors="replace").stdout


def screen():
    """Contenu de l'écran. Vide tant que l'affichage bouge trop pour être lu."""
    adb("shell", "rm", "-f", "/sdcard/screen.xml")
    adb("shell", "uiautomator", "dump", "/sdcard/screen.xml")
    return adb("shell", "cat", "/sdcard/screen.xml")


def wait_for(text, seconds=60):
    end = time.time() + seconds
    while time.time() < end:
        found = re.search(rf'text="{re.escape(text)}[^"]*"[^>]*bounds="\[(\d+),(\d+)]\[(\d+),(\d+)]"', screen())
        if found:
            return [int(value) for value in found.groups()]
        crash = adb("logcat", "-d", "-s", "AndroidRuntime:E")
        if PACKAGE in crash:
            sys.exit(f"::error::L'app livrée s'est fermée :\n{crash[-3000:]}")
        time.sleep(3)
    sys.exit(f"::error::« {text} » n'est pas apparu en {seconds} s. Écran : {screen()[:1500]}")


def tap(text):
    left, top, right, bottom = wait_for(text)
    adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))


def main():
    adb("uninstall", PACKAGE)
    print(adb("install", sys.argv[1]).strip())
    for permission in ("CAMERA", "RECORD_AUDIO"):
        adb("shell", "pm", "grant", PACKAGE, f"android.permission.{permission}")
    adb("logcat", "-c")
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
    tap("Start the diagnostic")
    for step in ("Press gently to the first stop", "1. Go to the home screen", "Hold the phone at arm"):
        wait_for(step)
        tap("Skip this step")
    tap("I don")
    tap("Start the tests")
    begun = time.time()
    wait_for("The diagnostic is complete", LIMIT_SECONDS)
    print(f"APK livré : diagnostic terminé en {time.time() - begun:.0f} s, sans erreur.")


if __name__ == "__main__":
    main()
