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
package com.presionlab.grabador.iso

import com.presionlab.grabador.io.ImageSource
import com.presionlab.grabador.io.UserFacingException
import java.io.IOException
import java.io.InputStream

/** Un pedazo de un archivo dentro de la ISO. [isoOffset] < 0 significa ceros (no grabado). */
class Extent(val isoOffset: Long, val length: Long)

/** Archivo o carpeta dentro de la ISO. */
class IsoEntry(
    val name: String,
    val isDir: Boolean,
    val size: Long,
    internal val extents: List<Extent>,
    internal val embedded: ByteArray? = null,
) {
    var children: List<IsoEntry> = emptyList()
        internal set

    fun child(name: String): IsoEntry? = children.firstOrNull { it.name.equals(name, ignoreCase = true) }

    /** Busca por ruta, sin importar mayúsculas ("sources/install.wim"). */
    fun find(path: String): IsoEntry? {
        var cur: IsoEntry = this
        for (p in path.split('/').filter { it.isNotEmpty() }) cur = cur.child(p) ?: return null
        return cur
    }

    fun walk(prefix: String = "", f: (String, IsoEntry) -> Unit) {
        for (c in children) {
            val p = if (prefix.isEmpty()) c.name else "$prefix/${c.name}"
            f(p, c)
            if (c.isDir) c.walk(p, f)
        }
    }
}

/** Sistema de archivos de una ISO: UDF (las de Windows) o ISO 9660 con Joliet. */
class IsoFileSystem private constructor(val iso: ImageSource, val root: IsoEntry, val volumeLabel: String, val type: String) {

    /** El contenido de un archivo como imagen de lectura libre (para partir install.wim). */
    fun source(e: IsoEntry): ImageSource = EntrySource(iso, e)

    fun open(e: IsoEntry): InputStream = SourceInputStream(source(e))

    companion object {
        fun open(iso: ImageSource): IsoFileSystem {
            val udf = try { Udf.read(iso) } catch (e: IOException) { null }
            if (udf != null) return IsoFileSystem(iso, udf.first, udf.second, "UDF")
            val iso9660 = Iso9660.read(iso)
                ?: throw UserFacingException("No se pudo leer la ISO: no tiene UDF ni ISO 9660. ¿Seguro que es una ISO?")
            return IsoFileSystem(iso, iso9660.first, iso9660.second, "ISO 9660")
        }
    }
}

internal class EntrySource(private val iso: ImageSource, private val e: IsoEntry) : ImageSource {
    override val size: Long = e.size
    override val name: String = e.name
    override fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (pos >= size) return -1
        val emb = e.embedded
        if (emb != null) {
            val n = minOf(len.toLong(), size - pos).toInt()
            System.arraycopy(emb, pos.toInt(), buf, off, n)
            return n
        }
        var base = 0L
        for (x in e.extents) {
            if (pos < base + x.length) {
                val within = pos - base
                val n = minOf(len.toLong(), x.length - within, size - pos).toInt()
                if (x.isoOffset < 0) { java.util.Arrays.fill(buf, off, off + n, 0); return n }
                return iso.read(x.isoOffset + within, buf, off, n)
            }
            base += x.length
        }
        // más allá de las extensiones: ceros
        val n = minOf(len.toLong(), size - pos).toInt()
        java.util.Arrays.fill(buf, off, off + n, 0)
        return n
    }
    override fun close() {}
}

internal class SourceInputStream(private val s: ImageSource) : InputStream() {
    private var pos = 0L
    override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) <= 0) -1 else b[0].toInt() and 0xff }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = s.read(pos, b, off, len)
        if (n > 0) pos += n
        return n
    }
}

internal fun le16(b: ByteArray, p: Int) = (b[p].toInt() and 0xff) or ((b[p + 1].toInt() and 0xff) shl 8)
internal fun le32(b: ByteArray, p: Int) = (le16(b, p).toLong() or (le16(b, p + 2).toLong() shl 16))
internal fun le64(b: ByteArray, p: Int) = le32(b, p) or (le32(b, p + 4) shl 32)

/** UDF 1.02 a 2.01 (ECMA-167), el formato real de las ISO de Windows. */
internal object Udf {
    private const val S = 2048L

