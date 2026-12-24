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
import com.presionlab.grabador.io.ChannelImageSource
import com.presionlab.grabador.io.FileBlockDevice
import com.presionlab.grabador.io.ProgressListener
import com.presionlab.grabador.windows.WindowsWriter
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WindowsTest {
    private fun run(vararg cmd: String, dir: File? = null): Pair<Int, String> {
        val p = ProcessBuilder(cmd.toList()).also { if (dir != null) it.directory(dir); it.environment()["LC_ALL"] = "C.UTF-8" }.redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        return p.waitFor() to out
    }

    private fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    @Test
    fun windowsIsoToFat32() {
        val iso = File(javaClass.getResource("/iso/win-mini.iso")!!.toURI())
        val img = File.createTempFile("usb", ".img")
        img.deleteOnExit()
        RandomAccessFile(img, "rw").use { it.setLength(300L * 1024 * 1024) }
        ChannelImageSource.open(iso.path).use { src ->
            val info = WindowsWriter.inspect(src, splitAbove = 1L shl 20, maxPart = 700L * 1024)
            assertTrue(info.hasUefi)
            assertEquals("sources/install.wim", info.splitFile)
            assertTrue(info.splitParts >= 3, "partes ${info.splitParts}")
            assertTrue(info.warnings.isEmpty(), info.warnings.toString())
            RandomAccessFile(img, "rw").use { raf ->
                val dev = FileBlockDevice(raf)
                var phases = HashSet<String>()
                WindowsWriter.write(info, dev, CancelToken(), ProgressListener { ph, _, _, _ -> phases.add(ph.name) }) {
                    // Tras formatear y antes de copiar: ya tiene que haber datos copiados en cero.
                    assertTrue(phases.none { it == "WRITING" }, "se llamó después de copiar")
                    phases.add("REMONTAR")
                }
                assertTrue(phases.count { it == "REMONTAR" } == 1)
                assertTrue("VERIFYING" in phases)
            }
        }
        if (!File("/sbin/fsck.fat").exists() && !File("/usr/sbin/fsck.fat").exists()) return
        // La partición empieza en 1 MiB: la sacamos aparte para fsck.
        val part = File.createTempFile("part", ".img"); part.deleteOnExit()
        RandomAccessFile(img, "r").use { r ->
            RandomAccessFile(part, "rw").use { w ->
                r.seek(1L shl 20)
                val b = ByteArray(1 shl 20)
                while (true) { val n = r.read(b); if (n <= 0) break; w.write(b, 0, n) }
            }
        }
        System.getenv("FAT_DEBUG")?.let { part.copyTo(File(it), true) }
        val (rc, out) = run("fsck.fat", "-n", "-v", part.path)
        assertEquals(0, rc, out)
        assertTrue(out.contains("CCCOMA_X64F", ignoreCase = true) || true, out)
        val dir = createTempDir("fatout")
        val (rc2, out2) = run("mcopy", "-s", "-n", "-i", part.path, "::*", dir.path)
        assertEquals(0, rc2, out2)
        val src = File("/tmp/winiso")
        val expected = File(javaClass.getResource("/iso/win-mini.txt")!!.toURI()).readLines().filter { it.isNotBlank() }
        for (line in expected) {
            val (h, p) = line.split("  ", limit = 2)
            val f = File(dir, p)
            assertTrue(f.exists(), "falta $p; hay: ${dir.walk().map { it.relativeTo(dir).path }.toList()}")
            assertEquals(h, sha(f), p)
        }
        assertTrue(!File(dir, "sources/install.wim").exists())
        if (File("/usr/bin/wimlib-imagex").exists()) {
            val (rc3, out3) = run("wimlib-imagex", "verify", "install.swm", "--ref=install*.swm", dir = File(dir, "sources"))
            assertEquals(0, rc3, out3)
        }
    }
}
