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

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.presionlab.grabador.android.Compat
import com.presionlab.grabador.android.MainActivity
import com.presionlab.grabador.android.job.JobState
import com.presionlab.grabador.android.update.Updater
import com.presionlab.grabador.android.update.Updater.Step

/** Qué trae la versión nueva y el botón para instalarla. */
class UpdateScreen(a: MainActivity) : Screen(a) {
    private var bar: Bar? = null
    private var line: TextView? = null
    private var shown = Updater.step

    override fun build(ui: Ui): View {
        val p = ui.p
        shown = Updater.step
        bar = null; line = null
        val r = Updater.release
        val installed = Updater.installedVersion(a)

        val card = ui.col(14f, ui.row(12f, bullburnLogo(ui, 44f), ui.fill(ui.col(2f,
            ui.text(if (r != null) "Bullburn ${r.version}" else "Bullburn $installed", 18f, 700),
            ui.text(if (r != null) "Tienes la $installed" else "Es la versión que tienes", 14f, 400, p.text2)))))
        ui.pad(card, 16f); card.background = ui.card()

        val body = ui.col(0f, ui.topBar("Actualización") { a.pop() }, ui.section(if (r != null) "Versión nueva" else "Versión", card))
        if (r != null && r.notes.isNotBlank()) {
            val notes = ui.text(r.notes, 14f, 400, p.text2, 1.3f)
            ui.pad(notes, 16f); notes.background = ui.card()
            ui.add(body, ui.section("Qué trae", notes))
        }

        val foot = ui.col(12f)
        val t = ui.text(status(), 14f, 400, if (shown == Step.FAILED) p.danger else p.text2, 1.25f)
        line = t
        if (t.text.isNotEmpty()) ui.add(foot, t, 12f)
        when (shown) {
            Step.DOWNLOADING, Step.INSTALLING -> {
                val b = Bar(ui)
                b.layoutParams = LinearLayout.LayoutParams(-1, ui.dp(8))
                b.set(if (shown == Step.INSTALLING) 1f else Updater.progress, false)
                bar = b
                ui.add(foot, b, 12f)
            }
            Step.NEEDS_PERMISSION -> ui.add(foot, ui.button("Dar el permiso") { Compat.openInstallSettings(a) }, 12f)
            else -> {
                val b = if (r != null) ui.button("Actualizar ahora") { Updater.install(a) } else ui.button("Buscar actualización") { Updater.check(a) }
                ui.enable(b, !Updater.busy && !JobState.running)
                ui.add(foot, b, 12f)
            }
        }
        ui.pad(foot, 20f, 12f, 20f, 28f)
        return page(ui, body, foot)
    }

    private fun status(): String = when {
        Updater.step == Step.CHECKING -> "Buscando…"
        Updater.step == Step.DOWNLOADING -> "Bajando… ${(Updater.progress * 100).toInt()}%"
        Updater.step == Step.INSTALLING -> "Instalando. Bullburn se cierra al terminar; ábrela otra vez."
        Updater.step == Step.NEEDS_PERMISSION -> "Android pide tu permiso para que Bullburn instale su versión nueva. Actívalo y vuelve: sigue sola."
        Updater.step == Step.FAILED -> Updater.error
        JobState.running -> "Hay una grabación en curso. Podrás actualizar cuando termine."
        Updater.release != null -> "Se instala encima: tus ajustes se quedan."
        Updater.step == Step.UP_TO_DATE -> "Tienes la versión más reciente."
        else -> ""
    }

    override fun onUpdate() {
        if (Updater.step != shown) { refresh(); return }
        line?.text = status()
        bar?.set(if (shown == Step.INSTALLING) 1f else Updater.progress)
    }

    private var lastRunning = JobState.running
    override fun onJob() { if (JobState.running != lastRunning) { lastRunning = JobState.running; refresh() } }
}
