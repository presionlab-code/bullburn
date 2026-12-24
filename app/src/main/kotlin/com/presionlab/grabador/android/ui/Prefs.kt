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

/** Ajustes guardados en el teléfono. */
object Prefs {
    const val THEME_AUTO = "auto"
    const val THEME_LIGHT = "claro"
    const val THEME_DARK = "oscuro"

    private fun sp(c: Context) = c.getSharedPreferences("bullburn", Context.MODE_PRIVATE)

    fun theme(c: Context): String = sp(c).getString("theme", THEME_AUTO) ?: THEME_AUTO
    fun setTheme(c: Context, v: String) { sp(c).edit().putString("theme", v).apply() }

    fun verify(c: Context): Boolean = sp(c).getBoolean("verify", true)
    fun setVerify(c: Context, v: Boolean) { sp(c).edit().putBoolean("verify", v).apply() }

    fun keepScreenOn(c: Context): Boolean = sp(c).getBoolean("keepScreenOn", false)
    fun setKeepScreenOn(c: Context, v: Boolean) { sp(c).edit().putBoolean("keepScreenOn", v).apply() }
}
