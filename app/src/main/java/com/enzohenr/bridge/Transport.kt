package com.enzohenr.bridge

import org.json.JSONArray
import org.json.JSONObject

/**
 * Un "transporte" es una forma de hablar con aparatos (Bluetooth clásico, BLE, red…).
 * Todos cumplen este mismo contrato, así que sumar uno nuevo no toca el resto de la app.
 *
 * Cada operación cae en uno de tres grupos:
 *  - generales:  no apuntan a un aparato (buscar, ayuda). Siempre permitidas.
 *  - escuchar:   apuntan a un aparato pero no le mandan nada (conectar, leer, info).
 *  - interactuar: todas las demás (enviar). Requieren el nivel Interactuar.
 */
interface Transport {
    val name: String
    val ops: List<String>
    val generalOps: Set<String>
    val listenOps: Set<String>

    fun handle(cmd: Command): Reply

    /** Motivo para rechazar una dirección de aparato antes de anotarla (p. ej. una IP de internet), o null. */
    fun refuseDev(dev: String): String? = null

    /** Cierra todas las conexiones abiertas. */
    fun closeAll() {}
}

/**
 * Recibe cada comando, busca su transporte, revisa el nivel del aparato, lo ejecuta
 * y lo anota en el catálogo del aparato. Nunca deja escapar una excepción.
 */
class Dispatcher(private val devices: Devices, private val catalog: Catalog) {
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

        if (cmd.op in t.generalOps) {
            val r = run(t, cmd)
            for (f in r.found) devices.seen(Device.id(t.name, f.address), f.name, f.kind)
            return r
        }

        val id = cmd.deviceId ?: return Reply(Reply.MAL_FORMADO, msg = "\"${cmd.op}\" necesita \"dev\" (el aparato)")
        t.refuseDev(cmd.dev!!)?.let { return Reply(Reply.MAL_FORMADO, msg = it) }
        val device = devices.seen(id)
        val needed = if (cmd.op in t.listenOps) Level.ESCUCHAR else Level.INTERACTUAR
        if (device.level < needed) {
            val msg = if (device.level == Level.BLOQUEADO) {
                "$id está Bloqueado. Para seguir, ponlo en ${needed.label} en la app."
            } else {
                "$id está en ${device.level.label}; \"${cmd.op}\" necesita ${needed.label}."
            }
            EventLog.add("bloqueo", msg)
            return Reply(Reply.BLOQUEADO, msg = msg)
        }

        val t0 = System.currentTimeMillis()
        val r = run(t, cmd)
        // Las lecturas sin datos no aportan al catálogo (la exploración lee seguido)
        if (cmd.op == "read" && r.ok && r.data.toString().contains("(sin datos)")) return r
        catalog.add(
            id, JSONObject()
                .put("tipo", if (needed == Level.ESCUCHAR) "escuchar" else "interactuar")
                .put("op", cmd.op)
                .put("args", cmd.args)
                .put("code", r.code)
                .put("ms", System.currentTimeMillis() - t0)
                .apply {
                    cmd.nota?.let { put("nota", it) }
                    r.msg?.let { put("msg", it) }
                    r.data?.let { put("data", it.toString().take(2000)) }
                }
        )
        return r
    }

    private fun run(t: Transport, cmd: Command): Reply = try {
        t.handle(cmd)
    } catch (e: Exception) {
        Reply(Reply.ERROR, msg = "${e.javaClass.simpleName}: ${e.message}")
    }

    fun closeAll() {
        for (t in transports.values) try { t.closeAll() } catch (_: Exception) { }
    }

    /**
     * Algo que hizo un aparato por su cuenta (se conectó, se desconectó…).
     * Solo se anota en su catálogo si está en Escuchar o Interactuar; si está Bloqueado no se registra.
     */
    fun observe(deviceId: String, entry: JSONObject) {
        val level = devices.get(deviceId)?.level ?: return
        if (level < Level.ESCUCHAR) return
        catalog.add(deviceId, entry)
        EventLog.add("info", "$deviceId: ${entry.optString("data")}")
    }
}

