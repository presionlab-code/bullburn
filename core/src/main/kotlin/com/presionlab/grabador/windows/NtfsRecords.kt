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

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream

/** Un tramo de clústeres; lcn = -1 es un tramo vacío (sparse). */
internal class NtfsRun(val lcn: Long, val length: Long)

/** Un atributo de un registro de la MFT. */
internal class NtfsAttr(val type: Int, val name: String = "", var flags: Int = 0, var instance: Int = 0) {
    // residente
    var value: ByteArray? = null
    var residentFlags: Int = 0
    // no residente
    var runs: List<NtfsRun>? = null
    var allocSize = 0L
    var dataSize = 0L
    var initSize = 0L

    val resident: Boolean get() = runs == null

    fun copy(): NtfsAttr {
        val a = NtfsAttr(type, name, flags, instance)
        a.value = value?.clone(); a.residentFlags = residentFlags
        a.runs = runs; a.allocSize = allocSize; a.dataSize = dataSize; a.initSize = initSize
        return a
    }

    fun setNonResident(runs: List<NtfsRun>, dataSize: Long, clusterBytes: Int, initSize: Long = dataSize) {
        this.value = null
        this.runs = runs
        this.allocSize = runs.sumOf { it.length } * clusterBytes
        this.dataSize = dataSize
        this.initSize = initSize
    }

    /** Bytes que ocupa dentro del registro. */
    fun encodedLength(): Int {
        val nameBytes = name.length * 2
        return if (resident) {
            val valueOff = align8(0x18 + nameBytes)
            align8(valueOff + value!!.size)
        } else {
            val runOff = align8(0x40 + nameBytes)
            align8(runOff + encodeRuns(runs!!).size)
        }
    }

    fun encode(out: ByteBuffer) {
        val start = out.position()
        val len = encodedLength()
        val nameBytes = name.length * 2
        out.putInt(type); out.putInt(len)
        if (resident) {
            val v = value!!
            val valueOff = align8(0x18 + nameBytes)
            out.put(0); out.put(name.length.toByte())
            out.putShort((if (name.isEmpty()) 0 else 0x18).toShort())
            out.putShort(flags.toShort()); out.putShort(instance.toShort())
            out.putInt(v.size); out.putShort(valueOff.toShort())
            out.put(residentFlags.toByte()); out.put(0)
            for (c in name) out.putChar(c)
            out.position(start + valueOff)
            out.put(v)
        } else {
            val rl = encodeRuns(runs!!)
            val runOff = align8(0x40 + nameBytes)
            val clusters = runs!!.sumOf { it.length }
            out.put(1); out.put(name.length.toByte())
            out.putShort((if (name.isEmpty()) 0 else 0x40).toShort())
            out.putShort(flags.toShort()); out.putShort(instance.toShort())
            out.putLong(0)                       // primer VCN
            out.putLong(clusters - 1)            // último VCN
            out.putShort(runOff.toShort())
            out.putShort(0)                      // unidad de compresión
            out.putInt(0)
            out.putLong(allocSize); out.putLong(dataSize); out.putLong(initSize)
            for (c in name) out.putChar(c)
            out.position(start + runOff)
            out.put(rl)
        }
        // relleno con ceros hasta el largo alineado
        while (out.position() < start + len) out.put(0)
    }

