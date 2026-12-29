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

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ScrollView
import com.presionlab.grabador.android.job.JobState
import com.presionlab.grabador.android.job.StickInfo
import com.presionlab.grabador.android.job.VolumeName
import com.presionlab.grabador.android.ui.HomeScreen
import com.presionlab.grabador.android.ui.Palette
import com.presionlab.grabador.android.ui.ProgressScreen
import com.presionlab.grabador.android.ui.ResultScreen
import com.presionlab.grabador.android.ui.Screen
import com.presionlab.grabador.android.ui.Ui
import com.presionlab.grabador.android.update.Updater
import com.presionlab.grabador.android.usb.UsbPermission
import com.presionlab.grabador.android.usb.UsbStick
import java.util.concurrent.Executors

/** La única pantalla de la app: cambia de "pantalla" interna con animaciones suaves. */
class MainActivity : Activity() {
    lateinit var ui: Ui; private set
    private lateinit var root: FrameLayout
    private lateinit var host: FrameLayout
    private var sheet: View? = null
    private val stack = ArrayList<Screen>()
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var started = false

    /** Memorias ya leídas (nombre, tamaño, volumen), por nombre de dispositivo. */
    val probes = HashMap<String, StickInfo>()
    val probeErrors = HashMap<String, String>()
    val probing = HashSet<String>()

    private var pickCallback: ((Uri) -> Unit)? = null

