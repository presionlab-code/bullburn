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

import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.content.res.ColorStateList
import com.presionlab.grabador.android.MainActivity
import com.presionlab.grabador.android.io.UriImage
import com.presionlab.grabador.android.job.Analyzer
import com.presionlab.grabador.android.job.Fmt
import com.presionlab.grabador.android.job.ImageInfo
import com.presionlab.grabador.android.job.JobState
import com.presionlab.grabador.android.job.Module
import com.presionlab.grabador.android.job.Note
import com.presionlab.grabador.android.job.Request
import com.presionlab.grabador.android.job.WriteService
import com.presionlab.grabador.android.usb.UsbStick
import com.presionlab.grabador.io.UserFacingException

/** Módulo: elegir la imagen y la memoria. */
class ModuleScreen(a: MainActivity, val module: Module) : Screen(a) {
    private var uri: Uri? = null
    private var pickedName: String? = null
    private var image: ImageInfo? = null
    private var imageError: String? = null
    private var checking = false
    private var selected: String? = null
    private var verify = Prefs.verify(a)
    /** Opciones de Windows elegidas (solo en memoria; la contraseña no se guarda). */
    private val choices = WindowsChoices()

    override fun build(ui: Ui): View {
        val content = ui.col(0f, ui.topBar(module.title) { a.pop() },
            ui.section("1 · Imagen", imageCard(ui)),
            ui.section("2 · Memoria USB", *stickViews(ui).toTypedArray(), verifyRow(ui),
                *(if (module == Module.WINDOWS) arrayOf(optionsRow(ui)) else emptyArray())))
        val ready = canWrite()
        val btn = ui.button("Grabar") { if (canWrite()) confirm() }
        ui.enable(btn, ready)
        val bottom = ui.col(8f)
        hint()?.let { ui.add(bottom, ui.text(it, 13f, 400, ui.p.text2).apply { gravity = Gravity.CENTER }) }
        ui.add(bottom, btn, 8f)
        ui.pad(bottom, 20f, 8f, 20f, 24f)
        return page(ui, content, bottom)
    }

    // ---- Imagen ----

    private fun imageCard(ui: Ui): View {
        val p = ui.p
        val img = image
        val card: LinearLayout
        when {
            checking -> {
                val spin = ProgressBar(a)
                spin.isIndeterminate = true
                spin.indeterminateTintList = ColorStateList.valueOf(p.accent)
                spin.layoutParams = LinearLayout.LayoutParams(ui.dp(24), ui.dp(24))
                card = ui.row(12f, ui.iconTile("ic_disc", 44f, 22f, radius = 12f),
                    ui.fill(ui.col(2f, ui.oneLine(ui.text(pickedName ?: "Imagen", 15f, 600)), ui.text("Revisando la imagen…", 13f, 400, p.text2))), spin)
                ui.pad(card, 16f); card.background = ui.card()
            }
            img != null -> {
                val head = ui.row(12f, ui.iconTile("ic_disc", 44f, 22f, radius = 12f),
                    ui.fill(ui.col(2f, ui.oneLine(ui.text(img.name, 15f, 600)), ui.text(img.subtitle, 13f, 400, p.text2))), changeButton(ui))
                card = ui.col(14f, head)
                if (img.notes.isNotEmpty()) {
                    val notes = ui.col(0f, ui.hline())
                    img.notes.forEachIndexed { i, n -> ui.add(notes, note(ui, n), if (i == 0) 12f else 8f) }
                    ui.add(card, notes, 0f)
                }
                ui.pad(card, 16f); card.background = ui.card()
            }
            else -> {
                val err = imageError
                val sub = err ?: "Busca ${module.accept} en el teléfono, en una tarjeta o en otra memoria."
                card = ui.row(12f, ui.iconTile(if (err != null) "ic_warning" else "ic_disc", 44f, 22f,
                    bg = if (err != null) p.dangerSoft else p.soft, tint = if (err != null) p.danger else p.accent, radius = 12f),
                    ui.fill(ui.col(2f, ui.oneLine(ui.text(if (err != null) (pickedName ?: "Imagen") else "Elegir imagen", 15f, 600)),
                        ui.text(sub, 13f, 400, if (err != null) p.danger else p.text2, 1.2f))),
                    ui.icon("ic_chevron", 20f, p.text2))
                ui.pad(card, 16f)
                ui.pressable(card, ui.card(), 16f)
                card.setOnClickListener { pick() }
                card.contentDescription = "Elegir imagen. $sub"
            }
        }
        return card
    }

