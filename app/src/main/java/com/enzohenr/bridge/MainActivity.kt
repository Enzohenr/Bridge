package com.enzohenr.bridge

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Pantalla única: estado, interruptor, ajustes de GitHub y registro. */
class MainActivity : Activity() {
    private lateinit var settings: Settings
    private lateinit var stateView: TextView
    private lateinit var logView: TextView
    private lateinit var bridgeSwitch: Switch
    private lateinit var tokenField: EditText
    private var ignoreSwitch = false

    private val bg = Color.parseColor("#0B1E2D")
    private val accent = Color.parseColor("#2EC4B6")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EventLog.init(this)
        settings = Settings(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(32), dp(16), dp(16))
        }

        root.addView(text("Bridge ${version()}", 24f, accent, bold = true))
        stateView = text("", 16f, Color.WHITE)
        root.addView(stateView)

        bridgeSwitch = Switch(this).apply {
            text = "Puente encendido"
            textSize = 18f
            setTextColor(Color.WHITE)
            setPadding(0, dp(12), 0, dp(12))
            setOnCheckedChangeListener { _, on -> if (!ignoreSwitch) toggle(on) }
        }
        root.addView(bridgeSwitch)

        root.addView(section("Conexión con GitHub"))
        val repoField = field("Repo (usuario/nombre)", settings.repo)
        val loginField = field("Usuario autorizado a mandar comandos", settings.allowedLogin)
        val issueField = field("Issue de control", settings.controlIssue.toString()).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        tokenField = field("Token (se guarda cifrado)", "").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        for (v in listOf(repoField, loginField, issueField, tokenField)) root.addView(v)
        root.addView(button("Guardar") {
            settings.repo = repoField.text.toString()
            settings.allowedLogin = loginField.text.toString()
            issueField.text.toString().toIntOrNull()?.let { settings.controlIssue = it }
            if (tokenField.text.isNotBlank()) settings.token = tokenField.text.toString()
            tokenField.setText("")
            EventLog.add("info", "Ajustes guardados")
            toast("Guardado")
            refresh()
        })
        root.addView(button("Probar conexión") { testConnection() })
        root.addView(button("Batería: no restringir") { askBattery() })

        root.addView(section("Registro"))
        logView = text("", 12f, Color.parseColor("#C8D6E5")).apply { typeface = Typeface.MONOSPACE }
        root.addView(logView)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(bg)
            addView(root)
        })

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        EventLog.listener = { runOnUiThread { refresh() } }
        // Si el interruptor quedó encendido pero el servicio no corre (p. ej. tras reiniciar), se retoma.
        if (settings.on && !BridgeService.running) BridgeService.start(this)
        refresh()
    }

    override fun onPause() {
        EventLog.listener = null
        super.onPause()
    }

    private fun toggle(on: Boolean) {
        if (on && !settings.hasToken) {
            toast("Primero guarda el token")
            setSwitch(false)
            return
        }
        settings.on = on
        if (on) BridgeService.start(this) else BridgeService.stop(this)
        refresh()
    }

    private fun refresh() {
        setSwitch(settings.on)
        val token = if (settings.hasToken) "token guardado ✓" else "SIN token"
        stateView.text = "Estado: ${BridgeService.state}\n${settings.repo} · $token · acepta de ${settings.allowedLogin}"
        logView.text = EventLog.recentLines().asReversed().joinToString("\n").ifEmpty { "(vacío)" }
    }

    private fun setSwitch(on: Boolean) {
        ignoreSwitch = true
        bridgeSwitch.isChecked = on
        ignoreSwitch = false
    }

    private fun testConnection() {
        val token = settings.token
        if (token.isBlank()) { toast("Primero guarda el token"); return }
        val repo = settings.repo
        Thread {
            val msg = try {
                val info = GitHub(token, repo).repoInfo()
                if (info.optBoolean("private")) "OK: ${info.optString("full_name")} es privado"
                else "OJO: ${info.optString("full_name")} es PÚBLICO; el puente no arrancará"
            } catch (e: Exception) {
                "Falló: ${e.message?.take(120)}"
            }
            EventLog.add("info", "Prueba de conexión → $msg")
            runOnUiThread { toast(msg) }
        }.start()
    }

    private fun askBattery() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) { toast("Ya está sin restricción"); return }
        try {
            startActivity(
                Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        } catch (_: Exception) {
            startActivity(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    // --- piezas de interfaz ---

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun section(s: String): View = text(s, 18f, accent, bold = true).apply { setPadding(0, dp(20), 0, dp(4)) }

    private fun field(hint: String, value: String) = EditText(this).apply {
        this.hint = hint
        setText(value)
        setTextColor(Color.WHITE)
        setHintTextColor(Color.GRAY)
        isSingleLine = true
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { onClick() }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun version(): String = packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
}
