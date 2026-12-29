<p align="center"><img src="docs/icono.png" alt="Ícono de Bullburn: una llama" width="168"></p>

<h1 align="center">Bullburn</h1>

<p align="center">by <b>PresionLAB</b><br>
Graba memorias USB de Windows, Linux y Mac desde un teléfono Android,<br>sin root, por un cable o adaptador OTG.</p>

<p align="center"><a href="https://github.com/presionlab-code/bullburn/releases/latest"><b>Descargar la última versión</b></a> · Android 5.0 o más nuevo · <a href="README.en.md">Read in English</a></p>

<p align="center">
  <img src="docs/capturas/inicio.png" alt="Inicio" width="230">
  <img src="docs/capturas/modulo-windows.png" alt="Módulo Windows con la ISO y la memoria elegidas" width="230">
  <img src="docs/capturas/resultado-windows.png" alt="La memoria quedó lista" width="230">
</p>

**En esta página:** [Instalar](#instalar) · [Cómo se usa](#cómo-se-usa) · [Los tres módulos](#los-tres-módulos) ·
[Ajustes](#ajustes) · [Cómo se arma](#cómo-se-arma) · [Estado](#estado) · [Licencias](#licencias)

## Instalar

1. En [la última versión](https://github.com/presionlab-code/bullburn/releases/latest) baja el archivo `.apk` y ábrelo en el teléfono.
2. Si Android pregunta, deja que tu navegador instale aplicaciones.
3. Abre Bullburn. No hace falta root ni computadora.

Necesitas un teléfono que acepte memorias USB (OTG) y una memoria. Si la memoria no es USB-C, usa un adaptador.

## Cómo se usa

> **Grabar borra todo lo que tiene la memoria.** Guarda antes lo que quieras conservar.

**1. Elige qué vas a grabar:** Windows, Linux o Mac.

**2. Toca Elegir imagen** y busca la ISO, IMG o DMG que descargaste. La app te dice si sirve.

**3. Conecta la memoria.** Aparece sola; elígela y toca **Grabar**. Android puede pedirte permiso para usarla.

<p align="center">
  <img src="docs/capturas/modulo-windows.png" alt="Módulo Windows" width="230">
  <img src="docs/capturas/modulo-linux.png" alt="Módulo Linux" width="230">
</p>

**4. Confirma.** Antes de borrar, la app muestra el nombre, el tamaño y el volumen actual de la memoria. Revisa
que sea la correcta y toca **Borrar y grabar**.

**5. Espera.** Puedes bloquear la pantalla: la grabación sigue. No desconectes la memoria hasta ver
**La memoria quedó lista**.

<p align="center">
  <img src="docs/capturas/confirmar.png" alt="Confirmación antes de borrar" width="230">
  <img src="docs/capturas/progreso.png" alt="Grabando" width="230">
  <img src="docs/capturas/resultado-windows.png" alt="La memoria quedó lista" width="230">
</p>

**6. Arranca la computadora desde la memoria.** Conéctala, enciéndela y abre el menú de arranque; casi siempre
es una tecla como F12, F9 o Esc al encender.

## Los tres módulos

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

<p align="center">
  <img src="docs/capturas/opciones-windows.png" alt="Opciones de Windows" width="230">
</p>

## Ajustes

Se abren con el engranaje de arriba a la derecha.

<p align="center">
  <img src="docs/capturas/ajustes.png" alt="Ajustes" width="230">
  <img src="docs/capturas/inicio-oscuro.png" alt="Inicio en modo oscuro" width="230">
</p>

| Ajuste | Para qué sirve |
|---|---|
| **Tema** | Automático, claro u oscuro |
| **Comprobar siempre al terminar** | Lee la memoria de vuelta para confirmar que todo quedó bien |
| **Mantener la pantalla encendida** | Solo mientras graba |
| **Buscar actualización** | Busca aquí la última versión y la instala |
| **Buscar al abrir la app** | Avisa en Inicio cuando hay una versión nueva |

**Se actualiza sola:** al abrirla busca, como mucho dos veces al día, si hay una versión nueva en este repositorio y
se instala con un toque. Para eso usa internet, y solo para eso: no envía datos tuyos ni del
teléfono. Las versiones hasta la 0.13 no traen este botón: la primera vez hay que instalar la nueva a mano.

Las capturas son de las versiones 0.11 a 0.14; algún detalle puede verse distinto.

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
