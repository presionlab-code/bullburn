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

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import com.presionlab.grabador.android.Compat
import com.presionlab.grabador.android.MainActivity
import com.presionlab.grabador.io.CancelledException
import com.presionlab.grabador.io.UserFacingException
import com.presionlab.grabador.scsi.StickGoneException
import java.io.IOException

/**
 * Servicio en primer plano que graba: sigue aunque se bloquee la pantalla o se
 * cambie de app, y mantiene el procesador despierto mientras tanto.
 */
class WriteService : Service() {
    private var worker: Thread? = null
    private var wake: PowerManager.WakeLock? = null
    private var lastNotify = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) { JobState.cancel.cancel(); return START_NOT_STICKY }
        val req = pending
        pending = null
        if (req == null || worker != null) { if (worker == null) stopSelf(); return START_NOT_STICKY }
        goForeground(notification(req, 0, true))
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bullburn:grabar").apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        JobState.noticeHook = { nm().notify(ID, notification(req, (JobState.overall * 100).toInt(), true)) }
        val t = Thread({ work(req) }, "bullburn-grabar")
        worker = t
        t.start()
        return START_NOT_STICKY
    }

    private fun work(req: Request) {
        val cancel = JobState.cancel
        var status = JobState.Status.SUCCESS
        var msg: String? = null
        var rows: List<Row> = emptyList()
        var err: Throwable? = null
        try {
            rows = WriteJob.run(this, req, cancel) { phase, done, total, text ->
                JobState.progress(phase, done, total, text)
                val now = SystemClock.elapsedRealtime()
                if (now - lastNotify > 1000) { lastNotify = now; nm().notify(ID, notification(req, (JobState.overall * 100).toInt(), true)) }
            }
        } catch (e: CancelledException) {
            status = JobState.Status.CANCELLED
        } catch (e: UserFacingException) {
            status = JobState.Status.FAILED; msg = e.message; err = e
        } catch (e: StickGoneException) {
            status = if (cancel.isCancelled) JobState.Status.CANCELLED else JobState.Status.FAILED
            msg = e.message; err = e
        } catch (e: IOException) {
            status = if (cancel.isCancelled) JobState.Status.CANCELLED else JobState.Status.FAILED
            msg = "La memoria dejó de responder y no se recuperó después de varios intentos (${e.message ?: "error de USB"}). " +
                "Prueba conectarla de nuevo, sin moverla mientras graba. Si vuelve a pasar, comparte el registro para ver la causa."
            err = e
        } catch (e: Throwable) {
            status = if (cancel.isCancelled) JobState.Status.CANCELLED else JobState.Status.FAILED
            msg = "Algo falló: ${e.javaClass.simpleName}${e.message?.let { ": $it" } ?: ""}"
            err = e
        }
        if (status == JobState.Status.FAILED) JobState.diag = report(req, err)
        JobState.noticeHook = null
        JobState.finish(status, msg, rows)
        val done = builder()
            .setSmallIcon(icon())
            .setContentTitle(when (status) {
                JobState.Status.SUCCESS -> "La memoria quedó lista"
                JobState.Status.CANCELLED -> "Grabación cancelada"
                else -> "No se pudo grabar"
            })
            .setContentText(req.module.title + " · " + req.stickLabel)
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .build()
        stopForegroundCompat()
        nm().notify(ID_DONE, done)
        wake?.let { if (it.isHeld) it.release() }
        worker = null
        stopSelf()
    }

    /** Registro técnico que la persona puede compartir cuando algo falla. */
    private fun report(req: Request, err: Throwable?): String {
        val sb = StringBuilder()
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        sb.append("Bullburn ").append(ver).append(" · registro de error\n")
        sb.append("Teléfono: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append(", Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        sb.append("Módulo: ").append(req.module.title).append(", comprobar: ").append(if (req.verify) "sí" else "no").append('\n')
        sb.append("Imagen: ").append(req.imageName).append(", ").append(Fmt.size(req.writeBytes)).append(" a grabar\n")
        sb.append("Etapa: ").append(JobState.phase).append(", ").append(Fmt.size(JobState.done)).append(" de ").append(Fmt.size(JobState.total))
            .append(", a los ").append(Fmt.duration(JobState.elapsedMs)).append('\n')
        if (err is com.presionlab.grabador.write.VerifyException) {
            sb.append("Comprobación: ").append(err.badParts).append(" de ").append(err.totalParts).append(" partes no coinciden; primera diferencia en el byte ")
                .append(err.firstBadByte).append(", última hasta el byte ").append(err.lastBadByte).append('\n')
        }
        if (err is com.presionlab.grabador.write.FakeCapacityException) {
            sb.append("Capacidad: dice ").append(err.claimedBytes).append(" bytes, guarda como mucho ").append(err.realBytesAtMost).append('\n')
        }
        var e = err; var depth = 0
        while (e != null && depth < 4) { sb.append(if (depth == 0) "Error: " else "Causa: ").append(e.javaClass.simpleName).append(": ").append(e.message).append('\n'); e = e.cause; depth++ }
        err?.stackTrace?.take(8)?.forEach { sb.append("  en ").append(it.toString()).append('\n') }
        WriteJob.lastDiskDiag?.let { sb.append('\n').append(try { it() } catch (x: Exception) { "" }) }
        return sb.toString()
    }

    private fun stopForegroundCompat() = Compat.stopForeground(this)

    private fun goForeground(n: Notification) = Compat.startForeground(this, ID, n)

    private fun builder(): Notification.Builder {
        ensureChannel(this)
        return Compat.notificationBuilder(this, CHANNEL)
    }

    private fun nm() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun icon() = resources.getIdentifier("ic_stat_flame", "drawable", packageName)

    private fun openApp(): PendingIntent {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val f = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getActivity(this, 0, i, f)
    }

    @Suppress("DEPRECATION")
    private fun notification(req: Request, percent: Int, ongoing: Boolean): Notification {
        ensureChannel(this)
        val b = builder()
        val cancelPi = PendingIntent.getService(this, 1, Intent(this, WriteService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0))
        return b.setSmallIcon(icon())
            .setContentTitle("Grabando ${req.module.title} · $percent%")
            .setContentText(JobState.notice.ifEmpty { "No desconectes ${req.stickLabel}" })
            .setProgress(100, percent, false)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp())
            .addAction(Notification.Action.Builder(0, "Cancelar", cancelPi).build())
            .build()
    }

    companion object {
        private const val ID = 21
        private const val ID_DONE = 22
        private const val CHANNEL = "grabacion"
        private const val ACTION_CANCEL = "com.presionlab.bullburn.CANCELAR"
        @Volatile private var pending: Request? = null

        fun start(ctx: Context, r: Request) {
            pending = r
            JobState.begin(r)
            val i = Intent(ctx, WriteService::class.java)
            try {
                Compat.startForegroundService(ctx, i)
            } catch (e: Exception) {
                pending = null
                JobState.finish(JobState.Status.FAILED, "Android no dejó empezar la grabación: ${e.message ?: e.javaClass.simpleName}", emptyList())
            }
        }

        fun cancel(ctx: Context) { JobState.cancel.cancel() }

        fun ensureChannel(ctx: Context) = Compat.ensureChannel(ctx, CHANNEL, "Grabación", "Avance de la grabación de la memoria USB")
    }
}
