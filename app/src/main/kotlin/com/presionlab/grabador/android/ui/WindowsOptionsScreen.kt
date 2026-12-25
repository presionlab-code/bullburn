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
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.presionlab.grabador.android.MainActivity
import com.presionlab.grabador.windows.WindowsOptions

/**
 * Lo que la persona elige en "Opciones de Windows". Vive solo mientras la app
 * está abierta: la contraseña no se guarda en el teléfono.
 */
class WindowsChoices {
    var skipMicrosoftAccount = true
    var bypassRequirements = false
    var createUser = false
    var userName = ""
    var password = ""
    var installs = 1
    var useCa2023 = false

    /** Motivo por el que todavía no se puede grabar, o null. */
    fun problem(): String? = if (createUser) WindowsOptions.checkUserName(userName) else null

    fun summary(): String {
        val on = ArrayList<String>()
        if (skipMicrosoftAccount) on.add("cuenta local")
        if (createUser) on.add("usuario ${userName.ifBlank { "sin nombre" }} para $installs ${if (installs == 1) "equipo" else "equipos"}")
        if (bypassRequirements) on.add("equipos no compatibles")
        if (useCa2023) on.add("certificado 2023")
        return if (on.isEmpty()) "Ninguna activada." else on.joinToString(", ").replaceFirstChar { it.uppercase() } + "."
    }

    fun toOptions(): WindowsOptions = WindowsOptions(
        skipMicrosoftAccount = skipMicrosoftAccount,
        bypassRequirements = bypassRequirements,
        user = if (createUser) com.presionlab.grabador.windows.LocalUser(userName, password, installs) else null,
        useCa2023 = useCa2023,
    )
}

/** Pantalla "Opciones de Windows", como en el concepto aprobado (Fase 2). */
class WindowsOptionsScreen(a: MainActivity, private val c: WindowsChoices) : Screen(a) {
    private var showPassword = false

    override fun build(ui: Ui): View {
        val p = ui.p
        val intro = ui.text("Saltar la cuenta de Microsoft viene marcada. Las demás vienen apagadas: activa solo las que necesites.", 14f, 400, p.text2, 1.25f)
        ui.pad(intro, 20f, 4f, 20f, 8f)
        val content = ui.col(0f, ui.topBar("Opciones de Windows") { a.pop() }, intro,
            ui.section("Equipos no compatibles",
                checkRow(ui, "Quitar los requisitos de TPM 2.0, Arranque seguro, 4 GB de RAM y procesador",
                    "Para instalar en computadoras que Windows 11 rechaza. Cambia el registro del instalador.", c.bypassRequirements) { c.bypassRequirements = it }),
            ui.section("Cuenta e instalación desatendida",
                checkRow(ui, "Saltar la cuenta de Microsoft",
                    "El instalador deja crear una cuenta local, sin pedir correo de Microsoft ni internet.", c.skipMicrosoftAccount) { c.skipMicrosoftAccount = it },
                userCard(ui)),
            ui.section("Arranque seguro",
                checkRow(ui, "Usar el cargador firmado con el certificado de Microsoft 2023",
                    "Para PCs que ya no aceptan el certificado viejo de 2011. Solo si la ISO lo trae.", c.useCa2023) { c.useCa2023 = it }))
        val done = ui.button("Listo") { a.pop() }
        val bottom = ui.col(0f, done)
        ui.pad(bottom, 20f, 8f, 20f, 24f)
        return page(ui, content, bottom)
    }

    private fun checkRow(ui: Ui, title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val box = CheckBox(ui, checked, onChange)
        val r = ui.row(12f, ui.fill(ui.col(4f, ui.text(title, 15f, 600, lineMult = 1.15f), ui.text(sub, 13f, 400, ui.p.text2, 1.2f))), box)
        r.gravity = Gravity.TOP
        ui.pad(r, 16f)
        ui.pressable(r, ui.card(), 16f)
        r.setOnClickListener { box.toggle() }
        r.contentDescription = title
        return r
    }

