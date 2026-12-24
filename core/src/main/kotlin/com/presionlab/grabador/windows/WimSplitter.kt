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
import com.presionlab.grabador.io.UserFacingException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Parte un install.wim grande en install.swm, install2.swm, ... para que quepa
 * en FAT32 (máximo 4 GB por archivo). Hace lo mismo que "wimlib-imagex split"
 * y "DISM /Split-Image": copia los recursos comprimidos tal cual, sin
 * descomprimir, y escribe en cada parte su propia tabla de recursos.
 */
class WimSplitter private constructor(
    private val src: ImageSource,
    private val header: ByteArray,
    private val entries: List<Entry>,
    private val xml: ByteArray,
    private val xmlReshdr: ByteArray,
    private val tableFlags: Int,
    val parts: List<Part>,
) {
    class Entry(val raw: ByteArray) {
        val sizeInWim: Long get() = le56(raw, 0)
        val flags: Int get() = raw[7].toInt() and 0xff
        val offset: Long get() = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).getLong(8)
        val isMetadata: Boolean get() = flags and FLAG_METADATA != 0
        val isSolid: Boolean get() = flags and FLAG_SOLID != 0
    }

    class Part(val number: Int) {
        val entries = ArrayList<Entry>()
        var dataBytes = 0L
        /** Tamaño final del archivo .swm. */
        var size = 0L; internal set
    }

    val totalParts: Int get() = parts.size

    /** Nombre del archivo de la parte: install.swm, install2.swm, ... */
    fun partName(base: String, i: Int) = if (i == 0) "$base.swm" else "$base${i + 1}.swm"

    /** Escribe la parte [i] completa en [out] (exactamente parts[i].size bytes). */
    fun writePart(i: Int, out: (ByteArray, Int, Int) -> Unit) {
        val p = parts[i]
        val buf = ByteArray(1 shl 20)
        var pos = HEADER_SIZE.toLong()
        val newEntries = ArrayList<ByteArray>()
        var bootReshdr: ByteArray? = null
        // 1) cabecera provisional se calcula al final; primero se arma toda la cabecera porque se conocen los tamaños.
        val layout = ArrayList<Pair<Entry, Long>>()
        for (e in p.entries) { layout.add(e to pos); pos += e.sizeInWim }
        val tableOffset = pos
        val tableSize = p.entries.size * ENTRY_SIZE.toLong()
        val xmlOffset = tableOffset + tableSize
        for ((e, newOff) in layout) {
            val r = e.raw.copyOf()
            ByteBuffer.wrap(r).order(ByteOrder.LITTLE_ENDIAN).putLong(8, newOff).putShort(24, p.number.toShort())
            newEntries.add(r)
            if (bootMetaOffset >= 0 && e.isMetadata && e.offset == bootMetaOffset) bootReshdr = r.copyOf(24)
        }
        val h = header.copyOf()
        val hb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        hb.putInt(16, hb.getInt(16) or HDR_FLAG_SPANNED)
        hb.putShort(40, p.number.toShort())
        hb.putShort(42, parts.size.toShort())
        putReshdr(h, 48, tableSize, tableFlags, tableOffset, tableSize)
        val xr = xmlReshdr.copyOf()
        ByteBuffer.wrap(xr).order(ByteOrder.LITTLE_ENDIAN).putLong(8, xmlOffset)
        System.arraycopy(xr, 0, h, 72, 24)
        if (bootReshdr != null) System.arraycopy(bootReshdr, 0, h, 96, 24) else java.util.Arrays.fill(h, 96, 120, 0)
        java.util.Arrays.fill(h, 124, 148, 0) // sin tabla de integridad
        out(h, 0, HEADER_SIZE)
        // 2) recursos copiados tal cual
        for ((e, _) in layout) {
            var left = e.sizeInWim
            var at = e.offset
            while (left > 0) {
                val n = minOf(left, buf.size.toLong()).toInt()
                src.readFully(at, buf, 0, n)
                out(buf, 0, n)
                at += n; left -= n
            }
        }
        // 3) tabla de recursos de esta parte y 4) XML
        for (r in newEntries) out(r, 0, ENTRY_SIZE)
        out(xml, 0, xml.size)
    }

    private val bootMetaOffset: Long

    init {
        val hb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        bootMetaOffset = if (hb.getInt(120) != 0 && le56(header, 96) > 0) hb.getLong(104) else -1L
    }

    companion object {
        const val HEADER_SIZE = 208
        const val ENTRY_SIZE = 50
        const val FLAG_METADATA = 0x02
        const val FLAG_SOLID = 0x10
        const val HDR_FLAG_SPANNED = 0x08
        /** Tamaño máximo por parte; como recomienda Microsoft para FAT32. */
        const val DEFAULT_MAX_PART = 3800L * 1024 * 1024
        const val FAT32_MAX_FILE = 0xffffffffL

        fun plan(src: ImageSource, maxPart: Long = DEFAULT_MAX_PART): WimSplitter {
            val h = ByteArray(HEADER_SIZE)
            src.readFully(0, h)
            if (String(h, 0, 5, Charsets.US_ASCII) != "MSWIM") throw UserFacingException("install.wim no es un archivo WIM válido.")
            val hb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
            if (hb.getInt(8) != HEADER_SIZE) throw UserFacingException("install.wim tiene una cabecera que no se reconoce.")
            if (hb.getShort(42).toInt() != 1) throw UserFacingException("install.wim ya está partido; usa una ISO original.")
            val tableSize = le56(h, 48)
            val tableFlags = h[55].toInt() and 0xff
            val tableOff = hb.getLong(56)
            if (tableFlags and 0x04 != 0) throw UserFacingException("install.wim tiene la tabla comprimida; no se puede partir.")
            if (tableSize <= 0 || tableSize % ENTRY_SIZE != 0L || tableSize > (64L shl 20)) throw IOException("Tabla WIM inválida")
            val table = ByteArray(tableSize.toInt())
            src.readFully(tableOff, table)
            val entries = ArrayList<Entry>()
            for (i in 0 until (tableSize / ENTRY_SIZE).toInt()) {
                val e = Entry(table.copyOfRange(i * ENTRY_SIZE, (i + 1) * ENTRY_SIZE))
                if (e.isSolid) throw UserFacingException("Esta imagen usa compresión sólida (ESD) y pesa más de 4 GB; todavía no se puede partir. Usa una ISO con install.wim.")
                if (e.sizeInWim == 0L && !e.isMetadata) continue
                entries.add(e)
            }
            val xmlReshdr = h.copyOfRange(72, 96)
            val xmlSize = le56(h, 72)
            val xml = ByteArray(xmlSize.toInt())
            src.readFully(hb.getLong(80), xml)

            // Igual que wimlib: metadatos de todas las imágenes en la parte 1, luego los
            // recursos en orden de posición (lectura secuencial), abriendo parte nueva al llenarse.
            val parts = ArrayList<Part>()
            fun cur(): Part { if (parts.isEmpty()) parts.add(Part(1)); return parts.last() }
            for (e in entries.filter { it.isMetadata }.sortedBy { it.offset }) { val p = cur(); p.entries.add(e); p.dataBytes += e.sizeInWim }
            for (e in entries.filter { !it.isMetadata }.sortedBy { it.offset }) {
                var p = cur()
                if (p.dataBytes + e.sizeInWim > maxPart && p.entries.isNotEmpty()) { p = Part(parts.size + 1); parts.add(p) }
                p.entries.add(e); p.dataBytes += e.sizeInWim
            }
            for (p in parts) {
                p.size = HEADER_SIZE + p.dataBytes + p.entries.size.toLong() * ENTRY_SIZE + xml.size
                if (p.size > FAT32_MAX_FILE) throw UserFacingException("Una parte de install.wim quedaría de más de 4 GB; no se puede poner en FAT32.")
            }
            return WimSplitter(src, h, entries, xml, xmlReshdr, tableFlags, parts)
        }

        private fun le56(b: ByteArray, p: Int): Long {
            var v = 0L
            for (i in 0 until 7) v = v or ((b[p + i].toLong() and 0xff) shl (8 * i))
            return v
        }

        private fun putReshdr(h: ByteArray, at: Int, size: Long, flags: Int, offset: Long, orig: Long) {
            for (i in 0 until 7) h[at + i] = (size ushr (8 * i)).toByte()
            h[at + 7] = flags.toByte()
            val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
            b.putLong(at + 8, offset); b.putLong(at + 16, orig)
        }
    }
}
