#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BUILD_TOOLS="${ANDROID_BUILD_TOOLS:-$SDK/build-tools/35.0.0}"
TEST_OUT="$ROOT_DIR/build/test-classes"
QR_PNG="$ROOT_DIR/build/test-qr.png"

echo "=== 1. Clean APK build and signature check ==="
"$ROOT_DIR/scripts/build.sh"

echo "=== 2. Compile and run JVM unit + live HTTP server tests ==="
rm -rf "$TEST_OUT" && mkdir -p "$TEST_OUT"
javac --release 11 -d "$TEST_OUT" \
  "$ROOT_DIR/src/com/glasstv/launcher/JsonMini.java" \
  "$ROOT_DIR/src/com/glasstv/launcher/AmbientColorMath.java" \
  "$ROOT_DIR/src/com/glasstv/launcher/QrCodeEncoder.java" \
  "$ROOT_DIR/src/com/glasstv/launcher/VoiceCommandRouter.java" \
  "$ROOT_DIR/src/com/glasstv/launcher/StreamingCatalogClient.java" \
  "$ROOT_DIR/src/com/glasstv/launcher/RemoteWebUi.java" \
  "$ROOT_DIR/src/com/glasstv/launcher/RemoteServer.java" \
  "$ROOT_DIR/tests/com/glasstv/launcher/LauncherVerificationTests.java"

java -cp "$TEST_OUT" com.glasstv.launcher.LauncherVerificationTests "$QR_PNG"

echo "=== 3. Verify pure-Java QR PNG decodes with Apple CIDetector ==="
if command -v swift >/dev/null 2>&1; then
  DECODED=$(swift - <<EOF
import Foundation
import CoreImage
let img = CIImage(contentsOf: URL(fileURLWithPath: "$QR_PNG"))!
let det = CIDetector(ofType: CIDetectorTypeQRCode, context: CIContext(), options: [CIDetectorAccuracy: CIDetectorAccuracyHigh])!
let results = (det.features(in: img) as? [CIQRCodeFeature] ?? []).compactMap { \$0.messageString }
print(results.joined(separator: ","))
EOF
)
  echo "Decoded QR payload: $DECODED"
  if [[ "$DECODED" != "http://192.168.68.102:8765/?token=a1b2c3d4e5f6" ]]; then
    echo "FAIL: QR decode mismatch!"
    exit 1
  fi
fi

echo "=== 4. Audit APK manifest, permissions, and size ==="
APK="$ROOT_DIR/dist/glass-tv-launcher.apk"
BADGING=$("$BUILD_TOOLS/aapt2" dump badging "$APK")
XMLTREE=$("$BUILD_TOOLS/aapt2" dump xmltree --file AndroidManifest.xml "$APK")

echo "$BADGING" | grep -q "package: name='com.glasstv.launcher'"
echo "$BADGING" | grep -q "minSdkVersion:'21'"
echo "$BADGING" | grep -q "provides-component:'launcher'"
echo "$BADGING" | grep -q "provides-component:'ime'"
echo "$XMLTREE" | grep -q "android.intent.category.HOME"
echo "$XMLTREE" | grep -q "android.intent.category.LEANBACK_LAUNCHER"
echo "$XMLTREE" | grep -q "android.view.InputMethod"

# Ensure no sensitive hardware or personal-data permissions were accidentally requested.
if echo "$BADGING" | grep -E "RECORD_AUDIO|CAMERA|READ_CONTACTS|ACCESS_FINE_LOCATION|WRITE_EXTERNAL_STORAGE"; then
  echo "FAIL: Unexpected sensitive permission in APK!"
  exit 1
fi

APK_BYTES=$(stat -f%z "$APK")
if (( APK_BYTES > 512000 )); then
  echo "FAIL: APK exceeds 500 KB budget ($APK_BYTES bytes)"
  exit 1
fi

echo "APK audit passed: $APK_BYTES bytes, minimal permissions, HOME + LEANBACK + IME verified."
