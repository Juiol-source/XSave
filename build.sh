#!/usr/bin/env bash
# Build X存 APK without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner
#
# Requirements: JDK 17+, Android SDK Platform 35, Build-Tools 35 (aapt2,
# zipalign, d8.jar, apksigner.jar), bash, zip, jar and keytool.
# On aarch64 Linux the x86_64 Android build tools are run through
# qemu-x86_64-static (with x86_64 glibc available in /usr/x86_64-linux-gnu).
#
# Usage:
#   SDK=/path/to/android/sdk ./build.sh
#   ANDROID_HOME=/path/to/android/sdk ./build.sh /path/to/out.apk
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
VERSION_CODE="${VERSION_CODE:-12}"
VERSION_NAME="${VERSION_NAME:-2.1}"
OUT="${1:-$HERE/XSave-v${VERSION_NAME}.apk}"
DEPS="$HERE/libs/xsave-deps.jar"

SDK_CANDIDATES=()
[ -n "${SDK:-}" ] && SDK_CANDIDATES+=("$SDK")
[ -n "${ANDROID_HOME:-}" ] && SDK_CANDIDATES+=("$ANDROID_HOME")
[ -n "${ANDROID_SDK_ROOT:-}" ] && SDK_CANDIDATES+=("$ANDROID_SDK_ROOT")
SDK_CANDIDATES+=("$HOME/Android/Sdk" "/opt/android-sdk" "/usr/lib/android-sdk"
                     "/root/workspace/androidsdk")

BT=""
AJAR=""
for candidate in "${SDK_CANDIDATES[@]}"; do
  [ -n "$candidate" ] && [ -d "$candidate" ] || continue
  bt=""
  while IFS= read -r d; do
    if [ -d "$d" ] && [ -f "$d/aapt2" ] && [ -f "$d/zipalign" ] \
        && [ -f "$d/lib/d8.jar" ] && [ -f "$d/lib/apksigner.jar" ]; then
      bt="$d"
    fi
  done < <(ls -d "$candidate"/build-tools/* "$candidate"/android-1* 2>/dev/null | sort -V || true)
  ajar="$(ls "$candidate"/platforms/android-*/android.jar "$candidate"/android-*/android.jar \
          2>/dev/null | sort -V | tail -1 || true)"
  if [ -n "$bt" ] && [ -n "$ajar" ] && [ -f "$ajar" ]; then
    SDK="$candidate"
    BT="$bt"
    AJAR="$ajar"
    break
  fi
done
[ -n "$BT" ] || {
  echo "Android build-tools (aapt2/zipalign/d8/apksigner) not found." >&2
  echo "Set ANDROID_HOME to an SDK with Build-Tools 35 and Platform 35 installed." >&2
  exit 1
}
[ -n "$AJAR" ] || {
  echo "android.jar not found (install Android SDK Platform 35)." >&2
  exit 1
}
[ -f "$DEPS" ] || { echo "Missing dependency jar: $DEPS" >&2; exit 1; }

RUN=""
if [ "$(uname -m)" != "x86_64" ] && command -v qemu-x86_64-static >/dev/null 2>&1; then
  RUN="qemu-x86_64-static -L /usr/x86_64-linux-gnu"
fi
aapt2()   { $RUN "$BT/aapt2" "$@"; }
zipalign(){ $RUN "$BT/zipalign" "$@"; }

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/dex"

echo "[1/6] aapt2 compile resources"
aapt2 compile --dir "$HERE/res" -o "$WORK/res.zip"

echo "[2/6] aapt2 link"
aapt2 link -o "$WORK/base.apk" -I "$AJAR" \
    --manifest "$HERE/AndroidManifest.xml" \
    --java "$WORK/gen" \
    --min-sdk-version 29 --target-sdk-version 35 \
    --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
    "$WORK/res.zip"

echo "[3/6] javac"
find "$HERE/java" "$WORK/gen" -name '*.java' > "$WORK/srcs.txt"
javac -nowarn -encoding UTF-8 --release 11 \
      -classpath "$AJAR:$DEPS" -d "$WORK/classes" @"$WORK/srcs.txt"

echo "[4/6] d8"
( cd "$WORK/classes" && jar cf "$WORK/app-classes.jar" . )
java -Xmx2G -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 29 \
     --lib "$AJAR" --output "$WORK/dex" "$WORK/app-classes.jar" "$DEPS"

echo "[5/6] package + zipalign"
( cd "$WORK/dex" && zip -q -X "$WORK/base.apk" classes*.dex )
zipalign -f -p 4 "$WORK/base.apk" "$WORK/aligned.apk"

echo "[6/6] sign"
KS="${KS:-$HERE/xsaver-release.jks}"
KS_PASS="${KS_PASS:-xsaver2026}"
KS_ALIAS="${KS_ALIAS:-xsaver}"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -alias "$KS_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=XSave, OU=Mobile, O=XSave, C=CN" >/dev/null 2>&1
fi
java -jar "$BT/lib/apksigner.jar" sign --ks "$KS" --ks-key-alias "$KS_ALIAS" \
    --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
    --out "$OUT" "$WORK/aligned.apk"
java -jar "$BT/lib/apksigner.jar" verify "$OUT"

echo
echo "OK -> $OUT ($(du -h "$OUT" | cut -f1))"
