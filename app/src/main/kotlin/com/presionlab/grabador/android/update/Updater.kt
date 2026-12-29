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

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Handler
import android.os.Looper
import com.presionlab.grabador.android.Compat
import com.presionlab.grabador.android.job.JobState
import com.presionlab.grabador.android.ui.Prefs
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Busca la versión más reciente en los releases públicos de Bullburn, la baja y se la entrega a
 * Android para instalarla. Android solo la acepta si lleva la misma firma que la instalada.
 * No manda ningún dato del teléfono ni de la persona.
 */
object Updater {
    enum class Step { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, NEEDS_PERMISSION, DOWNLOADING, INSTALLING, FAILED }

    @Volatile var step = Step.IDLE; private set
    @Volatile var release: Release? = null; private set
    @Volatile var progress = 0f; private set
    @Volatile var error = ""; private set

    val busy: Boolean get() = step == Step.CHECKING || step == Step.DOWNLOADING || step == Step.INSTALLING

    private const val LATEST = "https://api.github.com/repos/presionlab-code/bullburn/releases/latest"
    private const val DONE = "com.presionlab.bullburn.INSTALADA"
    private const val EVERY_MS = 12L * 60 * 60 * 1000

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private var registered = false

    fun listen(l: () -> Unit) { listeners.add(l) }
    fun unlisten(l: () -> Unit) { listeners.remove(l) }

    private fun set(s: Step, why: String = "") { error = why; step = s; tell() }
    private fun tell() { main.post { for (l in listeners) l() } }

    fun installedVersion(c: Context): String = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: ""

    /** Al abrir la app: como mucho dos veces al día, sin molestar si no hay internet. */
    fun checkOnOpen(c: Context) {
        if (!Prefs.autoUpdate(c) || release != null || busy) return
        val since = System.currentTimeMillis() - Prefs.lastUpdateCheck(c)
        if (since in 0 until EVERY_MS) {
            // Ya se buscó hace poco: si había una nueva, se vuelve a mostrar sin gastar datos.
            Prefs.knownRelease(c)?.let { if (Versions.newer(it.version, installedVersion(c))) { release = it; set(Step.AVAILABLE) } }
            return
        }
        check(c, quiet = true)
    }

    fun check(c: Context, quiet: Boolean = false) {
        if (busy) return
        val app = c.applicationContext
        set(Step.CHECKING)
        io.execute {
            try {
                val r = fetch()
                Prefs.setUpdateCheck(app, System.currentTimeMillis(), r)
                if (r != null && Versions.newer(r.version, installedVersion(app))) { release = r; set(Step.AVAILABLE) }
                else { release = null; set(Step.UP_TO_DATE) }
            } catch (e: Exception) {
                if (quiet) set(Step.IDLE)
                else set(Step.FAILED, if (e is HttpStatus) e.message!! else "No hay conexión a internet.")
            }
        }
    }

    private class HttpStatus(message: String) : IOException(message)

    private fun fetch(): Release? {
        val con = open(LATEST, "application/vnd.github+json")
        try {
            when (val code = con.responseCode) {
                200 -> {}
                403, 429 -> throw HttpStatus("GitHub recibió muchas consultas desde esta red. Prueba más tarde.")
                else -> throw HttpStatus("GitHub no respondió bien ($code).")
            }
            val d = JSONObject(con.inputStream.bufferedReader().use { it.readText() })
            val files = d.getJSONArray("assets")
            for (i in 0 until files.length()) {
                val f = files.getJSONObject(i)
                val url = f.getString("browser_download_url")
                if (f.getString("name").endsWith(".apk") && url.startsWith(Versions.DOWNLOADS))
                    return Release(d.getString("tag_name").removePrefix("v"), url, f.getLong("size"), Versions.plainNotes(d.optString("body")))
            }
            return null
        } finally { con.disconnect() }
    }

    fun install(c: Context) {
        val r = release ?: return
        if (busy) return
        // Instalar cierra la app: nunca en medio de una grabación.
        if (JobState.running) { set(Step.FAILED, "Hay una grabación en curso. Espera a que termine."); return }
        val app = c.applicationContext
        // Android lo pide una sola vez; si se pide a mitad de la instalación, la cancela.
        if (!Compat.canInstall(app)) { set(Step.NEEDS_PERMISSION); return }
        if (!registered) { Compat.registerReceiver(app, result, IntentFilter(DONE)); registered = true }
        progress = 0f
        set(Step.DOWNLOADING)
        io.execute {
            val installer = app.packageManager.packageInstaller
            var id = -1
            try {
                val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                p.setAppPackageName(app.packageName)
                p.setSize(r.size)
                id = installer.createSession(p)
                val s = installer.openSession(id)
                try {
                    download(r, s)
                    if (JobState.running) throw HttpStatus("Empezó una grabación. Actualiza cuando termine.")
                    set(Step.INSTALLING)
                    s.commit(Compat.statusIntent(app, id, Intent(DONE).setPackage(app.packageName)).intentSender)
                } finally { s.close() }
            } catch (e: Exception) {
                if (id >= 0) try { installer.abandonSession(id) } catch (_: Exception) {}
                set(Step.FAILED, if (e is HttpStatus) e.message!! else "No se pudo bajar la versión nueva. Revisa la conexión y el espacio libre.")
            }
        }
    }

    private fun download(r: Release, s: PackageInstaller.Session) {
        val con = open(r.url, "application/octet-stream")
        try {
            if (con.responseCode != 200) throw HttpStatus("GitHub no respondió bien (${con.responseCode}).")
            var done = 0L; var shown = -1
            val out = s.openWrite("bullburn.apk", 0, r.size)
            try {
                con.inputStream.use { input ->
                    val b = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(b)
                        if (n < 0) break
                        out.write(b, 0, n)
                        done += n
                        progress = done / r.size.toFloat()
                        val pct = (progress * 100).toInt()
                        if (pct != shown) { shown = pct; tell() }
                    }
                }
                if (done != r.size) throw HttpStatus("La descarga llegó incompleta. Prueba otra vez.")
                s.fsync(out)
            } finally { out.close() }
        } finally { con.disconnect() }
    }

    /** Al volver de dar el permiso, sigue sola. */
    fun resume(c: Context) { if (step == Step.NEEDS_PERMISSION && Compat.canInstall(c)) install(c) }

    private val result = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (val code = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    if (ask != null) c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                PackageInstaller.STATUS_SUCCESS -> { release = null; set(Step.UP_TO_DATE) }
                PackageInstaller.STATUS_FAILURE_ABORTED -> set(Step.AVAILABLE)
                PackageInstaller.STATUS_FAILURE_STORAGE -> set(Step.FAILED, "No hay espacio en el teléfono.")
                PackageInstaller.STATUS_FAILURE_CONFLICT -> set(Step.FAILED, "La firma no coincide. Desinstala Bullburn y pon la versión nueva a mano.")
                else -> set(Step.FAILED, "Android no aceptó la versión nueva ($code).")
            }
        }
    }

    private fun open(url: String, type: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 20_000
        setRequestProperty("Accept", type)
        setRequestProperty("User-Agent", "Bullburn")
    }
}
