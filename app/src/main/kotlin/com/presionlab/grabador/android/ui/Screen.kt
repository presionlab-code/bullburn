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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.presionlab.grabador.android.MainActivity

/** Una pantalla de la app. Guarda su estado; la vista se puede volver a armar cuando cambia algo. */
abstract class Screen(val a: MainActivity) {
    abstract fun build(ui: Ui): View
    open fun attached(v: View) {}
    open fun onHide() {}
    open fun onUsbChanged() {}
    open fun onJob() {}
    open fun onUpdate() {}
    /** true si la pantalla se encargó del botón Atrás. */
    open fun onBack(): Boolean = false
    fun refresh() = a.refresh(this)

    /** Contenido con scroll y, si hay, una barra de botones fija abajo. */
    protected fun page(ui: Ui, content: LinearLayout, bottom: View? = null): View {
        val sv = ScrollView(a)
        sv.isFillViewport = true
        sv.isVerticalScrollBarEnabled = false
        sv.overScrollMode = View.OVER_SCROLL_NEVER
        sv.addView(content, FrameLayout.LayoutParams(-1, -2))
        if (bottom == null) return sv
        val outer = LinearLayout(a)
        outer.orientation = LinearLayout.VERTICAL
        outer.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        outer.addView(bottom, LinearLayout.LayoutParams(-1, -2))
        return outer
    }
}

/** "BY PRESIONLAB" con el logo tal cual (tools/art/logo_presionlab.py): no se cambia ni se redibuja a mano. */
fun byPresionLab(ui: Ui, heightDp: Float): View {
    val by = ui.text("BY", heightDp * 0.9f, 500, ui.p.text2)
    by.letterSpacing = 0.1f
    val iv = ImageView(ui.ctx)
    iv.setImageDrawable(ui.drawable(if (ui.p.dark) "logo_presionlab_oscuro" else "logo_presionlab_claro"))
    iv.scaleType = ImageView.ScaleType.FIT_CENTER
    iv.contentDescription = "PRESIONLAB"
    val h = ui.dp(heightDp)
    iv.layoutParams = LinearLayout.LayoutParams(Math.round(h * 13.421f), h)
    return ui.row(6f, by, iv)
}

/** El logo de Bullburn (llama, disco y toro en relieve). */
fun bullburnLogo(ui: Ui, sizeDp: Float): ImageView {
    val iv = ImageView(ui.ctx)
    iv.setImageDrawable(ui.drawable("logo_bullburn"))
    iv.contentDescription = "Bullburn"
    iv.layoutParams = LinearLayout.LayoutParams(ui.dp(sizeDp), ui.dp(sizeDp))
    return iv
}
