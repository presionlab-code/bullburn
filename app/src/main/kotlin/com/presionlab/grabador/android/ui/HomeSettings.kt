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

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.presionlab.grabador.android.MainActivity
import com.presionlab.grabador.android.job.Fmt
import com.presionlab.grabador.android.job.JobState
import com.presionlab.grabador.android.job.Module

/** Inicio: elegir el módulo. */
class HomeScreen(a: MainActivity) : Screen(a) {
    private var jobLine: android.widget.TextView? = null

    override fun build(ui: Ui): View {
        val p = ui.p
        // Encabezado: logo, nombre, "by PresionLAB" y Ajustes.
        val by = ui.row(5f, ui.text("by", 11f, 400, p.text2), PresionLabLogo.view(a, ui, 15f))
        val names = ui.col(3f, ui.text("Bullburn", 21f, 700), by)
        val gear = FrameLayout(a)
        gear.contentDescription = "Ajustes"
        ui.pressable(gear, ui.card(12f), 12f)
        gear.addView(ui.icon("ic_gear", 22f, p.text2), FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.CENTER))
        gear.layoutParams = LinearLayout.LayoutParams(ui.dp(44), ui.dp(44))
        gear.setOnClickListener { a.push(SettingsScreen(a)) }
        val header = ui.row(10f, bullburnLogo(ui, 40f), ui.fill(names), gear)
        ui.pad(header, 20f, 20f, 20f, 8f)

        val title = ui.text("¿Qué vas a grabar?", 28f, 700, lineMult = 1.1f)
        val intro = ui.col(6f, ui.eyebrow("Grabador de memorias USB"), title,
            ui.text("Elige el módulo según el sistema de la imagen. Cada uno prepara la memoria a su manera.", 15f, 400, p.text2, 1.25f))
        ui.pad(intro, 20f, 20f, 20f, 8f)

        val mods = ui.col(12f)
        for (m in Module.values()) ui.add(mods, moduleCard(ui, m), 12f)
        ui.pad(mods, 20f, 16f)

        val content = ui.col(0f, header, intro, mods, ui.spacer(), bottomCard(ui))
        return page(ui, content)
    }

    private fun moduleCard(ui: Ui, m: Module): View {
        val p = ui.p
        val texts = ui.col(3f, ui.text(m.title, 18f, 600), ui.text(m.blurb, 14f, 400, p.text2, 1.2f))
        val r = ui.row(14f, ui.iconTile(m.icon, 52f, 26f), ui.fill(texts), ui.icon("ic_chevron", 20f, p.text2))
        ui.pad(r, 16f)
        ui.pressable(r, ui.card(), 16f)
        r.contentDescription = "${m.title}. ${m.blurb}"
        r.setOnClickListener { if (!JobState.running) a.push(ModuleScreen(a, m)) else a.push(ProgressScreen(a)) }
        if (JobState.running) r.alpha = 0.5f
        return r
    }

    /** Abajo: la grabación en curso o la memoria conectada. */
    private fun bottomCard(ui: Ui): View {
        val p = ui.p
        val dotColor: Int
        val title: String
        val sub: String
        var onClick: (() -> Unit)? = null
        if (JobState.running) {
            val r = JobState.request
            dotColor = p.accent
            title = "Grabando ${r?.module?.title ?: ""}"
            sub = "${(JobState.overall * 100).toInt()}% · toca para ver el avance"
            onClick = { a.push(ProgressScreen(a)) }
        } else {
            val sticks = a.sticks()
            if (sticks.isEmpty()) {
                dotColor = p.line; title = "No hay memoria conectada"; sub = "Conéctala directo por USB-C o con un adaptador OTG."
            } else {
                val s = sticks[0]
                val info = a.probes[s.device.deviceName]
                val name = info?.label ?: listOfNotNull(s.device.manufacturerName, s.device.productName).joinToString(" ").ifBlank { "Memoria USB" }
                dotColor = p.ok
                title = if (sticks.size > 1) "${sticks.size} memorias conectadas" else "Memoria conectada"
                sub = if (info != null) "$name · ${Fmt.shortCapacity(info.bytes)}" else name
            }
        }
        val dot = View(a)
        dot.background = ui.oval(dotColor)
        dot.layoutParams = LinearLayout.LayoutParams(ui.dp(10), ui.dp(10))
        val line = ui.text(sub, 13f, 400, p.text2)
        jobLine = if (JobState.running) line else null
        val r = ui.row(12f, dot, ui.fill(ui.col(2f, ui.text(title, 14f, 600), line)))
        ui.pad(r, 16f, 14f)
        if (onClick != null) { ui.pressable(r, ui.card(14f), 14f); r.setOnClickListener { onClick() } } else r.background = ui.card(14f)
        val wrap = FrameLayout(a)
        wrap.addView(r, FrameLayout.LayoutParams(-1, -2))
        ui.pad(wrap, 20f, 0f, 20f, 28f)
        return wrap
    }

    override fun onUsbChanged() = refresh()

    private var lastRunning = false
    override fun onJob() {
        if (JobState.running != lastRunning) { lastRunning = JobState.running; refresh(); return }
        jobLine?.text = "${(JobState.overall * 100).toInt()}% · toca para ver el avance"
    }
}

