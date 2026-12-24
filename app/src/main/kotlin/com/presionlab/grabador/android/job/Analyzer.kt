/*
 * Bullburn by PresionLAB - grabador de memorias USB
 * Copyright (C) 2026 PresionLAB
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package com.presionlab.grabador.android.job

import com.presionlab.grabador.io.ImageSource
import com.presionlab.grabador.io.UserFacingException
import com.presionlab.grabador.iso.IsoFileSystem
import com.presionlab.grabador.mac.DmgImage
import com.presionlab.grabador.windows.WindowsWriter

/** Lo que se le cuenta a la persona sobre la imagen antes de grabar. */
class ImageInfo(
    val name: String,
    val size: Long,
    val subtitle: String,
    val notes: List<Note>,
    /** Bytes que van a quedar en la memoria (para revisar si cabe). */
    val writeBytes: Long,
)

class Note(val kind: Kind, val text: String) {
    enum class Kind { OK, INFO, WARN }
}

/** Revisa la imagen según el módulo elegido. Lanza UserFacingException si no sirve. */
object Analyzer {
    private val compressed = listOf(".xz", ".gz", ".bz2", ".zip", ".7z", ".zst", ".rar")

    fun analyze(module: Module, src: ImageSource): ImageInfo = when (module) {
        Module.WINDOWS -> windows(src)
        Module.LINUX -> linux(src)
        Module.MAC -> mac(src)
    }

    private fun windows(src: ImageSource): ImageInfo {
        val info = try { WindowsWriter.inspect(src) } catch (e: UserFacingException) { throw e } catch (e: Exception) {
            throw UserFacingException("No pude leer esta ISO como un disco de Windows. Revisa que sea una ISO de instalación de Windows.", e)
        }
        val notes = ArrayList<Note>()
        val split = info.splitFile
        if (split != null) {
            val wim = info.fs.root.find(split)?.size ?: 0L
            notes.add(Note(Note.Kind.INFO, "${split.substringAfterLast('/')} pesa ${Fmt.size(wim)}. Lo parto en ${info.splitParts} partes para que quepa en FAT32."))
        }
        notes.add(Note(Note.Kind.INFO, "La memoria queda en NTFS, con install.wim entero, como hace Rufus con esta ISO."))
        if (info.hasUefi) notes.add(Note(Note.Kind.OK, "Arranca por UEFI con el cargador UEFI:NTFS. Con el Arranque seguro encendido, puede que en la PC haya que permitir los certificados de terceros (Microsoft UEFI CA). No arranca en computadoras viejas que solo tienen BIOS."))
        for (w in info.warnings) notes.add(Note(Note.Kind.WARN, w))
        val label = info.label.ifBlank { "ISO de Windows" }
        return ImageInfo(src.name, src.size, "${Fmt.size(src.size)} · $label", notes, info.totalBytes)
    }

    private fun linux(src: ImageSource): ImageInfo {
        val lower = src.name.lowercase()
        compressed.firstOrNull { lower.endsWith(it) }?.let {
            throw UserFacingException("Esta imagen está comprimida ($it). Descomprímela primero y elige el archivo .img o .iso que sale.")
        }
        if (src.size < 2048) throw UserFacingException("El archivo es demasiado pequeño para ser una imagen de disco.")
        val notes = ArrayList<Note>()
        val mbr = ByteArray(512)
        src.readFully(0, mbr)
        val bootable = mbr[510] == 0x55.toByte() && mbr[511] == 0xAA.toByte()
        var isIso = false
        if (src.size > 0x8006) {
            val cd = ByteArray(5)
            src.readFully(0x8001, cd)
            isIso = String(cd, Charsets.US_ASCII) == "CD001"
        }
        if (isIso && looksLikeWindows(src)) {
            notes.add(Note(Note.Kind.WARN, "Parece un instalador de Windows. Para Windows usa el módulo Windows, que la prepara como Rufus."))
        }
        if (hasKoly(src)) notes.add(Note(Note.Kind.WARN, "Parece un DMG de Mac. Para eso usa el módulo Mac, que lo descomprime."))
        when {
            bootable && isIso -> notes.add(Note(Note.Kind.OK, "Es una ISO híbrida: arranca desde USB."))
            bootable -> notes.add(Note(Note.Kind.OK, "Tiene tabla de particiones y arranque."))
            isIso -> notes.add(Note(Note.Kind.WARN, "Esta ISO parece hecha solo para CD o DVD. Se graba igual que con Win32 Disk Imager, pero puede que la memoria no arranque."))
            else -> notes.add(Note(Note.Kind.INFO, "Se graba tal cual, byte por byte."))
        }
        notes.add(Note(Note.Kind.INFO, "Al terminar puedes comparar la huella SHA-256 con la que publica la página de descarga."))
        val kind = when { lower.endsWith(".iso") -> "ISO"; lower.endsWith(".img") -> "IMG"; else -> "imagen" }
        return ImageInfo(src.name, src.size, "${Fmt.size(src.size)} · $kind", notes, src.size)
    }

    private fun mac(src: ImageSource): ImageInfo {
        val dmg = try { DmgImage.open(src) } catch (e: UserFacingException) { throw e } catch (e: Exception) {
            throw UserFacingException("No pude leer este DMG. Puede estar dañado o ser de un formato que no conozco.", e)
        }
        val notes = ArrayList<Note>()
        val subtitle: String
        if (dmg.kind == DmgImage.Kind.UDIF) {
            subtitle = "${Fmt.size(src.size)} · DMG ${dmg.compressionLabel}"
            notes.add(Note(Note.Kind.INFO, "Lo descomprimo mientras grabo. En la memoria ocupa ${Fmt.size(dmg.outputSize)}."))
        } else {
            subtitle = "${Fmt.size(src.size)} · imagen sin comprimir"
            notes.add(Note(Note.Kind.INFO, "Se graba tal cual, byte por byte."))
        }
        notes.add(Note(Note.Kind.INFO, "Mientras grabo reviso que tenga arranque (boot.efi). Si solo trae un .pkg, te aviso al final."))
        return ImageInfo(src.name, src.size, subtitle, notes, dmg.outputSize)
    }

    private fun looksLikeWindows(src: ImageSource): Boolean = try {
        val fs = IsoFileSystem.open(src)
        fs.root.find("sources/install.wim") != null || fs.root.find("sources/install.esd") != null
    } catch (e: Exception) { false }

    private fun hasKoly(src: ImageSource): Boolean = try {
        val b = ByteArray(4)
        src.readFully(src.size - 512, b)
        String(b, Charsets.US_ASCII) == "koly"
    } catch (e: Exception) { false }
}
