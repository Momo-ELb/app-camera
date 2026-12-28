#!/usr/bin/env bash
# Lancé par la CI dans l'émulateur : le test end-to-end, puis la récupération du rapport qu'il a produit.
set -uo pipefail
mkdir -p e2e
./gradlew --no-daemon connectedDebugAndroidTest
status=$?
adb pull /sdcard/Download e2e/ || true
adb logcat -d > e2e/logcat.txt || true
python3 scripts/print_report.py e2e/Download/*.zip || true
if [ "$status" -ne 0 ]; then
  python3 scripts/print_test_failures.py diagnostic/build/outputs/androidTest-results
  grep -E "AndroidRuntime|TestRunner|CameraService" e2e/logcat.txt | tail -60
fi
exit "$status"
