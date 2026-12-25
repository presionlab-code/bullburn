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
package com.presionlab.grabador.windows

import com.presionlab.grabador.io.BlockDevice
import com.presionlab.grabador.io.CancelToken
import com.presionlab.grabador.io.ImageSource
import com.presionlab.grabador.io.Phase
import com.presionlab.grabador.io.ProgressListener
import com.presionlab.grabador.io.UserFacingException
import com.presionlab.grabador.iso.IsoEntry
import com.presionlab.grabador.iso.IsoFileSystem
import com.presionlab.grabador.write.VerifyingDevice

/** Lo que se sabe de una ISO de Windows antes de grabar. */
class WindowsIsoInfo(
    val fs: IsoFileSystem,
    val label: String,
    val totalBytes: Long,
    val fileCount: Int,
    /** Archivo que se va a partir (install.wim) y en cuántas partes, o null. */
    val splitFile: String?,
    val splitParts: Int,
    val hasUefi: Boolean,
    val warnings: List<String>,
    internal val maxPart: Long,
    /** true: NTFS con install.wim entero y arranque UEFI:NTFS. false: FAT32 con install.wim partido. */
    val ntfs: Boolean,
)

/**
 * Módulo Windows al estilo Rufus. Por defecto, NTFS: los archivos de la ISO se
 * copian uno a uno, install.wim entero, y al final va la partición UEFI:NTFS de
 * Rufus para arrancar por UEFI. Queda también el modo FAT32 (install.wim partido
 * en .swm), que arranca con el cargador de Microsoft directamente.
 */
object WindowsWriter {
    private const val MAX_FAT_FILE = 0xffffffffL

    /** splitAbove y maxPart solo se cambian en las pruebas. */
    fun inspect(iso: ImageSource, splitAbove: Long = MAX_FAT_FILE, maxPart: Long = WimSplitter.DEFAULT_MAX_PART, ntfs: Boolean = true): WindowsIsoInfo {
        val fs = IsoFileSystem.open(iso)
        val warnings = ArrayList<String>()
        if (fs.root.find("sources") == null || (fs.root.find("sources/install.wim") == null && fs.root.find("sources/install.esd") == null && fs.root.find("sources/install.swm") == null)) {
            warnings.add("No encontré sources/install.wim: puede que esta ISO no sea un instalador de Windows.")
        }
        val hasUefi = fs.root.find("efi/boot/bootx64.efi") != null || fs.root.find("efi/boot/bootaa64.efi") != null || fs.root.find("efi/boot/bootia32.efi") != null
        if (!hasUefi) warnings.add("La ISO no trae efi/boot/bootx64.efi: la memoria no va a arrancar por UEFI (pasa con Windows 7 y más viejos).")
        var total = 0L; var count = 0
        var split: String? = null; var parts = 0
        fs.root.walk { path, e ->
            if (e.isDir) return@walk
            count++
            if (ntfs) { total += e.size; return@walk }          // en NTFS nada se parte
            if (e.size > splitAbove) {
                val lower = path.lowercase()
                if (lower == "sources/install.wim" || lower == "sources/install.esd") {
                    val plan = WimSplitter.plan(fs.source(e), maxPart)
                    split = path; parts = plan.totalParts
                    total += plan.parts.sumOf { it.size }
                    return@walk
                }
                if (e.size <= MAX_FAT_FILE) { total += e.size; return@walk }
                throw UserFacingException("El archivo $path pesa más de 4 GB y no se puede poner en FAT32.")
            }
            total += e.size
        }
        return WindowsIsoInfo(fs, fs.volumeLabel, total, count, split, parts, hasUefi, warnings, maxPart, ntfs)
    }

    /**
     * Graba la memoria. [options] agrega lo de Rufus (autounattend.xml, contador,
     * cargador de 2023). Devuelve avisos para mostrar en el resultado.
     * [onFormatted] se llama cuando la memoria ya quedó formateada, antes de copiar los archivos.
     */
    fun write(info: WindowsIsoInfo, dev: BlockDevice, cancel: CancelToken, progress: ProgressListener, verify: Boolean = true,
              uefiNtfs: ByteArray? = null, options: WindowsOptions? = null, onFormatted: (() -> Unit)? = null): List<String> {
        val v = VerifyingDevice(dev)
        val notes = ArrayList<String>()
        val root = FatNode.Dir("")
        addDir(info, info.fs.root, root, "")
        if (options != null) applyOptions(info, options, root, notes)
        val total = totalBytes(root)
        if (info.ntfs) {
            progress.onProgress(Phase.PREPARING, 0, 1, "Preparando NTFS")
            val builder = NtfsBuilder(v, info.label, uefiNtfs)
            if (total > builder.capacityBytes) {
                throw UserFacingException("Los archivos de Windows (${total / 1_000_000} MB) no caben en esta memoria.")
            }
            var done = 0L
            builder.build(root, cancel, { n ->
                done += n
                progress.onProgress(Phase.WRITING, done, total, "")
            }, onFormatted)
            if (verify) v.verify(cancel, progress)
            return notes
        }
        progress.onProgress(Phase.PREPARING, 0, 1, "Preparando FAT32")
        val builder = Fat32Builder(v, info.label)
        if (total > builder.capacityBytes) {
            throw UserFacingException("Los archivos de Windows (${total / 1_000_000} MB) no caben en esta memoria.")
        }
        var done = 0L
        builder.build(root, cancel, { n ->
            done += n
            progress.onProgress(Phase.WRITING, done, total, "")
        }, onFormatted)
        if (verify) v.verify(cancel, progress)
        return notes
    }

