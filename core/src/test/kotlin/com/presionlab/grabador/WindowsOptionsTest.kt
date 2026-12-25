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
import com.presionlab.grabador.windows.BootCa2023
import com.presionlab.grabador.windows.LocalUser
import com.presionlab.grabador.windows.Unattend
import com.presionlab.grabador.windows.WindowsOptions
import com.presionlab.grabador.windows.WindowsWriter
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowsOptionsTest {
    private fun parse(b: ByteArray) = DocumentBuilderFactory.newInstance().also { it.isNamespaceAware = true }.newDocumentBuilder().parse(ByteArrayInputStream(b))

    @Test
    fun answerFileHasOnlyWhatWasChosen() {
        val onlySkip = String(Unattend.build(WindowsOptions()))
        parse(onlySkip.toByteArray())
        assertTrue("BypassNRO" in onlySkip && "HideOnlineAccountScreens" in onlySkip)
        assertFalse("LabConfig" in onlySkip); assertFalse("LocalAccount" in onlySkip)

        val all = WindowsOptions(skipMicrosoftAccount = true, bypassRequirements = true, user = LocalUser("Técnico & Cía", "pa<ss>\"word'", 3))
        val xml = Unattend.build(all)
        val doc = parse(xml)
        val s = String(xml)
        for (k in listOf("BypassTPMCheck", "BypassSecureBootCheck", "BypassRAMCheck", "BypassCPUCheck")) assertTrue(k in s, k)
        assertEquals("Técnico & Cía", doc.getElementsByTagNameNS("*", "Name").item(0).textContent)
        assertEquals("pa<ss>\"word'", doc.getElementsByTagNameNS("*", "Value").item(0).textContent)
        assertTrue("contador.ps1" in s)
        assertEquals("3\r\n", String(Unattend.counterFile(3)))
        assertTrue(String(Unattend.counterScript()).contains("<Password><Value></Value>"))
    }

    @Test
    fun rejectsBadUserNames() {
        assertNull(WindowsOptions.checkUserName("Cliente"))
        assertNotNull(WindowsOptions.checkUserName(""))
        assertNotNull(WindowsOptions.checkUserName("a/b"))
        assertNotNull(WindowsOptions.checkUserName("x".repeat(21)))
        assertNotNull(WindowsOptions.checkUserName("Administrator"))
    }

    @Test
    fun ntfsStickGetsAnswerFileAndCounter() {
        val iso = File(javaClass.getResource("/iso/win-mini.iso")!!.toURI())
        val img = File.createTempFile("usbopt", ".img"); img.deleteOnExit()
        RandomAccessFile(img, "rw").use { it.setLength(400L * 1024 * 1024) }
        val opts = WindowsOptions(skipMicrosoftAccount = true, bypassRequirements = true, user = LocalUser("Cliente", "secreta", 5), useCa2023 = true)
        val notes = ChannelImageSource.open(iso.path).use { src ->
            val info = WindowsWriter.inspect(src)
            RandomAccessFile(img, "rw").use { raf ->
                WindowsWriter.write(info, FileBlockDevice(raf), CancelToken(), ProgressListener { _, _, _, _ -> }, true, null, opts)
            }
        }
        // la ISO de prueba no trae boot.wim con el cargador de 2023
        assertTrue(notes.any { "2023" in it }, notes.toString())
        if (!File("/usr/bin/ntfscat").exists()) return
        val part = File.createTempFile("optp", ".img"); part.deleteOnExit()
        RandomAccessFile(img, "r").use { r -> RandomAccessFile(part, "rw").use { w ->
            r.seek(1L shl 20); val b = ByteArray(1 shl 20); var left = 399L shl 20
            while (left > 0) { val n = r.read(b, 0, minOf(b.size.toLong(), left).toInt()); if (n <= 0) break; w.write(b, 0, n); left -= n }
        } }
        fun cat(p: String): ByteArray { val pr = ProcessBuilder("ntfscat", part.path, p).start(); val o = pr.inputStream.readBytes(); assertEquals(0, pr.waitFor(), p); return o }
        val xml = cat("/autounattend.xml")
        parse(xml)
        assertTrue(String(xml).contains("<Name>Cliente</Name>"))
        assertEquals("5\r\n", String(cat("/bullburn/contador.txt")))
        assertTrue(cat("/bullburn/contador.ps1").isNotEmpty())
    }

    @Test
    fun takesThe2023LoaderFromBootWim() {
        if (!File("/usr/bin/wimcapture").exists()) return
        val dir = createTempDir("bootwim")
        val efi = ByteArray(40_000) { (it % 251).toByte() } + "....Windows UEFI CA 2023....".toByteArray() + ByteArray(1000)
        File(dir, "Windows/Boot/EFI_EX").mkdirs(); File(dir, "Windows/Boot/Fonts_EX").mkdirs()
        File(dir, "Windows/Boot/EFI_EX/bootmgfw_EX.efi").writeBytes(efi)
        File(dir, "Windows/Boot/EFI_EX/bootmgr_EX.efi").writeBytes(efi.copyOf(30_000))
        File(dir, "Windows/Boot/Fonts_EX/segmono_boot_EX.ttf").writeBytes(ByteArray(5000) { 7 })
        val wim = File.createTempFile("boot", ".wim"); wim.delete(); wim.deleteOnExit()
        assertEquals(0, ProcessBuilder("wimcapture", dir.path, wim.path, "--compress=LZX").redirectErrorStream(true).start().also { it.inputStream.readBytes() }.waitFor())
        val files = ChannelImageSource.open(wim.path).use { BootCa2023.extract(it) }
        assertNotNull(files)
        assertTrue(files.bootEfi.contentEquals(efi))
        assertEquals(30_000, files.bootmgr!!.size)
        assertEquals(setOf("segmono_boot.ttf"), files.fonts.keys)
    }
}
