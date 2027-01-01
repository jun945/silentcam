#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BUILD_DIR="${BUILD_DIR:-$ROOT_DIR/build}"
GEN_DIR="$BUILD_DIR/gen"
CLASSES_DIR="$BUILD_DIR/classes"
OUT_APK="${OUT_APK:-$BUILD_DIR/SysMonitor.apk}"

# Locate android.jar
if [[ -z "${ANDROID_JAR:-}" ]]; then
  for candidate in \
    /opt/asdk/android-34/android.jar \
    "${ANDROID_HOME:-/opt/android-sdk}"/platforms/android-*/android.jar \
    "${ANDROID_SDK_ROOT:-/usr/lib/android-sdk}"/platforms/android-*/android.jar; do
    if [[ -f "$candidate" ]]; then
      ANDROID_JAR="$candidate"
      break
    fi
  done
fi

if [[ -z "${ANDROID_JAR:-}" || ! -f "$ANDROID_JAR" ]]; then
  echo "Error: android.jar not found. Set ANDROID_JAR=/path/to/android.jar" >&2
  exit 1
fi

# Locate d8 or dx
D8_BIN="${D8_BIN:-}"
DX_BIN="${DX_BIN:-}"
if [[ -z "$D8_BIN" ]]; then
  if command -v d8 >/dev/null 2>&1; then
    D8_BIN="$(command -v d8)"
  else
    for candidate in /opt/android-sdk/build-tools/*/d8 "${ANDROID_HOME:-/opt/android-sdk}"/build-tools/*/d8; do
      if [[ -x "$candidate" ]]; then
        D8_BIN="$candidate"
        break
      fi
    done
  fi
fi
if [[ -z "$D8_BIN" && -z "$DX_BIN" ]]; then
  if command -v dx >/dev/null 2>&1; then
    DX_BIN="$(command -v dx)"
  elif [[ -x /usr/lib/android-sdk/build-tools/debian/dx ]]; then
    DX_BIN="/usr/lib/android-sdk/build-tools/debian/dx"
  fi
fi

if [[ -z "$D8_BIN" && -z "$DX_BIN" ]]; then
  echo "Error: neither d8 nor dx found." >&2
  exit 1
fi

echo "[1/6] Preparing build directory: $BUILD_DIR"
rm -rf "$BUILD_DIR"
mkdir -p "$GEN_DIR" "$CLASSES_DIR"

echo "[2/6] Packaging resources with aapt..."
aapt package -f -m \
  -J "$GEN_DIR" \
  -M "$ROOT_DIR/AndroidManifest.xml" \
  -S "$ROOT_DIR/res" \
  -I "$ANDROID_JAR" \
  -F "$BUILD_DIR/unsigned.apk"

echo "[3/6] Compiling Java sources..."
find "$ROOT_DIR/src" "$GEN_DIR" -name "*.java" > "$BUILD_DIR/sources.txt"
javac -source 1.8 -target 1.8 \
  -bootclasspath "$ANDROID_JAR" \
  -classpath "$ANDROID_JAR" \
  -d "$CLASSES_DIR" \
  @"$BUILD_DIR/sources.txt"

echo "[4/6] Converting bytecode to classes.dex..."
if [[ -n "$D8_BIN" ]]; then
  mapfile -t CLASS_FILES < <(find "$CLASSES_DIR" -name "*.class")
  "$D8_BIN" --min-api 26 --lib "$ANDROID_JAR" --output "$BUILD_DIR" "${CLASS_FILES[@]}"
else
  "$DX_BIN" --dex --output="$BUILD_DIR/classes.dex" "$CLASSES_DIR"
fi

echo "[5/6] Adding classes.dex and aligning APK..."
(cd "$BUILD_DIR" && aapt add unsigned.apk classes.dex >/dev/null)
zipalign -f -p 4 "$BUILD_DIR/unsigned.apk" "$BUILD_DIR/aligned.apk"

echo "[6/6] Signing APK..."
KEYSTORE="${KEYSTORE:-$BUILD_DIR/debug.keystore}"
KEY_ALIAS="${KEY_ALIAS:-debug}"
KEY_PASS="${KEY_PASS:-android}"

if [[ ! -f "$KEYSTORE" ]]; then
  echo "Generating local signing keystore at $KEYSTORE..."
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass "$KEY_PASS" \
    -keypass "$KEY_PASS" \
    -alias "$KEY_ALIAS" \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=SilentCam, O=Local" >/dev/null 2>&1
fi

apksigner sign \
  --ks "$KEYSTORE" \
  --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KEY_PASS" \
  --key-pass "pass:$KEY_PASS" \
  --out "$OUT_APK" \
  "$BUILD_DIR/aligned.apk"

apksigner verify --verbose "$OUT_APK"
echo "Build succeeded: $OUT_APK"
