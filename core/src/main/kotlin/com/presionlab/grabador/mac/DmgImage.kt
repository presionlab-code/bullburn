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
package com.presionlab.grabador.mac

import com.presionlab.grabador.io.ImageSource
import com.presionlab.grabador.io.UserFacingException
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.tukaani.xz.LZMAInputStream
import org.tukaani.xz.XZInputStream
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.Inflater

/**
 * Lector de imágenes DMG (UDIF) al estilo dmg2img: lee la tabla "blkx" del
 * plist y descomprime cada pedazo en orden. Soporta UDRW/UDRO (sin comprimir),
 * UDCO (ADC), UDZO (zlib), UDBZ (bzip2), ULFO (LZFSE) y ULMO (LZMA).
 */
class DmgImage private constructor(
    private val src: ImageSource,
    val kind: Kind,
    /** Tamaño ya descomprimido, en bytes. */
    val outputSize: Long,
    private val runs: List<Run>,
    val partitions: List<String>,
) {
    enum class Kind { UDIF, RAW }

    class Run(val type: Int, val outSector: Long, val sectors: Long, val fileOffset: Long, val length: Long)

    /** Flujo con la imagen descomprimida completa, sector por sector. */
    fun open(): InputStream = if (kind == Kind.RAW) SourceStream(src, 0, src.size) else UdifStream()

    val compressionLabel: String get() {
        if (kind == Kind.RAW) return "sin comprimir"
        val types = runs.map { it.type }.toSet()
        return when {
            T_LZFSE in types -> "LZFSE (ULFO)"
            T_LZMA in types -> "LZMA (ULMO)"
            T_BZIP2 in types -> "bzip2 (UDBZ)"
            T_ZLIB in types -> "zlib (UDZO)"
            T_ADC in types -> "ADC (UDCO)"
            else -> "sin comprimir (UDRW)"
        }
    }

    private inner class UdifStream : InputStream() {
        private var idx = 0
        private var pos = 0L                // posición de salida
        private var cur: ByteArray? = null  // pedazo descomprimido actual
        private var curOff = 0
        private var curLen = 0
        private var zeroLeft = 0L
        private var rawLeft = 0L
        private var rawPos = 0L
        private val one = ByteArray(1)

        override fun read(): Int = if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xff

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (true) {
                if (curOff < curLen) {
                    val n = minOf(len, curLen - curOff)
                    System.arraycopy(cur!!, curOff, b, off, n); curOff += n; pos += n
                    return n
                }
                if (zeroLeft > 0) {
                    val n = minOf(len.toLong(), zeroLeft).toInt()
                    java.util.Arrays.fill(b, off, off + n, 0); zeroLeft -= n; pos += n
                    return n
                }
                if (rawLeft > 0) {
                    val n = src.read(rawPos, b, off, minOf(len.toLong(), rawLeft).toInt())
                    if (n <= 0) throw IOException("El DMG terminó antes de tiempo")
                    rawLeft -= n; rawPos += n; pos += n
                    return n
                }
                if (idx >= runs.size) {
                    if (pos < outputSize) { zeroLeft = outputSize - pos; continue }
                    return -1
                }
                val r = runs[idx++]
                val start = r.outSector * 512
                if (start > pos) { zeroLeft = start - pos; idx--; continue } // hueco: ceros
                if (start < pos) throw IOException("El DMG tiene pedazos encimados")
                val size = r.sectors * 512
                when (r.type) {
                    T_ZERO, T_IGNORE -> zeroLeft = size
                    T_RAW -> { rawLeft = size; rawPos = r.fileOffset }
                    else -> {
                        val data = decompress(r, size)
                        cur = data; curOff = 0; curLen = data.size
                    }
                }
            }
        }
    }

    private fun decompress(r: Run, size: Long): ByteArray {
        if (size > Int.MAX_VALUE / 2 || r.length > Int.MAX_VALUE / 2) throw IOException("Pedazo de DMG demasiado grande")
        val packed = ByteArray(r.length.toInt())
        src.readFully(r.fileOffset, packed)
        val n = size.toInt()
        val out: ByteArray = when (r.type) {
            T_ZLIB -> {
                val inf = Inflater()
                try {
                    inf.setInput(packed)
                    val o = ByteArray(n)
                    var got = 0
                    while (got < n && !inf.finished()) {
                        val k = inf.inflate(o, got, n - got)
                        if (k == 0 && (inf.needsInput() || inf.needsDictionary())) break
                        got += k
                    }
                    o
                } finally { inf.end() }
            }
            T_BZIP2 -> readAll(BZip2CompressorInputStream(ByteArrayInputStream(packed)), n)
            T_LZFSE -> Lzfse.decode(packed, 0, packed.size, n)
            T_LZMA -> {
                val xz = packed.size >= 6 && packed[0] == 0xfd.toByte() && packed[1] == '7'.code.toByte()
                readAll(if (xz) XZInputStream(ByteArrayInputStream(packed)) else LZMAInputStream(ByteArrayInputStream(packed)), n)
            }
            T_ADC -> Adc.decode(packed, n)
            else -> throw UserFacingException("Este DMG usa una compresión que todavía no se soporta (tipo 0x${Integer.toHexString(r.type)}).")
        }
        return if (out.size == n) out else out.copyOf(n) // pedazo corto: se completa con ceros
    }

    private fun readAll(i: InputStream, n: Int): ByteArray {
        val o = ByteArray(n)
        var got = 0
        i.use {
            while (got < n) { val k = it.read(o, got, n - got); if (k < 0) break; got += k }
        }
        return o
    }

    companion object {
        const val T_ZERO = 0x00000000
        const val T_RAW = 0x00000001
        const val T_IGNORE = 0x00000002
        const val T_ADC = 0x80000004.toInt()
        const val T_ZLIB = 0x80000005.toInt()
        const val T_BZIP2 = 0x80000006.toInt()
        const val T_LZFSE = 0x80000007.toInt()
        const val T_LZMA = 0x80000008.toInt()
        const val T_COMMENT = 0x7ffffffe
        const val T_END = 0xffffffff.toInt()

        /**
         * Revisa la imagen. Si es DMG cifrado o sparse, avisa con un mensaje claro.
         * Si no tiene la cola "koly", se trata como imagen cruda (.img/.cdr/.iso).
         */
        fun open(src: ImageSource): DmgImage {
            if (src.size < 512) throw UserFacingException("El archivo es demasiado pequeño para ser una imagen.")
            val head = ByteArray(8)
            src.readFully(0, head)
            val headStr = String(head, Charsets.ISO_8859_1)
            if (headStr == "encrcdsa") throw UserFacingException("Este DMG tiene contraseña (está cifrado). Ábrelo en una Mac y crea una copia sin cifrar.")
            if (headStr.startsWith("sprs")) throw UserFacingException("Esta es una imagen sparse (.sparseimage). Conviértela a DMG normal en una Mac con: hdiutil convert -format UDZO.")
            val tailMagic = ByteArray(8)
            src.readFully(src.size - 8, tailMagic)
            if (String(tailMagic, Charsets.ISO_8859_1) == "cdsaencr") throw UserFacingException("Este DMG tiene contraseña (está cifrado). Ábrelo en una Mac y crea una copia sin cifrar.")

            val koly = ByteArray(512)
            src.readFully(src.size - 512, koly)
            if (String(koly, 0, 4, Charsets.ISO_8859_1) != "koly") {
                return DmgImage(src, Kind.RAW, src.size, emptyList(), emptyList())
            }
            val dataForkOffset = be64(koly, 24)
            val xmlOffset = be64(koly, 216)
            val xmlLength = be64(koly, 224)
            val sectorCount = be64(koly, 492)
            if (xmlLength <= 0 || xmlLength > 64L shl 20) throw UserFacingException("Este DMG es de un formato muy viejo (sin tabla XML) y no se puede leer.")
            val xml = ByteArray(xmlLength.toInt())
            src.readFully(xmlOffset, xml)
            val blocks = Plist.blkx(String(xml, Charsets.UTF_8))
            if (blocks.isEmpty()) throw UserFacingException("El DMG no tiene tabla de bloques (blkx).")
            val runs = ArrayList<Run>()
            val names = ArrayList<String>()
            var maxSector = 0L
            for ((name, data) in blocks) {
                names.add(name)
                if (data.size < 204 || String(data, 0, 4, Charsets.ISO_8859_1) != "mish") throw IOException("Bloque mish inválido")
                val first = be64(data, 8)
                val dataStart = be64(data, 24)
                val count = be32(data, 200)
                for (i in 0 until count) {
                    val o = 204 + i * 40
                    if (o + 40 > data.size) break
                    val type = be32(data, o)
                    if (type == T_COMMENT || type == T_END) continue
                    val r = Run(type, first + be64(data, o + 8), be64(data, o + 16), dataForkOffset + dataStart + be64(data, o + 24), be64(data, o + 32))
                    if (r.sectors <= 0) continue
                    runs.add(r)
                    maxSector = maxOf(maxSector, r.outSector + r.sectors)
                }
            }
            runs.sortBy { it.outSector }
            val total = maxOf(sectorCount, maxSector) * 512
            return DmgImage(src, Kind.UDIF, total, runs, names)
        }

        private fun be32(b: ByteArray, p: Int) = ((b[p].toInt() and 0xff) shl 24) or ((b[p + 1].toInt() and 0xff) shl 16) or ((b[p + 2].toInt() and 0xff) shl 8) or (b[p + 3].toInt() and 0xff)
        private fun be64(b: ByteArray, p: Int) = (be32(b, p).toLong() shl 32) or (be32(b, p + 4).toLong() and 0xffffffffL)
    }
}

