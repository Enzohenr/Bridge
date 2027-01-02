package com.enzohenr.bridge.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.widget.LinearLayout
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.view.View
import com.enzohenr.bridge.BridgeTheme
import com.enzohenr.bridge.EventLog
import com.enzohenr.bridge.GitHub
import com.enzohenr.bridge.Settings

/** Ajustes: solo el token a la vista; lo demás en "Avanzado". La conexión se prueba sola al guardar. */
class SettingsTab(private val ui: Ui, private val settings: Settings, private val applyTheme: (BridgeTheme) -> Unit) : Tab {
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

    private val alexa = AlexaCard(ui, settings)

    override val view: View = ui.column(
        alexa.view,
        ui.card(
            ui.title("Revisar APK (sin instalar)"),
            ui.hint("Lee un APK del celular sin instalarlo: paquete, versión, si es un pedazo de otra app, permisos y firma."),
            ui.secondary("Elegir APK") { ApkReview(ui).pick() }.apply {
                layoutParams = LinearLayout.LayoutParams(-2, -2)
                minimumHeight = ui.dp(48)
            },
        ),
        ui.card(
            ui.title("Apariencia"),
            ui.hint("Tema actual: ${settings.theme.label}"),
            ui.secondary("Cambiar paleta") { chooseTheme() }.apply {
                layoutParams = LinearLayout.LayoutParams(-2, -2)
                minimumHeight = ui.dp(48)
            },
        ),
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
        alexa.refresh()
        if (tokenState.text.isNullOrEmpty() || !settings.hasToken) {
            tokenState.text = if (settings.hasToken) "Token guardado ✓" else "Sin token"
        }
        val pm = ui.a.getSystemService(PowerManager::class.java)
        battery.visibility = if (pm.isIgnoringBatteryOptimizations(ui.a.packageName)) View.GONE else View.VISIBLE
    }

    private fun chooseTheme() {
        val choices = BridgeTheme.entries
        val container = ui.column().apply { setPadding(ui.dp(14), ui.dp(6), ui.dp(14), ui.dp(6)) }
        lateinit var picker: AlertDialog
        for (theme in choices) {
            val selected = theme == settings.theme
            val swatch = View(ui.a).apply {
                background = ui.filled(Color.parseColor(theme.action), 8)
                layoutParams = LinearLayout.LayoutParams(ui.dp(19), ui.dp(19)).apply { marginEnd = ui.dp(12) }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val caption = ui.text(15f, if (selected) ui.accent else ui.white, bold = selected,
                s = if (selected) "${theme.label} · Actual" else theme.label)
            container.addView(ui.row(swatch, caption).apply {
                minimumHeight = ui.dp(48)
                setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5))
                isFocusable = true
                isSelected = selected
                if (selected) background = ui.filled(ui.mintSurface, 10)
                setOnClickListener {
                    picker.dismiss()
                    applyTheme(theme)
                }
            })
        }
        picker = AlertDialog.Builder(ui.a)
            .setTitle("Paleta de Bridge")
            .setView(android.widget.ScrollView(ui.a).apply { addView(container) })
            .setNegativeButton("Cancelar", null)
            .create()
        picker.show()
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
