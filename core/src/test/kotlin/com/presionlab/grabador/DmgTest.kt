package com.presionlab.grabador

import com.presionlab.grabador.io.ChannelImageSource
import com.presionlab.grabador.io.UserFacingException
import com.presionlab.grabador.mac.BootScanner
import com.presionlab.grabador.mac.DmgImage
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DmgTest {
    private fun res(n: String) = File(javaClass.getResource("/dmg/$n")!!.toURI())

    private fun expected(): ByteArray {
        val a = res("small.img").readBytes()
        return a.copyOf((a.size + 511) / 512 * 512)
    }

    @Test
    fun decodesMixedAndZlibDmg() {
        // mixed: pedazos zlib, bzip2, LZFSE, crudos y de ceros; zlib comprobado también con dmg2img
        for (n in listOf("mixed.dmg", "zlib.dmg")) {
            ChannelImageSource.open(res(n).path).use { src ->
                val dmg = DmgImage.open(src)
                assertEquals(DmgImage.Kind.UDIF, dmg.kind)
                val exp = expected()
                assertEquals(exp.size.toLong(), dmg.outputSize, n)
                val got = dmg.open().readBytes()
                assertContentEquals(exp, got, n)
                val scan = BootScanner()
                scan.feed(got, got.size)
                assertTrue(scan.foundBootEfi, n)
            }
        }
    }

    @Test
    fun rawImageWithoutKolyIsRaw() {
        ChannelImageSource.open(res("small.img").path).use { src ->
            val dmg = DmgImage.open(src)
            assertEquals(DmgImage.Kind.RAW, dmg.kind)
            assertEquals(src.size, dmg.outputSize)
        }
    }

    @Test
    fun encryptedIsRejectedClearly() {
        val f = File.createTempFile("enc", ".dmg")
        f.writeBytes("encrcdsa".toByteArray() + ByteArray(4096))
        ChannelImageSource.open(f.path).use { src ->
            val e = assertFailsWith<UserFacingException> { DmgImage.open(src) }
            assertTrue(e.message!!.contains("contraseña"))
        }
        f.delete()
    }

    @Test
    fun scannerAcrossChunkBoundary() {
        val name = byteArrayOf(0, 8) + "boot.efi".toByteArray(Charsets.UTF_16BE)
        val buf = ByteArray(100) + name + ByteArray(100)
        val s = BootScanner()
        s.feed(buf.copyOfRange(0, 105), 105)
        s.feed(buf.copyOfRange(105, buf.size), buf.size - 105)
        assertTrue(s.foundBootEfi)
        val s2 = BootScanner()
        s2.feed(ByteArray(1000), 1000)
        assertTrue(!s2.foundBootEfi)
    }
}
