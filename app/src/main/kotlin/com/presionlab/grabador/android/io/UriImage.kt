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
package com.presionlab.grabador.android.io

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.presionlab.grabador.io.ChannelImageSource
import com.presionlab.grabador.io.UserFacingException
import java.io.FileInputStream

/** Abre la imagen que el usuario eligió en el selector de archivos de Android. */
object UriImage {
    fun open(context: Context, uri: Uri): ChannelImageSource {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw UserFacingException("No se pudo abrir el archivo elegido.")
        val name = displayName(context, uri) ?: uri.lastPathSegment ?: "imagen"
        val stream = FileInputStream(pfd.fileDescriptor)
        val ch = stream.channel
        if (ch.size() <= 0L) {
            stream.close(); pfd.close()
            throw UserFacingException("Ese archivo no se puede leer directamente. Cópialo primero al teléfono o a una tarjeta y elígelo de ahí.")
        }
        return ChannelImageSource(ch, name) { stream.close(); pfd.close() }
    }

    fun displayName(context: Context, uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return null
    }
}
