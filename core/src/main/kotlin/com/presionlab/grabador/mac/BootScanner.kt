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

/**
 * Busca, mientras se graba, el nombre "boot.efi" tal como lo guardan HFS+ (UTF-16BE)
 * y APFS (UTF-8). Un instalador de macOS que arranca lo tiene en
 * System/Library/CoreServices. Si no aparece, lo más probable es que el DMG
 * solo traiga un .pkg y no arranque.
 */
class BootScanner {
    private val patterns: List<ByteArray> = listOf(
        "boot.efi".toByteArray(Charsets.UTF_16BE),
        "boot.efi\u0000".toByteArray(Charsets.UTF_8),
    )
    private val keep = patterns.maxOf { it.size } - 1
    private var tail = ByteArray(0)
    var foundBootEfi = false; private set
    var foundPkgName = false; private set
    private val pkg = listOf(".pkg".toByteArray(Charsets.UTF_16BE), "InstallAssistant.pkg".toByteArray(Charsets.UTF_8))

    fun feed(buf: ByteArray, len: Int) {
        if (foundBootEfi) return
        val joined = ByteArray(tail.size + len)
        System.arraycopy(tail, 0, joined, 0, tail.size)
        System.arraycopy(buf, 0, joined, tail.size, len)
        for (p in patterns) if (indexOf(joined, p) >= 0) { foundBootEfi = true; return }
        if (!foundPkgName) for (p in pkg) if (indexOf(joined, p) >= 0) foundPkgName = true
        val k = minOf(keep, joined.size)
        tail = joined.copyOfRange(joined.size - k, joined.size)
    }

    private fun indexOf(h: ByteArray, n: ByteArray): Int {
        val first = n[0]
        var i = 0
        val last = h.size - n.size
        while (i <= last) {
            if (h[i] == first) {
                var j = 1
                while (j < n.size && h[i + j] == n[j]) j++
                if (j == n.size) return i
            }
            i++
        }
        return -1
    }
}
