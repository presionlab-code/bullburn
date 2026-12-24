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

import android.app.AlertDialog
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.presionlab.grabador.android.MainActivity
import com.presionlab.grabador.android.job.Fmt
import com.presionlab.grabador.android.job.JobState
import com.presionlab.grabador.android.job.Module
import com.presionlab.grabador.android.job.Row
import com.presionlab.grabador.android.job.WriteService
import com.presionlab.grabador.io.Phase

/** Avance de la grabación. Se actualiza en su lugar, sin rearmar la pantalla. */
class ProgressScreen(a: MainActivity) : Screen(a) {
    private lateinit var title: TextView
    private lateinit var percent: TextView
    private lateinit var amount: TextView
    private lateinit var remaining: TextView
    private lateinit var bar: Bar
    private val stepIcons = ArrayList<FrameLayout>()
    private val stepLabels = ArrayList<TextView>()
    private val stepValues = ArrayList<TextView>()
    private var ui: Ui? = null
    private var lastStep = -2
    private var leaving = false

    override fun build(ui: Ui): View {
        this.ui = ui
        val p = ui.p
        val r = JobState.request
        val module = r?.module ?: Module.LINUX
        title = ui.text("Grabando…", 26f, 700)
        val head = ui.col(6f, ui.eyebrow("${module.title} · ${r?.stickLabel ?: ""}"), title)
        percent = ui.text("0%", 64f, 700); percent.letterSpacing = -0.02f; percent.gravity = Gravity.CENTER
        amount = ui.text("", 15f, 400, p.text2); amount.gravity = Gravity.CENTER
        val big = ui.col(6f, percent, amount)
        bar = Bar(ui)
        bar.layoutParams = LinearLayout.LayoutParams(-1, ui.dp(10))
        remaining = ui.text("", 14f, 400, p.text2); remaining.gravity = Gravity.CENTER

        stepIcons.clear(); stepLabels.clear(); stepValues.clear(); lastStep = -2
        val steps = ui.col(0f)
        val names = module.steps(r?.verify ?: true)
        names.forEachIndexed { i, n ->
            val icon = FrameLayout(a); icon.layoutParams = LinearLayout.LayoutParams(ui.dp(26), ui.dp(26))
            val label = ui.text(n, 15f)
            val value = ui.text("", 13f, 400, p.text2)
            val row = ui.row(12f, icon, ui.fill(label), value)
            ui.pad(row, 0f, 12f)
            stepIcons.add(icon); stepLabels.add(label); stepValues.add(value)
            if (i > 0) ui.add(steps, ui.hline())
            ui.add(steps, row)
        }
        ui.pad(steps, 16f, 6f); steps.background = ui.card()

        val info = ui.icon("ic_info", 18f, p.text2)
        val note = ui.row(10f, info, ui.fill(ui.text("No desconectes la memoria. Puedes bloquear la pantalla: la grabación sigue.", 14f, 400, p.text2, 1.25f)))
        note.gravity = Gravity.TOP

        val content = ui.col(0f, head)
        ui.add(content, big, 32f); ui.add(content, bar, 24f); ui.add(content, remaining, 10f)
        ui.add(content, steps, 28f); ui.add(content, note, 16f)
        ui.add(content, ui.spacer())
        ui.pad(content, 20f, 28f, 20f, 8f)
        val cancel = ui.button("Cancelar", Ui.Btn.OUTLINE) { askCancel() }
        val bottom = FrameLayout(a); bottom.addView(cancel); ui.pad(bottom, 20f, 8f, 20f, 24f)
        update(false)
        return page(ui, content, bottom)
    }

    override fun attached(v: View) { a.keepScreenOn(JobState.running) }

    private fun stepOf(ph: Phase) = when (ph) { Phase.PREPARING, Phase.ERASING -> 0; Phase.WRITING, Phase.FINISHING -> 1; Phase.VERIFYING -> 2 }

