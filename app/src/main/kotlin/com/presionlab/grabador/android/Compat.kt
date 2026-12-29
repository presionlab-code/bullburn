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
package com.presionlab.grabador.android

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.Context
import android.content.IntentFilter
import android.os.Build

/**
 * Llamadas que solo existen en versiones nuevas de Android. Cada una revisa la
 * versión antes; tools/apicheck/Check.java deja pasar solo las de esta clase.
 */
object Compat {
    fun registerReceiver(c: Context, r: BroadcastReceiver, f: IntentFilter) {
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED) else c.registerReceiver(r, f)
    }

    fun checkSelfPermission(c: Context, perm: String): Int =
        if (Build.VERSION.SDK_INT >= 23) c.checkSelfPermission(perm) else android.content.pm.PackageManager.PERMISSION_GRANTED

    fun requestPermissions(a: Activity, perms: Array<String>, code: Int) {
        if (Build.VERSION.SDK_INT >= 23) a.requestPermissions(perms, code)
    }

    @Suppress("DEPRECATION")
    fun notificationBuilder(c: Context, channel: String): Notification.Builder =
        if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, channel) else Notification.Builder(c).setPriority(Notification.PRIORITY_LOW)

    fun ensureChannel(c: Context, id: String, name: String, description: String) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(id) == null) {
            val ch = NotificationChannel(id, name, NotificationManager.IMPORTANCE_LOW)
            ch.description = description
            nm.createNotificationChannel(ch)
        }
    }

    fun startForegroundService(c: Context, i: Intent) {
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
    }

    fun startForeground(s: Service, id: Int, n: Notification) {
        if (Build.VERSION.SDK_INT >= 29) s.startForeground(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else s.startForeground(id, n)
    }

    @Suppress("DEPRECATION")
    fun stopForeground(s: Service) {
        if (Build.VERSION.SDK_INT >= 24) s.stopForeground(Service.STOP_FOREGROUND_REMOVE) else s.stopForeground(true)
    }

    /** Android 8+: permiso por app para instalar. Antes es un ajuste general y Android lo pide solo. */
    fun canInstall(c: Context): Boolean = Build.VERSION.SDK_INT < 26 || c.packageManager.canRequestPackageInstalls()

    fun openInstallSettings(a: Activity) {
        if (Build.VERSION.SDK_INT < 26) return
        val i = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + a.packageName))
        try { a.startActivity(i) } catch (_: Exception) { a.startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) }
    }

    /** El instalador le agrega datos al aviso, así que desde Android 12 debe ser modificable. */
    fun statusIntent(c: Context, id: Int, i: Intent): PendingIntent {
        val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
    }

    fun usbVersion(d: android.hardware.usb.UsbDevice): String? = if (Build.VERSION.SDK_INT >= 23) d.version else null
}
