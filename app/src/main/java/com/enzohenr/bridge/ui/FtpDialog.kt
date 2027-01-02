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
import android.widget.LinearLayout
import android.widget.ScrollView
import com.enzohenr.bridge.App
import com.enzohenr.bridge.Device
import com.enzohenr.bridge.FtpClient
import com.enzohenr.bridge.Level
import kotlin.concurrent.thread

/**
 * Explorador FTP de un aparato. La clave se escribe cada vez (no se guarda) y no sale del celular.
 * Escuchar: ver y descargar. Interactuar: subir, crear carpeta, renombrar; borrar pide confirmación.
 */
internal class FtpDialog(private val ui: Ui, private val device: Device) {
    private val ftp get() = App.ftp
    private val devId = device.id
    private lateinit var dialog: Dialog
    private val status = ui.hint("")
    private val banner = ui.text(13f, ui.red, bold = true, s = "● Conectado por FTP. Corta al terminar y detén el servicio en el aparato.").apply { visibility = View.GONE }
    private val userField = ui.field(App.ftp.savedUser(device.id), "usuario")
    private val passField = EditText(ui.a).apply {
        hint = "clave (la que muestra el aparato)"
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        setTextColor(ui.white); setHintTextColor(ui.grey)
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    }
    private val portField = ui.field(App.ftp.savedPort(device.id).toString(), "puerto", number = true)
    private val where = ui.text(14f, ui.accent, bold = true, s = "/")
    private val list = ui.column()
    private val actions = ui.row()
    private var path = "/"

    private fun interact() = App.devices.level(devId) == Level.INTERACTUAR

