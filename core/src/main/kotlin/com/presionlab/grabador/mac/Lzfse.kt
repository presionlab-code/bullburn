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

import java.io.IOException

/**
 * Descompresor LZFSE y LZVN (los que usa Apple en los DMG "ULFO").
 * Escrito a partir del formato de la implementación de referencia de Apple
 * (github.com/lzfse/lzfse, licencia BSD de 3 cláusulas).
 */
object Lzfse {
    private const val END = 0x24787662        // bvx$
    private const val RAW = 0x2d787662        // bvx-
    private const val V1 = 0x31787662         // bvx1
    private const val V2 = 0x32787662         // bvx2
    private const val LZVN = 0x6e787662       // bvxn

    private const val L_SYMBOLS = 20
    private const val M_SYMBOLS = 20
    private const val D_SYMBOLS = 64
    private const val LIT_SYMBOLS = 256
    private const val L_STATES = 64
    private const val M_STATES = 64
    private const val D_STATES = 256
    private const val LIT_STATES = 1024

    private val L_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2, 3, 5, 8)
    private val L_BASE = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 20, 28, 60)
    private val M_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 3, 5, 8, 11)
    private val M_BASE = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 24, 56, 312)
    private val D_EXTRA = IntArray(64) { if (it < 4) 0 else (it - 4) / 4 + 1 }
    private val D_BASE = IntArray(64).also { b ->
        var v = 0
        for (i in 0 until 64) { b[i] = v; v += 1 shl D_EXTRA[i] }
    }

    private val FREQ_NBITS = intArrayOf(2, 3, 2, 5, 2, 3, 2, 8, 2, 3, 2, 5, 2, 3, 2, 14, 2, 3, 2, 5, 2, 3, 2, 8, 2, 3, 2, 5, 2, 3, 2, 14)
    private val FREQ_VALUE = intArrayOf(0, 2, 1, 4, 0, 3, 1, -1, 0, 2, 1, 5, 0, 3, 1, -1, 0, 2, 1, 6, 0, 3, 1, -1, 0, 2, 1, 7, 0, 3, 1, -1)

    /** Descomprime [src] completo. [expected] es el tamaño de salida si se conoce (o -1). */
    fun decode(src: ByteArray, srcOff: Int, srcLen: Int, expected: Int = -1): ByteArray {
        val out = Out(if (expected > 0) expected else maxOf(1024, srcLen * 4))
        var p = srcOff
        val end = srcOff + srcLen
        while (true) {
            if (p + 4 > end) throw IOException("LZFSE: datos cortados")
            when (le32(src, p)) {
                END -> return out.toArray()
                RAW -> {
                    val n = le32(src, p + 4); p += 8
                    if (n < 0 || p + n > end) throw IOException("LZFSE: bloque crudo inválido")
                    out.append(src, p, n); p += n
                }
                LZVN -> {
                    val nRaw = le32(src, p + 4); val nPayload = le32(src, p + 8); p += 12
                    if (p + nPayload > end) throw IOException("LZVN: bloque inválido")
                    lzvn(src, p, nPayload, out, nRaw); p += nPayload
                }
                V1 -> p = blockV1(src, p, end, out)
                V2 -> p = blockV2(src, p, end, out)
                else -> throw IOException("LZFSE: bloque desconocido")
            }
        }
    }

    private class Header {
        var nRaw = 0; var nLiterals = 0; var nMatches = 0
        var nLitPayload = 0; var nLmdPayload = 0
        var literalBits = 0; var lmdBits = 0
        val litState = IntArray(4)
        var lState = 0; var mState = 0; var dState = 0
        val lFreq = IntArray(L_SYMBOLS); val mFreq = IntArray(M_SYMBOLS)
        val dFreq = IntArray(D_SYMBOLS); val litFreq = IntArray(LIT_SYMBOLS)
    }

    private fun blockV1(s: ByteArray, p0: Int, end: Int, out: Out): Int {
        val h = Header()
        var p = p0 + 4
        h.nRaw = le32(s, p); p += 4
        p += 4 // n_payload_bytes
        h.nLiterals = le32(s, p); p += 4
        h.nMatches = le32(s, p); p += 4
        h.nLitPayload = le32(s, p); p += 4
        h.nLmdPayload = le32(s, p); p += 4
        h.literalBits = le32(s, p); p += 4
        for (i in 0 until 4) { h.litState[i] = le16(s, p); p += 2 }
        h.lmdBits = le32(s, p); p += 4
        h.lState = le16(s, p); h.mState = le16(s, p + 2); h.dState = le16(s, p + 4); p += 6
        for (a in arrayOf(h.lFreq, h.mFreq, h.dFreq, h.litFreq)) for (i in a.indices) { a[i] = le16(s, p); p += 2 }
        return decodeBlock(s, p0, p, end, h, out)
    }

    private fun blockV2(s: ByteArray, p0: Int, end: Int, out: Out): Int {
        val h = Header()
        h.nRaw = le32(s, p0 + 4)
        val v0 = le64(s, p0 + 8); val v1 = le64(s, p0 + 16); val v2 = le64(s, p0 + 24)
        h.nLiterals = field(v0, 0, 20)
        h.nLitPayload = field(v0, 20, 20)
        h.nMatches = field(v0, 40, 20)
        h.literalBits = field(v0, 60, 3) - 7
        h.litState[0] = field(v1, 0, 10); h.litState[1] = field(v1, 10, 10)
        h.litState[2] = field(v1, 20, 10); h.litState[3] = field(v1, 30, 10)
        h.nLmdPayload = field(v1, 40, 20)
        h.lmdBits = field(v1, 60, 3) - 7
        h.lState = field(v2, 32, 10); h.mState = field(v2, 42, 10); h.dState = field(v2, 52, 10)
        val headerSize = field(v2, 0, 32)
        var src = p0 + 32
        val srcEnd = p0 + headerSize
        if (srcEnd > end || headerSize < 32) throw IOException("LZFSE: cabecera inválida")
        if (srcEnd != src) {
            var accum = 0L
            var nb = 0
            val all = arrayOf(h.lFreq, h.mFreq, h.dFreq, h.litFreq)
            for (a in all) for (i in a.indices) {
                while (src < srcEnd && nb + 8 <= 32) { accum = accum or ((s[src].toLong() and 0xff) shl nb); nb += 8; src++ }
                val b = (accum and 31).toInt()
                val n = FREQ_NBITS[b]
                val v = when (n) {
                    8 -> 8 + ((accum ushr 4) and 0xf).toInt()
                    14 -> 24 + ((accum ushr 4) and 0x3ff).toInt()
                    else -> FREQ_VALUE[b]
                }
                if (n > nb) throw IOException("LZFSE: tabla de frecuencias inválida")
                a[i] = v
                accum = accum ushr n; nb -= n
            }
            if (nb >= 8 || src != srcEnd) throw IOException("LZFSE: tabla de frecuencias inválida")
        }
        return decodeBlock(s, p0, srcEnd, end, h, out)
    }

    private fun decodeBlock(s: ByteArray, blockStart: Int, payload: Int, end: Int, h: Header, out: Out): Int {
        if (h.nLiterals > 40000 + 64 || h.nMatches > 10000 + 64) throw IOException("LZFSE: bloque demasiado grande")
        val litTable = IntArray(LIT_STATES) // símbolo | k<<8 | delta<<16
        initDecoder(LIT_STATES, h.litFreq, litTable)
        val lTable = ValueTable(L_STATES); initValueDecoder(L_STATES, h.lFreq, L_EXTRA, L_BASE, lTable)
        val mTable = ValueTable(M_STATES); initValueDecoder(M_STATES, h.mFreq, M_EXTRA, M_BASE, mTable)
        val dTable = ValueTable(D_STATES); initValueDecoder(D_STATES, h.dFreq, D_EXTRA, D_BASE, dTable)

        // Literales
        val litEnd = payload + h.nLitPayload
        if (litEnd + h.nLmdPayload > end) throw IOException("LZFSE: carga útil cortada")
        val literals = ByteArray(h.nLiterals + 4)
        run {
            val bin = BitIn(s, blockStart, litEnd, h.literalBits)
            val st = h.litState.copyOf()
            var i = 0
            while (i < h.nLiterals) {
                bin.flush()
                for (j in 0 until 4) {
                    val e = litTable[st[j]]
                    val k = (e ushr 8) and 0xff
                    st[j] = (e shr 16) + bin.pull(k).toInt()
                    literals[i + j] = e.toByte()
                }
                i += 4
            }
        }

        // L, M, D
        val lmdEnd = litEnd + h.nLmdPayload
        val bin = BitIn(s, blockStart, lmdEnd, h.lmdBits)
        var ls = h.lState; var ms = h.mState; var ds = h.dState
        var d = -1
        var lit = 0
        val startLen = out.len
        for (n in 0 until h.nMatches) {
            bin.flush()
            var e = ls; var tb = lTable.totalBits[e]; var x = bin.pull(tb)
            ls = lTable.delta[e] + (x ushr lTable.valueBits[e]).toInt()
            val l = lTable.base[e] + (x and ((1L shl lTable.valueBits[e]) - 1)).toInt()
            e = ms; tb = mTable.totalBits[e]; x = bin.pull(tb)
            ms = mTable.delta[e] + (x ushr mTable.valueBits[e]).toInt()
            val m = mTable.base[e] + (x and ((1L shl mTable.valueBits[e]) - 1)).toInt()
            e = ds; tb = dTable.totalBits[e]; x = bin.pull(tb)
            ds = dTable.delta[e] + (x ushr dTable.valueBits[e]).toInt()
            val nd = dTable.base[e] + (x and ((1L shl dTable.valueBits[e]) - 1)).toInt()
            if (nd != 0) d = nd
            if (lit + l > h.nLiterals) throw IOException("LZFSE: literales inválidos")
            out.append(literals, lit, l); lit += l
            if (m > 0) {
                if (d <= 0 || d > out.len) throw IOException("LZFSE: distancia inválida")
                out.copyMatch(d, m)
            }
        }
        if (out.len - startLen != h.nRaw) throw IOException("LZFSE: tamaño de bloque no coincide")
        return lmdEnd
    }

    private class ValueTable(n: Int) {
        val totalBits = IntArray(n); val valueBits = IntArray(n); val delta = IntArray(n); val base = IntArray(n)
    }

    private fun initDecoder(nStates: Int, freq: IntArray, t: IntArray) {
        val nClz = Integer.numberOfLeadingZeros(nStates)
        var sum = 0; var idx = 0
        for (i in freq.indices) {
            val f = freq[i]
            if (f == 0) continue
            sum += f
            if (sum > nStates) throw IOException("LZFSE: frecuencias inválidas")
            val k = Integer.numberOfLeadingZeros(f) - nClz
            val j0 = ((2 * nStates) shr k) - f
            for (j in 0 until f) {
                val kk: Int; val delta: Int
                if (j < j0) { kk = k; delta = ((f + j) shl k) - nStates } else { kk = k - 1; delta = (j - j0) shl (k - 1) }
                t[idx++] = (i and 0xff) or ((kk and 0xff) shl 8) or (delta shl 16)
            }
        }
    }

    private fun initValueDecoder(nStates: Int, freq: IntArray, vbits: IntArray, vbase: IntArray, t: ValueTable) {
        val nClz = Integer.numberOfLeadingZeros(nStates)
        var sum = 0; var idx = 0
        for (i in freq.indices) {
            val f = freq[i]
            if (f == 0) continue
            sum += f
            if (sum > nStates) throw IOException("LZFSE: frecuencias inválidas")
            val k = Integer.numberOfLeadingZeros(f) - nClz
            val j0 = ((2 * nStates) shr k) - f
            for (j in 0 until f) {
                t.valueBits[idx] = vbits[i]; t.base[idx] = vbase[i]
                if (j < j0) { t.totalBits[idx] = k + vbits[i]; t.delta[idx] = ((f + j) shl k) - nStates }
                else { t.totalBits[idx] = k - 1 + vbits[i]; t.delta[idx] = (j - j0) shl (k - 1) }
                idx++
            }
        }
    }

    /**
     * Lector de bits hacia atrás (fse_in_stream de 64 bits). Como en la referencia,
     * puede leer bytes anteriores a la carga útil (cabecera); esos bits sobrantes nunca se usan.
     */
    private class BitIn(private val s: ByteArray, private val start: Int, end: Int, n: Int) {
        private var p = end
        private var accum: Long
        private var nbits: Int
        init {
            if (n != 0) {
                if (p < start + 8) throw IOException("LZFSE: flujo de bits corto")
                p -= 8; accum = le64(s, p); nbits = n + 64
            } else {
                if (p < start + 7) throw IOException("LZFSE: flujo de bits corto")
                p -= 7; accum = le64(s, p, 7); nbits = 56
            }
            if (nbits < 56 || nbits >= 64 || (accum ushr nbits) != 0L) throw IOException("LZFSE: flujo de bits inválido")
        }
        fun flush() {
            // Al final del flujo puede que no queden bytes: se recarga lo que haya.
            val bytes = minOf((63 - nbits) shr 3, p - start)
            if (bytes <= 0) return
            val n = bytes * 8
            p -= bytes
            val incoming = le64(s, p, bytes)
            accum = (accum shl n) or incoming
            nbits += n
        }
        fun pull(n: Int): Long {
            if (n == 0) return 0
            nbits -= n
            if (nbits < 0) throw IOException("LZFSE: flujo de bits agotado")
            val r = accum ushr nbits
            accum = if (nbits == 0) 0 else accum and ((1L shl nbits) - 1)
            return r
        }
    }

    /** LZVN: el formato para bloques pequeños. */
    fun lzvn(s: ByteArray, off: Int, len: Int, out: Out, nRaw: Int) {
        var p = off
        val end = off + len
        val target = out.len + nRaw
        var d = 0
        fun need(n: Int) { if (p + n > end) throw IOException("LZVN: datos cortados") }
        while (true) {
            need(1)
            val op = s[p].toInt() and 0xff
            var l = 0; var m = 0; var opLen: Int
            when {
                op == 0x06 -> { if (out.len != target) throw IOException("LZVN: tamaño no coincide"); return }
                op == 0x0e || op == 0x16 -> { p++; continue }
                op in 0x70..0x7f || op in 0xd0..0xdf || (op < 0x40 && (op and 7) == 6) -> throw IOException("LZVN: código inválido")
                op in 0xa0..0xbf -> { // med_d
                    need(3); opLen = 3
                    l = (op shr 3) and 3
                    val o = (s[p + 1].toInt() and 0xff) or ((s[p + 2].toInt() and 0xff) shl 8)
                    m = (((op and 7) shl 2) or (o and 3)) + 3
                    d = o ushr 2
                }
                op == 0xe0 -> { need(2); l = (s[p + 1].toInt() and 0xff) + 16; opLen = 2 }
                op in 0xe1..0xef -> { l = op and 0xf; opLen = 1 }
                op == 0xf0 -> { need(2); m = (s[p + 1].toInt() and 0xff) + 16; opLen = 2 }
                op in 0xf1..0xff -> { m = op and 0xf; opLen = 1 }
                (op and 7) == 7 -> { // lrg_d
                    need(3); opLen = 3
                    l = (op shr 6) and 3; m = ((op shr 3) and 7) + 3
                    d = (s[p + 1].toInt() and 0xff) or ((s[p + 2].toInt() and 0xff) shl 8)
                }
                (op and 7) == 6 -> { // pre_d
                    opLen = 1; l = (op shr 6) and 3; m = ((op shr 3) and 7) + 3
                }
                else -> { // sml_d
                    need(2); opLen = 2
                    l = (op shr 6) and 3; m = ((op shr 3) and 7) + 3
                    d = ((op and 7) shl 8) or (s[p + 1].toInt() and 0xff)
                }
            }
            p += opLen
            if (l > 0) { need(l); out.append(s, p, l); p += l }
            if (m > 0) {
                if (d <= 0 || d > out.len) throw IOException("LZVN: distancia inválida")
                out.copyMatch(d, m)
            }
            if (out.len > target) throw IOException("LZVN: salida demasiado larga")
        }
    }

    class Out(initial: Int) {
        var buf = ByteArray(initial); var len = 0
        private fun ensure(n: Int) { if (len + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, len + n)) }
        fun append(s: ByteArray, off: Int, n: Int) { ensure(n); System.arraycopy(s, off, buf, len, n); len += n }
        fun copyMatch(d: Int, m: Int) {
            ensure(m)
            var from = len - d
            if (d >= m) { System.arraycopy(buf, from, buf, len, m); len += m; return }
            for (i in 0 until m) buf[len++] = buf[from++]
        }
        fun toArray(): ByteArray = if (len == buf.size) buf else buf.copyOf(len)
    }

    private fun field(v: Long, off: Int, n: Int): Int = ((v ushr off) and ((1L shl n) - 1)).toInt()
    private fun le16(b: ByteArray, p: Int) = (b[p].toInt() and 0xff) or ((b[p + 1].toInt() and 0xff) shl 8)
    private fun le32(b: ByteArray, p: Int) = (b[p].toInt() and 0xff) or ((b[p + 1].toInt() and 0xff) shl 8) or ((b[p + 2].toInt() and 0xff) shl 16) or ((b[p + 3].toInt() and 0xff) shl 24)
    private fun le64(b: ByteArray, p: Int, n: Int = 8): Long {
        var v = 0L
        for (i in 0 until n) v = v or ((b[p + i].toLong() and 0xff) shl (8 * i))
        return v
    }
}
