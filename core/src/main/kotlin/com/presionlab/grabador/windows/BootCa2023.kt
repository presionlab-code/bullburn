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
package com.presionlab.grabador.windows

import com.presionlab.grabador.io.ImageSource

/**
 * Cargadores de arranque firmados con el certificado "Windows UEFI CA 2023".
 * Las ISO recientes los traen dentro de sources/boot.wim (Windows\Boot\EFI_EX y
 * Fonts_EX), como los usa el script Make2023BootableMedia de Microsoft y Rufus.
 */
object BootCa2023 {
    class Files(val bootEfi: ByteArray, val bootmgr: ByteArray?, val fonts: Map<String, ByteArray>)

    private val MARK = "Windows UEFI CA 2023".toByteArray(Charsets.US_ASCII)

    /** true si el archivo EFI trae la firma del certificado de 2023. */
    fun signedWith2023(efi: ByteArray): Boolean {
        outer@ for (i in 0..efi.size - MARK.size) {
            for (k in MARK.indices) if (efi[i + k] != MARK[k]) continue@outer
            return true
        }
        return false
    }

    /** Saca los archivos de boot.wim, o null si esa ISO no los trae. */
    fun extract(bootWim: ImageSource): Files? {
        val w = WimReader(bootWim)
        val order = LinkedHashSet<Int>()
        if (w.bootIndex in 1..w.imageCount) order.add(w.bootIndex)
        for (i in w.imageCount downTo 1) order.add(i)
        for (img in order) {
            val efi = w.find(img, "Windows/Boot/EFI_EX/bootmgfw_EX.efi") ?: continue
            val bootEfi = w.read(efi)
            if (!signedWith2023(bootEfi)) continue
            val mgr = w.find(img, "Windows/Boot/EFI_EX/bootmgr_EX.efi")?.let { w.read(it) }
            val fonts = LinkedHashMap<String, ByteArray>()
            w.find(img, "Windows/Boot/Fonts_EX")?.let { dir ->
                for (f in w.list(img, dir)) if (!f.isDir) fonts[f.name.replace("_EX", "", ignoreCase = true)] = w.read(f)
            }
            return Files(bootEfi, mgr, fonts)
        }
        return null
    }
}
