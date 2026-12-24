# Bullburn by PresionLAB

*[Read in English](README.en.md)*

Graba memorias USB desde un teléfono Android, sin root, por un cable o adaptador OTG.
Tiene tres módulos y la persona elige cuál usar:

- **Windows:** al estilo de Rufus. Arma una partición FAT32 nueva en la memoria, copia los
  archivos de la ISO y, si `sources/install.wim` pasa de 4 GB, lo parte en archivos `.swm`.
  La memoria arranca por **UEFI** (con Secure Boot). No arranca en computadoras viejas que
  solo tienen BIOS.
- **Linux:** al estilo de balenaEtcher y Win32 Disk Imager. Graba la ISO o IMG tal cual, byte
  por byte, y al final la lee de vuelta para comprobarla. Muestra la huella SHA-256 de la imagen
  para compararla con la de la página de descarga. Las imágenes comprimidas (`.xz`, `.gz`,
  `.zip`…) hay que descomprimirlas antes.
- **Mac:** graba imágenes `.img` y `.dmg`. Los DMG se descomprimen mientras se graban
  (zlib, bzip2, LZFSE, LZMA y ADC). Avisa si el DMG tiene contraseña y si la imagen no trae
  `boot.efi` (por ejemplo, cuando solo contiene un `.pkg`).

Antes de borrar, la app muestra el nombre, el tamaño y el volumen actual de la memoria elegida.
La grabación sigue con la pantalla bloqueada (servicio en primer plano).

Funciona desde Android 5.0 (API 21).

## Cómo se arma

El proyecto se compila sin el plugin de Android de Google:

```sh
sh tools/make-android-jar.sh   # una vez: clases de Android 14 desde Maven Central
sh tools/build-apk.sh          # deja build/apk/bullburn-debug.apk
```

`build-apk.sh` usa Gradle (Kotlin), ProGuard (solo para reducir), una revisión de que todo
exista en Android 5.0, `dx`, `aapt2`, `zipalign` y `apksigner` (paquetes de Debian/Ubuntu).
El APK de prueba se firma con una llave de prueba que se crea en `keystore/` (no se sube).

Pruebas: `gradle :core:test :app:test`. Algunas usan `fsck.fat`, `mtools` y `wimlib-imagex`.

## Estado

- Probado con memorias simuladas (archivos) e imágenes de prueba pequeñas.
- Falta probar con memorias USB reales, ISO completas de Windows y DMG reales de Apple.
- Las pantallas usan vistas normales de Android, no Jetpack Compose.

## Licencias

- El código de Bullburn es software libre bajo la **GNU GPL versión 3** (ver `LICENSE`).
- Se basa en ideas de Rufus, balenaEtcher, Win32 Disk Imager, EtchDroid, libaums, wimlib,
  dmg2img y LZFSE.
- Usa Apache Commons Compress y XZ for Java (Apache 2.0 y dominio público).
- Fuente Geist de Vercel, bajo la SIL Open Font License 1.1 (`app/src/main/assets/fonts/OFL-Geist.txt`).
- El logo de PresionLAB (`app/src/main/assets/presionlab/`) es marca de PresionLAB: no está
  bajo la GPL y no se debe modificar.
