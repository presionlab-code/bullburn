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
package com.presionlab.grabador.io

import java.util.concurrent.atomic.AtomicBoolean

/** Etapas que ve la persona en pantalla. */
enum class Phase { PREPARING, ERASING, WRITING, VERIFYING, FINISHING }

/** Recibe el avance del trabajo. Se llama desde el hilo que graba. */
fun interface ProgressListener {
    fun onProgress(phase: Phase, done: Long, total: Long, detail: String)
}

class CancelledException : RuntimeException("Cancelado")

/** Señal para cancelar un trabajo largo. */
class CancelToken {
    private val flag = AtomicBoolean(false)
    fun cancel() = flag.set(true)
    val isCancelled: Boolean get() = flag.get()
    fun check() { if (flag.get()) throw CancelledException() }
}

/** Problema que se le explica a la persona tal cual. */
open class UserFacingException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
