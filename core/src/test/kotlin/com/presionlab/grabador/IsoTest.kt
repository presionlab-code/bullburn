package com.presionlab.grabador

import com.presionlab.grabador.io.ChannelImageSource
import com.presionlab.grabador.iso.IsoFileSystem
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

class IsoTest {
    private fun res(n: String) = File(javaClass.getResource("/iso/$n")!!.toURI())
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun check(isoName: String, type: String, label: String) {
        val expected = res("expected.txt").readText(Charsets.UTF_8).trim().lines().associate { l ->
            val (h, s, p) = l.split(" ", limit = 3); p to (h to s.toLong())
        }
        ChannelImageSource.open(res(isoName).path).use { src ->
            val fs = IsoFileSystem.open(src)
            assertEquals(type, fs.type)
            assertEquals(label, fs.volumeLabel)
            val got = HashMap<String, Pair<String, Long>>()
            fs.root.walk { path, e -> if (!e.isDir) got[path] = sha(fs.open(e).readBytes()) to e.size }
            assertEquals(expected, got, isoName)
            assertEquals(123457L, fs.root.find("SOURCES/Boot.wim")!!.size)
        }
    }

    @Test fun readsUdf() = check("test-udf.iso", "UDF", "CCCOMA_X64FRE")
    @Test fun readsJoliet() = check("test-joliet.iso", "ISO 9660", "JOLIET_ONLY")
}
