package com.enzohenr.bridge

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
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
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Pantalla única: estado, interruptor, ajustes de GitHub y registro. */
class MainActivity : Activity() {
    private lateinit var settings: Settings
    private lateinit var stateView: TextView
    private lateinit var logView: TextView
    private lateinit var bridgeSwitch: Switch
    private lateinit var tokenField: EditText
    private lateinit var devicesBox: LinearLayout
    private var ignoreSwitch = false

    private val bg = Color.parseColor("#0B1E2D")
    private val accent = Color.parseColor("#2EC4B6")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        App.init(this)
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
        root.addView(button("Cortar todo") { cutAll() })

        root.addView(section("Aparatos"))
        root.addView(text(
            "Bloqueado: no se hace nada · Escuchar: conectarse, leer y registrar · " +
                "Interactuar: además enviarle comandos. Lo escuchado y probado queda en el catálogo de cada aparato.",
            13f, Color.GRAY
        ))
        devicesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(devicesBox)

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
        App.devices.listener = { runOnUiThread { refreshDevices() } }
        // Si el interruptor quedó encendido pero el servicio no corre (p. ej. tras reiniciar), se retoma.
        if (settings.on && !BridgeService.running) BridgeService.start(this)
        refresh()
        refreshDevices()
    }

    override fun onPause() {
        EventLog.listener = null
        App.devices.listener = null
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

    private fun cutAll() {
        val n = App.devices.downgradeAll()
        settings.on = false
        BridgeService.stop(this)
        EventLog.add("info", "CORTAR TODO desde la app ($n aparato(s) bajaron a Escuchar)")
        toast("Puente apagado; $n aparato(s) bajaron a Escuchar")
        refresh()
    }

    private fun refreshDevices() {
        devicesBox.removeAllViews()
        val list = App.devices.all()
        if (list.isEmpty()) {
            devicesBox.addView(text("(todavía no hay aparatos: aparecen cuando una búsqueda o un comando los nombra)", 13f, Color.GRAY))
            return
        }
        for (d in list) {
            val n = App.catalog.count(d.id)
            val title = (if (d.name.isNotBlank()) d.name + "  " else "") + d.id
            devicesBox.addView(text(title, 15f, Color.WHITE, bold = true).apply { setPadding(0, dp(12), 0, 0) })
            devicesBox.addView(text("Catálogo: $n entrada(s)", 12f, Color.GRAY))
            val group = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
            for (lv in Level.values()) {
                group.addView(RadioButton(this).apply {
                    id = View.generateViewId()
                    text = lv.label
                    setTextColor(Color.WHITE)
                    isChecked = d.level == lv
                    setOnClickListener {
                        if (d.level != lv) {
                            App.devices.setLevel(d.id, lv)
                            EventLog.add("info", "Permiso: ${d.id} → ${lv.label}")
                        }
                    }
                })
            }
            devicesBox.addView(group)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(button("Ver catálogo") { showCatalog(d) })
            row.addView(button("Compartir") { shareCatalog(d) })
            devicesBox.addView(row)
        }
    }

    private fun showCatalog(d: Device) {
        val fmt = SimpleDateFormat("dd-MM HH:mm:ss", Locale.US)
        val lines = App.catalog.entries(d.id, 100).asReversed().joinToString("\n\n") { e ->
            fmt.format(Date(e.optLong("ts"))) + "  " + e.optString("tipo") + " · " + e.optString("op") +
                " → " + e.optString("code") +
                (if (e.has("nota")) "\n  nota: " + e.optString("nota") else "") +
                (if ((e.optJSONObject("args")?.length() ?: 0) > 0) "\n  args: " + e.optString("args") else "") +
                (if (e.has("data")) "\n  " + e.optString("data").take(300) else "")
        }.ifEmpty { "(vacío)" }
        val tv = TextView(this).apply {
            text = lines
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        AlertDialog.Builder(this)
            .setTitle("Catálogo: ${d.id}")
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Cerrar", null)
            .show()
    }

    private fun shareCatalog(d: Device) {
        val body = App.catalog.entries(d.id, 500).joinToString("\n") { it.toString() }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Catálogo Bridge: ${d.id}")
            putExtra(Intent.EXTRA_TEXT, d.toJson().toString() + "\n" + body.take(200_000))
        }
        startActivity(Intent.createChooser(send, "Compartir catálogo"))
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
