package com.enzohenr.bridge.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import com.enzohenr.bridge.BridgeTheme

/** Una pestaña de la pantalla principal. */
interface Tab {
    val title: String
    val view: View
    /** Vuelve a dibujar con los datos actuales. */
    fun refresh()
    fun onShow() {}
    fun onHide() {}
    fun close() {}
}

/** Piezas de interfaz comunes (mismo estilo que NavBie: tarjetas oscuras, acento verde agua). */
class Ui(val a: Activity, theme: BridgeTheme = BridgeTheme.MINT) {
    val bg = Color.parseColor(theme.bg)
    val card = Color.parseColor(theme.card)
    val fieldColor = Color.parseColor(theme.field)
    val accent = Color.parseColor(theme.accent)
    val action = Color.parseColor(theme.action)
    val onAction = Color.parseColor(theme.onAction)
    val amber = Color.parseColor(theme.amber)
    val white = Color.parseColor(theme.text)
    val grey = Color.parseColor(theme.muted)
    val red = Color.parseColor(theme.stop)
    val green = Color.parseColor("#A4D4B6")
    val mintSurface = Color.parseColor(theme.selection)
    val amberSurface = Color.parseColor(theme.amberSurface)
    val edge = Color.parseColor(theme.edge)

    internal fun icon(glyph: Glyph, color: Int = accent, size: Int = 22) = BridgeIcon(glyph, color, dp(size))

    internal fun iconTile(glyph: Glyph, size: Int = 46, iconSize: Int = 24) = ImageView(a).apply {
        background = filled(mintSurface, 12)
        setImageDrawable(icon(glyph, size = iconSize))
        scaleType = ImageView.ScaleType.CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)).apply { marginEnd = dp(12) }
    }

    fun surface(color: Int, border: Int = edge, radius: Int = 16) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), border)
    }

    fun dp(n: Int) = (n * a.resources.displayMetrics.density).toInt()

    fun filled(color: Int, radius: Int = 12) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    fun stroke(color: Int, radius: Int = 12) = GradientDrawable().apply {
        setColor(Color.TRANSPARENT); cornerRadius = dp(radius).toFloat(); setStroke(dp(2), color)
    }

    fun text(size: Float, color: Int = white, bold: Boolean = false, s: String = "") = TextView(a).apply {
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        text = s
    }

    fun title(s: String) = text(18f, accent, bold = true, s = s).apply { setPadding(0, 0, 0, dp(6)) }

    fun label(s: String) = text(13f, grey, s = s).apply { setPadding(0, dp(12), 0, dp(4)) }

    fun hint(s: String) = text(13f, grey, s = s)

    fun mono(size: Float = 12f) = text(size, grey).apply { typeface = Typeface.MONOSPACE }

    fun column(vararg views: View) = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        views.forEach { addView(it) }
    }

    fun row(vararg views: View) = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        views.forEach { addView(it) }
    }

    fun card(vararg views: View) = column(*views).apply {
        background = filled(card, 16)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }

    fun field(value: String, hint: String = "", password: Boolean = false, number: Boolean = false) = EditText(a).apply {
        setText(value)
        this.hint = hint
        setTextColor(white)
        setHintTextColor(grey)
        textSize = 15f
        isSingleLine = true
        background = filled(fieldColor)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        if (password) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        if (number) inputType = InputType.TYPE_CLASS_NUMBER
    }

    fun full(top: Int = 8) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(top) }

    fun weight(top: Int = 8, end: Int = 0) = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        .apply { topMargin = dp(top); marginEnd = dp(end) }

    fun primary(s: String, onClick: () -> Unit) = Button(a).apply {
        text = s
        textSize = 17f
        setTypeface(typeface, Typeface.BOLD)
        stateListAnimator = null
        setTextColor(onAction)
        background = filled(action, 24)
        minHeight = dp(54)
        layoutParams = full(10)
        setOnClickListener { onClick() }
    }

    fun secondary(s: String, color: Int = accent, onClick: () -> Unit) = Button(a).apply {
        text = s
        isAllCaps = false
        stateListAnimator = null
        setTextColor(color)
        background = filled(fieldColor)
        layoutParams = full(8)
        setOnClickListener { onClick() }
    }

    fun outline(s: String, color: Int, onClick: () -> Unit) = Button(a).apply {
        text = s
        isAllCaps = false
        stateListAnimator = null
        setTextColor(color)
        background = stroke(color)
        layoutParams = full(10)
        setOnClickListener { onClick() }
    }

    /** Botón tipo "chip": relleno si está elegido. */
    fun chip(s: String, color: Int, selected: Boolean, onClick: () -> Unit) = Button(a).apply {
        text = s
        isAllCaps = false
        stateListAnimator = null
        textSize = 13f
        setTextColor(if (selected) bg else color)
        background = if (selected) filled(color) else stroke(color)
        minHeight = dp(40)
        minimumHeight = dp(40)
        setOnClickListener { onClick() }
    }

    fun link(s: String, onClick: () -> Unit) = TextView(a).apply {
        text = s
        textSize = 14f
        setTextColor(accent)
        setPadding(0, dp(10), dp(24), dp(6))
        setOnClickListener { onClick() }
    }

    /** Título que pliega / despliega [target]. */
    fun fold(label: String, target: View, color: Int = accent) = text(16f, color, bold = true).apply {
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(40)
        fun paint() { text = (if (target.visibility == View.VISIBLE) "▾  " else "▸  ") + label }
        paint()
        setOnClickListener {
            target.visibility = if (target.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            paint()
        }
    }

    fun toast(s: String) = Toast.makeText(a, s, Toast.LENGTH_LONG).show()
}
