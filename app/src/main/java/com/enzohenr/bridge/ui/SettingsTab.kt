package com.enzohenr.bridge.ui

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.view.View
import com.enzohenr.bridge.EventLog
import com.enzohenr.bridge.GitHub
import com.enzohenr.bridge.Settings

/** Ajustes: solo el token a la vista; lo demás en "Avanzado". La conexión se prueba sola al guardar. */
class SettingsTab(private val ui: Ui, private val settings: Settings) : Tab {
    override val title = "Ajustes"

    private val tokenState = ui.text(14f, ui.grey)
    private val tokenField = ui.field("", "pega aquí un token nuevo", password = true)
    private val battery = ui.secondary("Permitir que funcione con la pantalla apagada") { askBattery() }
    private val repo = ui.field(settings.repo)
    private val login = ui.field(settings.allowedLogin)
    private val advanced = ui.column(
        ui.label("Repo del buzón (usuario/nombre)"), repo,
        ui.label("Usuario autorizado a mandar comandos"), login,
        ui.secondary("Guardar avanzado") {
            settings.repo = repo.text.toString()
            settings.allowedLogin = login.text.toString()
            EventLog.add("info", "Ajustes avanzados guardados")
            check()
        },
    ).apply { visibility = View.GONE }

    override val view: View = ui.column(
        ui.card(
            ui.title("Token de GitHub"),
            ui.hint("Se guarda cifrado en el celular. Solo necesita permiso de Issues sobre el repo del buzón."),
            tokenState, tokenField,
            ui.primary("Guardar token") {
                if (tokenField.text.isBlank()) { ui.toast("Pega el token primero"); return@primary }
                settings.token = tokenField.text.toString()
                tokenField.setText("")
                EventLog.add("info", "Token guardado")
                check()
            },
            battery,
        ),
        ui.card(ui.fold("Avanzado", advanced), advanced),
    )

    override fun onShow() = refresh()

    override fun refresh() {
        if (tokenState.text.isNullOrEmpty() || !settings.hasToken) {
            tokenState.text = if (settings.hasToken) "Token guardado ✓" else "Sin token"
        }
        val pm = ui.a.getSystemService(PowerManager::class.java)
        battery.visibility = if (pm.isIgnoringBatteryOptimizations(ui.a.packageName)) View.GONE else View.VISIBLE
    }

    /** Prueba el token contra el repo y muestra el resultado al lado del token. */
    private fun check() {
        val token = settings.token
        if (token.isBlank()) { refresh(); return }
        tokenState.text = "Token guardado · probando conexión…"
        val r = settings.repo
        Thread {
            val msg = try {
                val info = GitHub(token, r).repoInfo()
                if (info.optBoolean("private")) "Token guardado ✓ · conexión OK con ${info.optString("full_name")} (privado)"
                else "Token guardado · OJO: ${info.optString("full_name")} es PÚBLICO; el puente no arrancará"
            } catch (e: Exception) {
                "Token guardado · la conexión falló: ${e.message?.take(100)}"
            }
            EventLog.add("info", msg)
            ui.a.runOnUiThread { tokenState.text = msg }
        }.start()
    }

    private fun askBattery() {
        try {
            ui.a.startActivity(
                Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ui.a.packageName}"))
            )
        } catch (_: Exception) {
            ui.a.startActivity(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}
