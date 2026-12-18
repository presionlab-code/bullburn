package com.presionlab.grabador

import com.presionlab.grabador.io.CancelToken
import com.presionlab.grabador.io.ProgressListener
import com.presionlab.grabador.scsi.BulkOnlyDevice
import com.presionlab.grabador.write.RawWriter
import java.io.ByteArrayInputStream
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class UsbAndRawTest {
    private val quiet = ProgressListener { _, _, _, _ -> }

    @Test
    fun bulkOnlyInitAndRawWriteVerify() {
        val disk = ByteArray(8 shl 20)
        java.util.Arrays.fill(disk, 0x5a)
        val stick = FakeUsbStick(disk)
        val dev = BulkOnlyDevice(stick)
        dev.init()
        assertEquals(512, dev.blockSize)
        assertEquals((8L shl 20) / 512, dev.blockCount)
        assertEquals("SimUSB Memoria Prueba", dev.inquiry.label)

        val img = ByteArray(3 * 1024 * 1024 + 300) // tamaño que no es múltiplo de 512
        Random(1).nextBytes(img)
        RawWriter.write(ByteArrayInputStream(img), img.size.toLong(), dev, CancelToken(), quiet)
        assertContentEquals(img, disk.copyOf(img.size))
        // relleno con ceros hasta el bloque
        for (i in img.size until (img.size + 511) / 512 * 512) assertEquals(0, disk[i].toInt())
        // final de la memoria borrado (GPT vieja)
        for (i in disk.size - (1 shl 20) until disk.size) assertEquals(0, disk[i].toInt())
        // entre medio no se toca
        assertEquals(0x5a, disk[5 shl 20].toInt())
    }
}
