package com.enzohenr.bridge.ui

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.enzohenr.bridge.AdbCommands
import com.enzohenr.bridge.ApkInspect
import com.enzohenr.bridge.App
import com.enzohenr.bridge.EventLog
import java.io.File
import kotlin.concurrent.thread

/** «Revisar APK»: copia el archivo a la caché de Bridge, lo lee sin instalarlo y borra la copia. */
internal class ApkReview(private val ui: Ui) {
    fun pick() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
        if (!Picks.start(ui.a, i, Picks.APK_REVIEW) { review(it) }) ui.toast("No hay un selector de archivos en este teléfono")
    }

    private fun review(uri: Uri) {
        var name = "archivo.apk"
        runCatching {
            ui.a.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0) ?: name }
        }
        ui.toast("Leyendo $name…")
        thread(name = "revisar-apk") {
            val tmp = File(ui.a.cacheDir, "revisar.apk")
            val result = runCatching {
                ui.a.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                ApkInspect.inspect(tmp, name)
            }
            tmp.delete()
            ui.a.runOnUiThread {
                result.onFailure {
                    EventLog.add("error", "Revisar APK: no se pudo leer $name")
                    ui.toast("No parece un APK que se pueda leer.")
                }.onSuccess { r -> show(r) }
            }
        }
    }

    private fun show(r: ApkInspect.Report) {
        val text = r.text()
        EventLog.add("info", "Revisar APK: ${name(r)} · ${r.packageName} ${r.versionName}")
        val warn = if (AdbCommands.suspicious(r.packageName)) "⚠ El nombre del paquete coincide con las apps que se reportaron como sospechosas.\n\n" else ""
        AlertDialog.Builder(ui.a).setTitle(r.packageName.ifBlank { r.fileName })
            .setMessage(warn + text)
            .setNegativeButton("Cerrar", null)
            .setPositiveButton("Dejar para Claude en el buzón") { _, _ ->
                App.apkReport = text
                EventLog.add("info", "Revisar APK: informe de ${r.packageName} dejado para el buzón (solo texto)")
                ui.toast("Listo. Se puede leer por el buzón con «net apk».")
            }.show()
    }

    private fun name(r: ApkInspect.Report) = r.fileName
}