/** Flujo de una parte de la imagen. */
internal class SourceStream(private val src: ImageSource, private var pos: Long, private val end: Long) : InputStream() {
    override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) <= 0) -1 else b[0].toInt() and 0xff }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (pos >= end) return -1
        val n = src.read(pos, b, off, minOf(len.toLong(), end - pos).toInt())
        if (n > 0) pos += n
        return n
    }
}

/** Lo mínimo de plist XML para sacar la tabla "blkx" (nombre y datos de cada partición). */
internal object Plist {
    private val dictRe = Regex("<dict>(.*?)</dict>", RegexOption.DOT_MATCHES_ALL)
    private val dataRe = Regex("<key>Data</key>\\s*<data>(.*?)</data>", RegexOption.DOT_MATCHES_ALL)
    private val nameRe = Regex("<key>(?:CFName|Name)</key>\\s*<string>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)

    fun blkx(xml: String): List<Pair<String, ByteArray>> {
        val k = xml.indexOf("<key>blkx</key>")
        if (k < 0) return emptyList()
        val a = xml.indexOf("<array>", k)
        val e = xml.indexOf("</array>", a)
        if (a < 0 || e < 0) return emptyList()
        val body = xml.substring(a, e)
        return dictRe.findAll(body).mapNotNull { m ->
            val d = dataRe.find(m.groupValues[1]) ?: return@mapNotNull null
            val name = nameRe.find(m.groupValues[1])?.groupValues?.get(1)?.trim() ?: ""
            name to Base64.decode(d.groupValues[1])
        }.toList()
    }
}

/** Base64 simple (java.util.Base64 no existe en Android 5). */
internal object Base64 {
    private val table = IntArray(256) { -1 }.also { t ->
        val a = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        for (i in a.indices) t[a[i].code] = i
    }
    fun decode(s: String): ByteArray {
        val out = java.io.ByteArrayOutputStream(s.length * 3 / 4)
        var acc = 0; var n = 0
        for (c in s) {
            if (c == '=') break
            val v = if (c.code < 256) table[c.code] else -1
            if (v < 0) continue
            acc = (acc shl 6) or v; n += 6
            if (n >= 8) { n -= 8; out.write((acc shr n) and 0xff) }
        }
        return out.toByteArray()
    }
}

/** Apple Data Compression (DMG viejos "UDCO"), igual que en dmg2img. */
internal object Adc {
    fun decode(src: ByteArray, outSize: Int): ByteArray {
        val out = ByteArray(outSize)
        var i = 0; var o = 0
        while (i < src.size && o < outSize) {
            val b = src[i].toInt() and 0xff
            if (b and 0x80 != 0) {
                val len = (b and 0x7f) + 1
                val n = minOf(len, outSize - o, src.size - i - 1)
                System.arraycopy(src, i + 1, out, o, n); o += n; i += len + 1
            } else {
                val len: Int; val dist: Int
                if (b and 0x40 != 0) {
                    if (i + 2 >= src.size) break
                    len = (b and 0x3f) + 4
                    dist = ((src[i + 1].toInt() and 0xff) shl 8) or (src[i + 2].toInt() and 0xff); i += 3
                } else {
                    if (i + 1 >= src.size) break
                    len = ((b and 0x3f) shr 2) + 3
                    dist = ((b and 0x03) shl 8) or (src[i + 1].toInt() and 0xff); i += 2
                }
                var from = o - dist - 1
                if (from < 0) throw IOException("ADC: distancia inválida")
                for (k in 0 until len) { if (o >= outSize) break; out[o++] = out[from++] }
            }
        }
        return out
    }
}
