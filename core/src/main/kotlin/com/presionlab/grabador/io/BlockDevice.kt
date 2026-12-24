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
package com.presionlab.grabador.io

import java.io.Closeable
import java.io.IOException
import java.io.RandomAccessFile

/** Un disco que se lee y escribe por bloques (sectores). */
interface BlockDevice : Closeable {
    /** Tamaño de un bloque en bytes (normalmente 512). */
    val blockSize: Int
    /** Cantidad de bloques del disco. */
    val blockCount: Long
    /** Bytes máximos por operación que el dispositivo acepta bien. */
    val maxTransferBytes: Int get() = 120 * 1024

    val sizeBytes: Long get() = blockSize.toLong() * blockCount

    /** Lee [count] bloques desde [lba] hacia [buf] empezando en [off]. */
    @Throws(IOException::class)
    fun read(lba: Long, buf: ByteArray, off: Int, count: Int)

    /** Escribe [count] bloques en [lba] desde [buf] empezando en [off]. */
    @Throws(IOException::class)
    fun write(lba: Long, buf: ByteArray, off: Int, count: Int)

    /** Pide al dispositivo que vacíe su caché. */
    @Throws(IOException::class)
    fun flush() {}
}

/** Lecturas y escrituras de cualquier tamaño, partidas según el límite del dispositivo. */
object BlockIo {
    fun readBytes(dev: BlockDevice, offset: Long, buf: ByteArray, off: Int, len: Int) {
        val bs = dev.blockSize
        require(offset % bs == 0L && len % bs == 0) { "lectura desalineada" }
        val step = (dev.maxTransferBytes / bs).coerceAtLeast(1) * bs
        var done = 0
        while (done < len) {
            val n = minOf(step, len - done)
            dev.read((offset + done) / bs, buf, off + done, n / bs)
            done += n
        }
    }

    fun writeBytes(dev: BlockDevice, offset: Long, buf: ByteArray, off: Int, len: Int) {
        val bs = dev.blockSize
        require(offset % bs == 0L && len % bs == 0) { "escritura desalineada" }
        val step = (dev.maxTransferBytes / bs).coerceAtLeast(1) * bs
        var done = 0
        while (done < len) {
            val n = minOf(step, len - done)
            dev.write((offset + done) / bs, buf, off + done, n / bs)
            done += n
        }
    }

    /** Llena con ceros un rango de bytes alineado. */
    fun zero(dev: BlockDevice, offset: Long, length: Long, chunk: Int = 1 shl 20) {
        val bs = dev.blockSize
        require(offset % bs == 0L && length % bs == 0L)
        val z = ByteArray(minOf(chunk.toLong(), maxOf(length, bs.toLong())).toInt() / bs * bs)
        var done = 0L
        while (done < length) {
            val n = minOf(z.size.toLong(), length - done).toInt()
            writeBytes(dev, offset + done, z, 0, n)
            done += n
        }
    }
}

/** Disco respaldado por un archivo. Sirve para pruebas y para grabar a archivo .img. */
class FileBlockDevice(
    private val raf: RandomAccessFile,
    override val blockSize: Int = 512,
    override val blockCount: Long = raf.length() / blockSize,
) : BlockDevice {
    override fun read(lba: Long, buf: ByteArray, off: Int, count: Int) {
        check(lba >= 0 && lba + count <= blockCount) { "lectura fuera del disco: $lba+$count" }
        raf.seek(lba * blockSize)
        raf.readFully(buf, off, count * blockSize)
    }

    override fun write(lba: Long, buf: ByteArray, off: Int, count: Int) {
        check(lba >= 0 && lba + count <= blockCount) { "escritura fuera del disco: $lba+$count" }
        raf.seek(lba * blockSize)
        raf.write(buf, off, count * blockSize)
    }

    override fun close() = raf.close()
}
