package com.enzohenr.bridge.ui

import org.json.JSONObject

/** Summary from the local catalogue. Never treats dispatcher OK as device acceptance. */
internal object DeviceEvidence {
    data class Finding(val label: String, val state: String)

    fun summarize(entries: List<JSONObject>): List<Finding> {
        val found = linkedMapOf<String, Finding>()
        for (entry in entries.asReversed()) {
            val op = entry.optString("op")
            val kind = entry.optString("tipo")
            val data = runCatching { JSONObject(entry.optString("data")) }.getOrNull()
            val status = data?.optInt("status", -1) ?: -1
            val result = when {
                kind == "prueba" && entry.optString("code") == "confirmado" ->
                    Finding(entry.optString("nota").ifBlank { "Prueba registrada" }, "Verificado")
                entry.optString("code") != "OK" || status >= 300 -> null
                kind == "escuchar" && op in setOf("info", "get", "read") && data != null &&
                    (op != "get" || status in 200..299) ->
                    Finding(when (op) { "info" -> "Ficha del aparato"; "get" -> "Consulta"; else -> "Lectura" }, "Consultado")
                kind == "interactuar" && op in setOf("http", "write") &&
                    (status in 200..299 || data?.optString("rx")?.let { Regex("\\|\\s*OK[.\\s]*(?:$|\\n)").containsMatchIn(it) } == true) ->
                    Finding("Respuesta a una orden", "Orden aceptada")
                else -> null
            } ?: continue
            found.putIfAbsent(result.label, result)
        }
        return found.values.take(5)
    }
}