/** Ajustes: tema, grabación y acerca de. */
class SettingsScreen(a: MainActivity) : Screen(a) {
    override fun build(ui: Ui): View {
        val p = ui.p
        val theme = Prefs.theme(a)
        val seg = LinearLayout(a)
        seg.orientation = LinearLayout.HORIZONTAL
        seg.background = ui.shape(p.surface2, 14f)
        ui.pad(seg, 4f)
        for ((id, label) in listOf(Prefs.THEME_AUTO to "Automático", Prefs.THEME_LIGHT to "Claro", Prefs.THEME_DARK to "Oscuro")) {
            val on = id == theme
            val t = ui.text(label, 15f, if (on) 600 else 500, if (on) p.onButton else p.text)
            t.gravity = Gravity.CENTER
            ui.pressable(t, ui.shape(if (on) p.button else Color.TRANSPARENT, 10f), 10f)
            t.contentDescription = "Tema $label" + if (on) ", elegido" else ""
            t.setOnClickListener {
                if (Prefs.theme(a) == id) return@setOnClickListener
                Prefs.setTheme(a, id)
                a.applyTheme()
            }
            val lp = LinearLayout.LayoutParams(0, ui.dp(44), 1f)
            if (seg.childCount > 0) lp.leftMargin = ui.dp(4)
            seg.addView(t, lp)
        }
        val hint = when (theme) {
            Prefs.THEME_LIGHT -> "Siempre claro, aunque el teléfono esté en modo oscuro."
            Prefs.THEME_DARK -> "Siempre oscuro, aunque el teléfono esté en modo claro."
            else -> "Sigue el tema del teléfono: claro de día, oscuro si lo tienes activado."
        }
        val look = ui.col(14f, ui.text("Tema", 15f, 600), seg, ui.text(hint, 14f, 400, p.text2, 1.2f))
        ui.pad(look, 16f); look.background = ui.card()

        val rec = ui.col(0f,
            checkRow(ui, "Comprobar siempre al terminar", "Tarda un poco más, pero confirma la grabación.", Prefs.verify(a)) { Prefs.setVerify(a, it) },
            ui.hline(),
            checkRow(ui, "Mantener la pantalla encendida", "Solo mientras graba.", Prefs.keepScreenOn(a)) { Prefs.setKeepScreenOn(a, it) })
        ui.pad(rec, 16f, 0f); rec.background = ui.card()

        val by = ui.row(6f, ui.text("by", 12f, 400, p.text2), PresionLabLogo.view(a, ui, 20f))
        val about = ui.col(10f,
            ui.row(12f, bullburnLogo(ui, 44f), ui.col(4f, ui.text("Bullburn · versión 0.12", 16f, 700), by)),
            ui.text("Código abierto bajo la licencia GPLv3. Se basa en ideas de Rufus, balenaEtcher, Win32 Disk Imager, EtchDroid, ntfs-3g, wimlib, dmg2img y LZFSE. Incluye la partición UEFI:NTFS de Rufus (GPL). Fuente Geist (OFL).", 13f, 400, p.text2, 1.25f))
        ui.pad(about, 16f); about.background = ui.card()

        val content = ui.col(0f, ui.topBar("Ajustes") { a.pop() },
            ui.section("Apariencia", look), ui.section("Grabación", rec), ui.section("Acerca de", about))
        ui.pad(content, 0f, 0f, 0f, 20f)
        return page(ui, content)
    }

    private fun checkRow(ui: Ui, title: String, sub: String, value: Boolean, onChange: (Boolean) -> Unit): View {
        val box = CheckBox(ui, value, onChange)
        val r = ui.row(12f, ui.fill(ui.col(2f, ui.text(title, 15f, 600), ui.text(sub, 13f, 400, ui.p.text2, 1.2f))), box)
        ui.pad(r, 0f, 14f)
        r.isClickable = true
        r.setOnClickListener { box.toggle(); r.contentDescription = "$title, ${if (box.checked) "activado" else "desactivado"}" }
        r.contentDescription = "$title, ${if (value) "activado" else "desactivado"}"
        return r
    }
}
