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
package com.presionlab.grabador.android.update

/** Una versión publicada en GitHub. */
class Release(val version: String, val url: String, val size: Long, val notes: String)

/** Reglas de las actualizaciones que no dependen de Android. */
object Versions {
    /** Solo se bajan archivos de los releases de Bullburn. */
    const val DOWNLOADS = "https://github.com/presionlab-code/bullburn/releases/download/"

    /** true si [a] es más nueva que [b]; "0.14" es más nueva que "0.9". */
    fun newer(a: String, b: String): Boolean {
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d > 0
        }
        return false
    }

    private fun parts(v: String) = v.removePrefix("v").split(".").map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    /** Las notas del release en texto simple y solo la parte en español (antes de la línea "---"). */
    fun plainNotes(md: String): String = md.replace("\r", "").substringBefore("\n---").lines()
        .map { l -> l.replace("**", "").replace("`", "").replace(Regex("^#+ *"), "").replace(Regex("^[-*] +"), "• ").trimEnd() }
        .joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
}
