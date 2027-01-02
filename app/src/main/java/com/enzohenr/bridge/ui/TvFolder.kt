package com.enzohenr.bridge.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.enzohenr.bridge.App
import com.enzohenr.bridge.Command
import com.enzohenr.bridge.Device
import com.enzohenr.bridge.EventLog
import com.enzohenr.bridge.FileShare
import com.enzohenr.bridge.Level
import com.enzohenr.bridge.looksLikeTv
import org.json.JSONObject

/**
 * Carpeta para la TV: archivos que el usuario pasa a Bridge (Compartir con Bridge o Agregar)
 * y que puede lanzar a la TV. Es una carpeta privada de la app: nunca muestra carpetas del teléfono.
 * Lanzar usa la misma operación que Claude ("net share"), con sus reglas: solo la TV en Interactuar
 * puede descargarlo, la dirección vence sola y todo queda en el Registro.
 */
class TvFolder(private val ui: Ui) {
    companion object {
        const val REQ_ADD = 71
        const val MINUTES = 30
        val PICK_TYPES = arrayOf("image/jpeg", "image/png", "video/mp4", "audio/mpeg", "audio/mp4", "text/html")
    }

    private val list = ui.column()
    private val empty = ui.hint("Vacía. Comparte una foto, video, canción o página con Bridge desde otra app, o toca Agregar.")

    val view: View = ui.card(
        ui.title("Carpeta para la TV"),
        ui.hint("Lo que pongas aquí lo puedes lanzar a la TV. Solo la TV en Interactuar lo puede abrir, y la dirección vence en $MINUTES minutos."),
        empty,
        list,
        ui.secondary("Agregar") { pick() },
    )

    private fun pick() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, PICK_TYPES)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        try { ui.a.startActivityForResult(i, REQ_ADD) } catch (_: Exception) { ui.toast("No hay un selector de archivos en este teléfono") }
    }

    private fun tvs(): List<Device> = App.devices.all().filter { it.transport == "net" && looksLikeTv(it) && it.level == Level.INTERACTUAR }

    fun refresh() {
        list.removeAllViews()
        val files = App.fileShare.list()
        empty.visibility = if (files.isEmpty()) View.VISIBLE else View.GONE
        val shared = App.fileShare.activeShares()
        for (f in files) {
            val type = FileShare.typeOf(f.name).orEmpty()
            val kind = when {
                type.startsWith("image/") -> "Imagen"
                type.startsWith("video/") -> "Video"
                type.startsWith("audio/") -> "Audio"
                type.startsWith("text/html") -> "Página"
                else -> "Archivo"
            }
            val size = if (f.length() >= 1024 * 1024) "%.1f MB".format(f.length() / 1048576.0) else "${(f.length() + 1023) / 1024} KB"
            val name = ui.text(15f, ui.white, bold = true, s = f.name)
            val info = ui.hint("$kind · $size" + if (shared[f.name].isNullOrEmpty()) "" else " · compartido con la TV")
            val launch = ui.chip("Lanzar", ui.accent, false) { launch(f.name, kind) }
            val remove = ui.chip("Borrar", ui.red, false) { confirmDelete(f.name) }
            val texts = ui.column(name, info).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
            val row = ui.row(texts, launch, remove).apply { setPadding(0, ui.dp(8), 0, ui.dp(4)) }
            (remove.layoutParams as? LinearLayout.LayoutParams)?.marginStart = ui.dp(6)
            list.addView(row)
        }
    }

    private fun confirmDelete(name: String) {
        AlertDialog.Builder(ui.a)
            .setTitle("¿Borrar $name?")
            .setMessage("Se borra de la carpeta de Bridge y deja de estar disponible para la TV. No toca tus fotos ni tus archivos originales.")
            .setPositiveButton("Borrar") { _, _ ->
                App.fileShare.drop(JSONObject().put("name", name))
                refresh()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun launch(name: String, kind: String) {
        val all = tvs()
        if (all.isEmpty()) {
            ui.toast("Primero pon tu TV en Interactuar (Aparatos → ficha de la TV)")
            return
        }
        if (all.size == 1) return launchTo(all[0], name, kind)
        AlertDialog.Builder(ui.a)
            .setTitle("¿A qué TV?")
            .setItems(all.map { it.displayName + " · " + it.address }.toTypedArray()) { _, i -> launchTo(all[i], name, kind) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun launchTo(tv: Device, name: String, kind: String) {
        Thread {
            val r = App.dispatcher.execute(Command(0, 0, "net", "share", tv.address,
                JSONObject().put("name", name).put("minutes", MINUTES).put("corta", true), nota = "Lanzado desde la carpeta de la app"))
            ui.a.runOnUiThread {
                if (!r.ok) {
                    ui.toast("No se pudo: ${r.msg ?: r.code}")
                } else {
                    val typed = (r.data as? JSONObject)?.optString("para_escribir").orEmpty()
                    EventLog.add("info", "Carpeta: $name lanzado a ${tv.displayName}")
                    showAddress(tv, typed, kind)
                }
                refresh()
            }
        }.start()
    }

    private fun showAddress(tv: Device, typed: String, kind: String) {
        val big = ui.text(26f, ui.accent, bold = true, s = typed).apply {
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setTextIsSelectable(true)
            setPadding(0, ui.dp(12), 0, ui.dp(12))
        }
        val how = ui.text(15f, ui.white, s = "Abre el navegador (Web Browser) de ${tv.displayName} y escribe esta dirección con el control:")
        val note = ui.hint(
            (if (kind == "Página") "" else "El envío directo a la pantalla por DLNA todavía está en prueba; por ahora ábrelo en el navegador de la TV.\n") +
                "Vence en $MINUTES minutos y solo esa TV la puede abrir."
        )
        val body = ui.column(how, big, note).apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }
        AlertDialog.Builder(ui.a)
            .setTitle("Lanzar a la TV")
            .setView(body)
            .setPositiveButton("Listo", null)
            .setNegativeButton("Dejar de compartir") { _, _ ->
                App.fileShare.unshare()
                EventLog.add("info", "Carpeta: se dejó de compartir todo")
                refresh()
            }
            .show()
    }
}
