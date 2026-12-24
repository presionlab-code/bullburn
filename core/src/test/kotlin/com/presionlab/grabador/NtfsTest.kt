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
import com.presionlab.grabador.io.FileBlockDevice
import com.presionlab.grabador.windows.FatNode
import com.presionlab.grabador.windows.NtfsBuilder
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NtfsTest {
    private fun run(vararg cmd: String): Pair<Int, String> {
        val p = ProcessBuilder(cmd.toList()).also { it.environment()["LC_ALL"] = "C.UTF-8" }.redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        return p.waitFor() to out
    }

    private fun bytesFile(name: String, data: ByteArray) = FatNode.File(name, data.size.toLong()) { out -> out(data, 0, data.size) }

    /** Árbol con lo difícil: carpeta con muchas entradas (índice de varios niveles), archivo vacío, nombres raros. */
    private fun sampleTree(rnd: Random): Pair<FatNode.Dir, Map<String, ByteArray>> {
        val files = LinkedHashMap<String, ByteArray>()
        val root = FatNode.Dir("")
        fun add(dir: FatNode.Dir, prefix: String, name: String, size: Int) {
            val d = ByteArray(size).also { rnd.nextBytes(it) }
            dir.children.add(bytesFile(name, d)); files[if (prefix.isEmpty()) name else "$prefix/$name"] = d
        }
        add(root, "", "setup.exe", 70_000)
        add(root, "", "autorun.inf", 120)
        add(root, "", "vacío.txt", 0)
        val boot = FatNode.Dir("boot"); root.children.add(boot)
        add(boot, "boot", "bcd", 16384)
        val efi = FatNode.Dir("efi"); root.children.add(efi)
        val eb = FatNode.Dir("boot"); efi.children.add(eb)
        add(eb, "efi/boot", "bootx64.efi", 2_000_000)
        val sources = FatNode.Dir("sources"); root.children.add(sources)
        add(sources, "sources", "install.wim", 9_000_000)
        for (i in 0 until 1200) add(sources, "sources", "archivo_de_prueba_numero_${i}_con_nombre_largo.dll", rnd.nextInt(1, 3000))
        val es = FatNode.Dir("es-mx"); sources.children.add(es)
        add(es, "sources/es-mx", "Ñandú Ünicode.mui", 500)
        return root to files
    }

    @Test
    fun buildsNtfsThatNtfs3gReads() {
        val rnd = Random(7)
        val (tree, files) = sampleTree(rnd)
        val img = File.createTempFile("ntfs", ".img"); img.deleteOnExit()
        RandomAccessFile(img, "rw").use { it.setLength(600L shl 20) }
        val uefi = ByteArray(1 shl 20) { (it % 251).toByte() }
        var formattedCalls = 0
        var data = 0L
        RandomAccessFile(img, "rw").use { raf ->
            val dev = FileBlockDevice(raf)
            NtfsBuilder(dev, "CCCOMA_X64FRE_ES-MX_DV9", uefi).build(tree, CancelToken(), { data += it }) { formattedCalls++ }
        }
        assertEquals(1, formattedCalls)
        assertEquals(files.values.sumOf { it.size.toLong() }, data)
        System.getenv("NTFS_DEBUG")?.let { img.copyTo(File(it), true) }
        // La partición UEFI:NTFS quedó al final, tal cual
        RandomAccessFile(img, "r").use { r ->
            val mbr = ByteArray(512); r.readFully(mbr)
            assertEquals(0x07, mbr[446 + 4].toInt())
            assertEquals(0xef, mbr[462 + 4].toInt() and 0xff)
            val start = (mbr[462 + 8].toLong() and 0xff) or ((mbr[462 + 9].toLong() and 0xff) shl 8) or ((mbr[462 + 10].toLong() and 0xff) shl 16) or ((mbr[462 + 11].toLong() and 0xff) shl 24)
            val got = ByteArray(uefi.size); r.seek(start * 512); r.readFully(got)
            assertTrue(got.contentEquals(uefi))
        }
        if (!File("/usr/bin/ntfscat").exists()) return
        val part = File.createTempFile("ntfspart", ".img"); part.deleteOnExit()
        RandomAccessFile(img, "r").use { r ->
            RandomAccessFile(part, "rw").use { w ->
                r.seek(1L shl 20)
                val b = ByteArray(1 shl 20)
                var left = 598L shl 20
                while (left > 0) { val n = r.read(b, 0, minOf(b.size.toLong(), left).toInt()); if (n <= 0) break; w.write(b, 0, n); left -= n }
            }
        }
        val (rc0, info) = run("ntfsinfo", "-m", part.path)
        assertEquals(0, rc0, info)
        val (rcl, list) = run("ntfsls", "-R", "-p", "/", part.path)
        assertEquals(0, rcl, list)
        for ((path, bytes) in files) {
            val p = ProcessBuilder("ntfscat", part.path, path).start()
            val got = p.inputStream.readBytes()
            val err = p.errorStream.bufferedReader().readText()
            assertEquals(0, p.waitFor(), "$path: $err")
            assertTrue(got.contentEquals(bytes), "$path: contenido distinto (${got.size} de ${bytes.size})")
        }
        val (rcf, fix) = run("ntfsfix", "-n", part.path)
        assertEquals(0, rcf, fix)
    }
}
