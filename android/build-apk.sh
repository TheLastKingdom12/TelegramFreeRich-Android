#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
ANDROID_DIR="$ROOT_DIR/android"
APP_MAIN="$ANDROID_DIR/app/src/main"
BUILD_DIR="$ANDROID_DIR/build"

# Resolve android.jar from ANDROID_JAR, ANDROID_HOME, or local cache
if [ -z "${ANDROID_JAR:-}" ]; then
  if [ -n "${ANDROID_HOME:-}" ] && [ -f "$ANDROID_HOME/platforms/android-34/android.jar" ]; then
    ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
  elif [ -f "$ANDROID_DIR/sdk/android-34.jar" ]; then
    ANDROID_JAR="$ANDROID_DIR/sdk/android-34.jar"
  else
    echo "==> Downloading Android API 34 platform jar..."
    mkdir -p "$ANDROID_DIR/sdk"
    ANDROID_JAR="$ANDROID_DIR/sdk/android-34.jar"
    curl -fL -o "$ANDROID_JAR" \
      "https://raw.githubusercontent.com/Sable/android-platforms/master/android-34/android.jar"
  fi
fi

echo "==> 1. Building Vite web bundle..."
cd "$ROOT_DIR"
npm run build:web

echo "==> 2. Preparing Android assets..."
rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/compiled_res" "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex" "$BUILD_DIR/assets/www"
cp -r "$ROOT_DIR/build/renderer/"* "$BUILD_DIR/assets/www/"

echo "==> 3. Compiling Android resources with aapt2..."
aapt2 compile --dir "$APP_MAIN/res" -o "$BUILD_DIR/res.zip"
aapt2 link \
  -o "$BUILD_DIR/app-unsigned.apk" \
  --manifest "$APP_MAIN/AndroidManifest.xml" \
  -I "$ANDROID_JAR" \
  -A "$BUILD_DIR/assets" \
  --java "$BUILD_DIR/gen" \
  "$BUILD_DIR/res.zip"

echo "==> 4. Compiling Java sources..."
javac --release 8 -cp "$ANDROID_JAR" -d "$BUILD_DIR/classes" \
  "$APP_MAIN/java/com/aporis/telegramfreerich/MainActivity.java" \
  "$BUILD_DIR/gen/com/aporis/telegramfreerich/R.java"

echo "==> 5. Converting classes to DEX with d8..."
d8 --min-api 24 --lib "$ANDROID_JAR" --output "$BUILD_DIR/dex" \
  $(find "$BUILD_DIR/classes" -name '*.class')

echo "==> 6. Packaging classes.dex into APK..."
cp "$BUILD_DIR/app-unsigned.apk" "$BUILD_DIR/app-unaligned.apk"
(cd "$BUILD_DIR/dex" && zip -u "$BUILD_DIR/app-unaligned.apk" classes.dex)

echo "==> 7. Signing APK..."
KEYSTORE="${KEYSTORE_PATH:-$ANDROID_DIR/debug.keystore}"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v -keystore "$KEYSTORE" -storepass android -alias androiddebugkey \
    -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US"
fi

OUT_APK="$ROOT_DIR/TelegramFreeRich-android.apk"
apksigner sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT_APK" "$BUILD_DIR/app-unaligned.apk"

echo "==> Done! APK created at: $OUT_APK"
