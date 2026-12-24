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
import java.nio.ByteBuffer
import java.util.Random

/** La memoria dice tener más espacio del que de verdad guarda. */
class FakeCapacityException(val claimedBytes: Long, val realBytesAtMost: Long) : UserFacingException(
    "Esta memoria dice tener ${RawWriter.human(claimedBytes)}, pero en realidad guarda como mucho ${RawWriter.human(realBytesAtMost)}. " +
        "Es una memoria de capacidad falsa: lo que se graba más allá de ese límite se pierde o pisa lo anterior. " +
        "Usa otra memoria de una marca conocida.")

/**
 * Revisa que la memoria guarde de verdad lo que dice su tamaño, como hacen f3probe
 * y ValiDrive: escribe marcas únicas repartidas por toda la memoria, escribe algo
 * más para vaciar su caché y las vuelve a leer. Las memorias falsas "dan la vuelta"
 * y pisan las primeras marcas o devuelven otra cosa. Borra lo que haya en esos lugares,
 * así que solo se usa después de que la persona aceptó borrar la memoria.
 */
object CapacityCheck {
    private const val PROBES = 64
    private const val PROBE_BYTES = 4096
    private val MAGIC = "BULLBURN-PRUEBA!".toByteArray(Charsets.US_ASCII)

    fun run(dev: BlockDevice, cancel: CancelToken, progress: ProgressListener) {
        val bs = dev.blockSize
        val size = dev.sizeBytes
        if (size < 256L shl 20) return // memorias muy pequeñas: no vale la pena
        val unit = maxOf(PROBE_BYTES, bs).toLong()
        val positions = LongArray(PROBES)
        for (i in 0 until PROBES) {
            var pos = size / PROBES * (i + 1)
            pos = minOf(pos, size - unit)
            positions[i] = pos / unit * unit
        }
        val nonce = Random().nextLong()
        val buf = ByteArray(unit.toInt())
        progress.onProgress(Phase.PREPARING, 0, 1, "Revisando la capacidad real")
        for ((i, pos) in positions.withIndex()) {
            cancel.check()
            fill(buf, pos, nonce)
            BlockIo.writeBytes(dev, pos, buf, 0, buf.size)
            progress.onProgress(Phase.PREPARING, i.toLong(), PROBES * 2L, "Revisando la capacidad real")
        }
        // Vaciar la caché de la memoria: 32 MiB al principio, que la grabación va a pisar igual.
        val flush = minOf(32L shl 20, positions[0] - (1L shl 20)) / bs * bs
        if (flush > 0) {
            val junk = ByteArray(1 shl 20)
            Random(nonce).nextBytes(junk)
            var done = 0L
            while (done < flush) {
                cancel.check()
                val n = minOf(junk.size.toLong(), flush - done).toInt()
                BlockIo.writeBytes(dev, (1L shl 20) + done, junk, 0, n)
                done += n
            }
        }
        dev.flush()
        val got = ByteArray(buf.size)
        var lastGood = -1L
        for ((i, pos) in positions.withIndex()) {
            cancel.check()
            fill(buf, pos, nonce)
            BlockIo.readBytes(dev, pos, got, 0, got.size)
            if (!buf.contentEquals(got)) {
                throw FakeCapacityException(size, if (lastGood >= 0) lastGood + unit else positions[0])
            }
            lastGood = pos
            progress.onProgress(Phase.PREPARING, PROBES + i.toLong(), PROBES * 2L, "Revisando la capacidad real")
        }
    }

    private fun fill(buf: ByteArray, pos: Long, nonce: Long) {
        val bb = ByteBuffer.wrap(buf)
        var i = 0
        while (i + 32 <= buf.size) {
            bb.position(i)
            bb.put(MAGIC); bb.putLong(pos); bb.putLong(nonce xor i.toLong())
            i += 32
        }
    }
}
