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
package com.presionlab.grabador.android.job

/** Los tres módulos. La persona elige uno; no hay detección automática. */
enum class Module(val title: String, val blurb: String, val icon: String, val accept: String) {
    WINDOWS("Windows", "ISO de instalación de Windows 10 y 11. Prepara la memoria como Rufus.", "ic_windows", "una ISO de Windows"),
    LINUX("Linux", "ISO o IMG de Linux y de archive.org. La graba tal cual, como Etcher.", "ic_linux", "una ISO o IMG"),
    MAC("Mac", "Imágenes .dmg o .img de macOS. Descomprime el DMG y lo graba.", "ic_mac", "un DMG o IMG de macOS");

    /** Nombres de las etapas que se muestran en la pantalla de avance. */
    fun steps(verify: Boolean): List<String> {
        val first = if (this == WINDOWS) "Preparar FAT32" else "Preparar la memoria"
        val second = when (this) { WINDOWS -> "Copiar archivos"; LINUX -> "Grabar la imagen"; MAC -> "Descomprimir y grabar" }
        return if (verify) listOf(first, second, "Comprobar leyendo de vuelta") else listOf(first, second)
    }
}
