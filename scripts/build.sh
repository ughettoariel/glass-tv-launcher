#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BUILD_TOOLS="${ANDROID_BUILD_TOOLS:-$SDK/build-tools/35.0.0}"
PLATFORM="${ANDROID_PLATFORM:-$SDK/platforms/android-35/android.jar}"
BUILD_DIR="$ROOT_DIR/build"
DIST_DIR="$ROOT_DIR/dist"
KEYSTORE="$ROOT_DIR/build/dev.keystore"

mkdir -p "$BUILD_DIR/gen" "$BUILD_DIR/obj" "$BUILD_DIR/res" "$DIST_DIR"

"$BUILD_TOOLS/aapt2" compile --dir "$ROOT_DIR/res" -o "$BUILD_DIR/res/resources.zip"
"$BUILD_TOOLS/aapt2" link \
  -I "$PLATFORM" \
  --manifest "$ROOT_DIR/AndroidManifest.xml" \
  --java "$BUILD_DIR/gen" \
  -o "$BUILD_DIR/unaligned.apk" \
  "$BUILD_DIR/res/resources.zip"

javac --release 11 \
  -classpath "$PLATFORM" \
  -d "$BUILD_DIR/obj" \
  "$BUILD_DIR/gen/com/glasstv/launcher/R.java" \
  "$ROOT_DIR/src/com/glasstv/launcher/"*.java

"$BUILD_TOOLS/d8" \
  --min-api 21 \
  --lib "$PLATFORM" \
  --output "$BUILD_DIR" \
  $(find "$BUILD_DIR/obj" -name '*.class')

(cd "$BUILD_DIR" && zip -q -u unaligned.apk classes.dex)
"$BUILD_TOOLS/zipalign" -f 4 "$BUILD_DIR/unaligned.apk" "$BUILD_DIR/aligned.apk"

if [[ ! -f "$KEYSTORE" ]]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass android -keypass android \
    -alias glasstv -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=GlassTV,O=Local,C=AR" >/dev/null 2>&1
fi

OUT_APK="$DIST_DIR/glass-tv-launcher.apk"
"$BUILD_TOOLS/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-pass pass:android \
  --key-pass pass:android \
  --out "$OUT_APK" \
  "$BUILD_DIR/aligned.apk"

"$BUILD_TOOLS/apksigner" verify "$OUT_APK"
echo "Built and signed: $OUT_APK ($(du -h "$OUT_APK" | awk '{print $1}'))"
