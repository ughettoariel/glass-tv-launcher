#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BUILD_TOOLS="${ANDROID_BUILD_TOOLS:-$SDK/build-tools/35.0.0}"
TEST_OUT="$ROOT_DIR/build/test-classes"
IOS_QR="$ROOT_DIR/build/test-qr-ios.png"
ANDROID_QR="$ROOT_DIR/build/test-qr-android.png"

echo "=== 1. Clean APK build and signature check ==="
"$ROOT_DIR/scripts/build.sh"

echo "=== 2. Compile and run JVM verification tests ==="
rm -rf "$TEST_OUT" && mkdir -p "$TEST_OUT"
javac --release 11 -d "$TEST_OUT" \
  "$ROOT_DIR/src/com/glasstv/launcher/AmbientColorMath.java" \
  "$ROOT_DIR/src/com/glasstv/launcher/QrCodeEncoder.java" \
  "$ROOT_DIR/tests/com/glasstv/launcher/LauncherVerificationTests.java"

java -cp "$TEST_OUT" com.glasstv.launcher.LauncherVerificationTests "$IOS_QR" "$ANDROID_QR"

echo "=== 3. Verify both Google TV QRs decode with Apple CIDetector ==="
if command -v swift >/dev/null 2>&1; then
  DECODED=$(swift - <<EOF
import Foundation
import CoreImage
let ctx = CIContext()
let det = CIDetector(ofType: CIDetectorTypeQRCode, context: ctx, options: [CIDetectorAccuracy: CIDetectorAccuracyHigh])!
for path in ["$IOS_QR", "$ANDROID_QR"] {
    let img = CIImage(contentsOf: URL(fileURLWithPath: path))!
    let msgs = (det.features(in: img) as? [CIQRCodeFeature] ?? []).compactMap { \$0.messageString }
    print(msgs.joined(separator: ","))
}
EOF
)
  echo "$DECODED"
  echo "$DECODED" | grep -q "https://apps.apple.com/app/id746894884"
  echo "$DECODED" | grep -q "https://play.google.com/store/apps/details?id=com.google.android.videos"
fi

echo "=== 4. Audit APK manifest, permissions, and size ==="
APK="$ROOT_DIR/dist/glass-tv-launcher.apk"
BADGING=$("$BUILD_TOOLS/aapt2" dump badging "$APK")
XMLTREE=$("$BUILD_TOOLS/aapt2" dump xmltree --file AndroidManifest.xml "$APK")

echo "$BADGING" | grep -q "package: name='com.glasstv.launcher'"
echo "$BADGING" | grep -q "minSdkVersion:'21'"
echo "$BADGING" | grep -q "provides-component:'launcher'"
echo "$XMLTREE" | grep -q "android.intent.category.HOME"
echo "$XMLTREE" | grep -q "android.intent.category.LEANBACK_LAUNCHER"

if echo "$BADGING" | grep -E "INTERNET|RECORD_AUDIO|CAMERA|READ_CONTACTS|ACCESS_FINE_LOCATION|WRITE_EXTERNAL_STORAGE|BIND_ACCESSIBILITY_SERVICE"; then
  echo "FAIL: Unexpected permission in minimal offline launcher APK!"
  exit 1
fi

APK_BYTES=$(stat -f%z "$APK")
if (( APK_BYTES > 300000 )); then
  echo "FAIL: APK exceeds 300 KB budget ($APK_BYTES bytes)"
  exit 1
fi

echo "APK audit passed: $APK_BYTES bytes, zero network/background permissions, HOME + LEANBACK verified."
