#!/bin/sh
# Arma el APK de Bullburn sin el plugin de Android de Google:
# aapt2 (recursos), check-android.sh (código para Android 5+), zipalign y apksigner.
#
# Sin llave propia deja build/apk/bullburn-debug.apk, firmado con una llave de prueba.
# Con la llave fija de PresionLAB (ver FIRMA.md) deja build/apk/bullburn-<versión>.apk:
#   FIRMA_APK_BASE64  el archivo .jks en base64 (o FIRMA_APK_ARCHIVO con la ruta al .jks)
#   FIRMA_APK_CLAVE   la contraseña del almacén y de la llave
#   FIRMA_APK_ALIAS   el alias de la llave
# Las contraseñas se pasan a apksigner por variable de entorno y nunca se imprimen.
set -eu
cd "$(dirname "$0")/.."
ROOT=$(pwd -P)
MANIFEST=app/src/main/AndroidManifest.xml
VC=$(sed -n 's/.*android:versionCode="\([0-9]*\)".*/\1/p' "$MANIFEST")
VN=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$MANIFEST")
[ -n "$VC" ] && [ -n "$VN" ] || { echo "No encontré versionCode/versionName en $MANIFEST" >&2; exit 1; }

FIRMA=prueba
if [ -n "${FIRMA_APK_BASE64:-}" ] || [ -n "${FIRMA_APK_ARCHIVO:-}" ]; then
  [ -n "${FIRMA_APK_CLAVE:-}" ] && [ -n "${FIRMA_APK_ALIAS:-}" ] || {
    echo "Falta FIRMA_APK_CLAVE o FIRMA_APK_ALIAS para firmar con la llave propia (ver FIRMA.md)." >&2; exit 1; }
  FIRMA=propia
fi

sh tools/check-android.sh
OUT=build/apk
rm -rf "$OUT"; mkdir -p "$OUT/dex"
aapt2 compile --dir app/src/main/res -o "$OUT/res.zip"
aapt2 link -o "$OUT/base.apk" -I sdk/android-34.jar \
  --manifest app/src/main/AndroidManifest.xml -A app/src/main/assets \
  --min-sdk-version 21 --target-sdk-version 34 --version-code "$VC" --version-name "$VN" \
  "$OUT/res.zip"
unzip -q build/android/classes.dex.zip -d "$OUT/dex"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q "$ROOT/$OUT/unsigned.apk" classes*.dex)
zipalign -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
if [ "$FIRMA" = propia ]; then
  # Versión final: llave fija, para que cada actualización se instale encima de la anterior.
  KS="$OUT/firma.jks"
  trap 'rm -f "$ROOT/$OUT/firma.jks"' EXIT
  umask 077
  if [ -n "${FIRMA_APK_BASE64:-}" ]; then
    printf '%s' "$FIRMA_APK_BASE64" | base64 -d > "$KS" 2>/dev/null || { echo "FIRMA_APK_BASE64 no es base64 válido." >&2; exit 1; }
  else
    cp "$FIRMA_APK_ARCHIVO" "$KS"
  fi
  APK="$OUT/bullburn-$VN.apk"
  apksigner sign --ks "$KS" --ks-pass env:FIRMA_APK_CLAVE --key-pass env:FIRMA_APK_CLAVE \
    --ks-key-alias "$FIRMA_APK_ALIAS" --min-sdk-version 21 --out "$APK" "$OUT/aligned.apk"
  rm -f "$KS"
else
  # Llave de prueba (no es secreta, pero no se sube al repositorio).
  KS=keystore/debug.keystore
  if [ ! -f "$KS" ]; then
    mkdir -p keystore
    keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias androiddebugkey \
      -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Bullburn Debug,O=PresionLAB" >/dev/null 2>&1
  fi
  APK="$OUT/bullburn-debug.apk"
  apksigner sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey \
    --min-sdk-version 21 --out "$APK" "$OUT/aligned.apk"
fi
apksigner verify --min-sdk-version 21 "$APK"
rm -f "$OUT/unsigned.apk" "$OUT/aligned.apk"
ls -l "$APK"
echo "listo: $APK (firma $FIRMA, versión $VN)"
