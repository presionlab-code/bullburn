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
package com.presionlab.grabador.android

import com.presionlab.grabador.android.job.Analyzer
import com.presionlab.grabador.android.job.Fmt
import com.presionlab.grabador.android.job.Module
import com.presionlab.grabador.android.job.Note
import com.presionlab.grabador.android.job.SourceInput
import com.presionlab.grabador.android.job.VolumeName
import com.presionlab.grabador.io.CancelToken
import com.presionlab.grabador.io.ChannelImageSource
import com.presionlab.grabador.io.FileBlockDevice
import com.presionlab.grabador.io.UserFacingException
import com.presionlab.grabador.windows.Fat32Builder
import com.presionlab.grabador.windows.FatNode
import com.presionlab.grabador.write.RawWriter
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AppLogicTest {
    private val res = File("../core/src/test/resources").let { if (it.exists()) it else File("core/src/test/resources") }
    private fun f(n: String) = File(res, n)

    @Test
    fun sizesInSpanish() {
        assertEquals("5,8 GB", Fmt.size(5_800_000_000))
        assertEquals("120 MB", Fmt.size(120_000_000))
        assertEquals("1 GB", Fmt.size(1_000_000_000))
        assertEquals("32 GB (31,9 GB reales)", Fmt.capacity(31_914_983_424))
        assertEquals("16 GB", Fmt.shortCapacity(15_518_924_800))
        assertEquals("6 min 12 s", Fmt.duration(372_000))
        assertEquals("Faltan unos 2 minutos", Fmt.remaining(120_000))
    }

    @Test
    fun windowsIsoIsDescribed() {
        ChannelImageSource.open(f("iso/win-mini.iso").path).use { src ->
            val info = Analyzer.analyze(Module.WINDOWS, src)
            assertTrue(info.subtitle.contains("CCCOMA_X64FRE"), info.subtitle)
            assertTrue(info.notes.any { it.kind == Note.Kind.OK && it.text.contains("UEFI") })
            assertTrue(info.writeBytes > 0)
        }
    }

    @Test
    fun linuxModuleWarnsAboutWindowsAndCompressedImages() {
        ChannelImageSource.open(f("iso/win-mini.iso").path).use { src ->
            val info = Analyzer.analyze(Module.LINUX, src)
            assertTrue(info.notes.any { it.kind == Note.Kind.WARN && it.text.contains("módulo Windows") })
            assertTrue(info.notes.any { it.text.contains("solo para CD") })
            assertEquals(src.size, info.writeBytes)
        }
        val xz = File.createTempFile("distro", ".img.xz")
        xz.writeBytes(ByteArray(8192))
        ChannelImageSource.open(xz.path).use { src ->
            val e = assertFailsWith<UserFacingException> { Analyzer.analyze(Module.LINUX, src) }
            assertTrue(e.message!!.contains("comprimida"))
        }
        xz.delete()
    }

    @Test
    fun macDmgShowsUncompressedSize() {
        ChannelImageSource.open(f("dmg/zlib.dmg").path).use { src ->
            val info = Analyzer.analyze(Module.MAC, src)
            val img = f("dmg/small.img").length()
            assertEquals((img + 511) / 512 * 512, info.writeBytes)
            assertTrue(info.subtitle.contains("zlib"), info.subtitle)
        }
    }

    @Test
    fun readsVolumeNamesFromFatAndIso() {
        val disk = File.createTempFile("stick", ".img")
        RandomAccessFile(disk, "rw").use { it.setLength(80L shl 20) }
        FileBlockDevice(RandomAccessFile(disk, "rw")).use { dev ->
            val root = FatNode.Dir("")
            root.children.add(FatNode.File("hola.txt", 5) { out -> out("hola\n".toByteArray(), 0, 5) })
            Fat32Builder(dev, "FOTOS_2024").build(root, CancelToken(), {})
            assertEquals("FOTOS_2024", VolumeName.read(dev))
        }
        // Grabar una ISO cruda encima: ahora el nombre es el de la ISO.
        ChannelImageSource.open(f("iso/test-joliet.iso").path).use { src ->
            FileBlockDevice(RandomAccessFile(disk, "rw")).use { dev ->
                val sha = MessageDigest.getInstance("SHA-256")
                RawWriter.write(SourceInput(src), src.size, dev, CancelToken(), { _, _, _, _ -> }, true) { b, n -> sha.update(b, 0, n) }
                assertEquals("JOLIET_ONLY", VolumeName.read(dev))
                val want = MessageDigest.getInstance("SHA-256").digest(f("iso/test-joliet.iso").readBytes())
                assertContentEquals(want, sha.digest())
            }
        }
        disk.delete()
    }
}
