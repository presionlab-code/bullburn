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

import com.presionlab.grabador.io.CancelToken
import com.presionlab.grabador.io.ProgressListener
import com.presionlab.grabador.scsi.BulkOnlyDevice
import com.presionlab.grabador.scsi.BulkTransport
import com.presionlab.grabador.scsi.StickGoneException
import com.presionlab.grabador.write.RawWriter
import java.io.ByteArrayInputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Memoria simulada que falla a propósito en ciertos envíos, para probar los reintentos. */
class FlakyTransport(private val inner: FakeUsbStick, private val failOutAt: Set<Int>, private val goneAfter: Int = Int.MAX_VALUE) : BulkTransport {
    var outs = 0
    var cbws = 0
    var resets = 0
    var reopened = 0
    override fun bulkOut(buf: ByteArray, off: Int, len: Int, timeoutMs: Int): Int {
        outs++
        if (outs >= goneAfter) return -1
        // Solo se falla al enviar un CBW (31 bytes), como en la prueba real.
        if (len == 31) { cbws++; if (cbws in failOutAt) return -1 }
        return inner.bulkOut(buf, off, len, timeoutMs)
    }
    override fun bulkIn(buf: ByteArray, off: Int, len: Int, timeoutMs: Int) = inner.bulkIn(buf, off, len, timeoutMs)
    override fun resetRecovery() { resets++ }
    override fun clearHalt(inEndpoint: Boolean) = true
    override fun isAttached() = outs < goneAfter
    override fun reopen(): Boolean { reopened++; return true }
}

/** Memoria que detiene la salida de datos de vez en cuando, como la Maxell de la prueba real. */
class StallingTransport(private val inner: FakeUsbStick, private val stallAtData: Set<Int>) : BulkTransport {
    var dataOuts = 0
    var dataAfterStall = 0
    private var stalled = false
    override fun bulkOut(buf: ByteArray, off: Int, len: Int, timeoutMs: Int): Int {
        if (len != 31) {
            dataOuts++
            if (stalled) dataAfterStall++ // mandar datos tras un STALL sin leer el CSW está mal
            if (dataOuts in stallAtData) { inner.stallOut(); stalled = true; return -1 }
        } else stalled = false
        return inner.bulkOut(buf, off, len, timeoutMs)
    }
    override fun bulkIn(buf: ByteArray, off: Int, len: Int, timeoutMs: Int): Int { stalled = false; return inner.bulkIn(buf, off, len, timeoutMs) }
    override fun clearHalt(inEndpoint: Boolean) = true
}

/** Memoria que se traba (sigue conectada pero no responde) hasta que la desconectan y conectan. */
class StuckTransport(private val inner: FakeUsbStick, private val stuckAtCbw: Int) : BulkTransport {
    var cbws = 0
    var stuck = false
    var replugs = 0
    override fun bulkOut(buf: ByteArray, off: Int, len: Int, timeoutMs: Int): Int {
        if (stuck) return -1
        if (len == 31) { cbws++; if (cbws == stuckAtCbw) { stuck = true; return -1 } }
        return inner.bulkOut(buf, off, len, timeoutMs)
    }
    override fun bulkIn(buf: ByteArray, off: Int, len: Int, timeoutMs: Int) = if (stuck) -1 else inner.bulkIn(buf, off, len, timeoutMs)
    override fun reattach(waitMs: Long, mustReplug: Boolean): Boolean { if (mustReplug) { stuck = false; replugs++ }; return mustReplug }
}

/** Memoria trabada que revive con el reinicio del puerto USB por software. */
class ResettableTransport(private val inner: FakeUsbStick, private val stuckAtCbw: Int) : BulkTransport {
    var cbws = 0
    var stuck = false
    var resets = 0
    override fun bulkOut(buf: ByteArray, off: Int, len: Int, timeoutMs: Int): Int {
        if (stuck) return -1
        if (len == 31) { cbws++; if (cbws == stuckAtCbw) { stuck = true; return -1 } }
        return inner.bulkOut(buf, off, len, timeoutMs)
    }
    override fun bulkIn(buf: ByteArray, off: Int, len: Int, timeoutMs: Int) = if (stuck) -1 else inner.bulkIn(buf, off, len, timeoutMs)
    override fun usbReset(): String? { stuck = false; resets++; return "prueba" }
    override fun reattach(waitMs: Long, mustReplug: Boolean) = false
}