    private fun changeButton(ui: Ui): View {
        val t = ui.text("Cambiar", 14f, 600, ui.p.accent)
        t.gravity = Gravity.CENTER
        ui.pad(t, 14f, 0f)
        ui.pressable(t, ui.shape(android.graphics.Color.TRANSPARENT, 12f, ui.p.border), 12f)
        t.layoutParams = LinearLayout.LayoutParams(-2, ui.dp(44))
        t.setOnClickListener { pick() }
        return t
    }

    private fun note(ui: Ui, n: Note): View {
        val p = ui.p
        val (icon, tint) = when (n.kind) {
            Note.Kind.OK -> "ic_check" to p.ok
            Note.Kind.WARN -> "ic_warning" to p.danger
            Note.Kind.INFO -> "ic_info" to p.text2
        }
        val iv = ui.icon(icon, 18f, tint)
        (iv.layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(1)
        val r = ui.row(10f, iv, ui.fill(ui.text(n.text, 14f, 400, if (n.kind == Note.Kind.WARN) p.text else p.text2, 1.25f)))
        r.gravity = Gravity.TOP
        return r
    }

    private fun pick() {
        a.pickImage { u ->
            uri = u; image = null; imageError = null; checking = true
            pickedName = try { UriImage.displayName(a, u) } catch (e: Exception) { null }
            refresh()
            a.background({
                UriImage.open(a, u).use { src -> Analyzer.analyze(module, src) }
            }) { info, err ->
                checking = false
                if (uri != u) return@background
                image = info
                imageError = when (err) {
                    null -> null
                    is UserFacingException -> err.message
                    is SecurityException -> "Android no dejó leer ese archivo. Cópialo al teléfono y elígelo de ahí."
                    else -> "No pude leer la imagen: ${err.message ?: err.javaClass.simpleName}"
                }
                refresh()
            }
        }
    }

    // ---- Memorias ----

    private fun stickViews(ui: Ui): List<View> {
        val p = ui.p
        val sticks = a.sticks()
        if (selected != null && sticks.none { it.device.deviceName == selected }) selected = null
        if (selected == null && sticks.size == 1) {
            selected = sticks[0].device.deviceName
            if (a.probes[selected!!] == null && !a.probing.contains(selected!!) && a.probeErrors[selected!!] == null) a.probe(sticks[0]) { refresh() }
        }
        if (sticks.isEmpty()) {
            val r = ui.row(12f, ui.iconTile("ic_usb", 44f, 22f, radius = 12f),
                ui.fill(ui.col(2f, ui.text("Conecta una memoria", 15f, 600),
                    ui.text("Conéctala directo por USB-C o con un adaptador OTG. Aparece aquí sola.", 13f, 400, p.text2, 1.2f))))
            ui.pad(r, 16f); r.background = ui.card()
            return listOf(r)
        }
        return sticks.map { stickCard(ui, it) }
    }

    private fun stickCard(ui: Ui, s: UsbStick): View {
        val p = ui.p
        val name = s.device.deviceName
        val info = a.probes[name]
        val err = a.probeErrors[name]
        val on = name == selected
        val title = info?.label ?: listOfNotNull(s.device.manufacturerName, s.device.productName).joinToString(" ").ifBlank { "Memoria USB" }
        val img = image
        val tooBig = info != null && img != null && img.writeBytes > info.bytes
        val sub = when {
            a.probing.contains(name) -> "Leyendo la memoria…"
            err != null -> err
            tooBig -> "${Fmt.shortCapacity(info!!.bytes)} · la imagen (${Fmt.size(img!!.writeBytes)}) no cabe"
            info != null -> "${Fmt.shortCapacity(info.bytes)} · conectada"
            else -> "Toca para elegirla"
        }
        val subColor = if (err != null || tooBig) p.danger else p.text2
        val r = ui.row(12f, RadioDot(ui, on), ui.fill(ui.col(2f, ui.oneLine(ui.text(title, 15f, 600)), ui.text(sub, 13f, 400, subColor, 1.2f))), ui.icon("ic_usb", 22f, p.text2))
        ui.pad(r, 16f)
        ui.pressable(r, ui.card(16f, p.surface, if (on) p.accent else p.border, if (on) 2f else 1f), 16f)
        r.contentDescription = "$title, $sub" + if (on) ", elegida" else ""
        r.setOnClickListener {
            selected = name
            if (a.probes[name] == null) a.probe(s) { refresh() } else refresh()
        }
        return r
    }

    private fun verifyRow(ui: Ui): View {
        val box = CheckBox(ui, verify) { verify = it }
        val r = ui.row(12f, ui.fill(ui.col(2f, ui.text("Comprobar al terminar", 15f, 600),
            ui.text("Lee la memoria de vuelta para confirmar que todo quedó bien.", 13f, 400, ui.p.text2, 1.2f))), box)
        ui.pad(r, 16f, 14f)
        ui.pressable(r, ui.card(), 16f)
        r.setOnClickListener { box.toggle() }
        r.contentDescription = "Comprobar al terminar"
        return r
    }

    private fun optionsRow(ui: Ui): View {
        val p = ui.p
        val bad = choices.problem()
        val r = ui.row(12f, ui.fill(ui.col(2f, ui.text("Opciones de Windows", 15f, 600),
            ui.text(bad ?: choices.summary(), 13f, 400, if (bad != null) p.danger else p.text2, 1.2f))), ui.icon("ic_chevron", 20f, p.text2))
        ui.pad(r, 16f, 14f)
        ui.pressable(r, ui.card(), 16f)
        r.setOnClickListener { a.push(WindowsOptionsScreen(a, choices)) }
        r.contentDescription = "Opciones de Windows. ${choices.summary()}"
        return r
    }

    // ---- Grabar ----

    private fun selectedInfo() = selected?.let { a.probes[it] }

    private fun canWrite(): Boolean {
        val img = image ?: return false
        val info = selectedInfo() ?: return false
        if (module == Module.WINDOWS && choices.problem() != null) return false
        return !JobState.running && img.writeBytes <= info.bytes
    }

    private fun hint(): String? = when {
        JobState.running -> "Ya hay una grabación en curso."
        image == null -> null
        module == Module.WINDOWS && choices.problem() != null -> "Revisa las opciones de Windows: ${choices.problem()}"
        selected == null && a.sticks().isNotEmpty() -> "Elige la memoria donde se va a grabar."
        else -> null
    }

    private fun confirm() {
        val ui = a.ui
        val p = ui.p
        val img = image ?: return
        val info = selectedInfo() ?: return
        a.askNotifications()
        val warn = ui.iconTile("ic_warning", 56f, 28f, p.dangerSoft, p.danger, 16f)
        val handle = android.view.View(a)
        handle.background = ui.shape(p.border, 2f)
        val hl = LinearLayout.LayoutParams(ui.dp(40), ui.dp(4)); hl.gravity = Gravity.CENTER_HORIZONTAL
        handle.layoutParams = hl
        val details = ui.col(12f,
            ui.kv("Memoria", info.label),
            ui.kv("Tamaño", Fmt.capacity(info.bytes)),
            ui.kv("Nombre actual", info.volumeName ?: "Sin nombre"),
            ui.kv("Se grabará", "${module.title} · ${Fmt.size(img.writeBytes)}"))
        if (module == Module.WINDOWS) ui.add(details, ui.kv("Opciones", choices.summary().removeSuffix(".")), 12f)
        ui.pad(details, 16f); details.background = ui.card(16f, p.surface2)
        val cancel = ui.button("Cancelar", Ui.Btn.OUTLINE) { a.hideSheet() }
        val go = ui.button("Borrar y grabar", Ui.Btn.DANGER) { a.hideSheet(); start(img, info) }
        cancel.layoutParams = LinearLayout.LayoutParams(0, ui.dp(56), 1f)
        go.layoutParams = LinearLayout.LayoutParams(0, ui.dp(56), 1.3f)
        val sheet = ui.col(18f, handle, warn,
            ui.col(8f, ui.text("Se va a borrar todo en esta memoria", 24f, 700, lineMult = 1.1f),
                ui.text("Revisa que sea la correcta. Lo que tiene ahora no se puede recuperar después.", 15f, 400, p.text2, 1.25f)),
            details, ui.row(12f, cancel, go))
        ui.pad(sheet, 20f, 12f, 20f, 28f)
        val bg = android.graphics.drawable.GradientDrawable()
        bg.setColor(p.surface)
        val r = ui.dp(24).toFloat()
        bg.cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        val scroll = android.widget.ScrollView(a)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.addView(sheet, android.widget.FrameLayout.LayoutParams(-1, -2))
        scroll.background = bg
        scroll.isClickable = true
        a.showSheet(scroll)
    }

    private fun start(img: ImageInfo, info: com.presionlab.grabador.android.job.StickInfo) {
        val u = uri ?: return
        val req = Request(module, u, img.name, img.writeBytes, info.deviceName, info.label, verify,
            if (module == Module.WINDOWS) choices.toOptions() else null)
        WriteService.start(a, req)
        a.reset(HomeScreen(a), ProgressScreen(a))
    }

    override fun onUsbChanged() = refresh()
}
