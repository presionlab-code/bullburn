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

import com.presionlab.grabador.io.ChannelImageSource
import com.presionlab.grabador.windows.WimReader
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WimReaderTest {
    private fun tree(dir: File, rnd: Random): Map<String, ByteArray> {
        val files = LinkedHashMap<String, ByteArray>()
        fun put(path: String, data: ByteArray) { val f = File(dir, path); f.parentFile.mkdirs(); f.writeBytes(data); files[path] = data }
        // datos parecidos a un ejecutable: repetición, ceros, bytes E8 y partes al azar
        val exe = ByteArray(300_000)
        for (i in exe.indices) exe[i] = when {
            i % 997 < 40 -> 0
            i % 13 == 0 -> 0xE8.toByte()
            i % 5000 < 2500 -> ("bootmgfw".codePointAt(i % 8) + (i / 5000)).toByte()
            else -> rnd.nextInt(256).toByte()
        }
        put("Windows/Boot/EFI_EX/bootmgfw_EX.efi", exe)
        put("Windows/Boot/EFI_EX/bootmgr_EX.efi", exe.copyOfRange(1000, 120_000))
        put("Windows/Boot/EFI/bootmgfw.efi", ByteArray(50_000) { (it % 7).toByte() })
        put("Windows/Boot/Fonts_EX/segoe_slboot_EX.ttf", ByteArray(70_000).also { rnd.nextBytes(it) })
        put("Windows/Boot/Fonts_EX/wgl4_boot_EX.ttf", "fuente".repeat(4000).toByteArray())
        put("setup.exe", ByteArray(0))
        put("Windows/System32/archivo con espacios.txt", "hola mundo\n".repeat(100).toByteArray())
        return files
    }

    private fun check(compress: String) {
        if (!File("/usr/bin/wimcapture").exists()) return
        val dir = createTempDir("wimsrc")
        val files = tree(dir, Random(3))
        val wim = File.createTempFile("boot", ".wim"); wim.delete(); wim.deleteOnExit()
        val p = ProcessBuilder("wimcapture", dir.path, wim.path, "--compress=$compress").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertEquals(0, p.waitFor(), out)
        ChannelImageSource.open(wim.path).use { src ->
            val r = WimReader(src)
            assertEquals(1, r.imageCount)
            for ((path, data) in files) {
                val item = assertNotNull(r.find(1, path), path)
                assertTrue(r.read(item).contentEquals(data), "$compress: $path distinto")
            }
            assertNull(r.find(1, "Windows/Boot/EFI_EX/noexiste.efi"))
            val fonts = r.list(1, r.find(1, "windows/boot/fonts_ex")!!).map { it.name }.sorted()
            assertEquals(listOf("segoe_slboot_EX.ttf", "wgl4_boot_EX.ttf"), fonts)
        }
    }

    @Test fun readsLzx() = check("LZX")
    @Test fun readsXpress() = check("XPRESS")
    @Test fun readsUncompressed() = check("none")
}
