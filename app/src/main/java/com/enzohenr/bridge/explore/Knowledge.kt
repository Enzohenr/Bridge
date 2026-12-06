package com.enzohenr.bridge.explore

import com.enzohenr.bridge.Device
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Conocimiento acumulado, guardado por CATEGORÍA y no por aparato:
 *   tipo:<tipo>                         p. ej. tipo:parlante
 *   fabricante:<fabricante>             p. ej. fabricante:JBL
 *   modelo:<fabricante>|<modelo>        p. ej. modelo:JBL|JBL Go 3
 *   firmware:<fabricante>|<modelo>|<fw>
 *
 * Lo que se aprende con un aparato queda disponible para cualquier otro de la misma categoría.
 * Cada categoría guarda: resultados de pruebas, formato de mensajes, tipos vistos y lista negra.
 * [file] null = solo en memoria (pruebas internas).
 */
class Knowledge(private val file: File?) {
    private var root = JSONObject()

    init {
        try { file?.takeIf { it.exists() }?.let { root = JSONObject(it.readText()) } } catch (_: Exception) { }
    }

    /** Categorías de un aparato, de la más general a la más específica. */
    fun keysFor(d: Device): List<String> {
        val v = d.vendor.trim()
        val m = d.model.trim()
        val f = d.firmware.trim()
        return listOfNotNull(
            d.kind.takeIf { it.isNotBlank() }?.let { "tipo:$it" },
            v.takeIf { it.isNotBlank() }?.let { "fabricante:$it" },
            if (v.isNotBlank() && m.isNotBlank()) "modelo:$v|$m" else null,
            if (v.isNotBlank() && m.isNotBlank() && f.isNotBlank()) "firmware:$v|$m|$f" else null,
        )
    }

    /** Las categorías "propias" (sin el tipo genérico): donde se guarda la lista negra y el formato. */
    private fun specificKeys(d: Device) = keysFor(d).filter { !it.startsWith("tipo:") }

    @Synchronized
    private fun node(key: String): JSONObject = root.optJSONObject(key) ?: JSONObject().also { root.put(key, it) }

    /** Anota el resultado de una prueba (ok / no / sin_respuesta / error / no_aplica) en todas sus categorías. */
    @Synchronized
    fun recordTest(d: Device, testId: String, result: String, detail: String = "") {
        for (k in keysFor(d)) {
            val tests = node(k).optJSONObject("pruebas") ?: JSONObject().also { node(k).put("pruebas", it) }
            val t = tests.optJSONObject(testId) ?: JSONObject().also { tests.put(testId, it) }
            t.put(result, t.optInt(result, 0) + 1)
            t.put("ultimo", result)
            if (detail.isNotBlank()) t.put("detalle", detail.take(300))
            t.put("ts", System.currentTimeMillis())
        }
        save()
    }

    /** Guarda el formato de mensajes reconocido (solo en fabricante / modelo / firmware). */
    @Synchronized
    fun recordFormat(d: Device, analysis: JSONObject) {
        for (k in specificKeys(d)) node(k).put("formato_mensajes", analysis)
        save()
    }

    /** Envíos del barrido ya probados sin respuesta, por modelo/firmware (para no repetirlos). */
    @Synchronized
    fun markSwept(d: Device, hex: String) {
        for (k in specificKeys(d).filter { !it.startsWith("fabricante:") }) {
            val arr = node(k).optJSONArray("barrido_sin_respuesta") ?: JSONArray().also { node(k).put("barrido_sin_respuesta", it) }
            arr.put(norm(hex))
        }
        save()
    }

    @Synchronized
    fun wasSwept(d: Device, hex: String): Boolean {
        val h = norm(hex)
        for (k in specificKeys(d).filter { !it.startsWith("fabricante:") }) {
            val arr = root.optJSONObject(k)?.optJSONArray("barrido_sin_respuesta") ?: continue
            for (i in 0 until arr.length()) if (arr.optString(i) == h) return true
        }
        return false
    }

    @Synchronized
    fun addBlacklist(d: Device, hex: String, reason: String) {
        for (k in specificKeys(d)) {
            val arr = node(k).optJSONArray("lista_negra") ?: JSONArray().also { node(k).put("lista_negra", it) }
            arr.put(JSONObject().put("hex", hex).put("motivo", reason).put("ts", System.currentTimeMillis()))
        }
        save()
    }

    /** ¿Este envío está en la lista negra del fabricante, modelo o firmware? */
    @Synchronized
    fun isBlacklisted(d: Device, hex: String): String? {
        val h = norm(hex)
        for (k in specificKeys(d)) {
            val arr = root.optJSONObject(k)?.optJSONArray("lista_negra") ?: continue
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                if (norm(e.optString("hex")) == h) return "$k: ${e.optString("motivo")}"
            }
        }
        return null
    }

    /** Lo ya sabido de una prueba para este aparato: se usa la categoría más específica que la tenga. */
    @Synchronized
    fun known(d: Device, testId: String): Pair<String, JSONObject>? {
        for (k in keysFor(d).asReversed()) {
            val t = root.optJSONObject(k)?.optJSONObject("pruebas")?.optJSONObject(testId) ?: continue
            return k to t
        }
        return null
    }

    @Synchronized
    fun forDevice(d: Device): JSONObject {
        val o = JSONObject()
        for (k in keysFor(d)) root.optJSONObject(k)?.let { o.put(k, JSONObject(it.toString())) }
        return o
    }

    @Synchronized
    fun all(): JSONObject = JSONObject(root.toString())

    private fun norm(h: String) = h.replace(" ", "").replace(":", "").uppercase()

    @Synchronized
    private fun save() {
        try {
            file?.let {
                it.parentFile?.mkdirs()
                it.writeText(root.toString(1))
            }
        } catch (_: Exception) { }
    }
}