/** Memoria que se traba, pierde su caché y revive con el reinicio Bulk-Only (como la Maxell con la 0.8). */
class LossyTransport(private val inner: FakeUsbStick, private val stuckAtCbw: Int) : BulkTransport {
    var cbws = 0
    var stuck = false
    override fun bulkOut(buf: ByteArray, off: Int, len: Int, timeoutMs: Int): Int {
        if (stuck) return -1
        if (len == 31) { cbws++; if (cbws == stuckAtCbw) { inner.dropCache(); stuck = true; return -1 } }
        return inner.bulkOut(buf, off, len, timeoutMs)
    }
    override fun bulkIn(buf: ByteArray, off: Int, len: Int, timeoutMs: Int) = if (stuck) -1 else inner.bulkIn(buf, off, len, timeoutMs)
    override fun resetRecovery() { stuck = false }
}

/** Memoria que se "cae" del bus una vez y vuelve (como la que se reinició en la prueba real). */
class DropOutTransport(private val inner: FakeUsbStick, private val dropAtCbw: Int) : BulkTransport {
    var cbws = 0
    var present = true
    var reattached = 0
    override fun bulkOut(buf: ByteArray, off: Int, len: Int, timeoutMs: Int): Int {
        if (!present) return -1
        if (len == 31) { cbws++; if (cbws == dropAtCbw) { present = false; return -1 } }
        return inner.bulkOut(buf, off, len, timeoutMs)
    }
    override fun bulkIn(buf: ByteArray, off: Int, len: Int, timeoutMs: Int) = if (present) inner.bulkIn(buf, off, len, timeoutMs) else -1
    override fun isAttached() = present
    override fun reattach(waitMs: Long, mustReplug: Boolean): Boolean { present = true; reattached++; return true }
}

class UsbRecoveryTest {
    private val quiet = ProgressListener { _, _, _, _ -> }

    @Test
    fun recoversWhenCommandsFailForAWhile() {
        val disk = ByteArray(8 shl 20)
        // Fallan varios CBW seguidos a mitad de la grabación (incluye fallar la limpieza del halt).
        val t = FlakyTransport(FakeUsbStick(disk), setOf(40, 41, 42, 43, 44, 90))
        val dev = BulkOnlyDevice(t)
        dev.init()
        val img = ByteArray(3 shl 20)
        Random(7).nextBytes(img)
        RawWriter.write(ByteArrayInputStream(img), img.size.toLong(), dev, CancelToken(), quiet)
        assertContentEquals(img, disk.copyOf(img.size))
        assertTrue(dev.retries > 0, "debió reintentar")
        assertTrue(dev.diagnostics().contains("falló"), dev.diagnostics())
    }

    @Test
    fun saysClearlyWhenTheStickIsGone() {
        val disk = ByteArray(8 shl 20)
        val t = FlakyTransport(FakeUsbStick(disk), emptySet(), goneAfter = 60)
        val dev = BulkOnlyDevice(t)
        dev.init()
        val img = ByteArray(3 shl 20)
        val e = assertFailsWith<StickGoneException> {
            RawWriter.write(ByteArrayInputStream(img), img.size.toLong(), dev, CancelToken(), quiet)
        }
        assertTrue(e.message!!.contains("se apagó"))
    }

    @Test
    fun continuesWhenTheStickComesBack() {
        val disk = ByteArray(8 shl 20)
        val t = DropOutTransport(FakeUsbStick(disk, notReadyTimes = 0), dropAtCbw = 30)
        val dev = BulkOnlyDevice(t)
        dev.init()
        val img = ByteArray(3 shl 20)
        Random(9).nextBytes(img)
        RawWriter.write(ByteArrayInputStream(img), img.size.toLong(), dev, CancelToken(), quiet)
        assertContentEquals(img, disk.copyOf(img.size))
        assertTrue(t.reattached == 1)
        assertTrue(dev.limitBytes < 64 * 1024, "debió bajar el tamaño de cada envío")
    }

