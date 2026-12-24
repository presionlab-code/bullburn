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
import com.presionlab.grabador.io.BlockIo
import com.presionlab.grabador.io.CancelToken
import com.presionlab.grabador.io.UserFacingException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Árbol de archivos que se va a poner en la memoria. */
sealed class FatNode(val name: String) {
    class Dir(name: String) : FatNode(name) { val children = ArrayList<FatNode>() }
    /** [writer] debe entregar exactamente [size] bytes. */
    class File(name: String, val size: Long, val writer: ((ByteArray, Int, Int) -> Unit) -> Unit) : FatNode(name)
}

/**
 * Crea desde cero una tabla MBR con una partición FAT32 y copia los archivos,
 * como hace Rufus para las ISO de Windows en modo UEFI. Todo se acomoda de
 * forma contigua, así que cada parte del disco se escribe una sola vez.
 */
class Fat32Builder(private val dev: BlockDevice, private val label: String) {
    private val bps = dev.blockSize
    private val partStart: Long = (1L shl 20) / bps          // 1 MiB, como Windows y Rufus
    private val partSectors: Long = dev.blockCount - partStart
    val clusterBytes: Int
    private val spc: Int
    private var reserved = 32
    private val fatSectors: Long
    private val clusterCount: Long
    private val volumeId = (System.nanoTime() xor 0x5052534cL).toInt()

    init {
        if (dev.sizeBytes < 64L shl 20) throw UserFacingException("La memoria es demasiado pequeña.")
        val size = partSectors * bps
        var cb = when {
            size <= 8L shl 30 -> 4096
            size <= 16L shl 30 -> 8192
            size <= 32L shl 30 -> 16384
            else -> 32768
        }
        cb = maxOf(cb, bps)
        var s = cb / bps
        // FAT32 necesita al menos 65525 clústeres
        while (s > 1 && (partSectors / s) < 65600) s /= 2
        spc = s
        clusterBytes = spc * bps
        // tamaño de la FAT por iteración y alineación del área de datos al clúster
        var fat = 1L
        var clusters = 0L
        repeat(10) {
            clusters = (partSectors - reserved - 2 * fat) / spc
            fat = ((clusters + 2) * 4 + bps - 1) / bps
        }
        val dataStartAbs = partStart + reserved + 2 * fat
        val misalign = (dataStartAbs % spc).toInt()
        if (misalign != 0) reserved += spc - misalign
        fatSectors = fat
        clusterCount = minOf((partSectors - reserved - 2 * fatSectors) / spc, 0x0ffffff5L - 2)
        if (clusterCount < 65525) throw UserFacingException("La memoria es demasiado pequeña para FAT32.")
    }

    val capacityBytes: Long get() = clusterCount * clusterBytes

    private class Laid(val node: FatNode, val firstCluster: Long, val clusters: Long, val parent: Laid?) {
        var entries: ByteArray? = null
    }

