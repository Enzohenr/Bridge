package com.enzohenr.bridge

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pantalla única, en tarjetas (mismo estilo que NavBie):
 *  Estado y botón principal · Aparatos · ▸ Registro · ▸ Configuración
 */
class MainActivity : Activity() {
    private lateinit var settings: Settings
    private lateinit var statusTitle: TextView
    private lateinit var statusDetail: TextView
    private lateinit var mainButton: Button
    private lateinit var cutButton: Button
    private lateinit var devicesBox: LinearLayout
    private lateinit var logView: TextView
    private lateinit var configBox: LinearLayout
    private lateinit var tokenState: TextView

    private val bg = Color.parseColor("#0B1E2D")
    private val cardColor = Color.parseColor("#13293B")
    private val fieldColor = Color.parseColor("#1C3549")
    private val accent = Color.parseColor("#2EC4B6")
    private val amber = Color.parseColor("#F5A524")
    private val white = Color.WHITE
    private val grey = Color.parseColor("#8FA3B5")
    private val red = Color.parseColor("#E5484D")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        App.init(this)
        settings = Settings(this)
        // El puente solo se enciende con el botón: si el servicio no está corriendo
        // (p. ej. tras actualizar la app o reiniciar el celular), queda apagado.
        if (settings.on && !BridgeService.running) settings.on = false

        // ---------- Estado ----------
        statusTitle = text(24f, white, bold = true)
        statusDetail = text(14f, grey).apply { setPadding(0, dp(2), 0, dp(4)) }
        mainButton = primaryButton("") { toggle() }
        cutButton = outlineButton("Cortar todo", red) { cutAll() }

        // ---------- Aparatos ----------
        devicesBox = column()
        val devicesHelp = text(13f, grey).apply {
            text = "Bloqueado: no se hace nada.  Escuchar: conectarse, leer y registrar.  " +
                "Interactuar: además enviarle comandos.\nLo escuchado y probado queda en el catálogo de cada aparato."
        }

        // ---------- Registro (plegado) ----------
        logView = text(12f, Color.parseColor("#C8D6E5")).apply { typeface = Typeface.MONOSPACE }
        val logBox = column(logView).apply { visibility = View.GONE }

