package com.enzohenr.bridge

import org.json.JSONArray
import org.json.JSONObject

/**
 * Un "transporte" es una forma de hablar con aparatos (Bluetooth clásico, BLE, red…).
 * Todos cumplen este mismo contrato, así que sumar uno nuevo no toca el resto de la app.
 */
interface Transport {
    /** Nombre usado en el campo "t" del comando. */
    val name: String

    /** Todas las operaciones que entiende. */
    val ops: List<String>

    /** Las que solo miran (no cambian nada en el aparato). Las demás pasan por el portero. */
    val readOps: Set<String>

    fun handle(cmd: Command): Reply

    /** Cierra todas las conexiones abiertas (al apagar el puente o con "Cortar todo"). */
    fun closeAll() {}
}

/**
 * Recibe cada comando, busca su transporte, revisa permisos y lo ejecuta.
 * Nunca deja escapar una excepción: todo termina en una respuesta con código.
 */
class Dispatcher {
    private val transports = LinkedHashMap<String, Transport>()

    fun register(t: Transport) {
        transports[t.name] = t
    }

    fun all(): Collection<Transport> = transports.values

    fun execute(cmd: Command): Reply {
        val t = transports[cmd.t]
            ?: return Reply(Reply.MAL_FORMADO, msg = "transporte desconocido \"${cmd.t}\" (hay: ${transports.keys.joinToString()})")
        if (cmd.op !in t.ops) {
            return Reply(Reply.MAL_FORMADO, msg = "\"${cmd.t}\" no tiene la operación \"${cmd.op}\" (tiene: ${t.ops.joinToString()})")
        }
        // Etapa 2: aquí el portero revisará los permisos del aparato.
        // Mientras tanto, todo lo que no sea solo mirar queda bloqueado.
        if (cmd.op !in t.readOps) {
            return Reply(Reply.BLOQUEADO, msg = "las escrituras llegan en la etapa 2 (permisos)")
        }
        return try {
            t.handle(cmd)
        } catch (e: Exception) {
            Reply(Reply.ERROR, msg = "${e.javaClass.simpleName}: ${e.message}")
        }
    }

    fun closeAll() {
        for (t in transports.values) try { t.closeAll() } catch (_: Exception) { }
    }
}

/** Transporte "sys": operaciones del propio puente. */
class SysTransport(
    private val status: () -> JSONObject,
    private val dispatcher: Dispatcher,
) : Transport {
    override val name = "sys"
    override val ops = listOf("ping", "help")
    override val readOps = setOf("ping", "help")

    override fun handle(cmd: Command): Reply = when (cmd.op) {
        "ping" -> Reply(Reply.OK, status().put("pong", true))
        "help" -> {
            val o = JSONObject()
            for (t in dispatcher.all()) {
                o.put(t.name, JSONObject().put("ops", JSONArray(t.ops)).put("solo_mirar", JSONArray(t.readOps.toList())))
            }
            Reply(Reply.OK, o)
        }
        else -> Reply(Reply.MAL_FORMADO, msg = "op desconocida: ${cmd.op}")
    }
}