    /** Escribe todo. [onData] recibe los bytes de archivo escritos (para la barra de avance). */
    fun build(root: FatNode.Dir, cancel: CancelToken, onData: (Long) -> Unit, onFormatted: (() -> Unit)? = null) {
        // 1) Calcular dónde va cada cosa
        val dirs = ArrayList<Laid>()
        val files = ArrayList<Laid>()
        var next = 2L
        fun clustersFor(bytes: Long) = maxOf(1L, (bytes + clusterBytes - 1) / clusterBytes)
        // carpetas primero (en orden de recorrido), luego archivos
        fun dirEntryBytes(d: FatNode.Dir, isRoot: Boolean): Long {
            var n = if (isRoot) 1 else 2 // etiqueta o "." y ".."
            val names = HashSet<String>()
            for (c in d.children) {
                val sn = ShortName.make(c.name, names)
                n += if (sn.needsLfn) 1 + (c.name.length + 12) / 13 else 1
            }
            return (n + 1) * 32L
        }
        val queue = ArrayDeque<Pair<FatNode.Dir, Laid?>>()
        queue.add(root to null)
        val laidOf = HashMap<FatNode, Laid>()
        while (queue.isNotEmpty()) {
            val (d, parent) = queue.removeFirst()
            val c = clustersFor(dirEntryBytes(d, parent == null))
            val l = Laid(d, next, c, parent); next += c
            dirs.add(l); laidOf[d] = l
            for (ch in d.children) if (ch is FatNode.Dir) queue.add(ch to l)
        }
        for (l in ArrayList(dirs)) {
            for (ch in (l.node as FatNode.Dir).children) if (ch is FatNode.File) {
                if (ch.size > 0xffffffffL) throw UserFacingException("El archivo ${ch.name} pesa más de 4 GB y no cabe en FAT32.")
                val c = if (ch.size == 0L) 0L else clustersFor(ch.size)
                val f = Laid(ch, if (c == 0L) 0L else next, c, l); next += c
                files.add(f); laidOf[ch] = f
            }
        }
        val used = next - 2
        if (used > clusterCount) throw UserFacingException("Los archivos no caben en la memoria: hacen falta ${used * clusterBytes / 1_000_000} MB.")

        // 2) Entradas de carpeta
        for (l in dirs) l.entries = buildDir(l, laidOf)

        val partOff = partStart * bps
        val fatOff = partOff + reserved.toLong() * bps
        val dataOff = fatOff + 2 * fatSectors * bps

        // 3) MBR + hueco hasta la partición
        cancel.check()
        val head = ByteArray((partStart * bps).toInt())
        writeMbr(head)
        BlockIo.writeBytes(dev, 0, head, 0, head.size)

        // 4) Sectores reservados: arranque, FSInfo y sus copias
        val res = ByteArray(reserved * bps)
        writeBootSector(res, 0)
        writeFsInfo(res, bps, clusterCount - used, next)
        System.arraycopy(res, 0, res, 6 * bps, bps)
        System.arraycopy(res, bps, res, 7 * bps, bps)
        BlockIo.writeBytes(dev, partOff, res, 0, res.size)

        // 5) Las dos FAT
        val chains = ArrayList<LongArray>() // [primero, último]
        for (l in dirs) chains.add(longArrayOf(l.firstCluster, l.firstCluster + l.clusters - 1))
        for (f in files) if (f.clusters > 0) chains.add(longArrayOf(f.firstCluster, f.firstCluster + f.clusters - 1))
        chains.sortBy { it[0] }
        for (copy in 0 until 2) {
            writeFat(fatOff + copy * fatSectors * bps, chains, cancel)
        }

        // 6) Carpetas
        for (l in dirs) {
            val buf = l.entries!!
            val padded = ByteArray((l.clusters * clusterBytes).toInt())
            System.arraycopy(buf, 0, padded, 0, buf.size)
            BlockIo.writeBytes(dev, dataOff + (l.firstCluster - 2) * clusterBytes, padded, 0, padded.size)
        }

        // La memoria ya tiene la partición, las FAT y las carpetas: punto para "desmontar y montar".
        dev.flush()
        onFormatted?.invoke()

        // 7) Datos de los archivos, en orden, sin saltos
        val chunk = ByteArray(1 shl 20)
        for (f in files) {
            val node = f.node as FatNode.File
            if (node.size == 0L) continue
            var pos = dataOff + (f.firstCluster - 2) * clusterBytes
            var fill = 0
            var written = 0L
            node.writer { b, off, len ->
                var o = off; var left = len
                while (left > 0) {
                    cancel.check()
                    val n = minOf(left, chunk.size - fill)
                    System.arraycopy(b, o, chunk, fill, n)
                    fill += n; o += n; left -= n
                    if (fill == chunk.size) {
                        BlockIo.writeBytes(dev, pos, chunk, 0, fill); pos += fill; written += fill; onData(fill.toLong()); fill = 0
                    }
                }
            }
            if (fill > 0) {
                val aligned = (fill + bps - 1) / bps * bps
                java.util.Arrays.fill(chunk, fill, aligned, 0)
                BlockIo.writeBytes(dev, pos, chunk, 0, aligned); written += fill; onData(fill.toLong())
            }
            if (written != node.size) throw IllegalStateException("${node.name}: se escribieron $written de ${node.size} bytes")
        }

        // 8) Borrar el final de la memoria (GPT vieja de respaldo) si no se usó
        val endUsed = dataOff + used * clusterBytes
        val tail = minOf(1L shl 20, dev.sizeBytes)
        val from = maxOf(dev.sizeBytes - tail, (endUsed + bps - 1) / bps * bps)
        if (from < dev.sizeBytes) BlockIo.zero(dev, from, dev.sizeBytes - from)
        dev.flush()
    }

    private fun writeFat(off: Long, chains: List<LongArray>, cancel: CancelToken) {
        val total = fatSectors * bps
        val buf = ByteArray(1 shl 20)
        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        var ci = 0
        var done = 0L
        while (done < total) {
            cancel.check()
            val n = minOf(buf.size.toLong(), total - done).toInt()
            java.util.Arrays.fill(buf, 0, n, 0)
            val firstEntry = done / 4
            val entries = n / 4
            for (i in 0 until entries) {
                val c = firstEntry + i
                val v: Long = when {
                    c == 0L -> 0x0ffffff8L
                    c == 1L -> 0x0fffffffL
                    else -> {
                        while (ci < chains.size && chains[ci][1] < c) ci++
                        if (ci < chains.size && c >= chains[ci][0]) {
                            if (c == chains[ci][1]) 0x0fffffffL else c + 1
                        } else 0L
                    }
                }
                if (v != 0L) bb.putInt(i * 4, v.toInt())
            }
            BlockIo.writeBytes(dev, off + done, buf, 0, n)
            done += n
        }
    }

