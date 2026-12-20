package com.enzohenr.bridge.ui

import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Space
import android.widget.ScrollView
import com.enzohenr.bridge.App
import com.enzohenr.bridge.Device
import com.enzohenr.bridge.Level
import com.enzohenr.bridge.TvKey
import com.enzohenr.bridge.TvOutcome
import com.enzohenr.bridge.TvProfile
import kotlin.concurrent.thread

/** The layout uses semantic buttons; it never knows the TV protocol or codes. */
internal class TvRemoteDialog(
    private val ui: Ui,
    private val device: Device,
    private val profile: TvProfile,
    private val demo: Boolean,
) {
    private val buttons = ArrayList<Button>()
    private val status = ui.hint(if (demo) "Modo ejemplo · no envía órdenes." else "Wi-Fi local · no usa el buzón de GitHub.").apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        setPadding(0, ui.dp(8), 0, ui.dp(8))
    }
    private lateinit var dialog: AlertDialog
    private var busy = false

    fun show() {
        val shell = ui.column().apply {
            background = ui.surface(ui.card, radius = 26)
            setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(12))
            layoutParams = ui.full(0)
        }
        val body = ui.column(ui.hint(profile.brand + " · " + profile.family), status, shell).apply {
            setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(12))
        }
        fun strip(vararg keys: TvKey) {
            val available = keys.filter { it in profile.keys }
            if (available.isEmpty()) return
            val row = ui.row().apply { gravity = Gravity.CENTER }
            available.forEach { row.addView(button(it, directional = false)) }
            shell.addView(row)
        }
        strip(TvKey.POWER_ON, TvKey.SOURCE, TvKey.STANDBY)
        val pad = ui.column().apply {
            gravity = Gravity.CENTER
            setPadding(0, ui.dp(5), 0, ui.dp(5))
            layoutParams = ui.full(4)
        }
        val padSlots = listOf(
            listOf(null, TvKey.UP, null),
            listOf(TvKey.LEFT, TvKey.OK, TvKey.RIGHT),
            listOf(null, TvKey.DOWN, null),
        )
        if (padSlots.flatten().any { it in profile.keys }) {
            for (slots in padSlots) {
                val row = ui.row().apply { gravity = Gravity.CENTER }
                for (key in slots) {
                    if (key != null && key in profile.keys) row.addView(button(key, directional = true))
                    else row.addView(Space(ui.a), LinearLayout.LayoutParams(ui.dp(58), ui.dp(50)))
                }
                pad.addView(row)
            }
            shell.addView(pad)
        }
        strip(TvKey.MENU, TvKey.BACK)
        strip(TvKey.VOL_DOWN, TvKey.MUTE, TvKey.VOL_UP)
        dialog = AlertDialog.Builder(ui.a)
            .setTitle("Control remoto")
            .setView(ScrollView(ui.a).apply { addView(body) })
            .setNegativeButton("Cerrar", null)
            .show()
        refresh()
    }

    private fun button(key: TvKey, directional: Boolean): Button {
        val visible = when (key) {
            TvKey.UP -> "↑"; TvKey.DOWN -> "↓"; TvKey.LEFT -> "←"; TvKey.RIGHT -> "→"
            TvKey.MUTE -> "Silencio"; else -> key.label
        }
        val b = ui.secondary(visible, if (key == TvKey.STANDBY) ui.red else ui.accent) {
            if (key == TvKey.STANDBY && !demo && !busy) {
                AlertDialog.Builder(ui.a).setTitle("¿Apagar la TV?")
                    .setMessage(device.displayName)
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Apagar") { _, _ -> press(key) }.show()
            } else press(key)
        }.apply {
            contentDescription = key.label
            isAllCaps = false
            minHeight = ui.dp(48)
            minimumHeight = ui.dp(48)
            setPadding(ui.dp(4), 0, ui.dp(4), 0)
            textSize = if (directional && key != TvKey.OK) 24f else 13f
            background = ui.surface(
                if (key == TvKey.OK || key == TvKey.SOURCE) ui.mintSurface else ui.fieldColor,
                border = if (key == TvKey.OK || key == TvKey.SOURCE) ui.accent else ui.edge,
                radius = if (directional) 28 else 15,
            )
            layoutParams = if (directional) LinearLayout.LayoutParams(ui.dp(52), ui.dp(48)).apply {
                marginStart = ui.dp(3); marginEnd = ui.dp(3); bottomMargin = ui.dp(2)
            } else LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = ui.dp(3); marginEnd = ui.dp(3); topMargin = ui.dp(5)
            }
        }
        buttons += b
        return b
    }

    private fun refresh() {
        val allowed = demo || App.devices.level(device.id) == Level.INTERACTUAR
        buttons.forEach { it.isEnabled = !busy && allowed; it.alpha = if (it.isEnabled) 1f else 0.52f }
        if (!allowed) status.text = TvOutcome.PERMISSION.message
    }

    private fun press(key: TvKey) {
        if (busy || !dialog.isShowing) return
        if (demo) {
            status.text = "Ejemplo: " + key.label + ". No se envió nada."
            return
        }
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
}