    private fun userCard(ui: Ui): View {
        val p = ui.p
        val box = CheckBox(ui, c.createUser) { c.createUser = it; refresh() }
        val head = ui.row(12f, ui.fill(ui.col(4f, ui.text("Crear el usuario de una vez", 15f, 600, lineMult = 1.15f),
            ui.text("Escribe aquí el usuario y la contraseña, y el instalador los crea sin preguntar.", 13f, 400, p.text2, 1.2f))), box)
        head.gravity = Gravity.TOP
        head.isClickable = true
        head.setOnClickListener { box.toggle() }
        head.contentDescription = "Crear el usuario de una vez"
        val card = ui.col(14f, head)
        if (c.createUser) {
            val fields = ui.col(12f, ui.hline())
            val name = field(ui, c.userName, false) { c.userName = it }
            name.filters = arrayOf(InputFilter.LengthFilter(20))
            ui.add(fields, labeled(ui, "Nombre de usuario", name))
            ui.add(fields, notice(ui, "ic_warning", p.dangerSoft, p.danger,
                "Antes de escribirla: la contraseña queda escrita en la memoria USB, en el archivo que lee el instalador, hasta que se instalen los equipos que pongas abajo. Mientras tanto, cualquiera que tenga la memoria la puede ver."), 12f)
            val pass = field(ui, c.password, !showPassword) { c.password = it }
            val show = ui.text(if (showPassword) "Ocultar" else "Mostrar", 14f, 600, p.accent)
            show.gravity = Gravity.CENTER
            ui.pad(show, 14f, 0f)
            ui.pressable(show, ui.shape(Color.TRANSPARENT, 12f, p.border), 12f)
            show.layoutParams = LinearLayout.LayoutParams(-2, ui.dp(48))
            show.setOnClickListener {
                showPassword = !showPassword
                pass.inputType = InputType.TYPE_CLASS_TEXT or if (showPassword) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD
                pass.typeface = Fonts.get(a, 500)
                pass.setSelection(pass.text.length)
                show.text = if (showPassword) "Ocultar" else "Mostrar"
            }
            ui.add(fields, labeled(ui, "Contraseña", ui.row(8f, ui.fill(pass), show)), 12f)
            ui.add(fields, ui.hline(), 12f)
            ui.add(fields, counterRow(ui), 12f)
            ui.add(fields, notice(ui, "ic_info", p.soft, p.accent,
                "Deja la memoria puesta hasta que Windows arranque por primera vez. Ahí resta un equipo del contador. Si la sacas antes, ese equipo no cuenta y la contraseña sigue en la memoria."), 10f)
            ui.add(card, fields, 0f)
        }
        ui.pad(card, 16f)
        card.background = ui.card()
        return card
    }

    private fun labeled(ui: Ui, label: String, v: View): View = ui.col(6f, ui.text(label, 13f, 600, ui.p.text2), v)

    private fun field(ui: Ui, value: String, password: Boolean, onChange: (String) -> Unit): EditText {
        val p = ui.p
        val e = EditText(a)
        e.setSingleLine(true)
        e.inputType = InputType.TYPE_CLASS_TEXT or if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        e.setText(value)
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        e.typeface = Fonts.get(a, 500)
        e.setTextColor(p.text)
        e.setHintTextColor(p.text2)
        e.background = ui.shape(p.bg, 12f, p.line)
        e.setPadding(ui.dp(14), 0, ui.dp(14), 0)
        e.layoutParams = LinearLayout.LayoutParams(-1, ui.dp(48))
        e.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { onChange(s?.toString() ?: "") }
        })
        return e
    }

    private fun counterRow(ui: Ui): View {
        val p = ui.p
        val value = ui.text(c.installs.toString(), 17f, 600)
        value.gravity = Gravity.CENTER
        value.layoutParams = LinearLayout.LayoutParams(ui.dp(48), ui.dp(48))
        fun step(label: String, desc: String, d: Int): TextView {
            val t = ui.text(label, 20f, 600, p.accent)
            t.gravity = Gravity.CENTER
            t.layoutParams = LinearLayout.LayoutParams(ui.dp(44), ui.dp(48))
            ui.pressable(t, ui.shape(Color.TRANSPARENT, 12f), 12f)
            t.contentDescription = desc
            t.setOnClickListener {
                c.installs = (c.installs + d).coerceIn(1, 999)
                value.text = c.installs.toString()
                value.contentDescription = "${c.installs} equipos"
            }
            return t
        }
        val stepper = ui.row(0f, step("−", "Uno menos", -1), value, step("+", "Uno más", 1))
        stepper.background = ui.shape(Color.TRANSPARENT, 12f, p.line)
        val r = ui.row(12f, ui.fill(ui.col(4f, ui.text("¿Cuántos equipos vas a instalar?", 15f, 600, lineMult = 1.15f),
            ui.text("Al terminar el último, la memoria borra la contraseña sola.", 13f, 400, p.text2, 1.2f))), stepper)
        return r
    }

    private fun notice(ui: Ui, icon: String, bg: Int, tint: Int, text: String): View {
        val iv = ui.icon(icon, 18f, tint)
        (iv.layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(1)
        val r = ui.row(10f, iv, ui.fill(ui.text(text, 13f, 400, ui.p.text, 1.25f)))
        r.gravity = Gravity.TOP
        ui.pad(r, 12f)
        r.background = ui.shape(bg, 12f)
        return r
    }
}