    private fun writeMbr(b: ByteArray) {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(440, volumeId)
        val p = 446
        b[p] = 0x80.toByte()                 // activa
        chs(b, p + 1, partStart)
        b[p + 4] = 0x0c                      // FAT32 LBA
        chs(b, p + 5, partStart + partSectors - 1)
        bb.putInt(p + 8, partStart.toInt())
        bb.putInt(p + 12, minOf(partSectors, 0xffffffffL).toInt())
        b[510] = 0x55; b[511] = 0xaa.toByte()
    }

    private fun chs(b: ByteArray, at: Int, lba: Long) {
        if (lba >= 1024L * 255 * 63) { b[at] = 0xfe.toByte(); b[at + 1] = 0xff.toByte(); b[at + 2] = 0xff.toByte(); return }
        val c = lba / (255 * 63); val h = (lba / 63) % 255; val s = lba % 63 + 1
        b[at] = h.toByte(); b[at + 1] = ((s and 0x3f) or ((c shr 2) and 0xc0)).toByte(); b[at + 2] = c.toByte()
    }

    private fun writeBootSector(b: ByteArray, at: Int) {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        b[at] = 0xeb.toByte(); b[at + 1] = 0x58; b[at + 2] = 0x90.toByte()
        "MSWIN4.1".toByteArray(Charsets.US_ASCII).copyInto(b, at + 3)
        bb.putShort(at + 11, bps.toShort())
        b[at + 13] = spc.toByte()
        bb.putShort(at + 14, reserved.toShort())
        b[at + 16] = 2
        b[at + 21] = 0xf8.toByte()
        bb.putShort(at + 24, 63); bb.putShort(at + 26, 255)
        bb.putInt(at + 28, partStart.toInt())
        bb.putInt(at + 32, minOf(partSectors, 0xffffffffL).toInt())
        bb.putInt(at + 36, fatSectors.toInt())
        bb.putInt(at + 44, 2)                // clúster raíz
        bb.putShort(at + 48, 1)              // FSInfo
        bb.putShort(at + 50, 6)              // copia del arranque
        b[at + 64] = 0x80.toByte()
        b[at + 66] = 0x29
        bb.putInt(at + 67, volumeId)
        shortLabel().copyInto(b, at + 71)
        "FAT32   ".toByteArray(Charsets.US_ASCII).copyInto(b, at + 82)
        // Código mínimo: esta partición arranca por UEFI; en BIOS solo se detiene.
        val code = byteArrayOf(0xfa.toByte(), 0xf4.toByte(), 0xeb.toByte(), 0xfd.toByte())
        code.copyInto(b, at + 90)
        b[at + 510] = 0x55; b[at + 511] = 0xaa.toByte()
    }

    private fun writeFsInfo(b: ByteArray, at: Int, free: Long, nextFree: Long) {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(at, 0x41615252)
        bb.putInt(at + 484, 0x61417272)
        bb.putInt(at + 488, free.toInt())
        bb.putInt(at + 492, nextFree.toInt())
        bb.putInt(at + 508, 0xaa550000.toInt())
    }

    private fun shortLabel(): ByteArray {
        val clean = label.uppercase().map { if (it.code in 0x20..0x7e && it !in "\"*+,./:;<=>?[\\]|") it else '_' }.joinToString("").take(11)
        return clean.ifBlank { "GRABADOR" }.padEnd(11, ' ').toByteArray(Charsets.US_ASCII)
    }

    // ---------- carpetas ----------

    private fun buildDir(l: Laid, laidOf: Map<FatNode, Laid>): ByteArray {
        val d = l.node as FatNode.Dir
        val out = java.io.ByteArrayOutputStream()
        val isRoot = l.parent == null
        if (isRoot) {
            out.write(rawEntry(shortLabel(), 0x08, 0, 0, 0))
        } else {
            out.write(rawEntry(".          ".toByteArray(Charsets.US_ASCII), 0x10, 0, l.firstCluster, 0))
            val parentCluster = if (l.parent!!.parent == null) 0L else l.parent.firstCluster
            out.write(rawEntry("..         ".toByteArray(Charsets.US_ASCII), 0x10, 0, parentCluster, 0))
        }
        val used = HashSet<String>()
        for (c in d.children) {
            val laid = laidOf[c]!!
            val isDir = c is FatNode.Dir
            val size = if (c is FatNode.File) c.size else 0L
            val sn = ShortName.make(c.name, used)
            if (sn.needsLfn) for (e in lfnEntries(c.name, sn.bytes)) out.write(e)
            out.write(rawEntry(sn.bytes, if (isDir) 0x10 else 0x20, sn.caseFlags, laid.firstCluster, size))
        }
        return out.toByteArray()
    }