    @Test
    fun dataStallReadsTheStatusInsteadOfResending() {
        val disk = ByteArray(8 shl 20)
        val t = StallingTransport(FakeUsbStick(disk, notReadyTimes = 0), setOf(5, 40, 41, 77))
        val dev = BulkOnlyDevice(t)
        dev.init()
        val img = ByteArray(3 shl 20)
        Random(11).nextBytes(img)
        RawWriter.write(ByteArrayInputStream(img), img.size.toLong(), dev, CancelToken(), quiet)
        assertContentEquals(img, disk.copyOf(img.size))
        assertEquals(0, t.dataAfterStall, "tras un STALL no se deben mandar más datos")
        assertTrue(dev.diagnostics().contains("leer el estado"), dev.diagnostics())
    }

    @Test
    fun asksToReplugWhenTheStickIsStuck() {
        val disk = ByteArray(8 shl 20)
        val t = StuckTransport(FakeUsbStick(disk, notReadyTimes = 0), stuckAtCbw = 25)
        val dev = BulkOnlyDevice(t)
        val shown = ArrayList<String>()
        dev.onStatus = { shown.add(it) }
        dev.init()
        val img = ByteArray(3 shl 20)
        Random(13).nextBytes(img)
        RawWriter.write(ByteArrayInputStream(img), img.size.toLong(), dev, CancelToken(), quiet)
        assertContentEquals(img, disk.copyOf(img.size))
        assertEquals(1, t.replugs)
        assertTrue(shown.any { it.contains("desconéctala y vuelve a conectarla") }, shown.toString())
    }

    @Test
    fun softwareUsbResetRevivesAStuckStickWithoutReplugging() {
        val disk = ByteArray(8 shl 20)
        val t = ResettableTransport(FakeUsbStick(disk, notReadyTimes = 0), stuckAtCbw = 25)
        val dev = BulkOnlyDevice(t)
        dev.init()
        val img = ByteArray(3 shl 20)
        Random(17).nextBytes(img)
        RawWriter.write(ByteArrayInputStream(img), img.size.toLong(), dev, CancelToken(), quiet)
        assertContentEquals(img, disk.copyOf(img.size))
        assertEquals(1, t.resets)
        assertTrue(dev.diagnostics().contains("Recuperaciones: reinicio del puerto USB"), dev.diagnostics())
    }

    @Test
    fun rewritesWhatTheStickLostFromItsCacheWhenItReset() {
        val disk = ByteArray(8 shl 20)
        val t = LossyTransport(FakeUsbStick(disk, notReadyTimes = 0), stuckAtCbw = 30)
        val dev = BulkOnlyDevice(t)
        dev.init()
        val img = ByteArray(3 shl 20)
        Random(19).nextBytes(img)
        // Con comprobación: sin volver a escribir lo perdido, esto fallaría.
        RawWriter.write(ByteArrayInputStream(img), img.size.toLong(), dev, CancelToken(), quiet, verify = true)
        assertContentEquals(img, disk.copyOf(img.size))
        assertTrue(dev.replays >= 1, dev.diagnostics())
    }

    @Test
    fun pausesToFlushTheCacheDuringLongWrites() {
        val disk = ByteArray(160 shl 20)
        val dev = BulkOnlyDevice(FakeUsbStick(disk, notReadyTimes = 0))
        dev.init()
        assertEquals(64 * 1024, dev.limitBytes)
        val img = ByteArray(150 shl 20)
        Random(23).nextBytes(img)
        RawWriter.write(ByteArrayInputStream(img), img.size.toLong(), dev, CancelToken(), quiet, verify = false)
        assertEquals(2, dev.syncs, dev.diagnostics())
        assertContentEquals(img, disk.copyOf(img.size))
    }
}
