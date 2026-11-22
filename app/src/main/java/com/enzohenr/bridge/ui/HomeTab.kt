package com.enzohenr.bridge.ui

import android.view.View
import com.enzohenr.bridge.App
import com.enzohenr.bridge.BridgeService
import com.enzohenr.bridge.EventLog
import com.enzohenr.bridge.Level
import com.enzohenr.bridge.Settings

/** Inicio: estado del puente, Encender/Apagar y Cortar todo. */
class HomeTab(private val ui: Ui, private val settings: Settings, private val openSettings: () -> Unit) : Tab {
    override val title = "Inicio"

    private val status = ui.text(24f, bold = true)
    private val detail = ui.text(14f, ui.grey).apply { setPadding(0, ui.dp(2), 0, ui.dp(4)) }
    private val main = ui.primary("") { toggle() }
    private val cut = ui.outline("Cortar todo", ui.red) { cutAll() }
    private val summary = ui.text(14f, ui.grey)
    private val warnings = ui.text(14f, ui.amber)

    override val view: View = ui.column(
        ui.card(status, detail, main, cut),
        ui.card(ui.title("Resumen"), summary, warnings),
    )

    private fun toggle() {
        if (settings.on) {
            settings.on = false
            BridgeService.stop(ui.a)
        } else {
            if (!settings.hasToken) {
                ui.toast("Primero guarda el token en Ajustes")
                openSettings()
                return
            }
            settings.on = true
            BridgeService.start(ui.a)
        }
        refresh()
    }

    private fun cutAll() {
        val n = App.devices.downgradeAll()
        settings.on = false
        BridgeService.stop(ui.a)
        EventLog.add("info", "CORTAR TODO desde la app ($n aparato(s) bajaron a Escuchar)")
        ui.toast("Puente apagado. $n aparato(s) bajaron a Escuchar")
        refresh()
    }

    override fun refresh() {
        val on = settings.on
        status.text = if (on) "● ${BridgeService.state}" else "○ Apagado"
        status.setTextColor(if (on) ui.accent else ui.white)
        detail.text = if (on) "Claude puede mandar comandos; cada aparato responde según su nivel."
        else "Claude no puede mandar nada. Enciéndelo cuando vayan a trabajar."
        main.text = if (on) "APAGAR PUENTE" else "ENCENDER PUENTE"
        val all = App.devices.all()
        val inter = all.count { it.level == Level.INTERACTUAR }
        val listen = all.count { it.level == Level.ESCUCHAR }
        cut.visibility = if (on || inter > 0) View.VISIBLE else View.GONE
        summary.text = "Aparatos conocidos: ${all.size}\nEn Escuchar: $listen · En Interactuar: $inter"
        val w = ArrayList<String>()
        if (!settings.hasToken) w += "Falta el token de GitHub (Ajustes)."
        if (inter > 0) w += "Hay $inter aparato(s) en Interactuar: Claude puede enviarles comandos."
        warnings.text = w.joinToString("\n")
        warnings.visibility = if (w.isEmpty()) View.GONE else View.VISIBLE
    }
}
