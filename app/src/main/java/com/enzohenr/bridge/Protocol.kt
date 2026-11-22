package com.enzohenr.bridge

import org.json.JSONObject

/**
 * Un comando leído del buzón.
 *
 * En GitHub se escribe como un comentario cuya PRIMERA línea es:
 *   CMD {"v":1,"t":"rfcomm","op":"write","dev":"AA:BB:..","args":{"hex":"0102"}}
 * o, para lo más simple, el atajo:  CMD ping   (equivale a {"t":"sys","op":"ping"})
 */
data class Command(
    val commentId: Long,
    val issue: Int,
    /** Transporte: sys, loop, rfcomm, ble, tcp, udp, http, mdns… */
    val t: String,
    /** Operación: ping, open, read, write, close… */
    val op: String,
    /** Aparato al que apunta (dirección MAC, IP:puerto…), si corresponde. */
    val dev: String?,
    val args: JSONObject,
    /** Para qué mando este comando (queda en el catálogo del aparato). */
    val nota: String? = null,
) {
    /** Identificador del aparato al que apunta, o null si no apunta a uno. */
    val deviceId: String? get() = dev?.let { Device.id(t, if (t in MAC_TRANSPORTS) it.uppercase() else it) }

    companion object {
        /** Transportes cuyo "dev" es una dirección MAC (se normaliza a mayúsculas). */
        val MAC_TRANSPORTS = setOf("rfcomm", "ble")
    }
}

/** Un aparato encontrado por una búsqueda: dirección (dentro del transporte), nombre y tipo. */
data class Found(val address: String, val name: String = "", val kind: String = "")

/** Respuesta común a todos los transportes. */
data class Reply(
    val code: String,
    val data: Any? = null,
    val msg: String? = null,
    /** Aparatos encontrados por una búsqueda. Se anotan como BLOQUEADO. */
    val found: List<Found> = emptyList(),
) {
    val ok: Boolean get() = code == OK

    companion object {
        const val OK = "OK"
        const val BLOQUEADO = "BLOQUEADO"
        const val ESPERANDO_PERMISO = "ESPERANDO_PERMISO"
        const val TIEMPO_AGOTADO = "TIEMPO_AGOTADO"
        const val ERROR = "ERROR"
        const val MAL_FORMADO = "MAL_FORMADO"
    }
}

object Protocol {
    const val VERSION = 1

    /** Tope de un comentario de GitHub (65.536) con margen. */
    const val MAX_COMMENT = 60_000

    /** Texto que sigue a "CMD " en la primera línea, o null si el comentario no es un comando. */
    fun commandText(body: String): String? {
        val first = body.trim().lineSequence().firstOrNull()?.trim() ?: return null
        if (!first.startsWith("CMD ")) return null
        return first.removePrefix("CMD ").trim().ifEmpty { null }
    }

    /** Interpreta un comando. Lanza IllegalArgumentException con un mensaje claro si está mal. */
    fun parse(text: String, commentId: Long, issue: Int): Command {
        if (!text.startsWith("{")) {
            val word = text.split(Regex("\\s+"), limit = 2)[0].lowercase()
            return Command(commentId, issue, "sys", word, null, JSONObject())
        }
        val o = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IllegalArgumentException("JSON inválido: ${e.message}")
        }
        val v = o.optInt("v", VERSION)
        require(v == VERSION) { "versión de protocolo $v no soportada (esta app usa $VERSION)" }
        val op = o.optString("op", "").trim().lowercase()
        require(op.isNotEmpty()) { "falta \"op\"" }
        val t = o.optString("t", "sys").trim().lowercase().ifEmpty { "sys" }
        val dev = if (o.has("dev") && !o.isNull("dev")) o.getString("dev").trim() else null
        val args = o.optJSONObject("args") ?: JSONObject()
        val nota = o.optString("nota", "").trim().ifEmpty { null }
        return Command(commentId, issue, t, op, dev, args, nota)
    }

    /** Arma el comentario de respuesta: "RESP <id>" + bloque JSON. */
    fun formatReply(commentId: Long, r: Reply, ms: Long): String {
        val o = JSONObject().put("v", VERSION).put("ok", r.ok).put("code", r.code).put("ms", ms)
        if (r.msg != null) o.put("msg", r.msg)
        if (r.data != null) o.put("data", r.data)
        var json = o.toString(1)
        if (json.length > MAX_COMMENT) {
            o.remove("data")
            o.put("truncado", true)
            o.put("data_inicio", r.data.toString().take(MAX_COMMENT / 2))
            json = o.toString(1)
        }
        return "RESP $commentId\n```json\n$json\n```"
    }
}
