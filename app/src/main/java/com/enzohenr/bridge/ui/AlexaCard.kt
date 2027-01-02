package com.enzohenr.bridge.ui

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.Switch
import com.enzohenr.bridge.AlexaDevice
import com.enzohenr.bridge.AlexaKind
import com.enzohenr.bridge.App
import com.enzohenr.bridge.BridgeService
import com.enzohenr.bridge.EventLog
import com.enzohenr.bridge.Settings
import kotlin.concurrent.thread

/**
 * Ajustes → «Aparatos para Alexa»: interruptor, nombres que oye Alexa y la entrada de Roku y Play.
 * Lo que queda encendido solo va en Ajustes, con interruptor (docs/ORDEN_APP.md).
 */
internal class AlexaCard(private val ui: Ui, private val settings: Settings) {
    @Suppress("DEPRECATION")
    private val toggle = Switch(ui.a).apply {
        thumbTintList = ColorStateList.valueOf(ui.accent)
        trackTintList = ColorStateList.valueOf(ui.mintSurface)
        contentDescription = "Aparatos para Alexa"
        setOnCheckedChangeListener { _, on -> if (on != settings.alexaOn) setOn(on) }
    }
    private val status = ui.hint("")
    private val list = ui.column()

    val view: View = ui.card(
        ui.row(
            ui.iconTile(Glyph.AUDIO, 38, 21),
            ui.title("Aparatos para Alexa").apply {
                setPadding(0, 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            },
            toggle,
        ),
        ui.hint("Alexa ve estos nombres como enchufes. Al decirle «Alexa, enciende Tele», Bridge le manda la orden a la tele. " +
            "Solo funciona con el puente encendido y la tele en Interactuar."),
        status,
        list,
        ui.hint("Después de activar o cambiar nombres, dile a Alexa «descubre dispositivos». " +
            "Cualquiera en la casa que hable con Alexa podrá usarlos."),
    )

    private fun setOn(on: Boolean) {
        settings.alexaOn = on
        EventLog.add("info", if (on) "Aparatos para Alexa: activado" else "Aparatos para Alexa: desactivado")
        thread(name = "alexa-switch") {
            val err = when {
                !on -> { App.alexa.stop(); null }
                BridgeService.running -> App.alexa.start()
                else -> null
            }
            err?.let { EventLog.add("error", "Aparatos para Alexa: $it") }
            ui.a.runOnUiThread {
                if (err != null) ui.toast("No se pudo activar: $err")
                refresh()
            }
        }
    }

    fun refresh() {
        toggle.isChecked = settings.alexaOn
        val tv = App.alexa.targetTv()
        status.text = when {
            !settings.alexaOn -> "Apagado."
            App.alexa.running -> "Activo en el Wi-Fi (${App.alexa.bridge.host})." +
                if (tv == null) " Ojo: no hay una tele en Interactuar." else " Las órdenes van a ${tv.displayName}."
            BridgeService.running -> "No está corriendo. Revisa el Registro."
            else -> "Se activa cuando enciendas el puente."
        }
        val rokuOnes = App.alexa.devices().filter { it.needsRoku && it.enabled }
        if (settings.alexaOn && rokuOnes.isNotEmpty() && App.alexa.targetRoku() == null) {
            status.text = status.text.toString() + " ${rokuOnes.joinToString { "«${it.name}»" }} necesitan el Roku en Interactuar."
        }
        status.setTextColor(if (settings.alexaOn && (App.alexa.running && tv != null)) ui.accent else ui.grey)
        list.removeAllViews()
        for (d in App.alexa.devices()) list.addView(row(d))
    }

    private fun describe(d: AlexaDevice): String {
        val what = when {
            d.usesInput -> "Cambiar a HDMI ${d.hdmi}"
            d.usesSteps -> "${d.kind.label} ${d.steps} paso${if (d.steps == 1) "" else "s"}"
            d.usesRoku -> "${d.kind.label} (video ${d.video}) · al apagar: ${if (d.offHome) "inicio del Roku" else "nada"}"
            else -> d.kind.label
        }
        return if (d.enabled) what else "$what · desactivado"
    }

    private fun row(d: AlexaDevice): View {
        val text = ui.column(
            ui.text(15f, if (d.enabled) ui.white else ui.grey, bold = true, s = "«${d.name}»"),
            ui.hint(describe(d)),
        ).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        val edit = ui.chip("Editar", ui.grey, false) { edit(d) }.apply {
            contentDescription = "Editar ${d.name}"
        }
        return ui.row(text, edit).apply {
            setPadding(0, ui.dp(8), 0, ui.dp(8))
            minimumHeight = ui.dp(56)
        }
    }

    private fun edit(d: AlexaDevice) {
        val name = ui.field(d.name, d.kind.defaultName)
        val active = CheckBox(ui.a).apply {
            text = "Activo"
            isChecked = d.enabled
            setTextColor(ui.white)
            buttonTintList = ColorStateList.valueOf(ui.accent)
            minHeight = ui.dp(48)
        }
        var hdmi = d.hdmi
        var steps = d.steps
        var offHome = d.offHome
        val videoField = ui.field("https://youtu.be/${d.video}", "enlace de YouTube")
        val offRow = ui.row()
        fun paintOff() {
            offRow.removeAllViews()
            offRow.addView(ui.chip("Inicio del Roku", ui.accent, offHome) { offHome = true; paintOff() }.apply { layoutParams = ui.weight(0, 6) })
            offRow.addView(ui.chip("Nada", ui.accent, !offHome) { offHome = false; paintOff() }.apply { layoutParams = ui.weight(0) })
        }
        val stepRows = ui.column()
        fun paintSteps() {
            stepRows.removeAllViews()
            for (line in listOf(1..5, 6..AlexaDevice.MAX_STEPS)) {
                val r = ui.row().apply { layoutParams = ui.full(4) }
                for (n in line) r.addView(ui.chip("$n", ui.accent, n == steps) { steps = n; paintSteps() }.apply {
                    layoutParams = ui.weight(0, if (n != line.last) 6 else 0)
                    contentDescription = "$n pasos"
                })
                stepRows.addView(r)
            }
        }
        val inputs = ui.row()
        fun paintInputs() {
            inputs.removeAllViews()
            for (n in 1..4) inputs.addView(ui.chip("HDMI $n", ui.accent, n == hdmi) { hdmi = n; paintInputs() }.apply {
                layoutParams = ui.weight(0, if (n < 4) 6 else 0)
            })
        }
        val body = ui.column(
            ui.label("Nombre que oye Alexa (hasta ${AlexaDevice.MAX_NAME} caracteres)"), name,
            ui.hint(when {
                d.usesInput -> "Cambia la tele a la entrada que elijas."
                d.usesSteps -> "Lee el volumen de la tele y lo mueve de una vez los pasos que elijas (entre 0 y 60)."
                d.usesRoku -> "Abre el video en ${AlexaDevice.ROKU_APP_NAME} del Roku y empieza a sonar. Además enciende la tele si hace falta y la pasa a la entrada del Roku. Conviene una mezcla larga."
                d.kind == AlexaKind.SIGUIENTE -> "En ${AlexaDevice.ROKU_APP_NAME} del Roku: muestra la barra, va a «Siguiente» y la aprieta."
                d.kind == AlexaKind.ANTERIOR -> "En ${AlexaDevice.ROKU_APP_NAME} del Roku: aprieta «Atrás» dos veces para volver a la canción anterior."
                d.kind == AlexaKind.REINICIAR -> "En ${AlexaDevice.ROKU_APP_NAME} del Roku: aprieta «Atrás» una vez para empezar de nuevo la canción."
                d.kind == AlexaKind.PAUSA -> "«Enciende» pausa la música del Roku y «apaga» la hace seguir."
                else -> d.kind.label
            }),
            active,
        ).apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }
        if (d.usesRoku) {
            body.addView(ui.label("Video de YouTube (pega el enlace)"))
            body.addView(videoField)
            paintOff()
            body.addView(ui.label("Al decir «apaga ${d.name}»"))
            body.addView(offRow)
        }
        if (d.usesSteps) {
            paintSteps()
            body.addView(ui.label("Pasos por cada orden"))
            body.addView(stepRows)
        }
        if (d.usesInput) {
            paintInputs()
            body.addView(ui.label("Entrada de ${d.kind.defaultName}"))
            body.addView(inputs)
        }
        val dialog = AlertDialog.Builder(ui.a).setTitle("Editar «${d.name}»").setView(body)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Guardar", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newName = AlexaDevice.cleanName(name.text.toString())
                AlexaDevice.refuseName(newName)?.let { ui.toast(it); return@setOnClickListener }
                val video = if (d.usesRoku) AlexaDevice.videoId(videoField.text.toString()) else d.video
                if (video == null) { ui.toast("Ese enlace no es de un video de YouTube."); return@setOnClickListener }
                val all = App.alexa.devices()
                if (all.any { it.kind != d.kind && it.name.equals(newName, true) }) {
                    ui.toast("Ya hay otro aparato con ese nombre."); return@setOnClickListener
                }
                val updated = d.copy(name = newName, enabled = active.isChecked, hdmi = if (d.usesInput) hdmi else d.hdmi,
                    steps = if (d.usesSteps) steps else d.steps, offHome = if (d.usesRoku) offHome else d.offHome,
                    video = video)
                App.alexa.save(all.map { if (it.kind == d.kind) updated else it })
                EventLog.add("info", "Alexa: «${d.name}» → «${updated.name}»" +
                    (if (d.usesInput) " · HDMI ${updated.hdmi}" else "") + (if (d.usesSteps) " · ${updated.steps} pasos" else "") + (if (d.usesRoku && updated.video != d.video) " · video ${updated.video}" else "") +
                    (if (updated.enabled) "" else " · desactivado"))
                dialog.dismiss()
                val needsRestart = updated.enabled != d.enabled
                thread(name = "alexa-save") {
                    val err = if (needsRestart) App.alexa.restartIfRunning() else null
                    ui.a.runOnUiThread {
                        err?.let { ui.toast("No se pudo reiniciar: $it") }
                        if (updated.name != d.name) ui.toast("Guardado. Dile a Alexa «descubre dispositivos» para el nombre nuevo.")
                        refresh()
                    }
                }
            }
        }
        dialog.show()
    }
}
