#!/bin/sh
# Arma sdk/android-34.jar (las clases de Android 14 para compilar) desde Maven
# Central, sin el SDK de Google. Se usa cuando dl.google.com no está disponible.
set -eu
cd "$(dirname "$0")/.."
mkdir -p sdk build/robo
url=https://repo.maven.apache.org/maven2/org/robolectric/android-all/14-robolectric-10818077/android-all-14-robolectric-10818077.jar
[ -f build/robo/all.jar ] || curl -fsSL -o build/robo/all.jar "$url"
rm -rf build/robo/x && mkdir build/robo/x && cd build/robo/x
unzip -q ../all.jar 'android/*' 'java/*' 'javax/*' 'dalvik/*' 'org/json/*' 'org/xml/*' 'org/w3c/*' 'org/xmlpull/*' 'org/apache/http/*' resources.arsc AndroidManifest.xml 'res/*' || true
rm -f ../../../sdk/android-34.jar && zip -qr ../../../sdk/android-34.jar .
echo "listo: sdk/android-34.jar"
