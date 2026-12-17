#!/usr/bin/env bash
# Builds a debug-signed APK without Gradle, using the plain Android build tools
# (aapt, d8 or dx, zipalign, apksigner). Handy on machines without Android Studio.
#
#   ANDROID_JAR=/path/to/platforms/android-34/android.jar tools/build-apk.sh
#
# Optional: COMPILE_JAR (classpath for javac, defaults to ANDROID_JAR; needs API 26+ classes),
#           KEYSTORE (defaults to ~/.android/debug.keystore, created if missing).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APP="$ROOT/app/src/main"
OUT="$ROOT/build/apk"
PKG="io.github.nisha879601.escape"
VERSION_CODE=1
VERSION_NAME="1.0"

: "${ANDROID_JAR:?Set ANDROID_JAR to an android.jar from the Android SDK platforms folder}"
COMPILE_JAR="${COMPILE_JAR:-$ANDROID_JAR}"
KEYSTORE="${KEYSTORE:-$HOME/.android/debug.keystore}"

DEX_TOOL=""
if command -v d8 >/dev/null 2>&1; then DEX_TOOL=d8
elif command -v dalvik-exchange >/dev/null 2>&1; then DEX_TOOL=dalvik-exchange
elif command -v dx >/dev/null 2>&1; then DEX_TOOL=dx
else echo "Need d8 or dx on PATH" >&2; exit 1; fi

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

# aapt needs the package name in the manifest; Gradle takes it from build.gradle.kts instead.
sed "s|<manifest |<manifest package=\"$PKG\" |" "$APP/AndroidManifest.xml" > "$OUT/AndroidManifest.xml"

echo "> Packaging resources"
aapt package -f -m \
    -M "$OUT/AndroidManifest.xml" -S "$APP/res" -I "$ANDROID_JAR" \
    -J "$OUT/gen" -F "$OUT/escape-unsigned.apk" \
    --min-sdk-version 24 --target-sdk-version 34 \
    --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"

echo "> Compiling Java"
find "$APP/java" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -nowarn -Xlint:-options -source 8 -target 8 -encoding UTF-8 \
    -bootclasspath "$COMPILE_JAR:$ANDROID_JAR" -classpath "$COMPILE_JAR" \
    -d "$OUT/classes" @"$OUT/sources.txt"

echo "> Converting to dex ($DEX_TOOL)"
if [ "$DEX_TOOL" = d8 ]; then
    d8 --min-api 24 --lib "$COMPILE_JAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
else
    "$DEX_TOOL" --dex --min-sdk-version=24 --output="$OUT/dex/classes.dex" "$OUT/classes"
fi
(cd "$OUT/dex" && aapt add "$OUT/escape-unsigned.apk" classes.dex >/dev/null)

echo "> Aligning and signing"
zipalign -f -p 4 "$OUT/escape-unsigned.apk" "$OUT/escape-aligned.apk"
if [ ! -f "$KEYSTORE" ]; then
    mkdir -p "$(dirname "$KEYSTORE")"
    keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
apksigner sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
    --ks-key-alias androiddebugkey --out "$OUT/escape-debug.apk" "$OUT/escape-aligned.apk"
apksigner verify "$OUT/escape-debug.apk"
echo "Built $OUT/escape-debug.apk"
