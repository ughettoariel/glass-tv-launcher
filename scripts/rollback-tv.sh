#!/usr/bin/env bash
set -euo pipefail

SERIAL="${1:-192.168.68.102:5555}"
MODE="${2:-}"

adb connect "$SERIAL" >/dev/null 2>&1 || true
adb -s "$SERIAL" get-state >/dev/null

echo "Restoring fallback launcher and Gboard keyboard..."
adb -s "$SERIAL" shell ime set com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME >/dev/null 2>&1 || true
adb -s "$SERIAL" shell settings delete secure enabled_accessibility_services >/dev/null 2>&1 || true
adb -s "$SERIAL" shell settings put secure accessibility_enabled 0 >/dev/null 2>&1 || true

if adb -s "$SERIAL" shell pm list packages -e | grep -q "com.spocky.projengmenu"; then
  adb -s "$SERIAL" shell cmd package set-home-activity com.spocky.projengmenu/.ui.home.MainActivity
  adb -s "$SERIAL" shell am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null 2>&1 || true
  echo "Default Home restored to Projectivy Launcher."
else
  adb -s "$SERIAL" shell pm enable com.google.android.tvlauncher >/dev/null 2>&1 || true
  adb -s "$SERIAL" shell cmd package set-home-activity com.google.android.tvlauncher/.MainActivity
  adb -s "$SERIAL" shell am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null 2>&1 || true
  echo "Default Home restored to stock Android TV Launcher."
fi

if [[ "$MODE" == "--uninstall" ]]; then
  adb -s "$SERIAL" uninstall com.glasstv.launcher
  echo "Glass TV Launcher uninstalled."
fi
