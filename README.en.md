# Bullburn by PresionLAB

*[Leer en español](README.md)*

Write USB flash drives from an Android phone, without root, over an OTG cable or adapter.
It has three modules, and you pick which one to use:

- **Windows:** works like Rufus. It builds a new FAT32 partition on the drive, copies the
  files from the ISO and, if `sources/install.wim` is larger than 4 GB, splits it into `.swm`
  files. The drive boots with **UEFI** (Secure Boot included). It does not boot on old
  computers that only have a legacy BIOS.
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

## Building

The project builds without Google's Android Gradle plugin:

```sh
sh tools/make-android-jar.sh   # once: Android 14 classes from Maven Central
sh tools/build-apk.sh          # produces build/apk/bullburn-debug.apk
```

`build-apk.sh` uses Gradle (Kotlin), ProGuard (shrinking only), a check that everything
exists on Android 5.0, `dx`, `aapt2`, `zipalign` and `apksigner` (Debian/Ubuntu packages).
The test APK is signed with a test key created in `keystore/` (not committed).

Tests: `gradle :core:test :app:test`. Some of them use `fsck.fat`, `mtools` and `wimlib-imagex`.

## Status

- Tested with simulated drives (files) and small test images.
- Not yet tested with real USB drives, full Windows ISOs or real Apple DMGs.
- The screens use standard Android views, not Jetpack Compose.

## Licenses

- Bullburn's code is free software under the **GNU GPL version 3** (see `LICENSE`).
- It is based on ideas from Rufus, balenaEtcher, Win32 Disk Imager, EtchDroid, libaums,
  wimlib, dmg2img and LZFSE.
- It uses Apache Commons Compress and XZ for Java (Apache 2.0 and public domain).
- Geist font by Vercel, under the SIL Open Font License 1.1 (`app/src/main/assets/fonts/OFL-Geist.txt`).
- The PresionLAB logo (`app/src/main/assets/presionlab/`) is a PresionLAB trademark: it is
  not covered by the GPL and must not be modified.
