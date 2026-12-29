#!/usr/bin/env bash
# Lancé par la CI dans l'émulateur : le test end-to-end d'un module, puis l'essai de son APK livré.
# Usage : scripts/e2e.sh app|diagnostic
set -uo pipefail
module=$1
mkdir -p e2e
./gradlew --no-daemon ":$module:connectedDebugAndroidTest"
status=$?
adb logcat -d > e2e/logcat.txt || true
# Une app qui se ferme sans exception Java : panne dans le C++, ou mémoire reprise par Android.
crashes() {
  adb logcat -d -b crash | tail -120 || true
  grep -hE "Fatal signal|lowmemorykiller|lmkd|ActivityManager: (Killing|Process .* has died)|ANR in|am_kill|am_crash" "$1" | tail -30 || true
}
adb pull /sdcard/Download e2e/ || true
if [ "$module" = diagnostic ]; then
  echo "::group::Rapport du diagnostic"
  python3 scripts/print_report.py e2e/Download/*.zip || true
  echo "::endgroup::"
else
  adb pull /sdcard/DCIM/Camera e2e/photos || true
fi
if [ "$status" -eq 0 ]; then
  # Puis l'APK livré lui-même, celui que l'utilisateur installera.
  apk=$(ls out/"$module"/*.apk | grep -v -- -debug)
  python3 "scripts/smoke_$module.py" "$apk"
  status=$?
  adb logcat -d > e2e/logcat-release.txt || true
  [ "$status" -eq 0 ] || crashes e2e/logcat-release.txt
  adb exec-out screencap -p > e2e/ecran-final.png || true
else
  python3 scripts/print_test_failures.py "$module/build/outputs/androidTest-results"
  crashes e2e/logcat.txt
  grep -E "AndroidRuntime|TestRunner|CameraService| Camera  | Photos | Declencheur " e2e/logcat.txt | tail -80
fi
if [ "$module" = app ]; then
  grep -E " (EngineTest|Geometre|Camera) *: " e2e/logcat.txt | tail -250 || true
  # Le journal de l'APK livré : ses sessions, ses photos et leurs durées.
  grep -hE " Camera *: " e2e/logcat-release.txt | tail -80 || true
  scripts/print_pictures.sh e2e/Download/ecran-*.png e2e/Download/photo-*.jpg e2e/livre-*.png e2e/photos/*.jpg
fi
exit "$status"
