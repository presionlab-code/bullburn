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
package com.presionlab.grabador.android.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color

/** Colores de Bullburn, los mismos del concepto aprobado. */
class Palette(
    val dark: Boolean,
    val bg: Int, val surface: Int, val surface2: Int, val border: Int, val line: Int,
    val text: Int, val text2: Int, val accent: Int, val soft: Int,
    val ok: Int, val okSoft: Int, val danger: Int, val dangerSoft: Int, val scrim: Int,
) {
    /** Botón principal (Brasa) y botón de borrar: iguales en claro y oscuro. */
    val button = Color.parseColor("#C2410C")
    val buttonDanger = Color.parseColor("#B42318")
    val onButton = Color.WHITE

    companion object {
        private fun c(s: String) = Color.parseColor(s)

        val LIGHT = Palette(false,
            c("#F7F5F3"), c("#FFFFFF"), c("#F0ECE8"), c("#E4DDD7"), c("#B0A49A"),
            c("#1C1714"), c("#5E544C"), c("#C2410C"), c("#FDEBDF"),
            c("#1A7F47"), c("#E3F4EA"), c("#B91C1C"), c("#FDECEA"), c("#801C1714"))

        val DARK = Palette(true,
            c("#12100E"), c("#1C1916"), c("#24201C"), c("#352E28"), c("#5E554D"),
            c("#F2EDE8"), c("#B5AAA0"), c("#FF8A4C"), c("#3A2114"),
            c("#3CCB7F"), c("#123222"), c("#FF8A78"), c("#3A1A16"), c("#99000000"))

        /** Elige claro u oscuro según el ajuste de la app y el tema del teléfono. */
        fun current(context: Context): Palette {
            val mode = Prefs.theme(context)
            val systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val dark = when (mode) { Prefs.THEME_DARK -> true; Prefs.THEME_LIGHT -> false; else -> systemDark }
            return if (dark) DARK else LIGHT
        }
    }
}
