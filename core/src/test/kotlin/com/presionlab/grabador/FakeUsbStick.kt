package com.presionlab.grabador

import com.presionlab.grabador.scsi.BulkOnlyDevice
import com.presionlab.grabador.scsi.BulkTransport
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Memoria USB simulada que habla Bulk-Only + SCSI, para probar el driver sin hardware.
 * Imita el límite de 16 KiB por transferencia de Android viejo.
 */
class FakeUsbStick(val disk: ByteArray, val blockSize: Int = 512, val notReadyTimes: Int = 2) : BulkTransport {
    private var pendingCsw: ByteArray? = null
    private var expectOut: Int = 0          // bytes de datos que esperamos recibir (WRITE)
    private var outLba = 0L
    private var outBuf: ByteArray? = null
    private var outPos = 0
    private var tag = 0
    private var inData: ByteArray? = null
    private var inPos = 0
    private var notReady = notReadyTimes
    private var sense = intArrayOf(0, 0, 0)
    var writes = 0

    override fun bulkOut(buf: ByteArray, off: Int, len: Int, timeoutMs: Int): Int {
        val n = minOf(len, 16384)
        if (expectOut > 0) {
            System.arraycopy(buf, off, outBuf!!, outPos, n)
            outPos += n; expectOut -= n
            if (expectOut == 0) {
                val at = (outLba * blockSize).toInt()
                undo.addLast(at to disk.copyOfRange(at, at + outBuf!!.size))
                while (undo.size > 3) undo.removeFirst()
                System.arraycopy(outBuf!!, 0, disk, at, outBuf!!.size)
                writes++
                pendingCsw = csw(0)
            }
            return n
        }
        require(len == 31) { "se esperaba CBW" }
        val bb = ByteBuffer.wrap(buf, off, 31).order(ByteOrder.LITTLE_ENDIAN)
        require(bb.getInt(off) == BulkOnlyDevice.CBW_SIGNATURE)
        tag = bb.getInt(off + 4)
        val dlen = bb.getInt(off + 8)
        val cb = buf.copyOfRange(off + 15, off + 15 + buf[off + 14])
        handle(cb, dlen)
        return 31
    }

    private fun handle(cb: ByteArray, dlen: Int) {
        val op = cb[0].toInt() and 0xff
        fun be32(a: Int) = ((cb[a].toLong() and 0xff) shl 24) or ((cb[a + 1].toLong() and 0xff) shl 16) or ((cb[a + 2].toLong() and 0xff) shl 8) or (cb[a + 3].toLong() and 0xff)
        when (op) {
            0x12 -> { val d = ByteArray(36); d[1] = 0x80.toByte(); "SimUSB  ".toByteArray().copyInto(d, 8); "Memoria Prueba  ".toByteArray().copyInto(d, 16); "1.00".toByteArray().copyInto(d, 32); data(d.copyOf(dlen)) }
            0x00 -> if (notReady > 0) { notReady--; sense = intArrayOf(6, 0x28, 0); pendingCsw = csw(1) } else pendingCsw = csw(0)
            0x03 -> { val d = ByteArray(18); d[0] = 0x70; d[2] = sense[0].toByte(); d[12] = sense[1].toByte(); d[13] = sense[2].toByte(); sense = intArrayOf(0, 0, 0); data(d) }
            0x25 -> { val d = ByteBuffer.allocate(8); d.putInt((disk.size / blockSize - 1)); d.putInt(blockSize); data(d.array()) }
            0x28 -> { val lba = be32(2); val cnt = ((cb[7].toInt() and 0xff) shl 8) or (cb[8].toInt() and 0xff); data(disk.copyOfRange((lba * blockSize).toInt(), ((lba + cnt) * blockSize).toInt())) }
            0x2a -> { val lba = be32(2); val cnt = ((cb[7].toInt() and 0xff) shl 8) or (cb[8].toInt() and 0xff); require(cnt * blockSize == dlen); outLba = lba; outBuf = ByteArray(dlen); outPos = 0; expectOut = dlen }
            0x35 -> pendingCsw = csw(0)
            else -> { sense = intArrayOf(5, 0x20, 0); pendingCsw = csw(1) }
        }
    }

    /** Últimas escrituras que la memoria "confirmó" pero que aún tiene en su caché. */
    private val undo = ArrayDeque<Pair<Int, ByteArray>>()

    /** Se reinicia y pierde lo que tenía en la caché (las últimas escrituras confirmadas). */
    fun dropCache() {
        while (undo.isNotEmpty()) { val (at, old) = undo.removeLast(); System.arraycopy(old, 0, disk, at, old.size) }
        expectOut = 0; outBuf = null; inData = null; pendingCsw = null
    }

    /** La memoria detiene la salida a mitad de los datos (STALL): el comando falla con "no lista". */
    fun stallOut() {
        expectOut = 0; outBuf = null
        sense = intArrayOf(2, 4, 1)
        pendingCsw = csw(1)
    }

    private fun data(d: ByteArray) { inData = d; inPos = 0; pendingCsw = csw(0) }

    private fun csw(status: Int): ByteArray {
        val b = ByteBuffer.allocate(13).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(BulkOnlyDevice.CSW_SIGNATURE); b.putInt(tag); b.putInt(0); b.put(status.toByte())
        return b.array()
    }

    override fun bulkIn(buf: ByteArray, off: Int, len: Int, timeoutMs: Int): Int {
        val d = inData
        if (d != null) {
            val n = minOf(len, d.size - inPos, 16384)
            System.arraycopy(d, inPos, buf, off, n); inPos += n
            if (inPos >= d.size) inData = null
            return n
        }
        val c = pendingCsw ?: return -1
        require(len >= 13)
        System.arraycopy(c, 0, buf, off, 13); pendingCsw = null
        return 13
    }
}
