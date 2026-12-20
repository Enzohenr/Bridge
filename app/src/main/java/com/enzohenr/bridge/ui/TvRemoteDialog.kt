package com.enzohenr.bridge.ui

import android.app.AlertDialog
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.enzohenr.bridge.App
import com.enzohenr.bridge.Device
import com.enzohenr.bridge.Level
import com.enzohenr.bridge.TvKey
import com.enzohenr.bridge.TvOutcome
import com.enzohenr.bridge.TvProfile
import kotlin.concurrent.thread

/** Only semantic buttons are drawn here. Transport, profile and permission checks remain separate. */
internal class TvRemoteDialog(
    private val ui: Ui,
    private val device: Device,
    private val profile: TvProfile,
    private val demo: Boolean,
) {
    private val buttons = ArrayList<Button>()
    private val status = ui.hint(if (demo) "Modo ejemplo · no envía órdenes." else "Listo para usar por Wi-Fi local.").apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        setPadding(0, ui.dp(12), 0, 0)
    }
    private lateinit var dialog: Dialog
    private var busy = false

    fun show() {
        val body = ui.column().apply { setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(22)) }
        val grip = View(ui.a).apply {
            background = ui.filled(ui.edge)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = LinearLayout.LayoutParams(ui.dp(32), ui.dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = ui.dp(11)
            }
        }
        body.addView(grip)
        val title = ui.text(23f, ui.white, bold = true, s = device.displayName).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            isAccessibilityHeading = true
        }
        val subtitle = ui.hint("${profile.brand} · ${profile.family} · Wi-Fi local")
        val identity = ui.column(ui.text(11f, ui.accent, bold = true, s = "MANDO DE TV"), title, subtitle).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val dismiss = ui.secondary("×") { dialog.dismiss() }.apply {
            contentDescription = "Cerrar mando"
            textSize = 25f
            setPadding(0, 0, 0, 0)
            background = touchSurface(ui.card, ui.edge, 26)
            layoutParams = LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)).apply { marginStart = ui.dp(8) }
        }
        val header = ui.row(identity, dismiss).apply {
            gravity = Gravity.TOP
            layoutParams = ui.full(0)
        }
        body.addView(header)

        strip(body, 18, TvKey.POWER_ON, TvKey.SOURCE, TvKey.STANDBY)
        ring()?.let { body.addView(it) }
        strip(body, 11, TvKey.MENU, TvKey.BACK)
        sound(body)
        body.addView(status)

        val maxHeight = (ui.a.resources.displayMetrics.heightPixels * .89f).toInt()
        val scroll = object : ScrollView(ui.a) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val available = View.MeasureSpec.getSize(heightMeasureSpec)
                val cap = if (available > 0) minOf(available, maxHeight) else maxHeight
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST))
            }
        }.apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            background = ui.surface(ui.bg, ui.edge, radius = 30)
            addView(body)
        }
        dialog = Dialog(ui.a).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(scroll)
            setCanceledOnTouchOutside(true)
        }
        dialog.show()
        val window = dialog.window
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window?.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        window?.setDimAmount(.62f)
        window?.setLayout(minOf(ui.a.resources.displayMetrics.widthPixels, ui.dp(460)), LinearLayout.LayoutParams.WRAP_CONTENT)
        refresh()
    }

    private fun strip(host: LinearLayout, top: Int, vararg keys: TvKey) {
        val available = keys.filter { it in profile.keys }
        if (available.isEmpty()) return
        val row = ui.row().apply { gravity = Gravity.CENTER; layoutParams = ui.full(top) }
        available.forEachIndexed { i, key ->
            row.addView(button(key).apply {
                layoutParams = ui.weight(0, if (i < available.lastIndex) 8 else 0)
            })
        }
        host.addView(row)
    }

    private fun ring(): FrameLayout? {
        val positions = listOf(
            TvKey.UP to (Gravity.TOP or Gravity.CENTER_HORIZONTAL), TvKey.DOWN to (Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL),
            TvKey.LEFT to (Gravity.START or Gravity.CENTER_VERTICAL), TvKey.RIGHT to (Gravity.END or Gravity.CENTER_VERTICAL),
            TvKey.OK to Gravity.CENTER,
        ).filter { it.first in profile.keys }
        if (positions.isEmpty()) return null
        return FrameLayout(ui.a).apply {
            layoutParams = LinearLayout.LayoutParams(ui.dp(210), ui.dp(210)).apply {
                gravity = Gravity.CENTER_HORIZONTAL; topMargin = ui.dp(21); bottomMargin = ui.dp(8)
            }
            background = ui.surface(ui.mintSurface, ui.edge, radius = 105)
            for ((key, anchor) in positions) {
                addView(button(key, direction = true).apply {
                    val side = ui.dp(if (key == TvKey.OK) 64 else 54)
                    layoutParams = FrameLayout.LayoutParams(side, side, anchor).apply { setMargins(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4)) }
                })
            }
        }
    }

    private fun sound(host: LinearLayout) {
        val volume = listOf(TvKey.VOL_DOWN, TvKey.VOL_UP).filter { it in profile.keys }
        val hasMute = TvKey.MUTE in profile.keys
        if (volume.isEmpty() && !hasMute) return
        val audio = ui.row().apply { gravity = Gravity.CENTER; layoutParams = ui.full(10) }
        if (volume.isNotEmpty()) {
            val rocker = ui.row().apply {
                background = ui.surface(ui.card, ui.edge, radius = 17)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.5f).apply {
                    marginEnd = ui.dp(if (hasMute) 8 else 0)
                }
            }
            fun add(key: TvKey, symbol: String) {
                if (key in volume) rocker.addView(button(key, direction = true, overrideLabel = symbol).apply {
                    layoutParams = LinearLayout.LayoutParams(ui.dp(48), ui.dp(48))
                })
            }
            add(TvKey.VOL_DOWN, "−")
            rocker.addView(ui.text(11f, ui.grey, bold = true, s = "Volumen").apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            })
            add(TvKey.VOL_UP, "+")
            audio.addView(rocker)
        }
        if (hasMute) audio.addView(button(TvKey.MUTE).apply { layoutParams = ui.weight(0) })
        host.addView(audio)
    }

    private fun touchSurface(fill: Int, edge: Int, radius: Int): Drawable {
        val tint = Color.argb(57, Color.red(ui.accent), Color.green(ui.accent), Color.blue(ui.accent))
        val base = ui.surface(fill, edge, radius)
        return RippleDrawable(ColorStateList.valueOf(tint), base, ui.filled(Color.WHITE, radius))
    }

    private fun button(key: TvKey, direction: Boolean = false, overrideLabel: String? = null): Button {
        val angles = mapOf(TvKey.UP to 0f, TvKey.RIGHT to 90f, TvKey.DOWN to 180f, TvKey.LEFT to 270f)
        val arrow = angles[key]
        val label = overrideLabel ?: when {
            arrow != null -> ""
            key == TvKey.MUTE -> "Silencio"
            else -> key.label
        }
        val color = when (key) { TvKey.STANDBY -> ui.red; TvKey.OK -> ui.onAction; TvKey.SOURCE -> ui.accent; else -> ui.white }
        val b = ui.secondary(label, color) {
            if (key == TvKey.STANDBY && !demo && !busy) {
                AlertDialog.Builder(ui.a).setTitle("¿Apagar la TV?").setMessage(device.displayName)
                    .setNegativeButton("Cancelar", null).setPositiveButton("Apagar") { _, _ -> press(key) }.show()
            } else press(key)
        }.apply {
            contentDescription = key.label
            isAllCaps = false
            minHeight = ui.dp(48); minimumHeight = ui.dp(48)
            gravity = Gravity.CENTER
            textSize = if (overrideLabel != null) 22f else if (key == TvKey.OK) 16f else 13f
            setPadding(ui.dp(4), 0, ui.dp(4), 0)
            background = when {
                key == TvKey.OK -> touchSurface(ui.action, ui.accent, 40)
                direction -> RippleDrawable(ColorStateList.valueOf(Color.argb(55, Color.red(ui.accent), Color.green(ui.accent), Color.blue(ui.accent))), null, ui.filled(Color.WHITE, 32))
                key == TvKey.SOURCE -> touchSurface(ui.mintSurface, ui.accent, 17)
                else -> touchSurface(ui.card, ui.edge, 17)
            }
            if (arrow != null) {
                setCompoundDrawables(null, Chevron(arrow, ui.accent).apply {
                    setBounds(0, 0, ui.dp(20), ui.dp(20))
                }, null, null)
                // Center the single drawable inside the fixed 54dp target.
                setPadding(0, ui.dp(17), 0, 0)
                compoundDrawablePadding = 0
            }
        }
        buttons += b
        return b
    }

    private fun refresh() {
        val allowed = demo || App.devices.level(device.id) == Level.INTERACTUAR
        buttons.forEach { it.isEnabled = !busy && allowed; it.alpha = if (it.isEnabled) 1f else .52f }
        if (!allowed) status.text = TvOutcome.PERMISSION.message
    }

    private fun press(key: TvKey) {
        if (busy || !dialog.isShowing) return
        if (demo) { status.text = "Ejemplo: " + key.label + ". No se envió nada."; return }
        if (App.devices.level(device.id) != Level.INTERACTUAR) { refresh(); return }
        busy = true
        status.text = key.label + " · enviando…"
        refresh()
        thread(name = "tv-remote") {
            val result = App.tvRemote.press(device.id, key)
            ui.a.runOnUiThread {
                if (!dialog.isShowing) return@runOnUiThread
                busy = false
                status.text = if (key == TvKey.SOURCE && result == TvOutcome.OK)
                    "Si ves la lista de entradas, elige con las flechas y pulsa OK."
                else key.label + " · " + result.message
                refresh()
            }
        }
    }

    private class Chevron(private val degrees: Float, tint: Int) : Drawable() {
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint; style = Paint.Style.STROKE; strokeWidth = 1.9f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        override fun draw(canvas: Canvas) {
            if (bounds.isEmpty) return
            val restore = canvas.save()
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.scale(bounds.width() / 20f, bounds.height() / 20f)
            canvas.rotate(degrees, 10f, 10f)
            val shape = Path().apply { moveTo(4.8f, 12.5f); lineTo(10f, 7.5f); lineTo(15.2f, 12.5f) }
            canvas.drawPath(shape, pen)
            canvas.restoreToCount(restore)
        }
        override fun setAlpha(alpha: Int) { pen.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(colorFilter: ColorFilter?) { pen.colorFilter = colorFilter; invalidateSelf() }
        @Deprecated("Legacy Drawable API") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
