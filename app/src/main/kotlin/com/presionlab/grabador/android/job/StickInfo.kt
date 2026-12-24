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

import com.presionlab.grabador.io.BlockDevice
import com.presionlab.grabador.io.BlockIo

/** Datos de una memoria que se muestran antes de borrarla. */
class StickInfo(val deviceName: String, val label: String, val bytes: Long, val volumeName: String?)

/** Lee el nombre del volumen que tiene la memoria ahora (FAT, ISO), si se puede. */
object VolumeName {
    fun read(dev: BlockDevice): String? = try { find(dev) } catch (e: Exception) { null }

    private fun find(dev: BlockDevice): String? {
        val bs = dev.blockSize
        if (bs != 512) return null
        val s0 = ByteArray(512)
        BlockIo.readBytes(dev, 0, s0, 0, 512)
        fat(s0)?.let { return it }
        // ISO grabada antes (por ejemplo una de Linux): nombre en el descriptor primario.
        if (dev.sizeBytes > 0x8800) {
            val pvd = ByteArray(2048)
            BlockIo.readBytes(dev, 0x8000, pvd, 0, 2048)
            if (String(pvd, 1, 5, Charsets.US_ASCII) == "CD001") clean(String(pvd, 40, 32, Charsets.US_ASCII))?.let { return it }
        }
        if (s0[510] != 0x55.toByte() || s0[511] != 0xAA.toByte()) return null
        for (i in 0 until 4) {
            val e = 446 + i * 16
            val type = s0[e + 4].toInt() and 0xff
            if (type == 0) continue
            val start = le32(s0, e + 8)
            if (start <= 0 || start >= dev.blockCount) continue
            val boot = ByteArray(512)
            BlockIo.readBytes(dev, start * 512, boot, 0, 512)
            fat(boot)?.let { return it }
            if (String(boot, 3, 4, Charsets.US_ASCII) == "NTFS") return "Disco NTFS"
            if (String(boot, 3, 5, Charsets.US_ASCII) == "EXFAT") return "Disco exFAT"
        }
        return null
    }

    private fun fat(b: ByteArray): String? {
        if (b[510] != 0x55.toByte() || b[511] != 0xAA.toByte()) return null
        if (String(b, 82, 5, Charsets.US_ASCII) == "FAT32") return clean(String(b, 71, 11, Charsets.ISO_8859_1)) ?: "Sin nombre"
        if (String(b, 54, 3, Charsets.US_ASCII) == "FAT") return clean(String(b, 43, 11, Charsets.ISO_8859_1)) ?: "Sin nombre"
        return null
    }

    private fun clean(s: String): String? {
        val t = s.trim { it <= ' ' }
        return if (t.isEmpty() || t == "NO NAME") null else t
    }

    private fun le32(b: ByteArray, p: Int): Long =
        ((b[p].toLong() and 0xff) or ((b[p + 1].toLong() and 0xff) shl 8) or ((b[p + 2].toLong() and 0xff) shl 16) or ((b[p + 3].toLong() and 0xff) shl 24))
}
