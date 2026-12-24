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

import java.util.Locale

/** Textos de tamaños y tiempos como se dicen en español. */
object Fmt {
    private val es = Locale("es")

    /** 5800000000 -> "5,8 GB" (en base 1000, como lo ve la persona en la caja). */
    fun size(b: Long): String {
        val u = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = b.toDouble(); var i = 0
        while (v >= 1000 && i < u.size - 1) { v /= 1000; i++ }
        if (i == 0) return "$b B"
        val s = if (v >= 100) String.format(es, "%.0f", v) else String.format(es, "%.1f", v)
        return "${s.removeSuffix(",0")} ${u[i]}"
    }

    /** Tamaño comercial de la memoria (32 GB) a partir de los bytes reales. */
    fun nominal(b: Long): String? {
        val gb = b / 1e9
        var std = 1.0
        while (std <= 4096) {
            if (gb >= std * 0.88 && gb <= std * 1.03) return "${std.toLong()} GB"
            std *= 2
        }
        return null
    }

    /** "32 GB (31,9 GB reales)" o solo el tamaño si no se parece a uno comercial. */
    fun capacity(b: Long): String {
        val n = nominal(b) ?: return size(b)
        val real = size(b)
        return if (n == real) n else "$n ($real reales)"
    }

    fun shortCapacity(b: Long): String = nominal(b) ?: size(b)

    fun speed(bytesPerSec: Double): String = if (bytesPerSec <= 0) "" else "${size(bytesPerSec.toLong())}/s"

    fun duration(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return when {
            s < 60 -> "$s s"
            s < 3600 -> "${s / 60} min ${s % 60} s"
            else -> "${s / 3600} h ${(s % 3600) / 60} min"
        }
    }

    fun remaining(ms: Long): String {
        val s = ms / 1000
        return when {
            s < 20 -> "Ya casi termina"
            s < 90 -> "Falta menos de un minuto y medio"
            s < 3600 -> "Faltan unos ${(s + 30) / 60} minutos"
            else -> "Falta más de una hora"
        }
    }
}