    private fun update(animate: Boolean) {
        val ui = ui ?: return
        val p = ui.p
        if (JobState.status != JobState.Status.RUNNING && JobState.status != JobState.Status.IDLE) {
            if (!leaving) {
                leaving = true
                a.keepScreenOn(false)
                percent.post { if (a.top() === this) a.replaceTop(ResultScreen(a)) }
            }
            return
        }
        val ph = JobState.phase
        val cur = stepOf(ph)
        val frac = if (JobState.total > 0) JobState.done.toDouble() / JobState.total else 0.0
        val pct = (JobState.overall * 100).toInt()
        percent.text = "$pct%"
        percent.contentDescription = "$pct por ciento"
        bar.set(JobState.overall, animate)
        title.text = when (ph) { Phase.PREPARING, Phase.ERASING -> if (JobState.detail.isNotEmpty()) "${JobState.detail}…" else "Preparando…"; Phase.VERIFYING -> "Comprobando…"; Phase.FINISHING -> "Terminando…"; else -> "Grabando…" }
        amount.text = if (ph == Phase.WRITING || ph == Phase.VERIFYING) {
            val sp = Fmt.speed(JobState.speed)
            "${Fmt.size(JobState.done)} de ${Fmt.size(JobState.total)}" + if (sp.isNotEmpty()) " · $sp" else ""
        } else ""
        val rem = JobState.remainingMs
        remaining.text = when {
            JobState.notice.isNotEmpty() -> "${JobState.notice}…"
            rem >= 0 -> Fmt.remaining(rem)
            else -> " "
        }
        remaining.setTextColor(if (JobState.notice.isNotEmpty()) p.accent else p.text2)
        for (i in stepIcons.indices) {
            val state = when { i < cur -> 0; i == cur -> 1; else -> 2 }
            stepValues[i].text = when (state) { 0 -> "Listo"; 1 -> if ((i == 1 || i == 2) && JobState.total > 0) "${(frac * 100).toInt()}%" else "…"; else -> "Después" }
            if (cur != lastStep) {
                val icon = stepIcons[i]
                icon.removeAllViews()
                when (state) {
                    0 -> { icon.background = ui.oval(p.okSoft); icon.addView(ui.icon("ic_check", 16f, p.ok), FrameLayout.LayoutParams(ui.dp(16), ui.dp(16), Gravity.CENTER)) }
                    1 -> { icon.background = ui.oval(p.soft); val d = View(a); d.background = ui.oval(p.accent); icon.addView(d, FrameLayout.LayoutParams(ui.dp(10), ui.dp(10), Gravity.CENTER)) }
                    else -> icon.background = ui.oval(Color.TRANSPARENT, p.line, 2f)
                }
                stepLabels[i].typeface = Fonts.get(a, if (state == 1) 600 else 400)
                stepLabels[i].setTextColor(if (state == 2) p.text2 else p.text)
                stepValues[i].typeface = Fonts.get(a, if (state == 1) 600 else 400)
                stepValues[i].setTextColor(if (state == 1) p.accent else p.text2)
            }
        }
        lastStep = cur
    }

    override fun onJob() = update(true)

