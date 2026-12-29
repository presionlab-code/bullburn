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
import com.presionlab.grabador.android.update.Release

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

    fun autoUpdate(c: Context): Boolean = sp(c).getBoolean("autoUpdate", true)
    fun setAutoUpdate(c: Context, v: Boolean) { sp(c).edit().putBoolean("autoUpdate", v).apply() }

    fun lastUpdateCheck(c: Context): Long = sp(c).getLong("updateCheck", 0L)

    /** La última versión que se vio en GitHub, para avisar sin volver a consultar. */
    fun knownRelease(c: Context): Release? {
        val s = sp(c)
        val v = s.getString("updateVersion", null) ?: return null
        val u = s.getString("updateUrl", null) ?: return null
        return Release(v, u, s.getLong("updateSize", 0L), s.getString("updateNotes", "") ?: "")
    }

    fun setUpdateCheck(c: Context, at: Long, r: Release?) {
        sp(c).edit().putLong("updateCheck", at).putString("updateVersion", r?.version).putString("updateUrl", r?.url)
            .putLong("updateSize", r?.size ?: 0L).putString("updateNotes", r?.notes).apply()
    }
}