    private fun rawEntry(name11: ByteArray, attr: Int, caseFlags: Int, cluster: Long, size: Long): ByteArray {
        val e = ByteArray(32)
        val bb = ByteBuffer.wrap(e).order(ByteOrder.LITTLE_ENDIAN)
        name11.copyInto(e, 0, 0, 11)
        e[11] = attr.toByte()
        e[12] = caseFlags.toByte()
        val time = (12 shl 11)                               // 12:00:00
        val date = ((2026 - 1980) shl 9) or (1 shl 5) or 1   // 2026-01-01
        bb.putShort(14, time.toShort()); bb.putShort(16, date.toShort()); bb.putShort(18, date.toShort())
        bb.putShort(20, (cluster ushr 16).toShort())
        bb.putShort(22, time.toShort()); bb.putShort(24, date.toShort())
        bb.putShort(26, (cluster and 0xffff).toShort())
        bb.putInt(28, size.toInt())
        return e
    }

    private fun lfnEntries(name: String, short: ByteArray): List<ByteArray> {
        var sum = 0
        for (i in 0 until 11) sum = (((sum and 1) shl 7) + (sum shr 1) + (short[i].toInt() and 0xff)) and 0xff
        val chars = name.toCharArray()
        val n = (chars.size + 12) / 13
        val list = ArrayList<ByteArray>()
        for (k in n downTo 1) {
            val e = ByteArray(32)
            e[0] = (k or if (k == n) 0x40 else 0).toByte()
            e[11] = 0x0f; e[13] = sum.toByte()
            val pos = intArrayOf(1, 3, 5, 7, 9, 14, 16, 18, 20, 22, 24, 28, 30)
            for (j in 0 until 13) {
                val idx = (k - 1) * 13 + j
                val v = when {
                    idx < chars.size -> chars[idx].code
                    idx == chars.size -> 0
                    else -> 0xffff
                }
                e[pos[j]] = v.toByte(); e[pos[j] + 1] = (v shr 8).toByte()
            }
            list.add(e)
        }
        return list
    }

}

internal class ShortName(val bytes: ByteArray, val needsLfn: Boolean, val caseFlags: Int) {
    companion object {
        private const val VALID = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!#$%&'()-@^_`{}~"

        /** true si el nombre cabe tal cual como 8.3 (todo en mayúsculas o todo en minúsculas por parte). */
        fun isPlain83(name: String): Boolean {
            if (name == "." || name == "..") return true
            val dot = name.lastIndexOf('.')
            val base = if (dot < 0) name else name.substring(0, dot)
            val ext = if (dot < 0) "" else name.substring(dot + 1)
            if (base.isEmpty() || base.length > 8 || ext.length > 3 || name.count { it == '.' } > 1) return false
            for (part in listOf(base, ext)) {
                if (part.any { it.uppercaseChar() !in VALID }) return false
                val letters = part.filter { it.isLetter() }
                if (letters.isNotEmpty() && letters != letters.uppercase() && letters != letters.lowercase()) return false
            }
            return true
        }

        fun make(name: String, used: MutableSet<String>): ShortName {
            if (isPlain83(name)) {
                val dot = name.lastIndexOf('.')
                val base = if (dot < 0) name else name.substring(0, dot)
                val ext = if (dot < 0) "" else name.substring(dot + 1)
                var flags = 0
                if (base.any { it.isLetter() } && base == base.lowercase()) flags = flags or 0x08
                if (ext.any { it.isLetter() } && ext == ext.lowercase()) flags = flags or 0x10
                val key = base.uppercase().padEnd(8) + ext.uppercase().padEnd(3)
                if (used.add(key)) return ShortName(key.toByteArray(Charsets.US_ASCII), false, flags)
            }
            val dot = name.lastIndexOf('.')
            val rawBase = (if (dot <= 0) name else name.substring(0, dot)).uppercase().filter { it != ' ' && it != '.' }
            val rawExt = (if (dot <= 0) "" else name.substring(dot + 1)).uppercase().filter { it != ' ' && it != '.' }
            fun clean(s: String) = s.map { if (it in VALID) it else '_' }.joinToString("")
            val base = clean(rawBase).ifEmpty { "_" }
            val ext = clean(rawExt).take(3)
            var i = 1
            while (true) {
                val tail = "~$i"
                val b = base.take(8 - tail.length) + tail
                val key = b.padEnd(8) + ext.padEnd(3)
                if (used.add(key)) return ShortName(key.toByteArray(Charsets.US_ASCII), true, 0)
                i++
            }
        }
    }
}
