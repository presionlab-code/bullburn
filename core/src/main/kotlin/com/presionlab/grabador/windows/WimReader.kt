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

import com.presionlab.grabador.io.ImageSource
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Lee archivos sueltos de un .wim (como boot.wim), con compresión XPRESS o LZX.
 * Sirve para sacar los cargadores de arranque firmados con el certificado de
 * Microsoft de 2023, que vienen dentro de boot.wim. Sigue el formato que
 * documenta wimlib.
 */
class WimReader(private val src: ImageSource) {
    private class Res(val sizeInWim: Long, val flags: Int, val offset: Long, val origSize: Long) {
        val compressed get() = flags and 0x04 != 0
        val solid get() = flags and 0x10 != 0
    }
    private class Blob(val res: Res, val hash: ByteArray)

    /** Un archivo o carpeta dentro de una imagen. */
    class Item(val name: String, val isDir: Boolean, internal val hash: ByteArray, internal val subdir: Long)

    private val compression: Int        // 0 ninguna, 1 XPRESS, 2 LZX, 3 LZMS
    private val chunkSize: Int
    private val blobs = ArrayList<Blob>()
    private val metadata = ArrayList<Res>()
    val imageCount: Int
    val bootIndex: Int

    init {
        val h = ByteArray(208)
        src.readFully(0, h)
        if (String(h, 0, 5, Charsets.US_ASCII) != "MSWIM") throw IOException("no es un archivo WIM")
        val bb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val flags = bb.getInt(16)
        compression = when {
            flags and 0x2 == 0 -> 0
            flags and 0x20000 != 0 -> 1
            flags and 0x40000 != 0 -> 2
            flags and 0x200000 != 0 -> 3
            else -> 2
        }
        chunkSize = bb.getInt(20).let { if (it == 0) 32768 else it }
        imageCount = bb.getInt(44)
        bootIndex = bb.getInt(120)
        val table = res(h, 48)
        val raw = read(table)
        val tb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        var p = 0
        while (p + 50 <= raw.size) {
            val r = res(raw, p)
            val hash = raw.copyOfRange(p + 30, p + 50)
            if (r.flags and 0x02 != 0) metadata.add(r) else blobs.add(Blob(r, hash))
            p += 50
        }
        tb.position(0)
    }

    private fun res(b: ByteArray, at: Int): Res {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        var size = 0L
        for (i in 0 until 7) size = size or ((b[at + i].toLong() and 0xff) shl (8 * i))
        return Res(size, b[at + 7].toInt() and 0xff, bb.getLong(at + 8), bb.getLong(at + 16))
    }

    /** Lee un recurso completo, descomprimido. */
    private fun read(r: Res): ByteArray {
        if (r.solid) throw IOException("recursos sólidos (LZMS) no soportados")
        if (r.origSize > (256L shl 20)) throw IOException("recurso demasiado grande")
        val out = ByteArray(r.origSize.toInt())
        if (!r.compressed) {
            src.readFully(r.offset, out, 0, out.size)
            return out
        }
        if (compression == 3 || compression == 0) throw IOException("compresión no soportada")
        val chunks = ((r.origSize + chunkSize - 1) / chunkSize).toInt()
        val entry = if (r.origSize > 0xffffffffL) 8 else 4
        val tableBytes = (chunks - 1) * entry
        val table = ByteArray(tableBytes)
        if (tableBytes > 0) src.readFully(r.offset, table, 0, tableBytes)
        val tb = ByteBuffer.wrap(table).order(ByteOrder.LITTLE_ENDIAN)
        val dataStart = r.offset + tableBytes
        val dataLen = r.sizeInWim - tableBytes
        fun start(i: Int): Long = if (i == 0) 0L else if (entry == 4) tb.getInt((i - 1) * 4).toLong() and 0xffffffffL else tb.getLong((i - 1) * 8)
        val buf = ByteArray(chunkSize + 1024)
        for (i in 0 until chunks) {
            val s = start(i)
            val e = if (i == chunks - 1) dataLen else start(i + 1)
            val clen = (e - s).toInt()
            val ulen = minOf(chunkSize.toLong(), r.origSize - i.toLong() * chunkSize).toInt()
            val cbuf = if (clen <= buf.size) buf else ByteArray(clen)
            src.readFully(dataStart + s, cbuf, 0, clen)
            val at = i * chunkSize
            if (clen == ulen) {
                System.arraycopy(cbuf, 0, out, at, ulen)
            } else if (compression == 1) {
                Xpress.decompress(cbuf, 0, clen, out, at, ulen)
            } else {
                Lzx.decompress(cbuf, 0, clen, out, at, ulen)
            }
        }
        return out
    }

