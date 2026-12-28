#!/usr/bin/env bash
# Lancé par la CI dans l'émulateur : le test end-to-end, puis la récupération du rapport qu'il a produit.
set -uo pipefail
mkdir -p e2e
./gradlew --no-daemon connectedDebugAndroidTest
status=$?
adb pull /sdcard/Download e2e/ || true
adb logcat -d > e2e/logcat.txt || true
echo "::group::Rapport du diagnostic"
python3 scripts/print_report.py e2e/Download/*.zip || true
echo "::endgroup::"
if [ "$status" -eq 0 ]; then
  # Puis l'APK livré lui-même, celui que l'utilisateur installera.
  apk=$(ls out/*.apk | grep -v -- -debug)
  python3 scripts/smoke_release.py "$apk"
  status=$?
  adb logcat -d > e2e/logcat-release.txt || true
else
  python3 scripts/print_test_failures.py diagnostic/build/outputs/androidTest-results
  grep -E "AndroidRuntime|TestRunner|CameraService" e2e/logcat.txt | tail -60
fi
exit "$status"