    companion object {
        fun align8(n: Int) = (n + 7) and 7.inv()

        fun encodeRuns(runs: List<NtfsRun>): ByteArray {
            val out = ByteArrayOutputStream()
            var prev = 0L
            for (r in runs) {
                val lenBytes = signedBytes(r.length)
                if (r.lcn < 0) {
                    out.write(lenBytes.size)
                    out.write(lenBytes)
                } else {
                    val off = signedBytes(r.lcn - prev)
                    out.write((off.size shl 4) or lenBytes.size)
                    out.write(lenBytes); out.write(off)
                    prev = r.lcn
                }
            }
            out.write(0)
            return out.toByteArray()
        }

        /** Menor cantidad de bytes (little endian) que representan v con signo. */
        private fun signedBytes(v: Long): ByteArray {
            var n = 1
            while (n < 8) {
                val min = -(1L shl (8 * n - 1)); val max = (1L shl (8 * n - 1)) - 1
                if (v in min..max) break
                n++
            }
            return ByteArray(n) { i -> (v ushr (8 * i)).toByte() }
        }

        fun decodeRuns(b: ByteArray, at: Int): List<NtfsRun> {
            val list = ArrayList<NtfsRun>()
            var i = at; var lcn = 0L
            while (b[i].toInt() != 0) {
                val h = b[i].toInt() and 0xff; i++
                val ln = h and 15; val lo = h shr 4
                var len = 0L
                for (k in 0 until ln) len = len or ((b[i + k].toLong() and 0xff) shl (8 * k))
                i += ln
                if (lo == 0) { list.add(NtfsRun(-1, len)); continue }
                var d = 0L
                for (k in 0 until lo) d = d or ((b[i + k].toLong() and 0xff) shl (8 * k))
                if ((b[i + lo - 1].toInt() and 0x80) != 0 && lo < 8) d = d or (-1L shl (8 * lo))
                i += lo
                lcn += d
                list.add(NtfsRun(lcn, len))
            }
            return list
        }
    }
}

/** Un registro de la MFT en memoria. */
internal class NtfsRecord(val number: Long, var seq: Int, var links: Int, var flags: Int, val attrs: MutableList<NtfsAttr>, var nextInstance: Int) {
    fun attr(type: Int, name: String = ""): NtfsAttr = attrs.first { it.type == type && it.name == name }

    val ref: Long get() = number or (seq.toLong() shl 48)

    fun usedBytes(): Int = 0x38 + attrs.sumOf { it.encodedLength() } + 8

    /** Serializa con las correcciones de sector (fixups) ya aplicadas. */
    fun encode(recordSize: Int, sectorSize: Int = 512): ByteArray {
        val b = ByteArray(recordSize)
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val usaCount = recordSize / sectorSize + 1
        val attrsOff = NtfsAttr.align8(0x30 + 2 * usaCount)
        check(attrsOff == 0x38) { "registro de tamaño no esperado" }
        "FILE".toByteArray(Charsets.US_ASCII).copyInto(b)
        bb.putShort(4, 0x30); bb.putShort(6, usaCount.toShort())
        bb.putShort(16, seq.toShort()); bb.putShort(18, links.toShort())
        bb.putShort(20, attrsOff.toShort()); bb.putShort(22, flags.toShort())
        bb.putInt(28, recordSize)
        bb.putShort(40, nextInstance.toShort())
        bb.putInt(44, number.toInt())
        bb.position(attrsOff)
        val sorted = ArrayList(attrs)
        java.util.Collections.sort(sorted, object : Comparator<NtfsAttr> {
            override fun compare(x: NtfsAttr, y: NtfsAttr): Int =
                if (x.type != y.type) Integer.compare(x.type, y.type) else x.name.compareTo(y.name)
        })
        for (a in sorted) a.encode(bb)
        bb.putInt(-1); bb.putInt(0)
        val used = bb.position()
        if (used > recordSize) throw IllegalStateException("El registro $number de la MFT no alcanza ($used bytes)")
        bb.putInt(24, used)
        applyFixups(b, 0x30, usaCount, sectorSize)
        return b
    }