    private val metaCache = HashMap<Int, ByteArray>()

    private fun meta(image: Int): ByteArray {
        require(image in 1..metadata.size) { "imagen $image no existe" }
        return metaCache.getOrPut(image) { read(metadata[image - 1]) }
    }

    private fun children(m: ByteArray, subdir: Long): List<Item> {
        val list = ArrayList<Item>()
        val bb = ByteBuffer.wrap(m).order(ByteOrder.LITTLE_ENDIAN)
        var p = subdir.toInt()
        if (p <= 0) return list
        while (p + 8 <= m.size) {
            val len = bb.getLong(p)
            if (len < 102) break
            val attr = bb.getInt(p + 8)
            val sub = bb.getLong(p + 16)
            var hash = m.copyOfRange(p + 64, p + 84)
            val extra = bb.getShort(p + 96).toInt() and 0xffff
            val nameBytes = bb.getShort(p + 100).toInt() and 0xffff
            val name = String(m, p + 102, nameBytes, Charsets.UTF_16LE)
            var q = p + align8(len)
            for (k in 0 until extra) {
                val elen = bb.getLong(q)
                val enl = bb.getShort(q + 36).toInt() and 0xffff
                if (enl == 0 && hash.all { it.toInt() == 0 }) hash = m.copyOfRange(q + 16, q + 36)
                q += align8(elen)
            }
            list.add(Item(name, attr and 0x10 != 0, hash, sub))
            p = q
        }
        return list
    }

    private fun align8(n: Long): Int = ((n + 7) and 7L.inv()).toInt()

    private fun root(m: ByteArray): Item {
        val total = ByteBuffer.wrap(m).order(ByteOrder.LITTLE_ENDIAN).getInt(0).toLong()
        val p = align8(if (total == 0L) 8 else total)
        val bb = ByteBuffer.wrap(m).order(ByteOrder.LITTLE_ENDIAN)
        return Item("", true, ByteArray(20), bb.getLong(p + 16))
    }

    /** La carpeta o archivo en [path] (separado por "/", sin distinguir mayúsculas), o null. */
    fun find(image: Int, path: String): Item? {
        val m = meta(image)
        var cur = root(m)
        for (part in path.split('/').filter { it.isNotEmpty() }) {
            if (!cur.isDir) return null
            cur = children(m, cur.subdir).firstOrNull { it.name.equals(part, ignoreCase = true) } ?: return null
        }
        return cur
    }

    fun list(image: Int, dir: Item): List<Item> = children(meta(image), dir.subdir)

    /** Contenido de un archivo. */
    fun read(item: Item): ByteArray {
        if (item.hash.all { it.toInt() == 0 }) return ByteArray(0)
        val b = blobs.firstOrNull { it.hash.contentEquals(item.hash) } ?: throw IOException("falta el contenido de ${item.name}")
        return read(b.res)
    }
}

/** Huffman canónico, decodificado bit a bit (como puff de zlib). */
internal class Huffman(lengths: IntArray, n: Int, private val maxLen: Int) {
    private val count = IntArray(maxLen + 1)
    private val symbol = IntArray(n)

    init {
        for (i in 0 until n) count[lengths[i]]++
        count[0] = 0
        val offs = IntArray(maxLen + 2)
        for (l in 1..maxLen) offs[l + 1] = offs[l] + count[l]
        for (i in 0 until n) if (lengths[i] != 0) symbol[offs[lengths[i]]++] = i
    }

    val empty: Boolean get() = (1..maxLen).all { count[it] == 0 }

    fun decode(bit: () -> Int): Int {
        var code = 0; var first = 0; var index = 0
        for (len in 1..maxLen) {
            code = code or bit()
            val c = count[len]
            if (code - c < first) return symbol[index + (code - first)]
            index += c; first += c
            first = first shl 1; code = code shl 1
        }
        throw IOException("código Huffman inválido")
    }
}

