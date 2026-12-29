# Bullburn by PresionLAB

*[Read in English](README.en.md)*

Graba memorias USB desde un teléfono Android, sin root, por un cable o adaptador OTG.
Tiene tres módulos y la persona elige cuál usar:

- **Windows:** al estilo de Rufus en modo NTFS. Arma una partición NTFS nueva en la memoria y
  copia los archivos de la ISO, con `sources/install.wim` entero, sin partirlo. Al final de la
  memoria pone la partición pequeña **UEFI:NTFS** de Rufus, que deja arrancar desde NTFS en una
  PC con **UEFI**. Sus cargadores están firmados por Microsoft: con el Arranque seguro (Secure
  Boot) encendido, puede que haya que permitir los certificados de terceros (Microsoft UEFI CA).
  No arranca en computadoras viejas que solo tienen BIOS.

  Opciones de Windows (todas opcionales; la primera viene marcada):
  - Saltar la cuenta de Microsoft y dejar crear una cuenta local.
  - Crear el usuario de una vez (instalación desatendida), con un contador de equipos: cada
    Windows instalado resta uno al primer arranque y, al llegar a cero, la memoria borra la
    contraseña. Mientras tanto la contraseña queda escrita en la memoria.
  - Quitar los requisitos de TPM 2.0, Arranque seguro, RAM y procesador (registro LabConfig).
  - Arrancar con el cargador firmado con el certificado "Windows UEFI CA 2023", si la ISO lo
    trae en `sources/boot.wim`.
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

**Se actualiza sola:** al abrirla busca, como mucho dos veces al día, si hay una versión nueva en
los releases de este repositorio. Si la hay, avisa en Inicio y se instala con un toque. También se
puede buscar a mano o apagar el aviso en **Ajustes → Actualizaciones**. Para eso usa internet, y
solo para eso: no envía datos tuyos ni del teléfono. Las versiones hasta la 0.13 no traen este
botón: la primera vez hay que instalar la nueva a mano.

## Capturas

Tomadas en un Pixel 7 Pro con la versión 0.12 (el resultado, con la 0.11): inicio en claro y en
oscuro, módulo Windows, opciones de Windows, confirmación, progreso, módulo Linux y resultado.

<p>
  <img src="docs/capturas/inicio.png" alt="Inicio" width="240">
  <img src="docs/capturas/inicio-oscuro.png" alt="Inicio en modo oscuro" width="240">
  <img src="docs/capturas/modulo-windows.png" alt="Módulo Windows con la ISO y la memoria elegidas" width="240">
</p>

<p>
  <img src="docs/capturas/opciones-windows.png" alt="Opciones de Windows" width="240">
  <img src="docs/capturas/confirmar.png" alt="Confirmación antes de borrar" width="240">
  <img src="docs/capturas/progreso.png" alt="Grabando" width="240">
</p>

<p>
  <img src="docs/capturas/modulo-linux.png" alt="Módulo Linux" width="240">
  <img src="docs/capturas/resultado-windows.png" alt="La memoria quedó lista" width="240">
</p>

## Cómo se arma

El proyecto se compila sin el plugin de Android de Google:

```sh
sh tools/make-android-jar.sh   # una vez: clases de Android 14 desde Maven Central
sh tools/build-apk.sh          # deja build/apk/bullburn-debug.apk
```

`build-apk.sh` usa Gradle (Kotlin), ProGuard (solo para reducir), una revisión de que todo
exista en Android 5.0, `dx`, `aapt2`, `zipalign` y `apksigner` (paquetes de Debian/Ubuntu).
El APK de prueba se firma con una llave de prueba que se crea en `keystore/` (no se sube).
Las versiones finales se firman con la llave fija de PresionLAB: los pasos están en
[FIRMA.md](FIRMA.md).

Pruebas: `gradle :core:test :app:test`. Algunas usan `fsck.fat`, `mtools`, `wimlib-imagex` y
las herramientas de `ntfs-3g` (`ntfscat`, `ntfsls`, `ntfsfix`).

## Estado

- Hasta ahora solo se ha probado la versión de Android.
- Probado en un Pixel 7 Pro con memorias USB reales: una ISO de Windows 10 grabada en NTFS se
  instaló en una PC Dell, y también funcionaron imágenes de Linux y de Mac.
- Probado además con memorias simuladas (archivos) e imágenes de prueba pequeñas.
- Las opciones de Windows de la versión 0.12 todavía no se han probado en una instalación real.
- Falta probar Windows 11 completo y teléfonos con Android 5.
- Las pantallas usan vistas normales de Android, no Jetpack Compose.

## Licencias

- El código de Bullburn es software libre bajo la **GNU GPL versión 3** (ver `LICENSE`).
- Se basa en ideas de Rufus, balenaEtcher, Win32 Disk Imager, EtchDroid, libaums, wimlib,
  dmg2img y LZFSE.
- El NTFS sigue lo que hace `mkntfs` de ntfs-3g (GPLv2 o posterior): los registros del sistema
  salen de una plantilla de un volumen vacío creado con `mkntfs` (`tools/ntfs/`).
- `app/src/main/assets/uefi-ntfs.img` es la partición UEFI:NTFS de Rufus, tal cual
  ([pbatard/rufus](https://github.com/pbatard/rufus), `res/uefi`). Trae el cargador
  [UEFI:NTFS](https://github.com/pbatard/uefi-ntfs) y los controladores NTFS de ntfs-3g y exFAT
  de [EfiFs](https://github.com/pbatard/efifs), todos bajo GPL.
- Usa Apache Commons Compress y XZ for Java (Apache 2.0 y dominio público).
- Fuente Geist de Vercel, bajo la SIL Open Font License 1.1 (`app/src/main/assets/fonts/OFL-Geist.txt`).
- El logo de PresionLAB (`app/src/main/res/drawable/logo_presionlab_*.xml`) es marca de PresionLAB: no está
  bajo la GPL y no se debe modificar.
