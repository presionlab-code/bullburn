<p align="center"><img src="docs/icono.png" alt="Bullburn icon: a flame" width="168"></p>

<h1 align="center">Bullburn</h1>

<p align="center">by <b>PresionLAB</b><br>
Write Windows, Linux and Mac USB drives from an Android phone,<br>without root, over an OTG cable or adapter.</p>

<p align="center"><a href="https://github.com/presionlab-code/bullburn/releases/latest"><b>Download the latest version</b></a> · Android 5.0 or newer · <a href="README.md">Leer en español</a></p>

<p align="center">
  <img src="docs/capturas/inicio.png" alt="Home" width="31%">
  <img src="docs/capturas/modulo-windows.png" alt="Windows module with the ISO and the drive chosen" width="31%">
  <img src="docs/capturas/resultado-windows.png" alt="The drive is ready" width="31%">
</p>

**On this page:** [Install](#install) · [How to use it](#how-to-use-it) · [The three modules](#the-three-modules) ·
[Settings](#settings) · [Building](#building) · [Status](#status) · [Licenses](#licenses)

The app itself is in Spanish; button names below are given as they appear, with their meaning.

## Install

1. In [the latest version](https://github.com/presionlab-code/bullburn/releases/latest), download the `.apk` file and open it on the phone.
2. If Android asks, allow your browser to install apps.
3. Open Bullburn. No root and no computer needed.

You need a phone that accepts USB drives (OTG) and a drive. If the drive isn't USB-C, use an adapter.

## How to use it

> **Writing erases everything on the drive.** Save anything you want to keep first.

**1. Pick what to write:** Windows, Linux or Mac.

**2. Tap *Elegir imagen*** (choose image) and find the ISO, IMG or DMG you downloaded. The app tells you if it works.

**3. Connect the drive.** It shows up by itself; select it and tap ***Grabar*** (write). Android may ask for permission.

<p align="center">
  <img src="docs/capturas/modulo-windows.png" alt="Windows module" width="230">
  <img src="docs/capturas/modulo-linux.png" alt="Linux module" width="230">
</p>

**4. Confirm.** Before erasing, the app shows the drive's name, size and current volume. Check it's the right
one and tap ***Borrar y grabar*** (erase and write).

**5. Wait.** You can lock the screen: writing goes on. Don't unplug the drive until you see
***La memoria quedó lista*** (the drive is ready).

<p align="center">
  <img src="docs/capturas/confirmar.png" alt="Confirmation before erasing" width="31%">
  <img src="docs/capturas/progreso.png" alt="Writing" width="31%">
  <img src="docs/capturas/resultado-windows.png" alt="The drive is ready" width="31%">
</p>

**6. Boot the computer from the drive.** Plug it in, turn the computer on and open its boot menu, usually with a key
such as F12, F9 or Esc.

## The three modules

- **Windows:** works like Rufus in NTFS mode. It builds a new NTFS partition on the drive and
  copies the files from the ISO, with `sources/install.wim` whole, not split. At the end of the
  drive it adds Rufus's small **UEFI:NTFS** partition, which lets a **UEFI** PC boot from NTFS.
  Its loaders are signed by Microsoft: with Secure Boot on, you may need to allow third-party
  certificates (Microsoft UEFI CA) on the PC. It does not boot on old computers that only have
  a legacy BIOS.

  Windows options (all optional; the first one is on by default):
  - Skip the Microsoft account and allow a local account.
  - Create the user up front (unattended install), with an install counter: each installed
    Windows takes one off at first boot and, at zero, the drive deletes the password. Until
    then the password stays written on the drive.
  - Remove the TPM 2.0, Secure Boot, RAM and CPU requirements (LabConfig registry keys).
  - Boot with the loader signed with the "Windows UEFI CA 2023" certificate, when the ISO has
    it in `sources/boot.wim`.
- **Linux:** works like balenaEtcher and Win32 Disk Imager. It writes the ISO or IMG as is,
  byte by byte, and reads it back at the end to verify it. It shows the image's SHA-256
  checksum so you can compare it with the one on the download page. Compressed images
  (`.xz`, `.gz`, `.zip`…) must be decompressed first.
- **Mac:** writes `.img` and `.dmg` images. DMG files are decompressed while they are written
  (zlib, bzip2, LZFSE, LZMA and ADC). It warns you if the DMG is password-protected and if the
  image has no `boot.efi` (for example, when it only contains a `.pkg`).

<p align="center">
  <img src="docs/capturas/opciones-windows.png" alt="Windows options" width="230">
</p>

## Settings

Open them with the gear at the top right.

<p align="center">
  <img src="docs/capturas/ajustes.png" alt="Settings" width="230">
  <img src="docs/capturas/inicio-oscuro.png" alt="Home in dark mode" width="230">
</p>

| Setting | What it does |
|---|---|
| **Tema** | Theme: automatic, light or dark |
| **Comprobar siempre al terminar** | Reads the drive back to confirm everything was written correctly |
| **Mantener la pantalla encendida** | Keeps the screen on, only while writing |
| **Buscar actualización** | Looks for the latest version here and installs it |
| **Buscar al abrir la app** | Tells you on Home when there is a new version |

**It updates itself:** when opened, at most twice a day, it checks this repository for a new version, which installs with
one tap. That is the only thing it uses the internet for: it sends no data about you or the phone.
Versions up to 0.13 don't have this button: install the new one by hand the first time.

Screenshots are from versions 0.11 to 0.14; some details may look different.

## Building

The project builds without Google's Android Gradle plugin:

```sh
sh tools/make-android-jar.sh   # once: Android 14 classes from Maven Central
sh tools/build-apk.sh          # produces build/apk/bullburn-debug.apk
```

`build-apk.sh` uses Gradle (Kotlin), ProGuard (shrinking only), a check that everything
exists on Android 5.0, `dx`, `aapt2`, `zipalign` and `apksigner` (Debian/Ubuntu packages).
The test APK is signed with a test key created in `keystore/` (not committed).
Release builds are signed with the fixed PresionLAB key: the steps are in [FIRMA.md](FIRMA.md).

Tests: `gradle :core:test :app:test`. Some of them use `fsck.fat`, `mtools`, `wimlib-imagex` and
the `ntfs-3g` tools (`ntfscat`, `ntfsls`, `ntfsfix`).

## Status

- So far only the Android version has been tested.
- Tested on a Pixel 7 Pro with real USB drives: a Windows 10 ISO written in NTFS installed on a
  Dell PC, and Linux and Mac images worked too.
- Also tested with simulated drives (files) and small test images.
- The Windows options in version 0.12 have not been tested in a real install yet.
- Not yet tested: a full Windows 11 install and phones with Android 5.
- The screens use standard Android views, not Jetpack Compose.

## Licenses

- Bullburn's code is free software under the **GNU GPL version 3** (see `LICENSE`).
- It is based on ideas from Rufus, balenaEtcher, Win32 Disk Imager, EtchDroid, libaums,
  wimlib, dmg2img and LZFSE.
- The NTFS layout follows ntfs-3g's `mkntfs` (GPLv2 or later): the system records come from
  a template of an empty volume made with `mkntfs` (`tools/ntfs/`).
- `app/src/main/assets/uefi-ntfs.img` is Rufus's UEFI:NTFS partition, unchanged
  ([pbatard/rufus](https://github.com/pbatard/rufus), `res/uefi`). It holds the
  [UEFI:NTFS](https://github.com/pbatard/uefi-ntfs) loader and the NTFS (ntfs-3g) and exFAT
  ([EfiFs](https://github.com/pbatard/efifs)) drivers, all under the GPL.
- It uses Apache Commons Compress and XZ for Java (Apache 2.0 and public domain).
- Geist font by Vercel, under the SIL Open Font License 1.1 (`app/src/main/assets/fonts/OFL-Geist.txt`).
- The PresionLAB logo (`app/src/main/res/drawable/logo_presionlab_*.xml`) is a PresionLAB trademark: it is
  not covered by the GPL and must not be modified.
