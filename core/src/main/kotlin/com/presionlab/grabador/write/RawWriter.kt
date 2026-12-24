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
package com.presionlab.grabador.write

import com.presionlab.grabador.io.BlockDevice
import com.presionlab.grabador.io.BlockIo
import com.presionlab.grabador.io.CancelToken
import com.presionlab.grabador.io.Phase
import com.presionlab.grabador.io.ProgressListener
import com.presionlab.grabador.io.UserFacingException
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * Envuelve un disco y recuerda todo lo que se escribe (dónde y en qué orden),
 * con su SHA-256. Después [verify] lee lo mismo de la memoria y compara.
 * Es la misma idea que la verificación de balenaEtcher.
 */
class VerifyingDevice(private val dev: BlockDevice) : BlockDevice by dev {
    private val digest = MessageDigest.getInstance("SHA-256")
    private val extents = ArrayList<LongArray>() // [lba, count]
    var bytesWritten = 0L; private set

    override fun write(lba: Long, buf: ByteArray, off: Int, count: Int) {
        dev.write(lba, buf, off, count)
        digest.update(buf, off, count * dev.blockSize)
        bytesWritten += count.toLong() * dev.blockSize
        val last = extents.lastOrNull()
        if (last != null && last[0] + last[1] == lba) last[1] += count.toLong() else extents.add(longArrayOf(lba, count.toLong()))
    }

    /** Lee de vuelta todo lo escrito y compara. Lanza un error si algo no coincide. */
    fun verify(cancel: CancelToken, progress: ProgressListener, chunkBytes: Int = 1 shl 20) {
        val expected = digest.clone() as MessageDigest
        val wanted = expected.digest()
        val check = MessageDigest.getInstance("SHA-256")
        val bs = dev.blockSize
        val buf = ByteArray(maxOf(bs, chunkBytes / bs * bs))
        var done = 0L
        for (e in extents) {
            var lba = e[0]
            var left = e[1]
            while (left > 0) {
                cancel.check()
                val n = minOf(left, (buf.size / bs).toLong()).toInt()
                BlockIo.readBytes(dev, lba * bs, buf, 0, n * bs)
                check.update(buf, 0, n * bs)
                lba += n; left -= n
                done += n.toLong() * bs
                progress.onProgress(Phase.VERIFYING, done, bytesWritten, "")
            }
        }
        if (!MessageDigest.isEqual(wanted, check.digest())) {
            throw UserFacingException("La verificación falló: lo que quedó en la memoria no es igual a la imagen. Prueba otra memoria u otro cable OTG.")
        }
    }

    fun sha256Hex(): String = (digest.clone() as MessageDigest).digest().joinToString("") { "%02x".format(it) }
}

/** Escritura cruda bloque a bloque, como balenaEtcher y Win32 Disk Imager. */
object RawWriter {
    /**
     * Copia [input] ([total] bytes) al inicio de [dev]. El último bloque incompleto se
     * rellena con ceros. Antes borra el final de la memoria para que no quede una tabla
     * GPT de respaldo vieja que confunda a la PC.
     */
    fun write(
        input: InputStream,
        total: Long,
        dev: BlockDevice,
        cancel: CancelToken,
        progress: ProgressListener,
        verify: Boolean = true,
        chunkBytes: Int = 1 shl 20,
        onChunk: ((ByteArray, Int) -> Unit)? = null,
    ) {
        val bs = dev.blockSize
        if (total > dev.sizeBytes) {
            throw UserFacingException("La imagen (${human(total)}) no cabe en la memoria (${human(dev.sizeBytes)}).")
        }
        progress.onProgress(Phase.ERASING, 0, 1, "")
        wipeTail(dev, total)
        val v = VerifyingDevice(dev)
        val buf = ByteArray(maxOf(bs, chunkBytes / bs * bs))
        var pos = 0L
        while (pos < total) {
            cancel.check()
            val want = minOf(buf.size.toLong(), total - pos).toInt()
            var got = 0
            while (got < want) {
                val n = input.read(buf, got, want - got)
                if (n < 0) throw IOException("La imagen terminó antes de tiempo (${human(pos + got)} de ${human(total)})")
                got += n
            }
            onChunk?.invoke(buf, got)
            var len = got
            if (len % bs != 0) {
                val padded = (len + bs - 1) / bs * bs
                java.util.Arrays.fill(buf, len, padded, 0)
                len = padded
            }
            BlockIo.writeBytes(v, pos, buf, 0, len)
            pos += got
            progress.onProgress(Phase.WRITING, pos, total, "")
        }
        progress.onProgress(Phase.FINISHING, 0, 1, "")
        dev.flush()
        if (verify) v.verify(cancel, progress)
    }

    /** Borra el último MiB (GPT de respaldo vieja) si no lo cubre la imagen. */
    fun wipeTail(dev: BlockDevice, imageBytes: Long) {
        val bs = dev.blockSize.toLong()
        val tail = minOf(1L shl 20, dev.sizeBytes) / bs * bs
        val start = dev.sizeBytes - tail
        val imageEnd = (imageBytes + bs - 1) / bs * bs
        val from = maxOf(start, imageEnd)
        if (from < dev.sizeBytes) BlockIo.zero(dev, from, dev.sizeBytes - from)
    }

    fun human(b: Long): String {
        val u = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = b.toDouble(); var i = 0
        while (v >= 1000 && i < u.size - 1) { v /= 1000; i++ }
        return if (i == 0) "$b B" else String.format(java.util.Locale.US, "%.1f %s", v, u[i])
    }
}
