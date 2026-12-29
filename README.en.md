# Bullburn by PresionLAB

*[Leer en español](README.md)*

Write USB flash drives from an Android phone, without root, over an OTG cable or adapter.
It has three modules, and you pick which one to use:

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

Before erasing anything, the app shows the name, size and current volume name of the chosen drive.
Writing keeps going with the screen locked (foreground service).

Runs on Android 5.0 (API 21) and later.

**Updates itself:** when you open it, it checks this repository's releases for a new version, at
most twice a day. If there is one, the home screen says so and one tap installs it. You can also
check by hand or turn this off in **Ajustes → Actualizaciones**. That is the only thing it uses the
internet for: it sends no data about you or your phone. Versions up to 0.13 do not have this, so
install the new one by hand the first time.

## Screenshots

Taken on a Pixel 7 Pro with version 0.12 (the result screen with 0.11). The app is in Spanish:
home in light and dark mode, Windows module, Windows options, confirmation, progress, Linux
module and result.

<p>
  <img src="docs/capturas/inicio.png" alt="Home" width="240">
  <img src="docs/capturas/inicio-oscuro.png" alt="Home in dark mode" width="240">
  <img src="docs/capturas/modulo-windows.png" alt="Windows module with the ISO and the drive chosen" width="240">
</p>

<p>
  <img src="docs/capturas/opciones-windows.png" alt="Windows options" width="240">
  <img src="docs/capturas/confirmar.png" alt="Confirmation before erasing" width="240">
  <img src="docs/capturas/progreso.png" alt="Writing" width="240">
</p>

<p>
  <img src="docs/capturas/modulo-linux.png" alt="Linux module" width="240">
  <img src="docs/capturas/resultado-windows.png" alt="The drive is ready" width="240">
</p>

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
