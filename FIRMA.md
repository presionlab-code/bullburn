# Firma de las versiones finales

*[English below](#signing-release-builds)*

Las versiones de prueba se firman con una llave temporal. Las versiones finales se firman
siempre con la misma llave de PresionLAB, para que cada actualización se instale encima de la
anterior sin borrar la app.

**Guarda la llave y su contraseña en un lugar seguro y haz una copia.** Si se pierde, las
versiones nuevas ya no se podrán instalar encima de las que la gente tiene. Nunca la subas al
repositorio.

## 1. Crear la llave (una sola vez)

En tu computadora, con Java instalado:

```sh
keytool -genkeypair -v -keystore bullburn-release.jks -alias bullburn \
  -keyalg RSA -keysize 4096 -validity 10000
```

Te pide una contraseña y tus datos (nombre, organización, país). Usa la misma contraseña para
el almacén y para la llave.

## 2. Pasar la llave a texto

```sh
# Linux
base64 -w0 bullburn-release.jks > bullburn-release.txt
# Mac
base64 -i bullburn-release.jks -o bullburn-release.txt
```

Borra `bullburn-release.txt` cuando termines el paso 3.

## 3. Cargar los secretos en GitHub

En el repositorio: **Settings → Secrets and variables → Actions → New repository secret**.
Crea estos tres:

| Secreto | Qué lleva |
|---|---|
| `FIRMA_APK_BASE64` | Todo el contenido de `bullburn-release.txt` |
| `FIRMA_APK_CLAVE` | La contraseña de la llave |
| `FIRMA_APK_ALIAS` | `bullburn` (o el alias que usaste) |

## 4. Sacar una versión firmada

- Desde la 0.13 se firma en la computadora (ver abajo) y la llave no se sube a GitHub.
- Si cargaste los secretos, también puedes ir a **Actions → APK firmado** y tocar **Run workflow**.
- Al terminar, baja el APK desde **Artifacts** al final de la corrida (`bullburn-apk`).
- Publica el release a mano y adjunta ese APK. El flujo no crea releases.

En tu computadora también puedes firmarla, sin GitHub:

```sh
export FIRMA_APK_ARCHIVO=/ruta/bullburn-release.jks FIRMA_APK_ALIAS=bullburn
read -rs FIRMA_APK_CLAVE && export FIRMA_APK_CLAVE   # escribe la contraseña
sh tools/build-apk.sh                                # deja build/apk/bullburn-<versión>.apk
```

**Una sola vez:** la primera versión final no se instala encima de una versión de prueba,
porque la llave es otra. Desinstala la de prueba antes de instalar la primera final.

---

# Signing release builds

Test builds are signed with a temporary key. Release builds are always signed with the same
PresionLAB key, so each update installs over the previous one without removing the app.

**Keep the key and its password somewhere safe and make a backup.** If it is lost, new
versions can no longer be installed over the ones people already have. Never commit it.

## 1. Create the key (once)

On your computer, with Java installed:

```sh
keytool -genkeypair -v -keystore bullburn-release.jks -alias bullburn \
  -keyalg RSA -keysize 4096 -validity 10000
```

It asks for a password and your details (name, organization, country). Use the same password
for the keystore and the key.

## 2. Turn the key into text

```sh
# Linux
base64 -w0 bullburn-release.jks > bullburn-release.txt
# Mac
base64 -i bullburn-release.jks -o bullburn-release.txt
```

Delete `bullburn-release.txt` once step 3 is done.

## 3. Add the secrets on GitHub

In the repository: **Settings → Secrets and variables → Actions → New repository secret**.
Create these three:

| Secret | Contents |
|---|---|
| `FIRMA_APK_BASE64` | The whole content of `bullburn-release.txt` |
| `FIRMA_APK_CLAVE` | The key's password |
| `FIRMA_APK_ALIAS` | `bullburn` (or the alias you used) |

## 4. Build a signed version

- Since 0.13, releases are signed on the computer (see below) and the key is not uploaded to GitHub.
- If you added the secrets, you can also open **Actions → APK firmado** and press **Run workflow**.
- When it finishes, download the APK from **Artifacts** at the bottom of the run
  (`bullburn-apk`).
- Publish the release by hand and attach that APK. The workflow does not create releases.

You can also sign on your own computer, without GitHub:

```sh
export FIRMA_APK_ARCHIVO=/path/bullburn-release.jks FIRMA_APK_ALIAS=bullburn
read -rs FIRMA_APK_CLAVE && export FIRMA_APK_CLAVE   # type the password
sh tools/build-apk.sh                                # leaves build/apk/bullburn-<version>.apk
```

**Once only:** the first release build will not install over a test build, because the key is
different. Uninstall the test build before installing the first release.