    val usb: UsbManager get() = getSystemService(Context.USB_SERVICE) as UsbManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this, Palette.current(this))
        root = FrameLayout(this)
        host = FrameLayout(this)
        root.addView(host, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        paintWindow()
        stack.add(HomeScreen(this))
        when {
            JobState.running -> stack.add(ProgressScreen(this))
            !JobState.resultSeen && JobState.status != JobState.Status.IDLE -> stack.add(ResultScreen(this))
        }
        showTop(0)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (JobState.running && top() !is ProgressScreen) { stack.retainAll { it is HomeScreen }; push(ProgressScreen(this)) }
        else if (!JobState.resultSeen && JobState.status != JobState.Status.IDLE && top() !is ResultScreen) push(ResultScreen(this))
        else top().onUsbChanged()
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
                val present = UsbStick.find(usb).map { it.device.deviceName }.toSet()
                probes.keys.retainAll(present); probeErrors.keys.retainAll(present)
            }
            top().onUsbChanged()
        }
    }

    private val jobListener: () -> Unit = { top().onJob() }
    private val updateListener: () -> Unit = { top().onUpdate() }

    override fun onStart() {
        super.onStart()
        val f = IntentFilter()
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        Compat.registerReceiver(this, usbReceiver, f)
        JobState.listen(jobListener)
        Updater.listen(updateListener)
        started = true
        top().onUsbChanged()
        top().onJob()
        top().onUpdate()
        Updater.resume(this)
        Updater.checkOnOpen(this)
    }

    override fun onStop() {
        started = false
        try { unregisterReceiver(usbReceiver) } catch (_: Exception) {}
        JobState.unlisten(jobListener)
        Updater.unlisten(updateListener)
        super.onStop()
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val p = Palette.current(this)
        if (p.dark != ui.p.dark) applyTheme() else rebuild()
    }

    // ---- Navegación ----

    fun top(): Screen = stack[stack.size - 1]

    fun push(s: Screen) { stack.add(s); showTop(1) }

    fun pop() { if (stack.size > 1) { val old = stack.removeAt(stack.size - 1); old.onHide(); showTop(-1) } }

    /** Deja la pila con estas pantallas y muestra la última. */
    fun reset(vararg screens: Screen) { for (s in stack) s.onHide(); stack.clear(); stack.addAll(screens); showTop(1) }

    /** Cambia la pantalla de arriba por otra. */
    fun replaceTop(s: Screen) { stack.removeAt(stack.size - 1).onHide(); stack.add(s); showTop(1) }

    private fun showTop(direction: Int) {
        val s = top()
        val v = s.build(ui)
        val old = if (host.childCount > 0) host.getChildAt(host.childCount - 1) else null
        host.addView(v, FrameLayout.LayoutParams(-1, -1))
        s.attached(v)
        if (old == null || direction == 0) {
            if (old != null) host.removeView(old)
            return
        }
        val shift = ui.dp(28).toFloat() * direction
        v.alpha = 0f; v.translationX = shift
        v.animate().alpha(1f).translationX(0f).setDuration(240).setInterpolator(DecelerateInterpolator()).start()
        old.animate().alpha(0f).translationX(-shift * 0.5f).setDuration(200).withEndAction { host.removeView(old) }.start()
        keepScreenOn(s is ProgressScreen && JobState.running)
    }

    /** Vuelve a dibujar la pantalla de arriba sin animación (conserva la posición del scroll). */
    fun rebuild() {
        val s = top()
        val old = if (host.childCount > 0) host.getChildAt(host.childCount - 1) else null
        val scroll = findScroll(old)?.scrollY ?: 0
        val v = s.build(ui)
        host.addView(v, FrameLayout.LayoutParams(-1, -1))
        s.attached(v)
        if (old != null) host.removeView(old)
        findScroll(v)?.let { sv -> sv.post { sv.scrollTo(0, scroll) } }
    }

    private fun findScroll(v: View?): ScrollView? = when (v) {
        null -> null
        is ScrollView -> v
        is android.view.ViewGroup -> { var r: ScrollView? = null; for (i in 0 until v.childCount) { r = findScroll(v.getChildAt(i)); if (r != null) break }; r }
        else -> null
    }

    fun refresh(s: Screen) { if (s === top() && started) rebuild() }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (sheet != null) { hideSheet(); return }
        if (top().onBack()) return
        if (stack.size > 1) pop() else super.onBackPressed()
    }

    // ---- Tema ----

    /** Cambia entre claro y oscuro con un fundido corto. */
    fun applyTheme() {
        val p = Palette.current(this)
        host.animate().alpha(0f).setDuration(140).withEndAction {
            ui = Ui(this, p)
            paintWindow()
            hideSheet(false)
            rebuild()
            host.animate().alpha(1f).setDuration(220).start()
        }.start()
    }

    @Suppress("DEPRECATION")
    private fun paintWindow() {
        val p = ui.p
        root.setBackgroundColor(p.bg)
        window.statusBarColor = p.bg
        window.navigationBarColor = p.bg
        var flags = 0
        if (!p.dark && Build.VERSION.SDK_INT >= 23) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        if (!p.dark && Build.VERSION.SDK_INT >= 26) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.decorView.systemUiVisibility = flags
        // Antes de Android 6 la barra de estado no tiene íconos oscuros: se oscurece un poco.
        if (!p.dark && Build.VERSION.SDK_INT < 23) window.statusBarColor = Color.parseColor("#5E544C")
    }

    fun keepScreenOn(on: Boolean) {
        val want = on && com.presionlab.grabador.android.ui.Prefs.keepScreenOn(this)
        if (want) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // ---- Hoja de abajo (confirmación) ----

    fun showSheet(content: View) {
        hideSheet(false)
        val layer = FrameLayout(this)
        val scrim = View(this)
        scrim.setBackgroundColor(ui.p.scrim)
        scrim.setOnClickListener { hideSheet() }
        layer.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        layer.addView(content, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        root.addView(layer, FrameLayout.LayoutParams(-1, -1))
        sheet = layer
        scrim.alpha = 0f
        scrim.animate().alpha(1f).setDuration(200).start()
        content.translationY = ui.dp(320).toFloat()
        content.animate().translationY(0f).setDuration(320).setInterpolator(DecelerateInterpolator(2f)).start()
    }

    fun hideSheet(animate: Boolean = true) {
        val s = sheet ?: return
        sheet = null
        if (!animate) { root.removeView(s); return }
        s.animate().alpha(0f).setDuration(180).withEndAction { root.removeView(s) }.start()
    }

    // ---- Archivos ----

    fun pickImage(cb: (Uri) -> Unit) {
        pickCallback = cb
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try { startActivityForResult(i, REQ_PICK) } catch (e: Exception) {
            val g = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            startActivityForResult(g, REQ_PICK)
        }
    }

    @Deprecated("Activity sin androidx")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK) return
        val uri = data?.data
        val cb = pickCallback
        pickCallback = null
        if (resultCode != RESULT_OK || uri == null || cb == null) return
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        cb(uri)
    }

    /** Pide permiso para avisar con notificaciones (Android 13+). No es obligatorio. */
    fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && Compat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            Compat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
    }

    // ---- Memorias ----

    fun sticks(): List<UsbStick> = try { UsbStick.find(usb) } catch (e: Exception) { emptyList() }

    /** Pide permiso y lee nombre, tamaño y volumen de la memoria, en segundo plano. */
    fun probe(stick: UsbStick, after: () -> Unit) {
        val name = stick.device.deviceName
        if (probing.contains(name) || JobState.running) return
        probing.add(name); probeErrors.remove(name)
        main.post { after() }
        UsbPermission.request(this, stick.device) { ok ->
            if (!ok) {
                probing.remove(name)
                probeErrors[name] = "No diste permiso para usar esta memoria. Tócala para volver a intentarlo."
                main.post { after() }; return@request
            }
            io.execute {
                var info: StickInfo? = null
                var err: String? = null
                try {
                    stick.open(usb).use { o ->
                        val d = o.disk
                        info = StickInfo(name, d.inquiry.label, d.sizeBytes, VolumeName.read(d))
                    }
                } catch (e: Exception) {
                    err = e.message ?: "No se pudo leer la memoria."
                }
                main.post {
                    probing.remove(name)
                    info?.let { probes[name] = it }
                    err?.let { probeErrors[name] = it }
                    after()
                }
            }
        }
    }

    /** Corre [work] en segundo plano y entrega el resultado en el hilo principal. */
    fun <T> background(work: () -> T, done: (T?, Throwable?) -> Unit) {
        io.execute {
            var r: T? = null; var e: Throwable? = null
            try { r = work() } catch (t: Throwable) { e = t }
            main.post { done(r, e) }
        }
    }

    companion object {
        private const val REQ_PICK = 7
        private const val REQ_NOTIF = 8
    }
}
