package com.presionlab.grabador

import com.presionlab.grabador.mac.Lzfse
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Vectores hechos con la herramienta lzfse de referencia (paquete lzfse de Ubuntu). */
class LzfseTest {
    @Test
    fun decodesReferenceStreams() {
        val expected = javaClass.getResource("/lzfse/expected.txt")!!.readText().trim().lines().map { it.split(" ") }
        for ((name, sha, size) in expected) {
            val src = javaClass.getResource("/lzfse/$name.lzfse")!!.readBytes()
            val out = Lzfse.decode(src, 0, src.size, size.toInt())
            assertEquals(size.toInt(), out.size, name)
            val h = MessageDigest.getInstance("SHA-256").digest(out).joinToString("") { "%02x".format(it) }
            assertEquals(sha, h, name)
        }
    }
}
