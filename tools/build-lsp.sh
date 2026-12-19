#!/usr/bin/env bash
# Builds the standalone Openinstall app (package com.miaocuijiao.installer) that
# also ships the LSPosed module entry (InxLocker-style install redirection).
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
BT="${BUILD_TOOLS:-}"
PLATFORM="${PLATFORM:-android-36}"
[ -n "$SDK" ] || { echo "set ANDROID_SDK_ROOT"; exit 1; }
[ -n "$BT" ] || BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
AJ="$SDK/platforms/$PLATFORM/android.jar"
LSP_API="${LIBXPOSED_API_JAR:-$HERE/libs/libxposed-api.jar}"
HIDDEN="${HIDDEN_API_JAR:-$HERE/libs/hiddenapibypass-6.2.jar}"
OUT="$HERE/build-lsp"
APK="$HERE/Openinstall-LSP.apk"

rm -rf "$OUT"; mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/res"

echo "==> javac"
javac -source 17 -target 17 -nowarn   -classpath "$AJ:$LSP_API:$HIDDEN"   -d "$OUT/classes"   $(find "$HERE/src" "$HERE/lsp-src" -name '*.java')

echo "==> d8"
"$BT/d8" --min-api 26 --lib "$AJ" --lib "$LSP_API" --lib "$HIDDEN"   --output "$OUT/dex"   $(find "$OUT/classes" -name '*.class') "$HIDDEN"

echo "==> aapt2"
"$BT/aapt2" compile --dir "$HERE/res" -o "$OUT/res.zip"
"$BT/aapt2" link -I "$AJ" --manifest "$HERE/AndroidManifest-lsp.xml"   -o "$OUT/base.apk" --min-sdk-version 26 --target-sdk-version 36 "$OUT/res.zip"

echo "==> pack dex + xposed metadata"
python3 - "$OUT" "$HERE" <<'PY'
import shutil, sys, zipfile, os
o, here = sys.argv[1], sys.argv[2]
shutil.copyfile(f"{o}/base.apk", f"{o}/unaligned.apk")
with zipfile.ZipFile(f"{o}/unaligned.apk", "a", zipfile.ZIP_DEFLATED) as z:
    z.write(f"{o}/dex/classes.dex", "classes.dex")
    root = os.path.join(here, "lsp-module")
    for cur, _, files in os.walk(root):
        for name in sorted(files):
            full = os.path.join(cur, name)
            rel = os.path.relpath(full, root)
            z.write(full, rel)
PY

echo "==> zipalign"
"$BT/zipalign" -f -p 4 "$OUT/unaligned.apk" "$APK"

if [ -n "${KEYSTORE:-}" ]; then
  echo "==> sign with $KEYSTORE"
  "$BT/apksigner" sign --ks "$KEYSTORE"     --ks-pass "pass:${KEYSTORE_PASS:-}" --key-pass "pass:${KEY_PASS:-${KEYSTORE_PASS:-}}"     --ks-key-alias "${KEY_ALIAS:-}"     --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true     "$APK"
  "$BT/apksigner" verify "$APK"
else
  echo "==> NOT signed (set KEYSTORE to sign)"
fi

echo "==> $APK"
ls -la "$APK"