    fun read(iso: ImageSource): Pair<IsoEntry, String>? {
        if (iso.size < 257 * S) return null
        val avdp = sector(iso, 256)
        if (tag(avdp) != 2) return null
        val vdsLen = le32(avdp, 16)
        val vdsLoc = le32(avdp, 20)
        var partStart = -1L
        var partNum = -1
        var fsdLbn = -1L
        var label = ""
        val partMapNumbers = ArrayList<Int>()
        var i = 0L
        while (i < vdsLen / S && i < 64) {
            val d = sector(iso, vdsLoc + i)
            when (tag(d)) {
                5 -> { partNum = le16(d, 22); partStart = le32(d, 188) }
                6 -> {
                    label = dstring(d, 84, 128)
                    fsdLbn = le32(d, 248 + 4)
                    val nMaps = le32(d, 268).toInt()
                    var p = 440
                    for (m in 0 until nMaps) {
                        val type = d[p].toInt() and 0xff
                        val len = d[p + 1].toInt() and 0xff
                        if (type == 1) partMapNumbers.add(le16(d, p + 4)) else partMapNumbers.add(-1)
                        if (len == 0) break
                        p += len
                    }
                }
                8 -> break
            }
            i++
        }
        if (partStart < 0 || fsdLbn < 0) return null
        if (partMapNumbers.isNotEmpty() && partMapNumbers[0] != partNum && partMapNumbers[0] != -1) { /* un solo mapa en la práctica */ }
        val ctx = Ctx(iso, partStart)
        val fsd = ctx.block(fsdLbn)
        if (tag(fsd) != 256) throw IOException("UDF: no se encontró el File Set Descriptor")
        val rootLbn = le32(fsd, 400 + 4)
        val root = ctx.entry(rootLbn, "", 0)
        if (!root.isDir) throw IOException("UDF: la raíz no es carpeta")
        return root to label
    }

    private class Ctx(val iso: ImageSource, val partStart: Long) {
        fun block(lbn: Long): ByteArray = sector(iso, partStart + lbn)

        fun entry(lbn: Long, name: String, depth: Int): IsoEntry {
            if (depth > 64) throw IOException("UDF: carpetas demasiado profundas")
            val fe = block(lbn)
            val t = tag(fe)
            val (eaLen, adLen, adStart) = when (t) {
                261 -> Triple(le32(fe, 168).toInt(), le32(fe, 172).toInt(), 176)
                266 -> Triple(le32(fe, 208).toInt(), le32(fe, 212).toInt(), 216)
                else -> throw IOException("UDF: entrada de archivo inválida (tag $t)")
            }
            val fileType = fe[16 + 11].toInt() and 0xff
            val adType = le16(fe, 16 + 18) and 7
            val size = le64(fe, 56)
            val start = adStart + eaLen
            val isDir = fileType == 4
            var embedded: ByteArray? = null
            val extents = ArrayList<Extent>()
            if (adType == 3) {
                embedded = fe.copyOfRange(start, start + adLen)
            } else {
                readAds(fe, start, adLen, adType, extents, 0)
            }
            val e = IsoEntry(name, isDir, size, extents, embedded)
            if (isDir) {
                val data = ByteArray(size.toInt())
                EntrySource(iso, e).readFully(0, data)
                e.children = parseFids(data, depth)
            }
            return e
        }

        private fun readAds(b: ByteArray, start: Int, len: Int, adType: Int, out: MutableList<Extent>, depth: Int) {
            val adSize = when (adType) { 0 -> 8; 1 -> 16; else -> throw IOException("UDF: descriptor de extensión no soportado") }
            var p = start
            while (p + adSize <= start + len) {
                val raw = le32(b, p)
                val kind = (raw ushr 30).toInt()
                val elen = raw and 0x3fffffff
                val pos = le32(b, p + 4)
                if (elen == 0L) break
                if (kind == 3) {
                    // siguiente bloque de descriptores (Allocation Extent Descriptor)
                    if (depth > 1000) throw IOException("UDF: cadena de extensiones rota")
                    val aed = block(pos)
                    if (tag(aed) != 258) throw IOException("UDF: AED inválido")
                    readAds(aed, 24, le32(aed, 20).toInt(), adType, out, depth + 1)
                    return
                }
                out.add(Extent(if (kind == 0) (partStart + pos) * S else -1L, elen))
                p += adSize
            }
        }

        private fun parseFids(d: ByteArray, depth: Int): List<IsoEntry> {
            val out = ArrayList<IsoEntry>()
            var p = 0
            while (p + 38 <= d.size) {
                if (tag(d, p) != 257) break
                val ch = d[p + 18].toInt() and 0xff
                val lfi = d[p + 19].toInt() and 0xff
                val icb = le32(d, p + 20 + 4)
                val liu = le16(d, p + 36)
                val nameOff = p + 38 + liu
                val isParent = ch and 0x08 != 0
                val deleted = ch and 0x04 != 0
                if (!isParent && !deleted && lfi > 0) {
                    val name = dchars(d, nameOff, lfi)
                    out.add(entry(icb, name, depth + 1))
                }
                p += (38 + liu + lfi + 3) / 4 * 4
            }
            return out
        }
    }

