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
import java.util.zip.CRC32

/**
 * Envuelve un disco y recuerda cada escritura (dónde, cuántos bloques y su CRC32).
 * Después [verify] lee lo mismo de la memoria y compara pedazo por pedazo, así se
 * sabe dónde está la primera diferencia y cuántas hay. Es la misma idea que la
 * verificación de balenaEtcher.
 */
class VerifyingDevice(private val dev: BlockDevice) : BlockDevice by dev {
    private val digest = MessageDigest.getInstance("SHA-256")
    private var lbas = LongArray(1024)
    private var counts = IntArray(1024)
    private var crcs = IntArray(1024)
    private var n = 0
    var bytesWritten = 0L; private set

    override fun write(lba: Long, buf: ByteArray, off: Int, count: Int) {
        dev.write(lba, buf, off, count)
        digest.update(buf, off, count * dev.blockSize)
        bytesWritten += count.toLong() * dev.blockSize
        if (n == lbas.size) {
            lbas = lbas.copyOf(n * 2); counts = counts.copyOf(n * 2); crcs = crcs.copyOf(n * 2)
        }
        val c = CRC32(); c.update(buf, off, count * dev.blockSize)
        lbas[n] = lba; counts[n] = count; crcs[n] = c.value.toInt(); n++
    }

    /** Lee de vuelta todo lo escrito y compara. Lanza un error que dice dónde y cuánto no coincide. */
    fun verify(cancel: CancelToken, progress: ProgressListener) {
        val bs = dev.blockSize
        var buf = ByteArray(maxOf(bs, dev.maxTransferBytes / bs * bs))
        var done = 0L
        var bad = 0
        var badBytes = 0L
        var firstBad = -1L
        var lastBad = -1L
        for (i in 0 until n) {
            cancel.check()
            val len = counts[i] * bs
            if (buf.size < len) buf = ByteArray(len)
            BlockIo.readBytes(dev, lbas[i] * bs, buf, 0, len)
            val c = CRC32(); c.update(buf, 0, len)
            if (c.value.toInt() != crcs[i]) {
                bad++; badBytes += len
                if (firstBad < 0) firstBad = lbas[i] * bs
                lastBad = lbas[i] * bs + len
            }
            done += len.toLong()
            progress.onProgress(Phase.VERIFYING, done, bytesWritten, "")
        }
        if (bad > 0) throw VerifyException(firstBad, lastBad, bad, n, badBytes)
    }

    fun sha256Hex(): String = (digest.clone() as MessageDigest).digest().joinToString("") { "%02x".format(it) }
}

/** La comprobación encontró diferencias. Guarda dónde están para el registro. */
class VerifyException(val firstBadByte: Long, val lastBadByte: Long, val badParts: Int, val totalParts: Int, val badBytes: Long) :
    UserFacingException(
        "La comprobación falló: lo que quedó en la memoria no es igual a lo que se grabó. " +
            "No coinciden $badParts de $totalParts partes (${RawWriter.human(badBytes)}); la primera diferencia está a los ${RawWriter.human(firstBadByte)} del inicio. " +
            "Suele pasar con memorias dañadas o falsas. Prueba con otra memoria de una marca conocida.")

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
        return if (i == 0) "$b B" else String.format(java.util.Locale("es"), "%.1f %s", v, u[i]).replace(",0 ", " ")
    }
}