        // ---------- Configuración (plegada si ya hay token) ----------
        val repoField = field(settings.repo)
        val loginField = field(settings.allowedLogin)
        val issueField = field(settings.controlIssue.toString()).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        val tokenField = field("").apply {
            hint = "pega aquí un token nuevo"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        tokenState = text(13f, grey)
        configBox = column(
            label("Repo del buzón (usuario/nombre)"), repoField,
            label("Usuario autorizado a mandar comandos"), loginField,
            label("Issue de control"), issueField,
            label("Token de GitHub (se guarda cifrado)"), tokenState, tokenField,
            primaryButton("Guardar") {
                settings.repo = repoField.text.toString()
                settings.allowedLogin = loginField.text.toString()
                issueField.text.toString().toIntOrNull()?.let { settings.controlIssue = it }
                if (tokenField.text.isNotBlank()) settings.token = tokenField.text.toString()
                tokenField.setText("")
                EventLog.add("info", "Configuración guardada")
                toast("Guardado")
                refresh()
            },
            secondaryButton("Probar conexión") { testConnection() },
            secondaryButton("Batería: no restringir") { askBattery() },
        ).apply { visibility = if (settings.hasToken) View.GONE else View.VISIBLE }

        // ---------- Armado ----------
        val header = column(
            text(26f, accent, bold = true).apply { text = "BRIDGE" },
            text(13f, grey).apply { text = "Puente Claude ↔ aparatos · v${version()}" },
        ).apply { setPadding(dp(20), dp(12), dp(20), dp(12)) }

        val content = column(
            card(statusTitle, statusDetail, mainButton, cutButton),
            card(title("Aparatos"), devicesHelp, devicesBox),
            card(foldTitle("Registro", logBox), logBox),
            card(foldTitle("Configuración", configBox), configBox),
        ).apply { setPadding(dp(16), dp(4), dp(16), dp(32)) }

        val root = column(header, ScrollView(this).apply { addView(content) }).apply {
            setBackgroundColor(bg)
            // Android 15+ dibuja bajo las barras del sistema: se deja el espacio justo arriba y abajo
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars())
                    v.setPadding(0, b.top, 0, b.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
                }
                insets
            }
        }
        setContentView(root)

        // Permisos de Android: notificaciones y "Dispositivos cercanos" (Bluetooth)
        val wanted = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT >= 31) {
            wanted += Manifest.permission.BLUETOOTH_CONNECT
            wanted += Manifest.permission.BLUETOOTH_SCAN
        }
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onResume() {
        super.onResume()
        EventLog.listener = { runOnUiThread { refresh() } }
        App.devices.listener = { runOnUiThread { refreshDevices() } }
        refreshDevices()
        refresh()
    }

    override fun onPause() {
        EventLog.listener = null
        App.devices.listener = null
        super.onPause()
    }

    // ---------- Acciones ----------

    private fun toggle() {
        if (settings.on) {
            settings.on = false
            BridgeService.stop(this)
        } else {
            if (!settings.hasToken) {
                toast("Primero guarda el token en Configuración")
                configBox.visibility = View.VISIBLE
                return
            }
            settings.on = true
            BridgeService.start(this)
        }
        refresh()
    }

    private fun cutAll() {
        val n = App.devices.downgradeAll()
        settings.on = false
        BridgeService.stop(this)
        EventLog.add("info", "CORTAR TODO desde la app ($n aparato(s) bajaron a Escuchar)")
        toast("Puente apagado. $n aparato(s) bajaron a Escuchar")
        refresh()
    }

    private fun refresh() {
        val on = settings.on
        statusTitle.text = if (on) "● ${BridgeService.state}" else "○ Apagado"
        statusTitle.setTextColor(if (on) accent else white)
        statusDetail.text = if (on) "Claude puede mandar comandos; cada aparato responde según su nivel."
        else "Claude no puede mandar nada. Enciéndelo cuando vayan a trabajar."
        mainButton.text = if (on) "APAGAR PUENTE" else "ENCENDER PUENTE"
        val interacting = App.devices.all().count { it.level == Level.INTERACTUAR }
        cutButton.visibility = if (on || interacting > 0) View.VISIBLE else View.GONE
        tokenState.text = if (settings.hasToken) "Token guardado ✓  (${settings.repo}, acepta de ${settings.allowedLogin})"
        else "Sin token"
        logView.text = EventLog.recentLines().asReversed().joinToString("\n").ifEmpty { "(vacío)" }
    }

    private fun refreshDevices() {
        devicesBox.removeAllViews()
        val list = App.devices.all()
        if (list.isEmpty()) {
            devicesBox.addView(text(14f, grey).apply {
                text = "Todavía no hay aparatos. Aparecen cuando una búsqueda o un comando los nombra, y parten Bloqueados."
                setPadding(0, dp(10), 0, 0)
            })
        } else {
            for (d in list) devicesBox.addView(deviceView(d))
        }
        refresh()
    }

    private fun deviceView(d: Device): View {
        val name = text(16f, white, bold = true).apply { text = d.name.ifBlank { d.address } }
        val sub = text(12f, grey).apply { text = "${d.id} · catálogo: ${App.catalog.count(d.id)} entrada(s)" }
        val levels = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        for (lv in Level.values()) {
            val selected = d.level == lv
            val color = when (lv) {
                Level.BLOQUEADO -> grey
                Level.ESCUCHAR -> accent
                Level.INTERACTUAR -> amber
            }
            levels.addView(Button(this).apply {
                text = lv.label
                isAllCaps = false
                stateListAnimator = null
                textSize = 13f
                setTextColor(if (selected) bg else color)
                background = if (selected) filled(color) else stroke(color)
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    marginEnd = if (lv != Level.INTERACTUAR) dp(6) else 0
                }
                setOnClickListener {
                    if (d.level != lv) {
                        App.devices.setLevel(d.id, lv)
                        EventLog.add("info", "Permiso: ${d.id} → ${lv.label}")
                    }
                }
            })
        }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(smallLink("Ver catálogo") { showCatalog(d) })
        actions.addView(smallLink("Compartir") { shareCatalog(d) })
        return column(name, sub, levels, actions).apply { setPadding(0, dp(14), 0, dp(2)) }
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
            .setTitle("Catálogo: ${d.name.ifBlank { d.id }}")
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

    // ---------- Piezas de interfaz ----------

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun filled(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(12).toFloat() }

    private fun stroke(color: Int) = GradientDrawable().apply {
        setColor(Color.TRANSPARENT); cornerRadius = dp(12).toFloat(); setStroke(dp(2), color)
    }

    private fun text(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun title(t: String) = text(18f, accent, bold = true).apply { text = t; setPadding(0, 0, 0, dp(6)) }

    private fun label(t: String) = text(13f, grey).apply { text = t; setPadding(0, dp(12), 0, dp(4)) }

    private fun column(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        views.forEach { addView(it) }
    }

    private fun card(vararg views: View) = column(*views).apply {
        background = filled(cardColor).apply { cornerRadius = dp(16).toFloat() }
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }

    private fun field(value: String) = EditText(this).apply {
        setText(value)
        setTextColor(white)
        setHintTextColor(grey)
        textSize = 15f
        isSingleLine = true
        background = filled(fieldColor)
        setPadding(dp(12), dp(10), dp(12), dp(10))
    }

    private fun fullWidth(top: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(top) }

    private fun primaryButton(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t
        textSize = 18f
        setTypeface(typeface, Typeface.BOLD)
        stateListAnimator = null
        setTextColor(bg)
        background = filled(accent).apply { cornerRadius = dp(24).toFloat() }
        minHeight = dp(56)
        layoutParams = fullWidth(10)
        setOnClickListener { onClick() }
    }

    private fun secondaryButton(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        stateListAnimator = null
        setTextColor(accent)
        background = filled(fieldColor)
        layoutParams = fullWidth(8)
        setOnClickListener { onClick() }
    }

    private fun outlineButton(t: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        stateListAnimator = null
        setTextColor(color)
        background = stroke(color)
        layoutParams = fullWidth(10)
        setOnClickListener { onClick() }
    }

    private fun smallLink(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t
        textSize = 14f
        setTextColor(accent)
        setPadding(0, dp(10), dp(24), dp(6))
        setOnClickListener { onClick() }
    }

    /** Título que pliega / despliega una sección. */
    private fun foldTitle(label: String, target: View) = text(18f, accent, bold = true).apply {
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(40)
        fun paint() { text = (if (target.visibility == View.VISIBLE) "▾  " else "▸  ") + label }
        paint()
        setOnClickListener {
            target.visibility = if (target.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            paint()
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun version(): String = packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
}
