package com.enzohenr.bridge.ui

import android.content.Intent
import android.view.View
import com.enzohenr.bridge.EventLog

/** Registro: lo último que pasó en el puente (lo más nuevo arriba). */
class LogTab(private val ui: Ui) : Tab {
    override val title = "Registro"
    private val log = ui.mono()

    override val view: View = ui.column(
        ui.card(
            ui.title("Registro"),
            ui.hint("Comandos, respuestas, bloqueos y cambios de permiso. Se guarda completo en el celular."),
            ui.link("Compartir") { share() },
            log,
        ),
    )

    override fun refresh() {
        val crash = com.enzohenr.bridge.App.lastCrash()?.lineSequence()?.take(6)?.joinToString("\n")
        log.text = (if (crash != null) "ÚLTIMO CIERRE INESPERADO:\n$crash\n\n" else "") + EventLog.recentLines().asReversed().joinToString("\n").ifEmpty { "(vacío)" }
    }

    private fun share() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Registro Bridge")
            putExtra(Intent.EXTRA_TEXT, EventLog.recentLines().joinToString("\n"))
        }
        ui.a.startActivity(Intent.createChooser(send, "Compartir registro"))
    }
}
