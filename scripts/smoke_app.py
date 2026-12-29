"""Essaie l'APK livré, optimisé par R8, sur l'émulateur : le test end-to-end ne couvre que la version de débogage.

Installe l'app en français et s'en sert comme un utilisateur : accueil, aides, photo, autre rendu, téléphone couché, réglages,
Google Lens, partage du journal.
Vérifie que les photos sont dans la galerie, dans le bon sens, et qu'aucune erreur n'a fermé l'app. Garde une capture de chaque
écran dans e2e/.

Usage : python3 scripts/smoke_app.py out/app/Camera-x.y.z.apk
"""
import re
import struct
import subprocess
import sys
import time

PACKAGE = "be.elbejjati.camera"
PICTURES = "content://media/external/images/media"
GOOGLE = ("com.google.android.googlequicksearchbox", "com.google.ar.lens")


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


def take_photo():
    """Prend une photo. @return True si elle s'affiche en largeur."""
    before = photos()
    tap("Prendre une photo")
    end = time.time() + 30
    while photos() <= before:
        if time.time() > end:
            fail("La photo n'est pas arrivée dans la galerie")
        time.sleep(1)
    number, width, height, orientation = newest()
    made_by_the_app(number)
    turned = orientation in ("90", "270")
    return (int(width) > int(height)) != turned


def newest():
    """Numéro, largeur, hauteur et sens de la dernière photo."""
    rows = adb("shell", "content", "query", "--uri", PICTURES, "--projection", "_id:width:height:orientation")
    return max(re.findall(r"_id=(\d+), width=(\d+), height=(\d+), orientation=(\w+)", rows), key=lambda row: int(row[0]))


def story(number):
    """Ce que la photo dit d'elle-même, ou rien quand elle ne sort pas du moteur Auto."""
    row = adb("shell", "content", "query", "--uri", f"{PICTURES}/{number}", "--projection", "_data")
    path = re.search(r"_data=(\S+)", row)
    found = re.search(rb"ASCII\0\0\0(Auto [ -~]+)", adb("exec-out", "cat", path.group(1), binary=True)) if path else None
    return found.group(1).decode() if found else ""


def made_by_the_app(number):
    """Vérifie que la photo sort du moteur Auto. Une panne ne se verrait pas : la photo du téléphone prendrait sa place."""
    said = story(number)
    if not said:
        fail(f"La photo {number} n'est pas sortie du moteur Auto")
    print(f"Photo : {said}")


def review():
    """Ouvre la dernière photo et change son rendu : l'app la refait à partir de la rafale qu'elle a gardée."""
    number = newest()[0]
    tap("Voir la dernière photo")
    wait_for("Rendu contrasté")
    capture("revue")
    tap("Rendu contrasté")
    end = time.time() + 30
    while "again" not in story(number):
        if time.time() > end:
            fail(f"Le rendu de la photo n'a pas changé : {story(number)}")
        time.sleep(1)
    made_by_the_app(number)
    capture("revue-contraste")
    tap("Revenir au viseur")
    wait_for("Voir la dernière photo")


def screen_is_wide():
    width, height = struct.unpack(">II", adb("exec-out", "screencap", "-p", binary=True)[16:24])
    return width > height


def lean(acceleration, wide):
    """Penche le téléphone par ses capteurs, puis attend que l'écran tourne avec lui."""
    adb("emu", "sensor", "set", "acceleration", acceleration)
    end = time.time() + 30
    while screen_is_wide() != wide:
        if time.time() > end:
            fail(f"L'écran n'a pas suivi le téléphone : {adb('emu', 'sensor', 'get', 'acceleration').strip()}")
        time.sleep(1)
    time.sleep(2)


def shown():
    """L'écran affiché : app/écran."""
    found = re.search(r"topResumedActivity=ActivityRecord\{\S+ \S+ (\S+)", adb("shell", "dumpsys", "activity", "activities"))
    return found.group(1) if found else ""


def lens():
    """Envoie l'image visée à la vraie app Google. Une app sans droit d'entrer chez Lens y verrait l'écran se refermer aussitôt."""
    doors = adb("shell", "cmd", "package", "query-activities", "--brief", "-a", "android.intent.action.SEND", "-t", "image/jpeg")
    google = [line for line in doors.split() if line.startswith(GOOGLE)]
    print(f"Écrans de Google qui acceptent une image : {', '.join(google) or 'aucun'}")
    before = photos()
    tap("Plus")
    time.sleep(1)
    capture("plus")
    tap("Google Lens")
    if google:
        end = time.time() + 20
        while not shown().startswith(GOOGLE):
            if time.time() > end:
                fail(f"Google Lens ne s'est pas ouvert : {shown()}")
            time.sleep(1)
        time.sleep(8)
        capture("lens")
        words = re.findall(r'(?:text|content-desc)="([^"]+)"', screen())
        print(f"Google Lens affiche {shown()} : {words[:40]}")
        if not shown().startswith(GOOGLE):
            fail(f"Google Lens s'est refermé : {shown()}")
    else:
        wait_for("Aucune app de ce téléphone")
    if photos() != before:
        fail("L'image envoyée à Google Lens est dans la galerie")
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
    wait_for("Prendre une photo")


def find_setting(words, name):
    """Cherche un réglage. Un émulateur lent perd ce qu'on tape avant que le champ soit prêt : on efface et on recommence."""
    tap("Chercher un réglage")
    for _ in range(6):
        time.sleep(2)
        adb("shell", "input", "keyevent", *["KEYCODE_DEL"] * (len(words) + 4))
        adb("shell", "input", "text", words)
        time.sleep(2)
        if f'"{name}"' in screen():
            return
    fail(f"« {words} » ne trouve pas « {name} »")


def journal():
    """Partage le journal de la caméra : c'est ce qu'on demande à l'utilisateur quand quelque chose ne va pas sur son téléphone."""
    tap("Réglages")
    find_setting("journal", "Journal de la caméra")
    tap("Journal de la caméra")
    end = time.time() + 20
    while "Chooser" not in shown():
        if time.time() > end:
            fail(f"Android ne propose pas d'envoyer le journal : {shown()}")
        time.sleep(1)
    time.sleep(2)
    capture("journal")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")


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
    if take_photo():
        fail("Téléphone debout, la photo est couchée")
    review()
    lean("9.81:0:0", wide=True)
    capture("paysage")
    if not take_photo():
        fail("Téléphone couché, la photo est debout")
    lean("0:9.81:0", wide=False)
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
    lens()
    journal()
    print(f"APK livré : photos prises debout et couché, sans erreur. Première image de la caméra : {drawn.group(1) if drawn else 'non mesurée'} (émulateur).")


if __name__ == "__main__":
    main()
