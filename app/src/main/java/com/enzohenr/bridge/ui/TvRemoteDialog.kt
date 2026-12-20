package com.enzohenr.bridge.ui

import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.widget.Button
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
        val body = ui.column(ui.hint(profile.brand + " · " + profile.family), status).apply {
            setPadding(ui.dp(18), ui.dp(4), ui.dp(18), ui.dp(12))
        }
        fun group(title: String, vararg rows: List<TvKey>) {
            val available = rows.map { row -> row.filter { it in profile.keys } }.filter { it.isNotEmpty() }
            if (available.isEmpty()) return
            val section = ui.card(ui.label(title)).apply { background = ui.surface(ui.card) }
            for (row in available) {
                val controls = ui.row().apply { gravity = Gravity.CENTER }
                row.forEach { key -> controls.addView(button(key, row.size > 1)) }
                section.addView(controls)
            }
            body.addView(section)
        }
        group("Navegación", listOf(TvKey.MENU, TvKey.BACK), listOf(TvKey.UP), listOf(TvKey.LEFT, TvKey.OK, TvKey.RIGHT), listOf(TvKey.DOWN))
        group("Sonido", listOf(TvKey.VOL_DOWN, TvKey.VOL_UP), listOf(TvKey.MUTE))
        group("Energía", listOf(TvKey.POWER_ON, TvKey.STANDBY))
        dialog = AlertDialog.Builder(ui.a)
            .setTitle("Control remoto")
            .setView(ScrollView(ui.a).apply { addView(body) })
            .setNegativeButton("Cerrar", null)
            .show()
        refresh()
    }

    private fun button(key: TvKey, distributed: Boolean): Button {
        val visible = when (key) {
            TvKey.UP -> "↑"; TvKey.DOWN -> "↓"; TvKey.LEFT -> "←"; TvKey.RIGHT -> "→"; else -> key.label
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
            layoutParams = if (distributed) ui.weight(4, 4)
            else android.widget.LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(4) }
        }
        buttons += b
        return b
    }

    private fun refresh() {
        val allowed = demo || App.devices.level(device.id) == Level.INTERACTUAR
        buttons.forEach { it.isEnabled = !busy && allowed }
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
                status.text = key.label + " · " + result.message
                refresh()
            }
        }
    }
}
