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

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Fuentes Geist (OFL) desde assets. */
object Fonts {
    private val cache = HashMap<Int, Typeface>()
    fun get(c: Context, weight: Int): Typeface = cache.getOrPut(weight) {
        val file = when {
            weight >= 700 -> "Geist-Bold.ttf"
            weight >= 600 -> "Geist-SemiBold.ttf"
            weight >= 500 -> "Geist-Medium.ttf"
            else -> "Geist-Regular.ttf"
        }
        try { Typeface.createFromAsset(c.assets, "fonts/$file") } catch (e: Exception) { Typeface.DEFAULT }
    }
}

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/** Pequeño ayudante para armar pantallas con vistas normales de Android. */
class Ui(val ctx: Context, val p: Palette) {
    private val density = ctx.resources.displayMetrics.density
    fun dp(v: Float): Int = Math.round(v * density)
    fun dp(v: Int): Int = dp(v.toFloat())

    fun text(s: CharSequence, size: Float, weight: Int = 400, color: Int = p.text, lineMult: Float = 1f): TextView {
        val t = TextView(ctx)
        t.text = s
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        t.typeface = Fonts.get(ctx, weight)
        t.setTextColor(color)
        t.includeFontPadding = false
        if (lineMult != 1f) t.setLineSpacing(0f, lineMult)
        return t
    }

    fun oneLine(t: TextView): TextView { t.setSingleLine(true); t.ellipsize = TextUtils.TruncateAt.MIDDLE; return t }

    /** Rótulo pequeño en mayúsculas con el color de acento. */
    fun eyebrow(s: String, color: Int = p.accent): TextView {
        val t = text(s.uppercase(), 13f, 600, color)
        t.letterSpacing = 0.06f
        return t
    }

    fun shape(color: Int, radius: Float, stroke: Int = 0, strokeW: Float = 1f): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(radius).toFloat()
        if (stroke != 0) g.setStroke(dp(strokeW).coerceAtLeast(1), stroke)
        return g
    }

    fun oval(color: Int, stroke: Int = 0, strokeW: Float = 2f): GradientDrawable {
        val g = GradientDrawable()
        g.shape = GradientDrawable.OVAL
        g.setColor(color)
        if (stroke != 0) g.setStroke(dp(strokeW), stroke)
        return g
    }

    /** Fondo con efecto al tocar. */
    fun pressable(v: View, content: Drawable, radius: Float, rippleColor: Int = if (p.dark) 0x33FFFFFF else 0x1F1C1714) {
        val mask = shape(Color.WHITE, radius)
        v.background = RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
        v.isClickable = true
        v.isFocusable = true
    }

    fun card(radius: Float = 16f, bg: Int = p.surface, stroke: Int = p.border, strokeW: Float = 1f) = shape(bg, radius, stroke, strokeW)

    fun icon(name: String, sizeDp: Float, tint: Int): ImageView {
        val iv = ImageView(ctx)
        iv.setImageDrawable(drawable(name, tint))
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        iv.layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        return iv
    }

    fun drawable(name: String, tint: Int? = null): Drawable? {
        val id = ctx.resources.getIdentifier(name, "drawable", ctx.packageName)
        if (id == 0) return null
        val d = ctx.getDrawable(id)?.mutate() ?: return null
        if (tint != null) d.setTint(tint)
        return d
    }

    /** Ícono dentro de un cuadro redondeado de color suave. */
    fun iconTile(name: String, box: Float, iconSize: Float, bg: Int = p.soft, tint: Int = p.accent, radius: Float = 14f): FrameLayout {
        val f = FrameLayout(ctx)
        f.background = shape(bg, radius)
        val iv = icon(name, iconSize, tint)
        f.addView(iv, FrameLayout.LayoutParams(dp(iconSize), dp(iconSize), Gravity.CENTER))
        f.layoutParams = LinearLayout.LayoutParams(dp(box), dp(box))
        return f
    }

    fun col(gapDp: Float = 0f, vararg views: View): LinearLayout {
        val l = LinearLayout(ctx)
        l.orientation = LinearLayout.VERTICAL
        for (v in views) add(l, v, gapDp)
        return l
    }

    fun row(gapDp: Float = 0f, vararg views: View): LinearLayout {
        val l = LinearLayout(ctx)
        l.orientation = LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER_VERTICAL
        for (v in views) add(l, v, gapDp)
        return l
    }

    /** Agrega [v] dejando [gapDp] de separación con la vista anterior. */
    fun add(parent: LinearLayout, v: View, gapDp: Float = 0f): View {
        val lp = (v.layoutParams as? LinearLayout.LayoutParams) ?: if (parent.orientation == LinearLayout.VERTICAL)
            LinearLayout.LayoutParams(MATCH, WRAP) else LinearLayout.LayoutParams(WRAP, WRAP)
        if (parent.childCount > 0) {
            if (parent.orientation == LinearLayout.VERTICAL) lp.topMargin += dp(gapDp) else lp.leftMargin += dp(gapDp)
        }
        parent.addView(v, lp)
        return v
    }

    fun pad(v: View, l: Float, t: Float = l, r: Float = l, b: Float = t): View { v.setPadding(dp(l), dp(t), dp(r), dp(b)); return v }

    fun <T : View> lp(v: T, w: Int, h: Int, weight: Float = 0f): T {
        v.layoutParams = LinearLayout.LayoutParams(w, h, weight)
        return v
    }

    fun fill(v: View): View = lp(v, 0, WRAP, 1f)

    fun spacer(): View = lp(View(ctx), MATCH, 0, 1f)

    fun hline(): View { val v = View(ctx); v.setBackgroundColor(p.border); v.layoutParams = LinearLayout.LayoutParams(MATCH, dp(1).coerceAtLeast(1)); return v }

    enum class Btn { PRIMARY, DANGER, OUTLINE }

    fun button(label: String, kind: Btn = Btn.PRIMARY, height: Float = 56f, onClick: () -> Unit): TextView {
        val t = text(label, if (kind == Btn.PRIMARY) 17f else 16f, 600, if (kind == Btn.OUTLINE) p.text else p.onButton)
        t.gravity = Gravity.CENTER
        val bg = when (kind) {
            Btn.PRIMARY -> shape(p.button, 16f)
            Btn.DANGER -> shape(p.buttonDanger, 16f)
            Btn.OUTLINE -> shape(Color.TRANSPARENT, 16f, p.border)
        }
        pressable(t, bg, 16f, if (kind == Btn.OUTLINE) (if (p.dark) 0x33FFFFFF else 0x1F1C1714) else 0x40FFFFFF)
        t.layoutParams = LinearLayout.LayoutParams(MATCH, dp(height))
        t.setOnClickListener { onClick() }
        return t
    }

    fun enable(v: View, on: Boolean) {
        v.isEnabled = on
        v.alpha = if (on) 1f else 0.45f
    }

    /** Barra superior con botón de volver y título. */
    fun topBar(title: String, onBack: () -> Unit): LinearLayout {
        val back = FrameLayout(ctx)
        back.contentDescription = "Volver"
        pressable(back, shape(Color.TRANSPARENT, 12f), 12f)
        back.addView(icon("ic_back", 24f, p.text), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        back.layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        back.setOnClickListener { onBack() }
        val r = row(8f, back, text(title, 22f, 700))
        pad(r, 12f, 16f, 12f, 4f)
        return r
    }

    /** Fila "etiqueta ........ valor" de las tarjetas de detalle. */
    fun kv(label: String, value: String, valueColor: Int = p.text, size: Float = 15f): LinearLayout {
        val v = text(value, size, 600, valueColor)
        v.gravity = Gravity.END
        val l = text(label, size, 400, p.text2)
        val r = row(12f, l, v)
        (v.layoutParams as LinearLayout.LayoutParams).apply { width = 0; weight = 1f }
        r.gravity = Gravity.TOP
        return r
    }

    fun section(title: String, vararg content: View): LinearLayout {
        val c = col(10f, text(title, 13f, 600, p.text2), *content)
        pad(c, 20f, 12f, 20f, 12f)
        return c
    }
}

