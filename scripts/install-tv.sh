#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
APK="$ROOT_DIR/dist/glass-tv-launcher.apk"
SERIAL="${1:-192.168.68.102:5555}"
SET_DEFAULT="${2:-}"

if [[ ! -f "$APK" ]]; then
  echo "APK not found. Building first..."
  "$ROOT_DIR/scripts/build.sh"
fi

adb connect "$SERIAL" >/dev/null 2>&1 || true
adb -s "$SERIAL" get-state >/dev/null

echo "1. Installing Glass TV Launcher (keeps existing backup launcher untouched)..."
adb -s "$SERIAL" install -r "$APK"

echo "2. Smoke-testing launch before changing default Home..."
LAUNCH_OUT=$(adb -s "$SERIAL" shell am start -W -n com.glasstv.launcher/.MainActivity)
echo "$LAUNCH_OUT"
echo "$LAUNCH_OUT" | grep -q "Status: ok"

echo "3. Enabling optional local keyboard IME and remote control accessibility service..."
adb -s "$SERIAL" shell ime enable com.glasstv.launcher/.RemoteKeyboardService >/dev/null 2>&1 || true
adb -s "$SERIAL" shell settings put secure enabled_accessibility_services com.glasstv.launcher/com.glasstv.launcher.RemoteControlService >/dev/null 2>&1 || true
adb -s "$SERIAL" shell settings put secure accessibility_enabled 1 >/dev/null 2>&1 || true

if [[ "$SET_DEFAULT" == "--set-default" ]]; then
  echo "4. Setting Glass TV as default Home activity (Projectivy remains installed as fallback)..."
  adb -s "$SERIAL" shell cmd package set-home-activity com.glasstv.launcher/.MainActivity
  echo "Done. If you ever want to switch back, run: ./scripts/rollback-tv.sh $SERIAL"
else
  echo "Installed and verified running safely. Press Home to keep testing or re-run with:"
  echo "  ./scripts/install-tv.sh $SERIAL --set-default"
fi
