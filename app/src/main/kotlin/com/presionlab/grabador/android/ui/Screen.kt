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

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.view.Gravity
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

/** El logo de PresionLAB, tal cual viene en su archivo (no se cambia ni se redibuja). */
object PresionLabLogo {
    private var bmp: Bitmap? = null

    private fun bitmap(a: MainActivity): Bitmap? {
        bmp?.let { return it }
        return try {
            a.assets.open("presionlab/presionlab-logo-horizontal.png").use { s ->
                val o = BitmapFactory.Options()
                o.inSampleSize = 2
                BitmapFactory.decodeStream(s, null, o)
            }.also { bmp = it }
        } catch (e: Exception) { null }
    }

    /**
     * El archivo tiene letras oscuras sobre fondo transparente; en modo oscuro se
     * pone sobre una placa clara para que se lea sin tocar sus colores.
     */
    fun view(a: MainActivity, ui: Ui, heightDp: Float): View {
        val iv = ImageView(a)
        iv.contentDescription = "PresionLAB"
        iv.adjustViewBounds = true
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        val b = bitmap(a)
        if (b != null) iv.setImageBitmap(b)
        val h = ui.dp(heightDp)
        val w = if (b != null) h * b.width / b.height else h * 4
        if (!ui.p.dark) { iv.layoutParams = LinearLayout.LayoutParams(w, h); return iv }
        val plate = FrameLayout(a)
        plate.background = ui.shape(Color.parseColor("#F7F5F3"), 5f)
        plate.addView(iv, FrameLayout.LayoutParams(w, h, Gravity.CENTER))
        plate.layoutParams = LinearLayout.LayoutParams(w, h)
        return plate
    }
}

/** El logo de Bullburn (llama, disco y toro en relieve). */
fun bullburnLogo(ui: Ui, sizeDp: Float): ImageView {
    val iv = ImageView(ui.ctx)
    iv.setImageDrawable(ui.drawable("logo_bullburn"))
    iv.contentDescription = "Bullburn"
    iv.layoutParams = LinearLayout.LayoutParams(ui.dp(sizeDp), ui.dp(sizeDp))
    return iv
}