    private fun totalBytes(d: FatNode.Dir): Long = d.children.sumOf { if (it is FatNode.File) it.size else totalBytes(it as FatNode.Dir) }

    private fun bytesFile(name: String, data: ByteArray) = FatNode.File(name, data.size.toLong()) { out -> out(data, 0, data.size) }

    /** Busca (sin distinguir mayúsculas) o crea la carpeta [path]. */
    private fun dirAt(root: FatNode.Dir, path: String, create: Boolean): FatNode.Dir? {
        var cur = root
        for (part in path.split('/').filter { it.isNotEmpty() }) {
            val found = cur.children.firstOrNull { it is FatNode.Dir && it.name.equals(part, true) } as FatNode.Dir?
            cur = found ?: if (create) FatNode.Dir(part).also { cur.children.add(it) } else return null
        }
        return cur
    }

    /** Pone o reemplaza un archivo. Con [onlyReplace], solo si ya existía. Devuelve true si lo puso. */
    private fun putFile(root: FatNode.Dir, path: String, data: ByteArray, onlyReplace: Boolean = false): Boolean {
        val dirPath = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')
        val dir = dirAt(root, dirPath, !onlyReplace) ?: return false
        val i = dir.children.indexOfFirst { it is FatNode.File && it.name.equals(name, true) }
        if (i >= 0) { dir.children[i] = bytesFile(dir.children[i].name, data); return true }
        if (onlyReplace) return false
        dir.children.add(bytesFile(name, data))
        return true
    }

    private fun applyOptions(info: WindowsIsoInfo, o: WindowsOptions, root: FatNode.Dir, notes: MutableList<String>) {
        val arm = info.fs.root.find("efi/boot/bootx64.efi") == null && info.fs.root.find("efi/boot/bootaa64.efi") != null
        if (o.needsAnswerFile) {
            if (info.fs.root.find("autounattend.xml") != null) notes.add("La ISO ya traía un autounattend.xml; lo reemplacé por el de tus opciones.")
            putFile(root, "autounattend.xml", Unattend.build(o, if (arm) "arm64" else "amd64"))
            o.user?.let { u ->
                putFile(root, "${Unattend.COUNTER_DIR}/${Unattend.COUNTER_FILE}", Unattend.counterFile(u.installs))
                putFile(root, "${Unattend.COUNTER_DIR}/${Unattend.COUNTER_SCRIPT}", Unattend.counterScript())
            }
        }
        if (o.useCa2023) {
            val target = if (arm) "efi/boot/bootaa64.efi" else "efi/boot/bootx64.efi"
            val current = info.fs.root.find(target)
            val cur = current?.let { e -> ByteArray(e.size.toInt()).also { info.fs.source(e).readFully(0, it, 0, it.size) } }
            if (cur != null && BootCa2023.signedWith2023(cur)) {
                notes.add("El cargador de la ISO ya viene firmado con el certificado de Microsoft 2023.")
            } else {
                val wim = info.fs.root.find("sources/boot.wim")
                val files = try { wim?.let { BootCa2023.extract(info.fs.source(it)) } } catch (e: Exception) { null }
                if (files == null) {
                    notes.add("Esta ISO no trae el cargador firmado con el certificado de 2023; quedó el normal.")
                } else {
                    putFile(root, target, files.bootEfi)
                    files.bootmgr?.let { putFile(root, "bootmgr.efi", it, onlyReplace = true) }
                    for ((name, data) in files.fonts) putFile(root, "efi/microsoft/boot/fonts/$name", data, onlyReplace = true)
                    notes.add("Arranca con el cargador firmado con el certificado de Microsoft 2023.")
                }
            }
        }
    }

    private fun addDir(info: WindowsIsoInfo, src: IsoEntry, dst: FatNode.Dir, prefix: String) {
        for (c in src.children) {
            val path = if (prefix.isEmpty()) c.name else "$prefix/${c.name}"
            if (c.isDir) {
                val d = FatNode.Dir(c.name); dst.children.add(d); addDir(info, c, d, path)
            } else if (info.splitFile != null && path == info.splitFile) {
                val plan = WimSplitter.plan(info.fs.source(c), info.maxPart)
                val base = c.name.substringBeforeLast('.')
                for (i in plan.parts.indices) {
                    dst.children.add(FatNode.File(plan.partName(base, i), plan.parts[i].size) { out -> plan.writePart(i, out) })
                }
            } else {
                dst.children.add(FatNode.File(c.name, c.size) { out ->
                    val s = info.fs.source(c)
                    val buf = ByteArray(1 shl 20)
                    var pos = 0L
                    while (pos < c.size) {
                        val n = minOf(buf.size.toLong(), c.size - pos).toInt()
                        s.readFully(pos, buf, 0, n)
                        out(buf, 0, n)
                        pos += n
                    }
                })
            }
        }
    }
}
