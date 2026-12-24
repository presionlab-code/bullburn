#!/bin/sh
# Arma el APK de prueba de Bullburn sin el plugin de Android de Google:
# aapt2 (recursos), check-android.sh (código para Android 5+), zipalign y apksigner.
# Deja build/apk/bullburn-debug.apk firmado con una llave de prueba.
set -eu
cd "$(dirname "$0")/.."
ROOT=$(pwd -P)
sh tools/check-android.sh
OUT=build/apk
rm -rf "$OUT"; mkdir -p "$OUT/dex"
aapt2 compile --dir app/src/main/res -o "$OUT/res.zip"
aapt2 link -o "$OUT/base.apk" -I sdk/android-34.jar \
  --manifest app/src/main/AndroidManifest.xml -A app/src/main/assets \
  --min-sdk-version 21 --target-sdk-version 34 --version-code 10 --version-name 0.10 \
  "$OUT/res.zip"
unzip -q build/android/classes.dex.zip -d "$OUT/dex"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q "$ROOT/$OUT/unsigned.apk" classes*.dex)
zipalign -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
# Llave de prueba (no es secreta, pero no se sube al repositorio).
KS=keystore/debug.keystore
if [ ! -f "$KS" ]; then
  mkdir -p keystore
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Bullburn Debug,O=PresionLAB" >/dev/null 2>&1
fi
apksigner sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey \
  --min-sdk-version 21 --out "$OUT/bullburn-debug.apk" "$OUT/aligned.apk"
apksigner verify --min-sdk-version 21 "$OUT/bullburn-debug.apk"
ls -l "$OUT/bullburn-debug.apk"
echo "listo: $OUT/bullburn-debug.apk"