/** XPRESS con Huffman (MS-XCA 2.2), un bloque de hasta 64 KB por trozo, como en los WIM. */
internal object Xpress {
    fun decompress(inp: ByteArray, off: Int, len: Int, out: ByteArray, outOff: Int, outLen: Int) {
        if (len < 260) throw IOException("trozo XPRESS corto")
        val lens = IntArray(512)
        for (i in 0 until 256) { val b = inp[off + i].toInt() and 0xff; lens[2 * i] = b and 15; lens[2 * i + 1] = b shr 4 }
        val h = Huffman(lens, 512, 15)
        var pos = off + 256
        val end = off + len
        fun u16(): Int { val v = if (pos + 1 < end) (inp[pos].toInt() and 0xff) or ((inp[pos + 1].toInt() and 0xff) shl 8) else 0; pos += 2; return v }
        var next = (u16().toLong() shl 16) or u16().toLong()
        var extra = 16
        fun take(n: Int): Int {
            if (n == 0) return 0
            val v = ((next ushr (32 - n)) and ((1L shl n) - 1)).toInt()
            next = (next shl n) and 0xffffffffL
            extra -= n
            if (extra < 0) { next = next or (u16().toLong() shl (-extra)); extra += 16 }
            return v
        }
        var o = outOff
        val oEnd = outOff + outLen
        while (o < oEnd) {
            val sym = h.decode { take(1) }
            if (sym < 256) { out[o++] = sym.toByte(); continue }
            val s = sym - 256
            var mlen = s and 15
            val obits = s shr 4
            if (mlen == 15) {
                mlen = inp[pos++].toInt() and 0xff
                if (mlen == 255) {
                    mlen = u16()
                    if (mlen < 15) throw IOException("XPRESS inválido")
                    mlen -= 15
                }
                mlen += 15
            }
            mlen += 3
            val moff = take(obits) + (1 shl obits)
            if (moff > o - outOff) throw IOException("XPRESS fuera de rango")
            for (k in 0 until mlen) { if (o >= oEnd) break; out[o] = out[o - moff]; o++ }
        }
    }
}

/** LZX como lo usan los WIM: ventana de 32 KB, cada trozo independiente, traducción E8 fija. */
internal object Lzx {
    private const val NUM_CHARS = 256
    private const val NUM_LEN_HEADERS = 8
    private const val LENGTH_SYMS = 249
    private const val PRE_SYMS = 20
    private const val ALIGNED_SYMS = 8
    private const val MAX_LEN = 16
    private val footer = IntArray(50)
    private val base = IntArray(51)

    init {
        for (i in 0 until 50) footer[i] = if (i < 4) 0 else minOf((i - 2) / 2, 17)
        for (i in 0 until 50) base[i + 1] = base[i] + (1 shl footer[i])
    }

    private class Bits(val b: ByteArray, var pos: Int, val end: Int) {
        var buf = 0L; var left = 0
        fun ensure(n: Int) { while (left < n) { val w = if (pos + 1 < end) (b[pos].toInt() and 0xff) or ((b[pos + 1].toInt() and 0xff) shl 8) else 0; pos += 2; buf = (buf shl 16) or w.toLong(); left += 16 } }
        fun read(n: Int): Int { if (n == 0) return 0; ensure(n); left -= n; return ((buf ushr left) and ((1L shl n) - 1)).toInt() }
        fun bit(): Int = read(1)
        fun align() { ensure(1); left = 0; buf = 0 }
        fun le32(): Int { val v = (b[pos].toInt() and 0xff) or ((b[pos + 1].toInt() and 0xff) shl 8) or ((b[pos + 2].toInt() and 0xff) shl 16) or ((b[pos + 3].toInt() and 0xff) shl 24); pos += 4; return v }
    }

    private fun readLens(br: Bits, lens: IntArray, from: Int, to: Int) {
        val pre = IntArray(PRE_SYMS) { br.read(4) }
        val ph = Huffman(pre, PRE_SYMS, 15)
        var i = from
        while (i < to) {
            when (val s = ph.decode { br.bit() }) {
                17 -> { var z = 4 + br.read(4); while (z-- > 0 && i < to) lens[i++] = 0 }
                18 -> { var z = 20 + br.read(5); while (z-- > 0 && i < to) lens[i++] = 0 }
                19 -> {
                    var z = 4 + br.read(1)
                    val s2 = ph.decode { br.bit() }
                    val v = ((lens[i] - s2 + 17) % 17)
                    while (z-- > 0 && i < to) lens[i++] = v
                }
                else -> { lens[i] = ((lens[i] - s + 17) % 17); i++ }
            }
        }
    }