    private fun sector(iso: ImageSource, n: Long): ByteArray {
        val b = ByteArray(S.toInt())
        iso.readFully(n * S, b)
        return b
    }

    private fun tag(b: ByteArray, p: Int = 0): Int {
        // suma de control de la etiqueta (bytes 0-15 menos el 4)
        var sum = 0
        for (i in 0 until 16) if (i != 4) sum += b[p + i].toInt() and 0xff
        if ((sum and 0xff) != (b[p + 4].toInt() and 0xff)) return -1
        return le16(b, p)
    }

    /** Texto OSTA CS0: primer byte 8 (latin-1) o 16 (UTF-16BE). */
    fun dchars(b: ByteArray, p: Int, len: Int): String {
        if (len <= 1) return ""
        return when (b[p].toInt() and 0xff) {
            8 -> String(b, p + 1, len - 1, Charsets.ISO_8859_1)
            16 -> String(b, p + 1, (len - 1) / 2 * 2, Charsets.UTF_16BE)
            else -> String(b, p + 1, len - 1, Charsets.ISO_8859_1)
        }
    }

    private fun dstring(b: ByteArray, p: Int, size: Int): String {
        val used = b[p + size - 1].toInt() and 0xff
        if (used == 0) return ""
        return dchars(b, p, minOf(used, size - 1)).trim()
    }
}

/** ISO 9660 con Joliet, por si la imagen no tiene UDF. */
internal object Iso9660 {
    private const val S = 2048

    fun read(iso: ImageSource): Pair<IsoEntry, String>? {
        var pvd: ByteArray? = null
        var joliet: ByteArray? = null
        var n = 16L
        while (n < 64 && (n + 1) * S <= iso.size) {
            val d = ByteArray(S); iso.readFully(n * S, d)
            if (String(d, 1, 5, Charsets.US_ASCII) != "CD001") break
            when (d[0].toInt() and 0xff) {
                1 -> pvd = d
                2 -> if (d[88] == '%'.code.toByte() && d[89] == '/'.code.toByte() && d[90].toInt().toChar() in "@CE") joliet = d
                255 -> break
            }
            n++
        }
        val vd = joliet ?: pvd ?: return null
        val isJ = joliet != null
        val label = if (isJ) String(vd, 40, 32, Charsets.UTF_16BE).trim() else String(vd, 40, 32, Charsets.US_ASCII).trim()
        val rootRec = vd.copyOfRange(156, 156 + 34)
        val root = IsoEntry("", true, le32(rootRec, 10), listOf(Extent(le32(rootRec, 2) * S, le32(rootRec, 10))))
        root.children = dir(iso, root, isJ, 0)
        return root to label
    }

    private fun dir(iso: ImageSource, d: IsoEntry, j: Boolean, depth: Int): List<IsoEntry> {
        if (depth > 32) return emptyList()
        val data = ByteArray(d.size.toInt())
        EntrySource(iso, d).readFully(0, data)
        val out = ArrayList<IsoEntry>()
        var pendingName: String? = null
        val pendingExt = ArrayList<Extent>()
        var p = 0
        while (p < data.size) {
            val len = data[p].toInt() and 0xff
            if (len == 0) { p = (p / S + 1) * S; continue }
            val lba = le32(data, p + 2)
            val size = le32(data, p + 10)
            val flags = data[p + 25].toInt() and 0xff
            val nl = data[p + 32].toInt() and 0xff
            val isDirEntry = flags and 2 != 0
            val rawName = data.copyOfRange(p + 33, p + 33 + nl)
            p += len
            if (nl == 1 && (rawName[0].toInt() == 0 || rawName[0].toInt() == 1)) continue
            var name = if (j) String(rawName, Charsets.UTF_16BE) else String(rawName, Charsets.US_ASCII)
            name = name.substringBefore(';')
            if (!j && !isDirEntry && name.endsWith(".")) name = name.dropLast(1)
            pendingExt.add(Extent(lba * S, size))
            if (flags and 0x80 != 0) { pendingName = name; continue } // archivo de varias partes (>4 GB)
            val exts = ArrayList(pendingExt)
            pendingExt.clear(); pendingName = null
            val e = IsoEntry(name, isDirEntry, exts.sumOf { it.length }, exts)
            if (isDirEntry) e.children = dir(iso, e, j, depth + 1)
            out.add(e)
        }
        return out
    }
}
