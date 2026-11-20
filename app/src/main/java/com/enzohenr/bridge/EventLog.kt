package com.enzohenr.bridge

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registro de todo lo que pasa: comandos, respuestas, bloqueos, errores.
 * Se guarda en archivos dentro del celular (uno por día, una línea JSON por evento)
 * y las últimas líneas se muestran en la pantalla de la app.
 */
object EventLog {
    private var dir: File? = null
    private val recent = ArrayDeque<String>()
    @Volatile var listener: (() -> Unit)? = null

    fun init(ctx: Context) {
        if (dir == null) dir = File(ctx.applicationContext.filesDir, "registro")
    }

    /** kind: info | cmd | resp | bloqueo | error */
    fun add(kind: String, text: String, extra: JSONObject? = null) {
        val now = System.currentTimeMillis()
        synchronized(this) {
            val o = (extra ?: JSONObject()).put("ts", now).put("kind", kind).put("text", text)
            try {
                dir?.let { d ->
                    d.mkdirs()
                    File(d, fmt("yyyy-MM-dd", now) + ".jsonl").appendText(o.toString() + "\n")
                }
            } catch (_: Exception) { }
            recent.addLast(fmt("HH:mm:ss", now) + "  " + text)
            while (recent.size > 200) recent.removeFirst()
        }
        listener?.invoke()
    }

    fun recentLines(): List<String> = synchronized(this) { recent.toList() }

    private fun fmt(p: String, t: Long) = SimpleDateFormat(p, Locale.US).format(Date(t))
}