/** Transporte "sys": operaciones del propio puente. Todas generales. */
class SysTransport(
    private val status: () -> JSONObject,
    private val dispatcher: Dispatcher,
    private val devices: Devices,
    private val catalog: Catalog,
) : Transport {
    override val name = "sys"
    override val ops = listOf("ping", "help", "devices", "catalog", "knowledge", "report", "crash")
    override val generalOps = ops.toSet()
    override val listenOps = emptySet<String>()

    override fun handle(cmd: Command): Reply = when (cmd.op) {
        "ping" -> Reply(Reply.OK, status().put("pong", true))
        "help" -> {
            val o = JSONObject()
            for (t in dispatcher.all()) {
                o.put(
                    t.name, JSONObject()
                        .put("generales", JSONArray(t.generalOps.toList()))
                        .put("escuchar", JSONArray(t.listenOps.toList()))
                        .put("interactuar", JSONArray(t.ops.filter { it !in t.generalOps && it !in t.listenOps }))
                )
            }
            Reply(Reply.OK, o)
        }
        "devices" -> {
            val arr = JSONArray()
            for (d in devices.all()) arr.put(d.toJson().put("entradas_catalogo", catalog.count(d.id)))
            Reply(Reply.OK, arr)
        }
        "catalog" -> {
            // args: {"id":"loop:prueba","max":50}
            val id = cmd.args.optString("id", "")
            if (id.isEmpty()) {
                Reply(Reply.MAL_FORMADO, msg = "falta args.id (p. ej. \"loop:prueba\")")
            } else if (devices.level(id) == Level.BLOQUEADO) {
                Reply(Reply.BLOQUEADO, msg = "$id está Bloqueado")
            } else {
                val max = cmd.args.optInt("max", 50).coerceIn(1, 500)
                Reply(Reply.OK, JSONArray(catalog.entries(id, max)))
            }
        }
        "knowledge" -> {
            // args: {"id":"rfcomm:AA:.."} → lo sabido para sus categorías; sin id → todo
            val id = cmd.args.optString("id", "")
            val d = if (id.isEmpty()) null else devices.get(id)
            when {
                id.isEmpty() -> Reply(Reply.OK, App.knowledge.all())
                d == null -> Reply(Reply.MAL_FORMADO, msg = "aparato desconocido: $id")
                else -> Reply(Reply.OK, App.knowledge.forDevice(d))
            }
        }
        "crash" -> App.lastCrash()?.let { Reply(Reply.OK, it) } ?: Reply(Reply.OK, "sin errores guardados")
        "report" -> {
            // args: {"id":"rfcomm:AA:.."} → último informe de exploración (borrador de hoja técnica)
            val id = cmd.args.optString("id", "")
            when {
                id.isEmpty() -> Reply(Reply.MAL_FORMADO, msg = "falta args.id")
                devices.level(id) == Level.BLOQUEADO -> Reply(Reply.BLOQUEADO, msg = "$id está Bloqueado")
                else -> App.lastReport(id)?.let { Reply(Reply.OK, it) } ?: Reply(Reply.ERROR, msg = "todavía no hay informe de $id")
            }
        }
        else -> Reply(Reply.MAL_FORMADO, msg = "op desconocida: ${cmd.op}")
    }
}

/**
 * Aparato de prueba ("loop:prueba"): devuelve lo que se le manda, para ensayar
 * permisos y catálogo sin hardware.
 *  - discover → lo "encuentra"
 *  - info     → (escuchar) describe el aparato
 *  - read     → (escuchar) entrega lo recibido
 *  - write    → (interactuar) recibe bytes en hex y los guarda como respuesta
 */
class LoopTransport : Transport {
    override val name = "loop"
    override val ops = listOf("discover", "info", "read", "write")
    override val generalOps = setOf("discover")
    override val listenOps = setOf("info", "read")

    private val buffer = StringBuilder()

    override fun handle(cmd: Command): Reply = when (cmd.op) {
        "discover" -> Reply(
            Reply.OK, JSONArray().put(JSONObject().put("dev", "prueba").put("nombre", "Aparato de prueba")),
            found = listOf(Found("prueba", "Aparato de prueba", "prueba"))
        )
        "info" -> Reply(Reply.OK, JSONObject().put("nombre", "Aparato de prueba").put("hace", "devuelve lo que recibe"))
        "read" -> synchronized(buffer) {
            val s = buffer.toString().trim()
            buffer.setLength(0)
            Reply(Reply.OK, JSONObject().put("rx", s.ifEmpty { "(nada)" }))
        }
        "write" -> {
            val hex = cmd.args.optString("hex", "").replace(" ", "")
            if (hex.isEmpty() || hex.length % 2 != 0 || !hex.all { it in "0123456789abcdefABCDEF" }) {
                Reply(Reply.MAL_FORMADO, msg = "args.hex inválido")
            } else {
                synchronized(buffer) { buffer.append("ECO ").append(hex.uppercase()).append('\n') }
                Reply(Reply.OK, JSONObject().put("tx_bytes", hex.length / 2))
            }
        }
        else -> Reply(Reply.MAL_FORMADO, msg = "op desconocida: ${cmd.op}")
    }

    override fun closeAll() = synchronized(buffer) { buffer.setLength(0) }
}
