#!/usr/bin/env bash
# Builds the system PackageInstaller replacement APK without Gradle.
# Needs: JDK 17+, Android SDK build-tools + platform, zip, python3.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
BT="${BUILD_TOOLS:-}"
PLATFORM="${PLATFORM:-android-36}"

[ -n "$SDK" ] || { echo "set ANDROID_SDK_ROOT"; exit 1; }
[ -n "$BT" ] || BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
AJ="$SDK/platforms/$PLATFORM/android.jar"
OUT="$HERE/build"
APK="$HERE/Openinstall.apk"

rm -rf "$OUT"; mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/res"

echo "==> javac"
javac -source 17 -target 17 -nowarn -classpath "$AJ" -d "$OUT/classes" \
  $(find "$HERE/src" -name '*.java')

echo "==> d8"
"$BT/d8" --min-api 26 --lib "$AJ" --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

echo "==> aapt2"
"$BT/aapt2" compile --dir "$HERE/res" -o "$OUT/res.zip"
"$BT/aapt2" link -I "$AJ" --manifest "$HERE/AndroidManifest.xml" \
  -o "$OUT/base.apk" --min-sdk-version 26 --target-sdk-version 36 "$OUT/res.zip"

echo "==> pack dex"
python3 - "$OUT" <<'PY'
import shutil, sys, zipfile
o = sys.argv[1]
shutil.copyfile(f"{o}/base.apk", f"{o}/unaligned.apk")
with zipfile.ZipFile(f"{o}/unaligned.apk", "a", zipfile.ZIP_DEFLATED) as z:
    z.write(f"{o}/dex/classes.dex", "classes.dex")
PY

echo "==> zipalign"
"$BT/zipalign" -f -p 4 "$OUT/unaligned.apk" "$APK"

if [ -n "${KEYSTORE:-}" ]; then
  echo "==> sign with $KEYSTORE"
  "$BT/apksigner" sign --ks "$KEYSTORE" \
    --ks-pass "pass:${KEYSTORE_PASS:-}" --key-pass "pass:${KEY_PASS:-$KEYSTORE_PASS:-}" \
    --ks-key-alias "${KEY_ALIAS:-}" \
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
    "$APK"
  "$BT/apksigner" verify "$APK"
else
  echo "==> NOT signed (set KEYSTORE to sign)"
fi

echo "==> $APK"
ls -la "$APK"
