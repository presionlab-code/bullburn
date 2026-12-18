#!/bin/sh
# Reduce el código con ProGuard, lo pasa a dex para Android 5.0 (API 21) y revisa
# que no use nada que falte en esa versión. Deja build/android/classes.dex.zip.
set -eu
cd "$(dirname "$0")/.."
ROOT=$(pwd -P)
G=/opt/gradle-8.14.3/bin/gradle; command -v gradle >/dev/null && G=gradle
"$G" -q :core:jar :app:jar :app:toolPaths
. app/build/tool-paths.sh
OUT=build/android; rm -rf "$OUT"; mkdir -p "$OUT"
JAVA_HOME_DIR=$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")
{
  echo "-injars $ROOT/core/build/libs/core.jar"
  echo "-injars $ROOT/app/build/libs/app.jar"
  for j in $RUNTIME; do echo "-injars $j(!META-INF/**,!module-info.class)"; done
  echo "-libraryjars $ROOT/sdk/android-34.jar"
  echo "-libraryjars $JAVA_HOME_DIR/jmods/java.base.jmod(!**.jar,!module-info.class)"
  echo "-outjars $ROOT/$OUT/app-min.jar"
  cat app/proguard.pro
} > "$OUT/rules.pro"
java -cp "$PROGUARD" proguard.ProGuard @"$OUT/rules.pro" > "$OUT/proguard.log" 2>&1 || { tail -20 "$OUT/proguard.log"; exit 1; }
java -cp "$SNIFFER" tools/apicheck/Check.java "$SIGNATURE" "$OUT/app-min.jar"
DX=${DX:-/usr/lib/android-sdk/build-tools/debian/dx}
"$DX" --dex --multi-dex --min-sdk-version=21 --output="$OUT/classes.dex.zip" "$OUT/app-min.jar"
echo "listo: $OUT/classes.dex.zip"