    private fun askCancel() {
        if (!JobState.running) return
        val theme = if (a.ui.p.dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert
        AlertDialog.Builder(a, theme)
            .setTitle("¿Cancelar la grabación?")
            .setMessage("La memoria va a quedar a medias y tendrás que grabarla de nuevo antes de usarla.")
            .setNegativeButton("Seguir grabando", null)
            .setPositiveButton("Cancelar grabación") { _, _ -> WriteService.cancel(a) }
            .show()
    }

    /** Atrás no corta la grabación: la app pasa a segundo plano y sigue. */
    override fun onBack(): Boolean {
        if (JobState.running) { a.moveTaskToBack(true); return true }
        return false
    }
}

/** Resultado: lista, falló o se canceló. */
class ResultScreen(a: MainActivity) : Screen(a) {
    override fun build(ui: Ui): View {
        val p = ui.p
        JobState.resultSeen = true
        val r = JobState.request
        val module = r?.module ?: Module.LINUX
        val status = JobState.status
        val (icon, bg, tint) = when (status) {
            JobState.Status.SUCCESS -> Triple("ic_check", p.okSoft, p.ok)
            JobState.Status.CANCELLED -> Triple("ic_warning", p.surface2, p.text2)
            else -> Triple("ic_close", p.dangerSoft, p.danger)
        }
        val badge = FrameLayout(a)
        badge.background = ui.oval(bg)
        badge.addView(ui.icon(icon, 40f, tint), FrameLayout.LayoutParams(ui.dp(40), ui.dp(40), Gravity.CENTER))
        badge.layoutParams = LinearLayout.LayoutParams(ui.dp(88), ui.dp(88)).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val title = when (status) {
            JobState.Status.SUCCESS -> "La memoria quedó lista"
            JobState.Status.CANCELLED -> "Grabación cancelada"
            else -> "No se pudo grabar"
        }
        val msg = when (status) {
            JobState.Status.SUCCESS -> when (module) {
                Module.WINDOWS -> "Ya puedes conectarla a la computadora y arrancar el instalador de Windows."
                Module.LINUX -> "Ya puedes conectarla a la computadora y arrancar desde ella."
                Module.MAC -> "Conéctala a la Mac y enciéndela con la tecla Opción apretada. En las Mac con chip Apple, mantén apretado el botón de encendido."
            }
            JobState.Status.CANCELLED -> "La memoria quedó a medias. Grábala de nuevo antes de usarla."
            else -> (JobState.message ?: "Algo falló al grabar.") + "\n\nLa memoria puede haber quedado a medias: grábala de nuevo antes de usarla."
        }
        val t = ui.text(title, 26f, 700, lineMult = 1.1f); t.gravity = Gravity.CENTER
        val m = ui.text(msg, 15f, 400, p.text2, 1.25f); m.gravity = Gravity.CENTER
        val center = ui.col(18f, badge, ui.col(8f, t, m))

        val rows = ArrayList<Row>(JobState.rows)
        if (status == JobState.Status.SUCCESS) rows.add(Row("Tiempo", Fmt.duration(JobState.elapsedMs)))
        if (rows.isNotEmpty()) {
            val card = ui.col(0f)
            rows.forEachIndexed { i, row ->
                if (i > 0) ui.add(card, ui.hline())
                val color = when (row.tone) { Row.GOOD -> p.ok; Row.BAD -> p.danger; else -> p.text }
                val line: View = if (row.label.startsWith("SHA-256")) {
                    val v = ui.text(row.value, 12f, 500, p.text)
                    v.setTextIsSelectable(true)
                    v.typeface = android.graphics.Typeface.MONOSPACE
                    ui.col(4f, ui.text("${row.label} (mantén apretado para copiar)", 15f, 400, p.text2), v)
                } else ui.kv(row.label, row.value, color)
                ui.pad(line, 0f, 12f)
                ui.add(card, line)
            }
            ui.pad(card, 16f, 6f); card.background = ui.card()
            ui.add(center, card, 26f)
        }
        val content = ui.col(0f, ui.spacer(), center, ui.spacer())
        ui.pad(content, 20f, 28f, 20f, 8f)

        val again = ui.button(if (status == JobState.Status.SUCCESS) "Grabar otra" else "Intentar de nuevo") {
            JobState.reset(); a.reset(HomeScreen(a), ModuleScreen(a, module))
        }
        val home = ui.button("Volver al inicio", Ui.Btn.OUTLINE) { JobState.reset(); a.reset(HomeScreen(a)) }
        val bottom = ui.col(10f, again, home)
        val diag = JobState.diag
        if (status == JobState.Status.FAILED && diag != null) {
            val share = ui.button("Compartir registro del error", Ui.Btn.OUTLINE) {
                val i = android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_SUBJECT, "Registro de error de Bullburn")
                    .putExtra(android.content.Intent.EXTRA_TEXT, diag)
                a.startActivity(android.content.Intent.createChooser(i, "Compartir registro"))
            }
            bottom.addView(share, 0, android.widget.LinearLayout.LayoutParams(-1, ui.dp(56)).apply { bottomMargin = ui.dp(10) })
        }
        ui.pad(bottom, 20f, 8f, 20f, 24f)
        return page(ui, content, bottom)
    }

    override fun onBack(): Boolean { JobState.reset(); a.reset(HomeScreen(a)); return true }
}