/** Casilla de verificación dibujada con los colores de la app. */
class CheckBox(private val ui: Ui, checked: Boolean, private val onChange: (Boolean) -> Unit) : FrameLayout(ui.ctx) {
    private val mark = ui.icon("ic_check", 16f, Color.WHITE)
    var checked = checked
        set(v) { field = v; paint(true) }

    init {
        addView(mark, LayoutParams(ui.dp(16), ui.dp(16), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(ui.dp(22), ui.dp(22))
        paint(false)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun toggle() { checked = !checked; onChange(checked) }

    private fun paint(animate: Boolean) {
        background = if (checked) ui.shape(ui.p.accent, 6f) else ui.shape(Color.TRANSPARENT, 6f, ui.p.line, 2f)
        mark.visibility = if (checked) VISIBLE else INVISIBLE
        if (animate && checked) {
            mark.scaleX = 0.5f; mark.scaleY = 0.5f
            mark.animate().scaleX(1f).scaleY(1f).setDuration(160).setInterpolator(DecelerateInterpolator()).start()
        }
    }
}

/** Botón de opción redondo. */
class RadioDot(private val ui: Ui, checked: Boolean) : View(ui.ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var checked = checked
        set(v) { field = v; invalidate() }

    init { layoutParams = LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)) }

    override fun onDraw(c: Canvas) {
        val r = width / 2f
        val sw = ui.dp(2).toFloat()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = sw
        paint.color = if (checked) ui.p.accent else ui.p.line
        c.drawCircle(r, r, r - sw / 2, paint)
        if (checked) {
            paint.style = Paint.Style.FILL
            c.drawCircle(r, r, r * 0.45f, paint)
        }
    }
}

/** Barra de avance con esquinas redondas que se mueve suave. */
class Bar(private val ui: Ui) : View(ui.ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var shown = 0f
    private var anim: ValueAnimator? = null

    fun set(fraction: Float, animate: Boolean = true) {
        val target = fraction.coerceIn(0f, 1f)
        anim?.cancel()
        if (!animate) { shown = target; invalidate(); return }
        val a = ValueAnimator.ofFloat(shown, target)
        a.duration = 300
        a.addUpdateListener { shown = it.animatedValue as Float; invalidate() }
        a.start()
        anim = a
    }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        rect.set(0f, 0f, width.toFloat(), h)
        paint.color = ui.p.surface2
        c.drawRoundRect(rect, h / 2, h / 2, paint)
        if (shown > 0f) {
            rect.set(0f, 0f, maxOf(h, width * shown), h)
            paint.color = ui.p.button
            c.drawRoundRect(rect, h / 2, h / 2, paint)
        }
    }
}
