package com.enzohenr.bridge.ui

import android.view.View

/** Explorar: llega completa en la v0.4.1. */
class ExploreTab(private val ui: Ui) : Tab {
    override val title = "Explorar"
    override val view: View = ui.column(
        ui.card(
            ui.title("Explorar"),
            ui.hint("Pruebas automáticas y de usuario por tipo de aparato, niveles de riesgo, Marcar y consola. Llega en la v0.4.1."),
        ),
    )
    override fun refresh() {}
}
