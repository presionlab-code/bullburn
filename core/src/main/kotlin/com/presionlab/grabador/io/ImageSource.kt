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
import java.io.EOFException
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** Una imagen (ISO, IMG o DMG) que se puede leer en cualquier posición. */
interface ImageSource : Closeable {
    val size: Long
    val name: String

    /** Lee hasta [len] bytes en la posición [pos]. Devuelve los bytes leídos o -1 al final. */
    @Throws(IOException::class)
    fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int

    fun readFully(pos: Long, buf: ByteArray, off: Int = 0, len: Int = buf.size) {
        var done = 0
        while (done < len) {
            val n = read(pos + done, buf, off + done, len - done)
            if (n <= 0) throw EOFException("la imagen terminó antes de lo esperado (pos ${pos + done})")
            done += n
        }
    }
}

/** Imagen leída de un FileChannel (en Android sale de un ParcelFileDescriptor). */
class ChannelImageSource(
    private val channel: FileChannel,
    override val name: String,
    private val onClose: () -> Unit = {},
) : ImageSource {
    override val size: Long = channel.size()

    override fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (pos >= size) return -1
        val bb = ByteBuffer.wrap(buf, off, len)
        var total = 0
        while (bb.hasRemaining()) {
            val n = channel.read(bb, pos + total)
            if (n <= 0) break
            total += n
        }
        return if (total == 0) -1 else total
    }

    override fun close() {
        try { channel.close() } finally { onClose() }
    }

    companion object {
        fun open(path: String): ChannelImageSource {
            val raf = RandomAccessFile(path, "r")
            return ChannelImageSource(raf.channel, path.substringAfterLast('/')) { raf.close() }
        }
    }
}

/** Ventana de solo lectura sobre una parte de otra imagen. */
class SliceSource(private val base: ImageSource, private val start: Long, override val size: Long, override val name: String) : ImageSource {
    override fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (pos >= size) return -1
        val n = minOf(len.toLong(), size - pos).toInt()
        return base.read(start + pos, buf, off, n)
    }
    override fun close() {}
}
