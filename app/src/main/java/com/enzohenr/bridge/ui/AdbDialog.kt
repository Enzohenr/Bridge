package com.enzohenr.bridge.ui

import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.enzohenr.bridge.AdbCommands
import com.enzohenr.bridge.AdbHost
import com.enzohenr.bridge.App
import com.enzohenr.bridge.Device
import com.enzohenr.bridge.Level
import kotlin.concurrent.thread

/**
 * Depuración por red de un aparato Android. Pestañas: Aparato · Apps · Carpetas · Teclas.
 * Escuchar solo lee; Interactuar manda teclas e instala; desactivar o quitar apps pide confirmación aquí.
 */
internal class AdbDialog(private val ui: Ui, private val device: Device) {
    companion object {
        const val REQ_APK = 72
        /** El selector de archivos devuelve el APK a la pantalla abierta. */
        @Volatile var pendingPick: ((Uri) -> Unit)? = null
    }

    private val adb get() = App.adb
    private val devId = device.id
    private lateinit var dialog: Dialog
    private val status = ui.hint("")
    private val banner = ui.text(13f, ui.red, bold = true, s = "").apply { visibility = View.GONE }
    private val pages = FrameLayout(ui.a)
    private val tabs = ui.row()
    private var tab = 0
    private val portField = ui.field("5555", "puerto", number = true)
    private var showSystem = true
    private var apps: List<AdbCommands.App> = emptyList()
    private var path = "/sdcard"

    private fun level() = App.devices.level(devId)
    private fun interact() = level() == Level.INTERACTUAR