    fun show() {
        val body = ui.column().apply { setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(18)) }
        val title = ui.column(ui.text(11f, ui.accent, bold = true, s = "EXPLORADOR FTP"),
            ui.text(21f, ui.white, bold = true, s = device.displayName)).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        val close = ui.secondary("×") { dialog.dismiss() }.apply {
            textSize = 25f; contentDescription = "Cerrar"; layoutParams = LinearLayout.LayoutParams(ui.dp(48), ui.dp(48))
        }
        body.addView(ui.row(title, close).apply { gravity = Gravity.TOP })
        body.addView(banner)
        body.addView(status.apply { setPadding(0, ui.dp(6), 0, ui.dp(4)) })
        body.addView(ui.row(userField.apply { layoutParams = ui.weight(0, 6) }, portField.apply { layoutParams = LinearLayout.LayoutParams(ui.dp(90), -2) }))
        body.addView(passField)
        body.addView(ui.row(
            ui.secondary("Conectar") { connect() }.apply { layoutParams = ui.weight(0, 8) },
            ui.secondary("Cortar", ui.red) { ftp.disconnect(devId); refresh() }.apply { layoutParams = ui.weight(0) },
        ))
        body.addView(where.apply { setPadding(0, ui.dp(10), 0, 0) })
        body.addView(actions.apply { layoutParams = ui.full(6) })
        body.addView(ScrollView(ui.a).apply { addView(list); layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = ui.dp(6) } })
        body.background = ui.surface(ui.bg, ui.edge, radius = 30)
        dialog = Dialog(ui.a).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(body)
            setOnDismissListener {
                passField.setText("")
                if (ftp.connected(devId)) ui.toast("El FTP sigue conectado con ${device.displayName}. Córtalo o apaga el interruptor al terminar.")
            }
        }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            setDimAmount(.62f)
            setLayout(minOf(ui.a.resources.displayMetrics.widthPixels, ui.dp(480)), (ui.a.resources.displayMetrics.heightPixels * .92f).toInt())
        }
        refresh()
        if (ftp.connected(devId)) load()
    }

    private fun refresh() {
        val on = ftp.connected(devId)
        banner.visibility = if (on) View.VISIBLE else View.GONE
        status.text = when {
            !ftp.enabled(devId) -> "El interruptor del explorador FTP está apagado (en la ficha del aparato)."
            on -> if (interact()) "Interactuar: puedes ver, descargar, subir, renombrar y borrar (con confirmación)." else "Escuchar: solo ver y descargar."
            else -> "Escribe la clave que muestra el aparato y toca Conectar."
        }
        actions.removeAllViews()
        if (on) {
            if (path != "/") actions.addView(ui.secondary("⬆ Subir nivel") { path = FtpClient.parent(path); load() }.apply { layoutParams = ui.weight(0, 6) })
            if (interact()) {
                actions.addView(ui.secondary("Subir archivo") { upload() }.apply { layoutParams = ui.weight(0, 6) })
                actions.addView(ui.secondary("Nueva carpeta") { newFolder() }.apply { layoutParams = ui.weight(0) })
            }
        }
    }

    private fun connect() {
        val pass = passField.text.toString()
        val user = userField.text.toString()
        val port = portField.text.toString().toIntOrNull() ?: 3922
        if (user.isBlank() || pass.isEmpty()) { ui.toast("Escribe el usuario y la clave que muestra el aparato."); return }
        status.text = "Conectando…"
        thread(name = "ftp-conectar") {
            val r = ftp.connect(devId, port, user, pass)
            ui.a.runOnUiThread {
                passField.setText("")
                if (!dialog.isShowing) return@runOnUiThread
                refresh()
                if (r.ok) { path = "/"; load() } else status.text = r.message
            }
        }
    }

    private fun load() {
        where.text = path
        status.text = "Leyendo $path…"
        val at = path
        thread(name = "ftp-lista") {
            val (r, entries) = ftp.list(devId, at)
            ui.a.runOnUiThread {
                if (!dialog.isShowing) return@runOnUiThread
                refresh()
                list.removeAllViews()
                if (!r.ok) { status.text = r.message; return@runOnUiThread }
                if (entries.isNullOrEmpty()) list.addView(ui.hint("Carpeta vacía."))
                entries.orEmpty().forEach { e -> list.addView(row(e)) }
            }
        }
    }

    private fun row(e: FtpClient.Entry): View {
        val size = if (e.dir) "" else "  ·  " + human(e.size)
        return ui.text(15f, if (e.dir) ui.accent else ui.white, s = (if (e.dir) "📁 " else "📄 ") + e.name + size).apply {
            setPadding(0, ui.dp(9), 0, ui.dp(9))
            setOnClickListener { if (e.dir) { path = FtpClient.join(path, e.name); load() } else fileActions(e) }
            setOnLongClickListener { fileActions(e); true }
        }
    }

    private fun human(n: Long) = when {
        n >= 1 shl 30 -> "%.1f GB".format(n / (1 shl 30).toDouble())
        n >= 1 shl 20 -> "%.1f MB".format(n / (1 shl 20).toDouble())
        n >= 1 shl 10 -> "${n / 1024} KB"
        else -> "$n B"
    }

    private fun fileActions(e: FtpClient.Entry) {
        val full = FtpClient.join(path, e.name)
        val options = ArrayList<Pair<String, () -> Unit>>()
        if (!e.dir) options += "Descargar al celular" to { download(e, full) }
        if (interact()) {
            options += "Renombrar" to { rename(e, full) }
            options += "Borrar" to { delete(e, full) }
        }
        if (options.isEmpty()) { ui.toast("En Escuchar solo se puede ver y descargar."); return }
        AlertDialog.Builder(ui.a).setTitle(e.name).setItems(options.map { it.first }.toTypedArray()) { _, i -> options[i].second() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun download(e: FtpClient.Entry, full: String) {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"; putExtra(Intent.EXTRA_TITLE, e.name)
        }
        val started = Picks.start(ui.a, i, Picks.FTP_SAVE) { uri ->
            status.text = "Descargando ${e.name}…"
            thread(name = "ftp-bajar") {
                val r = runCatching { ui.a.contentResolver.openOutputStream(uri)!!.use { ftp.download(devId, full, it).first } }
                    .getOrElse { com.enzohenr.bridge.FtpHost.Outcome(false, "No se pudo guardar en el celular.") }
                ui.a.runOnUiThread { refresh(); ui.toast(if (r.ok) "Descargado: ${e.name}" else r.message) }
            }
        }
        if (!started) ui.toast("No hay un selector de archivos en este teléfono")
    }

    private fun upload() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
        val started = Picks.start(ui.a, i, Picks.FTP_UPLOAD) { uri -> confirmUpload(uri) }
        if (!started) ui.toast("No hay un selector de archivos en este teléfono")
    }

    private fun confirmUpload(uri: Uri) {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "archivo"
        runCatching {
            ui.a.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0) ?: name }
        }
        val target = FtpClient.join(path, name)
        AlertDialog.Builder(ui.a).setTitle("¿Subir $name?").setMessage("Se copia a $target en ${device.displayName}. Si ya existe un archivo con ese nombre, se reemplaza.")
            .setNegativeButton("Cancelar", null).setPositiveButton("Subir") { _, _ ->
                status.text = "Subiendo $name…"
                thread(name = "ftp-subir") {
                    val r = runCatching { ui.a.contentResolver.openInputStream(uri)!!.use { ftp.upload(devId, target, it).first } }
                        .getOrElse { com.enzohenr.bridge.FtpHost.Outcome(false, "No se pudo leer el archivo del celular.") }
                    ui.a.runOnUiThread { ui.toast(if (r.ok) "Subido: $name" else r.message); load() }
                }
            }.show()
    }

    private fun askName(title: String, start: String, done: (String) -> Unit) {
        val f = ui.field(start, "nombre")
        AlertDialog.Builder(ui.a).setTitle(title).setView(f).setNegativeButton("Cancelar", null)
            .setPositiveButton("Listo") { _, _ ->
                val n = f.text.toString().trim()
                if (n.isEmpty() || '/' in n || n == "." || n == "..") ui.toast("Nombre inválido") else done(n)
            }.show()
    }

    private fun newFolder() = askName("Nueva carpeta", "") { n ->
        thread(name = "ftp-carpeta") {
            val (r, _) = ftp.mkdir(devId, FtpClient.join(path, n))
            ui.a.runOnUiThread { ui.toast(if (r.ok) "Carpeta creada" else r.message); load() }
        }
    }

    private fun rename(e: FtpClient.Entry, full: String) = askName("Renombrar ${e.name}", e.name) { n ->
        thread(name = "ftp-renombrar") {
            val (r, _) = ftp.rename(devId, full, FtpClient.join(path, n))
            ui.a.runOnUiThread { ui.toast(if (r.ok) "Renombrado" else r.message); load() }
        }
    }

    private fun delete(e: FtpClient.Entry, full: String) {
        AlertDialog.Builder(ui.a).setTitle("¿Borrar ${e.name}?")
            .setMessage("Se borra en ${device.displayName} y no se puede deshacer." + if (e.dir) " La carpeta tiene que estar vacía." else "")
            .setNegativeButton("Cancelar", null).setPositiveButton("Borrar") { _, _ ->
                thread(name = "ftp-borrar") {
                    val (r, _) = ftp.delete(devId, full, e.dir)
                    ui.a.runOnUiThread { ui.toast(if (r.ok) "Borrado: ${e.name}" else r.message); load() }
                }
            }.show()
    }
}
