#!/usr/bin/env bash
# Cross-platform Linux/macOS/CI build script for DidiBikeReturn (no Gradle required).
# Produces:
#   build/DidiBikeReturn-Full.apk
#   build/DidiBikeReturn-NoRoot.apk
#   build/didibikereturn-kernelsu-module.zip
set -euo pipefail

FLAVOR="${1:-all}" # full | noroot | all
REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APP_DIR="$REPO_ROOT/app"
MOD_DIR="$REPO_ROOT/kernelsu-module/didibikereturn-watcher"
BUILD_DIR="$REPO_ROOT/build"

SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [ -z "$SDK_ROOT" ]; then
  echo "ERROR: Please set ANDROID_HOME or ANDROID_SDK_ROOT." >&2
  exit 1
fi

# Pick highest available Android platform jar (prefer API 35+)
ANDROID_JAR="$(find "$SDK_ROOT/platforms" -maxdepth 2 -name android.jar | sort -V | tail -n 1)"
BUILD_TOOLS_DIR="$(find "$SDK_ROOT/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)"
AAPT2="$BUILD_TOOLS_DIR/aapt2"
D8="$BUILD_TOOLS_DIR/d8"
ZIPALIGN="$BUILD_TOOLS_DIR/zipalign"
APKSIGNER="$BUILD_TOOLS_DIR/apksigner"

for bin in javac java keytool zip "$AAPT2" "$D8" "$APKSIGNER"; do
  if ! command -v "$bin" >/dev/null 2>&1 && [ ! -x "$bin" ]; then
    echo "ERROR: Required tool not found: $bin" >&2
    exit 1
  fi
done

mkdir -p "$BUILD_DIR"

echo "[0/5] Running pure-Java logic regression tests..."
TEST_CLASSES="$BUILD_DIR/test_classes"
rm -rf "$TEST_CLASSES" && mkdir -p "$TEST_CLASSES"
javac -encoding UTF-8 --release 11 -d "$TEST_CLASSES" \
  "$APP_DIR/src/main/java/th1056/didibikereturn/BikeDecisionRules.java" \
  "$APP_DIR/tests/RunLogicTests.java"
java -cp "$TEST_CLASSES" RunLogicTests

KEYSTORE="${SIGN_KEYSTORE:-$BUILD_DIR/debug.keystore}"
KEY_ALIAS="${SIGN_KEY_ALIAS:-didibikereturn}"
STORE_PASS="${SIGN_STORE_PASS:-android}"
KEY_PASS="${SIGN_KEY_PASS:-android}"

if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v -keystore "$KEYSTORE" -storepass "$STORE_PASS" \
    -alias "$KEY_ALIAS" -keypass "$KEY_PASS" -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=DidiBikeReturn,OU=OpenSource,O=th-1056,L=Local,S=Local,C=CN" >/dev/null 2>&1
fi

build_one_flavor() {
  local target="$1"
  local work="$BUILD_DIR/work_$target"
  rm -rf "$work"
  mkdir -p "$work/classes" "$work/dex" "$work/gen" "$work/flavor_src/th1056/didibikereturn"

  local enable_ksu="true"
  local label="Full (KernelSU + 免Root)"
  local apk_name="DidiBikeReturn-Full.apk"
  if [ "$target" = "noroot" ]; then
    enable_ksu="false"
    label="NoRoot (纯免Root通用版)"
    apk_name="DidiBikeReturn-NoRoot.apk"
  fi

  echo "=== Building flavor: $label -> $apk_name ==="
  cat > "$work/flavor_src/th1056/didibikereturn/AppFlavor.java" <<EOF
package th1056.didibikereturn;

public final class AppFlavor {
    public static final boolean ENABLE_KERNELSU_MODE = $enable_ksu;
    public static final String FLAVOR_NAME = "$label";
    private AppFlavor() {}
}
EOF

  "$AAPT2" compile --dir "$APP_DIR/src/main/res" -o "$work/res_flat.zip"
  "$AAPT2" link \
    -I "$ANDROID_JAR" \
    --manifest "$APP_DIR/src/main/AndroidManifest.xml" \
    --auto-add-overlay \
    --java "$work/gen" \
    --min-sdk-version 29 \
    --target-sdk-version 35 \
    -o "$work/base.apk" \
    "$work/res_flat.zip"

  mapfile -t JAVA_SRCS < <(find "$APP_DIR/src/main/java" -name "*.java" ! -name "AppFlavor.java")
  mapfile -t GEN_SRCS  < <(find "$work/gen" -name "*.java")
  javac -encoding UTF-8 --release 11 -cp "$ANDROID_JAR" -d "$work/classes" \
    "${JAVA_SRCS[@]}" "${GEN_SRCS[@]}" "$work/flavor_src/th1056/didibikereturn/AppFlavor.java"

  mapfile -t CLASS_FILES < <(find "$work/classes" -name "*.class")
  "$D8" --min-api 29 --lib "$ANDROID_JAR" --output "$work/dex" "${CLASS_FILES[@]}"

  cp "$work/base.apk" "$work/unsigned.apk"
  (cd "$work/dex" && zip -q -u "$work/unsigned.apk" classes.dex)

  local aligned="$work/aligned.apk"
  if [ -x "$ZIPALIGN" ]; then
    "$ZIPALIGN" -f -p 4 "$work/unsigned.apk" "$aligned"
  else
    cp "$work/unsigned.apk" "$aligned"
  fi

  local out_apk="$BUILD_DIR/$apk_name"
  "$APKSIGNER" sign \
    --ks "$KEYSTORE" \
    --ks-key-alias "$KEY_ALIAS" \
    --ks-pass "pass:$STORE_PASS" \
    --key-pass "pass:$KEY_PASS" \
    --out "$out_apk" \
    "$aligned"
  echo "BUILT: $out_apk ($(stat -c%s "$out_apk" 2>/dev/null || wc -c < "$out_apk") bytes)"
}

if [ "$FLAVOR" = "all" ]; then
  build_one_flavor full
  build_one_flavor noroot
else
  build_one_flavor "$FLAVOR"
fi

echo "=== Packaging KernelSU / Magisk / APatch module zip ==="
MOD_ZIP="$BUILD_DIR/didibikereturn-kernelsu-module.zip"
rm -f "$MOD_ZIP"
(
  cd "$MOD_DIR"
  chmod 0755 service.sh watcher.sh on_sms_event.sh trigger_return.sh uninstall.sh customize.sh META-INF/com/google/android/update-binary
  zip -q -r "$MOD_ZIP" .
)
echo "BUILT: $MOD_ZIP"