    fun show() {
        val body = ui.column().apply { setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(18)) }
        val title = ui.column(ui.text(11f, ui.accent, bold = true, s = "DEPURACIÓN POR RED"),
            ui.text(21f, ui.white, bold = true, s = device.displayName)).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val close = ui.secondary("×") { dialog.dismiss() }.apply {
            textSize = 25f; contentDescription = "Cerrar"
            layoutParams = LinearLayout.LayoutParams(ui.dp(48), ui.dp(48))
        }
        body.addView(ui.row(title, close).apply { gravity = Gravity.TOP })
        body.addView(banner)
        body.addView(status.apply { setPadding(0, ui.dp(6), 0, ui.dp(6)) })
        val connect = ui.secondary("Conectar") { connect() }
        val cut = ui.secondary("Cortar", ui.red) { adb.disconnect(devId) }
        body.addView(ui.row(portField.apply { layoutParams = LinearLayout.LayoutParams(ui.dp(90), -2) },
            connect.apply { layoutParams = ui.weight(0, 8) }, cut.apply { layoutParams = ui.weight(0) }))
        body.addView(tabs.apply { layoutParams = ui.full(10) })
        body.addView(pages.apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = ui.dp(8) } })
        body.background = ui.surface(ui.bg, ui.edge, radius = 30)
        dialog = Dialog(ui.a).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(body)
            setOnDismissListener {
                adb.listener = null
                pendingPick = null
                if (adb.status(devId) == AdbHost.Status.CONNECTED)
                    ui.toast("La depuración sigue abierta en ${device.displayName}. Córtala o apaga el interruptor cuando termines.")
            }
        }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            setDimAmount(.62f)
            setLayout(minOf(ui.a.resources.displayMetrics.widthPixels, ui.dp(480)), (ui.a.resources.displayMetrics.heightPixels * .92f).toInt())
        }
        adb.listener = { ui.a.runOnUiThread { if (dialog.isShowing) refreshStatus() } }
        paintTabs()
        refreshStatus()
    }

    private fun refreshStatus() {
        val st = adb.status(devId)
        banner.visibility = if (st == AdbHost.Status.CONNECTED) View.VISIBLE else View.GONE
        banner.text = "● Depuración activa: este aparato acepta órdenes de Bridge. Córtala al terminar."
        status.text = when {
            !adb.enabled(devId) -> "El interruptor de depuración por red está apagado (en la ficha del aparato)."
            level() == Level.BLOQUEADO -> "Este aparato está Bloqueado."
            st == AdbHost.Status.OFF -> "Sin conexión. " + if (interact()) "Interactuar: puede leer, mandar teclas e instalar." else "Escuchar: solo lee."
            else -> adb.message(devId)
        }
    }

    private fun connect() {
        val port = portField.text.toString().toIntOrNull() ?: 5555
        status.text = "Conectando…"
        thread(name = "adb-conectar") {
            val r = adb.connect(devId, port)
            ui.a.runOnUiThread { if (dialog.isShowing) { refreshStatus(); if (r.ok) paintTabs() } }
        }
    }

    private fun paintTabs() {
        tabs.removeAllViews()
        listOf("Aparato", "Apps", "Carpetas", "Teclas").forEachIndexed { i, name ->
            tabs.addView(ui.chip(name, ui.accent, tab == i) { tab = i; paintTabs() }.apply {
                layoutParams = ui.weight(0, if (i < 3) 6 else 0)
                textSize = 12f
            })
        }
        pages.removeAllViews()
        val page = when (tab) { 0 -> devicePage(); 1 -> appsPage(); 2 -> filesPage(); else -> keysPage() }
        pages.addView(ScrollView(ui.a).apply { addView(page) }, FrameLayout.LayoutParams(-1, -1))
    }

    private fun background(what: String, work: () -> AdbHost.Outcome, done: (AdbHost.Outcome) -> Unit = { ui.toast(it.message) }) {
        status.text = "$what…"
        thread(name = "adb") {
            val r = work()
            ui.a.runOnUiThread { if (dialog.isShowing) { refreshStatus(); if (!r.ok) status.text = r.message; done(r) } }
        }
    }

    // ---------- Aparato ----------
    private fun devicePage(): View {
        val out = ui.mono(13f)
        val col = ui.column(
            ui.secondary("Leer datos del aparato") {
                background("Leyendo", { adb.info(devId) }) { r ->
                    if (r.ok) AdbCommands.info(r.data).let { i ->
                        out.text = "Marca: ${i.maker}\nModelo: ${i.model}\nAndroid: ${i.android}\nChip: ${i.chip}\nVersión: ${i.build}\n\n${adb.banner(devId)}"
                    }
                }
            }, out,
            ui.label("Instalar una app (APK) — necesita Interactuar"),
            ui.secondary("Elegir APK e instalar") { pickApk() },
            ui.label("Cerrar la depuración en el aparato"),
            ui.hint("Apaga la depuración del propio aparato, no solo la conexión de Bridge. Para volver a usarla hay que " +
                "activarla a mano en el aparato (con el teclado Bluetooth o el mouse): Ajustes → Opciones de desarrollador → Depuración."),
            ui.secondary("Cerrar la depuración en el aparato", ui.red) { closeOnDevice() },
            ui.label("Cómo abrir la depuración en el aparato (Android 11)"),
            ui.hint("1. Ajustes de Android → Acerca de → toca 7 veces «Número de compilación».\n" +
                "2. Ajustes → Sistema → Opciones de desarrollador → activa «Depuración USB» y, si aparece, «Depuración por red» (ADB por red, puerto 5555).\n" +
                "3. En Bridge toca Conectar y acepta en el aparato «¿Permitir la depuración?».\n" +
                "La «Depuración inalámbrica» con código de emparejamiento todavía no funciona con Bridge."),
        )
        return col
    }

    private fun pickApk() {
        if (!interact()) { ui.toast("Necesita Interactuar en Permiso."); return }
        pendingPick = { uri -> confirmInstall(uri) }
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/vnd.android.package-archive"
        }
        @Suppress("DEPRECATION")
        runCatching { ui.a.startActivityForResult(i, REQ_APK) }.onFailure { ui.toast("No hay un selector de archivos en este teléfono") }
    }

    private fun confirmInstall(uri: Uri) {
        val cr = ui.a.contentResolver
        var name = "app.apk"; var size = -1L
        runCatching {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) { name = c.getString(0) ?: name; size = c.getLong(1) }
            }
        }
        if (size <= 0) { ui.toast("No se pudo leer el tamaño del archivo."); return }
        AlertDialog.Builder(ui.a).setTitle("¿Instalar $name en ${device.displayName}?")
            .setMessage("Se instala tal cual en el aparato (${size / 1024} KB). Instala solo apps de las que confíes.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Instalar") { _, _ ->
                background("Instalando $name", { cr.openInputStream(uri)!!.use { adb.install(devId, name, size, it) } }) { r ->
                    ui.toast(if (r.ok) r.data.trim().ifBlank { "Listo" } else r.message)
                }
            }.show()
    }

    private fun closeOnDevice() {
        if (!interact()) { ui.toast("Necesita Interactuar en Permiso."); return }
        AlertDialog.Builder(ui.a).setTitle("¿Cerrar la depuración en ${device.displayName}?")
            .setMessage("El aparato deja de aceptar la depuración. Bridge no puede volver a abrirla sola: hay que activarla a mano en el aparato.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Cerrar depuración") { _, _ -> background("Cerrando", { adb.closeOnDevice(devId) }) { ui.toast(it.message) } }
            .show()
    }

    // ---------- Apps ----------
    private fun appsPage(): View {
        val list = ui.column()
        val search = EditText(ui.a).apply {
            hint = "buscar"; inputType = InputType.TYPE_CLASS_TEXT; setTextColor(ui.white); setHintTextColor(ui.grey)
        }
        fun paint() {
            list.removeAllViews()
            val q = search.text.toString().trim()
            val shown = apps.filter { (showSystem || !it.system) && (q.isBlank() || it.pkg.contains(q, true)) }
            val warn = apps.count { AdbCommands.suspicious(it.pkg) && !it.disabled && !it.removed }
            if (warn > 0) list.addView(ui.text(13f, ui.red, bold = true, s = "$warn app(s) con nombres que se reportaron como sospechosos en estos proyectores (marcadas con ⚠)."))
            list.addView(ui.hint("${shown.size} de ${apps.size} apps"))
            shown.take(400).forEach { a -> list.addView(appRow(a) { paint() }) }
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) = paint()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        val load = ui.secondary("Leer apps") {
            status.text = "Leyendo apps…"
            thread(name = "adb-apps") {
                val (r, l) = adb.apps(devId)
                ui.a.runOnUiThread { if (dialog.isShowing) { refreshStatus(); if (r.ok) { apps = l; paint() } else status.text = r.message } }
            }
        }
        val sys = ui.chip("Con las del sistema", ui.accent, showSystem) { showSystem = !showSystem; paintTabs() }
        paint()
        return ui.column(ui.row(load.apply { layoutParams = ui.weight(0, 8) }, sys.apply { layoutParams = ui.weight(0) }), search, list)
    }

    private fun appRow(a: AdbCommands.App, repaint: () -> Unit): View {
        val tags = listOfNotNull(if (a.system) "sistema" else null, if (a.disabled) "desactivada" else null, if (a.removed) "quitada" else null)
        val name = (if (AdbCommands.suspicious(a.pkg)) "⚠ " else "") + a.pkg
        return ui.column(ui.text(14f, if (AdbCommands.suspicious(a.pkg)) ui.red else ui.white, s = name), ui.hint(tags.joinToString(" · ").ifBlank { "instalada" })).apply {
            setPadding(0, ui.dp(8), 0, ui.dp(8))
            setOnClickListener { appActions(a, repaint) }
        }
    }

    private fun appActions(a: AdbCommands.App, repaint: () -> Unit) {
        if (!interact()) { ui.toast("Para cambiar apps necesita Interactuar en Permiso."); return }
        val options = ArrayList<Pair<String, () -> Unit>>()
        if (a.removed) options += "Devolver la app" to { confirm(a, "devolver", "Vuelve a dejarla instalada para el usuario.") { adb.restore(devId, a.pkg) } }
        else if (a.disabled) options += "Activar" to { confirm(a, "activar", "Vuelve a funcionar como antes.") { adb.enable(devId, a.pkg) } }
        else {
            options += "Desactivar" to { confirm(a, "desactivar", "La app deja de funcionar, pero sigue en el aparato. Se puede volver a activar desde aquí. Desactivar una app del sistema puede dejar algo del aparato sin funcionar.") { adb.disable(devId, a.pkg) } }
            options += "Quitar para el usuario" to { confirm(a, "quitar", "Se quita para el usuario, pero el aparato guarda una copia: se puede devolver desde aquí. Un restablecimiento de fábrica la vuelve a poner.") { adb.uninstall(devId, a.pkg) } }
        }
        AlertDialog.Builder(ui.a).setTitle(a.pkg).setItems(options.map { it.first }.toTypedArray()) { _, i -> options[i].second() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun confirm(a: AdbCommands.App, verb: String, detail: String, work: () -> AdbHost.Outcome) {
        AlertDialog.Builder(ui.a).setTitle("¿${verb.replaceFirstChar { it.uppercase() }} ${a.pkg}?")
            .setMessage("$detail\n\nAparato: ${device.displayName}")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton(verb.replaceFirstChar { it.uppercase() }) { _, _ ->
                background("${verb.replaceFirstChar { it.uppercase() }} ${a.pkg}", work) { r ->
                    ui.toast(if (r.ok) r.data.trim().ifBlank { "Listo" } else r.message)
                    if (r.ok) { tab = 1; apps = emptyList(); paintTabs() }
                }
            }.show()
    }

    // ---------- Carpetas ----------
    private fun filesPage(): View {
        val list = ui.column()
        val where = ui.text(14f, ui.accent, bold = true, s = path)
        fun load() {
            where.text = path
            list.removeAllViews()
            background("Leyendo $path", { adb.list(devId, path) }) { r ->
                list.removeAllViews()
                if (path != "/") list.addView(ui.link("⬆ Subir") { path = path.trimEnd('/').substringBeforeLast('/').ifBlank { "/" }; load() })
                if (!r.ok) return@background
                val entries = AdbCommands.entries(r.data)
                if (entries.isEmpty()) list.addView(ui.hint(r.data.trim().take(300).ifBlank { "Carpeta vacía o sin permiso." }))
                entries.forEach { e ->
                    list.addView(ui.text(14f, if (e.dir) ui.accent else ui.white, s = (if (e.dir) "📁 " else "   ") + e.name + if (e.dir) "" else "  ·  ${e.size}").apply {
                        setPadding(0, ui.dp(7), 0, ui.dp(7))
                        if (e.dir) setOnClickListener { path = (path.trimEnd('/') + "/" + e.name); load() }
                    })
                }
            }
        }
        val go = ui.secondary("Leer carpeta") { load() }
        return ui.column(where, ui.row(ui.chip("/sdcard", ui.accent, false) { path = "/sdcard"; load() }.apply { layoutParams = ui.weight(0, 6) },
            ui.chip("/system/app", ui.accent, false) { path = "/system/app"; load() }.apply { layoutParams = ui.weight(0, 6) },
            go.apply { layoutParams = ui.weight(0) }), list)
    }

    // ---------- Teclas ----------
    private fun keysPage(): View {
        val col = ui.column(ui.hint(if (interact()) "Cada tecla se manda por la depuración." else "Necesita Interactuar en Permiso."))
        col.addView(ui.row(
            ui.secondary("Ajustes de Android") { background("Abriendo Ajustes", { adb.openSettings(devId) }) }.apply { layoutParams = ui.weight(0, 8) },
            ui.secondary("Opciones de desarrollador") { background("Abriendo", { adb.openDeveloper(devId) }) }.apply { layoutParams = ui.weight(0) },
        ))
        val rows = listOf(
            listOf(AdbCommands.Key.UP), listOf(AdbCommands.Key.LEFT, AdbCommands.Key.OK, AdbCommands.Key.RIGHT), listOf(AdbCommands.Key.DOWN),
            listOf(AdbCommands.Key.BACK, AdbCommands.Key.HOME, AdbCommands.Key.MENU),
            listOf(AdbCommands.Key.VOL_DOWN, AdbCommands.Key.MUTE, AdbCommands.Key.VOL_UP),
            listOf(AdbCommands.Key.PLAY_PAUSE, AdbCommands.Key.SETTINGS),
        )
        rows.forEach { keys ->
            col.addView(ui.row().apply {
                gravity = Gravity.CENTER; layoutParams = ui.full(6)
                keys.forEachIndexed { i, k ->
                    addView(ui.secondary(k.label) { background(k.label, { adb.key(devId, k) }) { r -> if (!r.ok) ui.toast(r.message) } }.apply {
                        isAllCaps = false; isEnabled = interact(); alpha = if (interact()) 1f else .5f
                        layoutParams = if (keys.size == 1) LinearLayout.LayoutParams(ui.dp(120), -2) else ui.weight(0, if (i < keys.lastIndex) 8 else 0)
                    })
                }
            })
        }
        return col
    }
}