    fun decompress(inp: ByteArray, off: Int, len: Int, out: ByteArray, outOff: Int, outLen: Int) {
        var window = 32768
        while (window < outLen) window *= 2
        var slots = 0
        while (base[slots] < window) slots++
        val mainSyms = NUM_CHARS + slots * NUM_LEN_HEADERS
        val mainLens = IntArray(mainSyms)
        val lenLens = IntArray(LENGTH_SYMS)
        val br = Bits(inp, off, off + len)
        var r0 = 1; var r1 = 1; var r2 = 1
        var o = outOff
        val oEnd = outOff + outLen
        while (o < oEnd) {
            val type = br.read(3)
            var size = if (br.read(1) == 1) 32768 else br.read(16)
            if (window >= 65536) { /* los WIM de 32 KB no llegan aquí */ }
            when (type) {
                3 -> {
                    br.align()
                    r0 = br.le32(); r1 = br.le32(); r2 = br.le32()
                    val n = minOf(size, oEnd - o)
                    System.arraycopy(inp, br.pos, out, o, n)
                    br.pos += size
                    if (size and 1 != 0) br.pos++
                    o += n
                    continue
                }
                1, 2 -> {
                    var aligned: Huffman? = null
                    if (type == 2) {
                        val al = IntArray(ALIGNED_SYMS) { br.read(3) }
                        aligned = Huffman(al, ALIGNED_SYMS, 7)
                    }
                    readLens(br, mainLens, 0, NUM_CHARS)
                    readLens(br, mainLens, NUM_CHARS, mainSyms)
                    readLens(br, lenLens, 0, LENGTH_SYMS)
                    val mh = Huffman(mainLens, mainSyms, MAX_LEN)
                    val lh = Huffman(lenLens, LENGTH_SYMS, MAX_LEN)
                    val blockEnd = minOf(oEnd, o + size)
                    while (o < blockEnd) {
                        val sym = mh.decode { br.bit() }
                        if (sym < NUM_CHARS) { out[o++] = sym.toByte(); continue }
                        val m = sym - NUM_CHARS
                        var mlen = m and 7
                        val slot = m shr 3
                        if (mlen == 7) mlen += lh.decode { br.bit() }
                        mlen += 2
                        val moff: Int
                        if (slot < 3) {
                            moff = when (slot) { 0 -> r0; 1 -> { val t = r1; r1 = r0; r0 = t; t } else -> { val t = r2; r2 = r0; r0 = t; t } }
                        } else {
                            val fb = footer[slot]
                            var v: Int
                            if (aligned != null && fb >= 3) {
                                v = base[slot] + (br.read(fb - 3) shl 3) + aligned.decode { br.bit() }
                            } else {
                                v = base[slot] + br.read(fb)
                            }
                            moff = v - 2
                            r2 = r1; r1 = r0; r0 = moff
                        }
                        if (moff <= 0 || moff > o - outOff) throw IOException("LZX fuera de rango")
                        for (k in 0 until mlen) { if (o >= oEnd) break; out[o] = out[o - moff]; o++ }
                    }
                }
                else -> throw IOException("bloque LZX inválido ($type)")
            }
            size = 0
        }
        // Deshacer la traducción E8 (tamaño fijo 12000000 en los WIM)
        if (outLen > 10) {
            var i = 0
            while (i < outLen - 10) {
                if (out[outOff + i].toInt() and 0xff == 0xE8) {
                    val p = outOff + i + 1
                    val abs = (out[p].toInt() and 0xff) or ((out[p + 1].toInt() and 0xff) shl 8) or ((out[p + 2].toInt() and 0xff) shl 16) or ((out[p + 3].toInt() and 0xff) shl 24)
                    var rel = abs
                    var change = false
                    if (abs >= 0) { if (abs < 12000000) { rel = abs - i; change = true } }
                    else if (abs >= -i) { rel = abs + 12000000; change = true }
                    if (change) {
                        out[p] = rel.toByte(); out[p + 1] = (rel shr 8).toByte(); out[p + 2] = (rel shr 16).toByte(); out[p + 3] = (rel shr 24).toByte()
                    }
                    i += 5
                } else i++
            }
        }
    }
}
