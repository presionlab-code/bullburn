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

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.presionlab.grabador.io.CancelToken
import com.presionlab.grabador.io.Phase
import java.util.concurrent.CopyOnWriteArrayList

/** Lo que se pidió grabar. */
class Request(
    val module: Module,
    val uri: Uri,
    val imageName: String,
    val writeBytes: Long,
    val deviceName: String,
    val stickLabel: String,
    val verify: Boolean,
    /** Opciones del módulo Windows; la contraseña se borra al terminar. */
    val windowsOptions: com.presionlab.grabador.windows.WindowsOptions? = null,
)

/** Una fila del resultado: etiqueta, valor y si es buena, mala o neutra. */
class Row(val label: String, val value: String, val tone: Int = 0) {
    companion object { const val GOOD = 1; const val BAD = -1 }
}

/**
 * Estado de la grabación en curso, compartido entre el servicio que graba y la
 * pantalla. Las pantallas se enteran por [listen]; los avisos llegan en el hilo principal.
 */
object JobState {
    enum class Status { IDLE, RUNNING, SUCCESS, FAILED, CANCELLED }

    @Volatile var status = Status.IDLE; private set
    @Volatile var request: Request? = null; private set
    @Volatile var phase = Phase.PREPARING; private set
    @Volatile var done = 0L; private set
    @Volatile var total = 0L; private set
    /** Aviso pasajero, como "Reconectando la memoria". Vacío si no hay. */
    @Volatile var notice = ""; private set
    /** El servicio lo usa para poner el aviso también en la notificación. */
    @Volatile var noticeHook: (() -> Unit)? = null
    fun notice(text: String) { if (text != notice) { notice = text; post(true); noticeHook?.invoke() } }

    /** Texto de la etapa, como "Revisando la capacidad real". */
    @Volatile var detail = ""; private set
    @Volatile var startedAt = 0L; private set
    @Volatile var finishedAt = 0L; private set
    @Volatile var message: String? = null; private set
    @Volatile var rows: List<Row> = emptyList(); private set
    /** Registro técnico de la última grabación que falló, para compartirlo. */
    @Volatile var diag: String? = null
    /** Mientras la pantalla no haya mostrado el resultado, al abrir la app se muestra. */
    @Volatile var resultSeen = true

    private var phaseStartAt = 0L
    private var phaseStartDone = 0L
    @Volatile var speed = 0.0; private set
    var cancel = CancelToken(); private set

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    @Volatile private var lastPost = 0L
    @Volatile private var pending = false

    fun listen(l: () -> Unit) { listeners.add(l) }
    fun unlisten(l: () -> Unit) { listeners.remove(l) }

    val running get() = status == Status.RUNNING

    fun begin(r: Request) {
        request = r
        cancel = CancelToken()
        status = Status.RUNNING
        phase = Phase.PREPARING; done = 0; total = 0; speed = 0.0; detail = ""; notice = ""
        startedAt = SystemClock.elapsedRealtime(); finishedAt = 0
        phaseStartAt = startedAt; phaseStartDone = 0
        message = null; rows = emptyList(); resultSeen = false; diag = null
        post(true)
    }

    fun progress(p: Phase, d: Long, t: Long, text: String = "") {
        detail = text
        val now = SystemClock.elapsedRealtime()
        if (p != phase) { phase = p; phaseStartAt = now; phaseStartDone = d; speed = 0.0 }
        done = d; total = t
        val secs = (now - phaseStartAt) / 1000.0
        if (secs > 1.5) speed = (d - phaseStartDone) / secs
        post(false)
    }

    fun finish(s: Status, msg: String?, r: List<Row>) {
        message = msg; rows = r
        finishedAt = SystemClock.elapsedRealtime()
        status = s
        post(true)
    }

    fun reset() { if (!running) { status = Status.IDLE; request = null; post(true) } }

    val elapsedMs: Long get() = (if (finishedAt > 0) finishedAt else SystemClock.elapsedRealtime()) - startedAt

    /** Parte del total ya hecha, contando la comprobación si se pidió. */
    val overall: Float get() {
        val r = request ?: return 0f
        val frac = if (total > 0) (done.toDouble() / total).toFloat().coerceIn(0f, 1f) else 0f
        val writeShare = if (r.verify) 0.6f else 1f
        return when (phase) {
            Phase.PREPARING, Phase.ERASING -> 0f
            Phase.WRITING -> frac * writeShare
            Phase.FINISHING -> writeShare
            Phase.VERIFYING -> writeShare + frac * (1f - writeShare)
        }
    }

    /** Tiempo que falta para la etapa actual, o -1 si aún no se sabe. */
    val remainingMs: Long get() {
        if (speed <= 0 || total <= 0) return -1
        var left = (total - done) / speed
        val r = request
        if (r != null && r.verify && phase == Phase.WRITING) left += r.writeBytes / (speed * 1.5)
        return (left * 1000).toLong()
    }

    private fun post(force: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (!force && (pending || now - lastPost < 200)) return
        pending = true
        main.post {
            pending = false
            lastPost = SystemClock.uptimeMillis()
            for (l in listeners) l()
        }
    }
}
