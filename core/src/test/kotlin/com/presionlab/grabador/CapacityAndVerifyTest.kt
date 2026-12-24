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
package com.presionlab.grabador

import com.presionlab.grabador.io.BlockDevice
import com.presionlab.grabador.io.CancelToken
import com.presionlab.grabador.io.ProgressListener
import com.presionlab.grabador.write.CapacityCheck
import com.presionlab.grabador.write.FakeCapacityException
import com.presionlab.grabador.write.RawWriter
import com.presionlab.grabador.write.VerifyException
import java.io.ByteArrayInputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Disco en memoria que dice tener [claimedBlocks] pero solo guarda [realBlocks]:
 * las direcciones "dan la vuelta", como en las memorias de capacidad falsa.
 */
class WrappingDisk(private val realBlocks: Int, private val claimedBlocks: Long) : BlockDevice {
    val data = ByteArray(realBlocks * 512)
    override val blockSize = 512
    override val blockCount = claimedBlocks
    var corruptAt = -1L
    override fun read(lba: Long, buf: ByteArray, off: Int, count: Int) {
        for (i in 0 until count) {
            val r = ((lba + i) % realBlocks).toInt()
            System.arraycopy(data, r * 512, buf, off + i * 512, 512)
            if (lba + i == corruptAt) buf[off + i * 512] = (buf[off + i * 512] + 1).toByte()
        }
    }
    override fun write(lba: Long, buf: ByteArray, off: Int, count: Int) {
        for (i in 0 until count) System.arraycopy(buf, off + i * 512, data, ((lba + i) % realBlocks).toInt() * 512, 512)
    }
    override fun close() {}
}

class CapacityAndVerifyTest {
    private val quiet = ProgressListener { _, _, _, _ -> }

    @Test
    fun honestStickPassesTheCapacityCheck() {
        val d = WrappingDisk(600_000, 600_000) // ~300 MB reales
        CapacityCheck.run(d, CancelToken(), quiet)
    }

    @Test
    fun fakeStickIsCaught() {
        // Dice ~1,2 GB pero guarda ~300 MB.
        val d = WrappingDisk(600_000, 2_400_000)
        val e = assertFailsWith<FakeCapacityException> { CapacityCheck.run(d, CancelToken(), quiet) }
        assertTrue(e.realBytesAtMost <= 600_000L * 512, "${e.realBytesAtMost}")
        assertTrue(e.message!!.contains("capacidad falsa"))
    }

    @Test
    fun verifySaysWhereTheFirstDifferenceIs() {
        val d = WrappingDisk(20_000, 20_000)
        val img = ByteArray(4 shl 20)
        Random(3).nextBytes(img)
        d.corruptAt = 5000 // byte 2 560 000
        val e = assertFailsWith<VerifyException> {
            RawWriter.write(ByteArrayInputStream(img), img.size.toLong(), d, CancelToken(), quiet)
        }
        assertEquals(1, e.badParts)
        assertTrue(e.firstBadByte <= 5000L * 512 && 5000L * 512 < e.lastBadByte)
        d.corruptAt = -1
        RawWriter.write(ByteArrayInputStream(img), img.size.toLong(), d, CancelToken(), quiet)
        assertContentEquals(img, d.data.copyOf(img.size))
    }
}