    companion object {
        fun parse(raw: ByteArray, off: Int, recordSize: Int, number: Long): NtfsRecord {
            val bb = ByteBuffer.wrap(raw, off, recordSize).order(ByteOrder.LITTLE_ENDIAN)
            val seq = bb.getShort(off + 16).toInt() and 0xffff
            val links = bb.getShort(off + 18).toInt() and 0xffff
            val flags = bb.getShort(off + 22).toInt() and 0xffff
            val next = bb.getShort(off + 40).toInt() and 0xffff
            var p = off + (bb.getShort(off + 20).toInt() and 0xffff)
            val attrs = ArrayList<NtfsAttr>()
            while (true) {
                val type = bb.getInt(p)
                if (type == -1) break
                val len = bb.getInt(p + 4)
                val nonRes = raw[p + 8].toInt() != 0
                val nl = raw[p + 9].toInt() and 0xff
                val no = bb.getShort(p + 10).toInt() and 0xffff
                val name = String(CharArray(nl) { i -> bb.getChar(p + no + 2 * i) })
                val a = NtfsAttr(type, name, bb.getShort(p + 12).toInt() and 0xffff, bb.getShort(p + 14).toInt() and 0xffff)
                if (nonRes) {
                    val ro = bb.getShort(p + 32).toInt() and 0xffff
                    a.runs = NtfsAttr.decodeRuns(raw, p + ro)
                    a.allocSize = bb.getLong(p + 40); a.dataSize = bb.getLong(p + 48); a.initSize = bb.getLong(p + 56)
                } else {
                    val vl = bb.getInt(p + 16); val vo = bb.getShort(p + 20).toInt() and 0xffff
                    a.value = raw.copyOfRange(p + vo, p + vo + vl)
                    a.residentFlags = raw[p + 22].toInt() and 0xff
                }
                attrs.add(a)
                p += len
            }
            return NtfsRecord(number, seq, links, flags, attrs, next)
        }

        /** Pone el número de secuencia al final de cada sector y guarda lo que había. */
        fun applyFixups(b: ByteArray, usaOff: Int, usaCount: Int, sectorSize: Int, usn: Int = 1) {
            b[usaOff] = usn.toByte(); b[usaOff + 1] = (usn shr 8).toByte()
            for (k in 1 until usaCount) {
                val end = k * sectorSize - 2
                b[usaOff + 2 * k] = b[end]; b[usaOff + 2 * k + 1] = b[end + 1]
                b[end] = usn.toByte(); b[end + 1] = (usn shr 8).toByte()
            }
        }
    }
}

/** La plantilla de mkntfs: registros 0 a 26 y tablas fijas. */
internal class NtfsTemplate private constructor(private val parts: Map<String, ByteArray>) {
    val records: ByteArray get() = parts["records"]!!
    val attrDef: ByteArray get() = parts["attrdef"]!!
    val rootSd: ByteArray get() = parts["rootsd"]!!
    val boot: ByteArray get() = parts["boot"]!!
    val sds: ByteArray get() = parts["sds"]!!
    val upcaseBytes: ByteArray get() = parts["upcase"]!!
    val fileSd: ByteArray get() = parts["filesd"]!!

    /** Tabla de mayúsculas de NTFS, para ordenar los nombres como Windows. */
    val upcase: CharArray by lazy {
        val bb = ByteBuffer.wrap(upcaseBytes).order(ByteOrder.LITTLE_ENDIAN)
        CharArray(65536) { bb.getChar(it * 2) }
    }

    fun record(n: Int): NtfsRecord = NtfsRecord.parse(records, n * 1024, 1024, n.toLong())

    companion object {
        val instance: NtfsTemplate by lazy { load() }

        private fun load(): NtfsTemplate {
            val sb = StringBuilder()
            for (p in NtfsTemplateData.parts) sb.append(p)
            val gz = Base64Lite.decode(sb)
            val raw = GZIPInputStream(ByteArrayInputStream(gz)).readBytes()
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            check(String(raw, 0, 7, Charsets.US_ASCII) == "BBNTFS1") { "plantilla NTFS dañada" }
            bb.position(8)
            val map = HashMap<String, ByteArray>()
            while (bb.hasRemaining()) {
                val nl = bb.getShort().toInt() and 0xffff
                val name = String(raw, bb.position(), nl, Charsets.US_ASCII); bb.position(bb.position() + nl)
                val len = bb.getInt()
                map[name] = raw.copyOfRange(bb.position(), bb.position() + len)
                bb.position(bb.position() + len)
            }
            return NtfsTemplate(map)
        }
    }
}

/** Decodificador base64 sencillo (java.util.Base64 no existe en Android 5). */
internal object Base64Lite {
    fun decode(s: CharSequence): ByteArray {
        val map = IntArray(128) { -1 }
        val abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        for (i in abc.indices) map[abc[i].code] = i
        val out = ByteArrayOutputStream(s.length * 3 / 4)
        var acc = 0; var bits = 0
        for (c in s) {
            if (c == '=') break
            val v = if (c.code < 128) map[c.code] else -1
            if (v < 0) continue
            acc = (acc shl 6) or v; bits += 6
            if (bits >= 8) { bits -= 8; out.write((acc shr bits) and 0xff) }
        }
        return out.toByteArray()
    }
}
