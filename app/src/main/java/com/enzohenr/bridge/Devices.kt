package com.enzohenr.bridge

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Nivel de permiso de un aparato. Solo se cambia tocando el celular. */
enum class Level(val label: String) {
    BLOQUEADO("Bloqueado"),   // no se hace nada con el aparato
    ESCUCHAR("Escuchar"),     // conectarse, leer, registrar lo que manda
    INTERACTUAR("Interactuar"); // además, enviarle comandos

    companion object {
        fun parse(s: String?) = values().firstOrNull { it.name == s } ?: BLOQUEADO
    }
}

class Device(
    /** Identificador: "<transporte>:<dirección>", p. ej. "rfcomm:AA:BB:CC:DD:EE:FF". */
    val id: String,
    var name: String,
    var level: Level,
    val firstSeen: Long,
    var lastSeen: Long,
    /** Tipo de aparato (parlante, audífonos, teléfono…), deducido de lo que anuncia. */
    var kind: String = "",
    /** Fabricante, modelo y firmware: claves para compartir lo aprendido entre aparatos parecidos. */
    var vendor: String = "",
    var model: String = "",
    var firmware: String = "",
    var alias: String = "",
) {
    val transport: String get() = id.substringBefore(":")
    val address: String get() = id.substringAfter(":")
    val displayName: String get() = alias.ifBlank { name.ifBlank { kind.ifBlank { "Aparato sin nombre" } } }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("nombre", name).put("nivel", level.name)
        .put("tipo", kind).put("fabricante", vendor).put("modelo", model).put("firmware", firmware)
        .put("visto_primero", firstSeen).put("visto_ultimo", lastSeen)
        .apply { if (alias.isNotEmpty()) put("alias", alias) }

    companion object {
        const val MAX_ALIAS_CODE_POINTS = 48

        fun cleanAlias(input: String): String {
            val oneLine = input.map { if (it.isWhitespace() || it.isISOControl()) ' ' else it }
                .joinToString("").replace(Regex(" +"), " ").trim()
            val length = oneLine.codePointCount(0, oneLine.length)
            return oneLine.substring(0, oneLine.offsetByCodePoints(0, minOf(length, MAX_ALIAS_CODE_POINTS))).trimEnd()
        }

        fun id(transport: String, address: String) = "$transport:$address"

        fun fromJson(o: JSONObject) = Device(
            o.getString("id"), o.optString("nombre", ""), Level.parse(o.optString("nivel")),
            o.optLong("visto_primero"), o.optLong("visto_ultimo"),
            o.optString("tipo", ""), o.optString("fabricante", ""), o.optString("modelo", ""), o.optString("firmware", ""), cleanAlias(o.optString("alias", ""))
        )
    }
}

/** Primera palabra del nombre como fabricante probable ("JBL Go 3" → "JBL"); se puede corregir a mano. */
fun guessVendor(name: String): String {
    val w = name.trim().split(Regex("[\\s_\\-]+")).firstOrNull().orEmpty()
    return if (w.length >= 2 && w.any { it.isLetter() } && w.lowercase() !in setOf("my", "the", "bluetooth", "bt")) w else ""
}

/**
 * Lista de aparatos conocidos con su nivel. Se guarda en el celular.
 * [file] null = solo en memoria (pruebas).
 */
class Devices(private val file: File?) {
    private val map = LinkedHashMap<String, Device>()
    @Volatile var listener: (() -> Unit)? = null

    init {
        try {
            file?.takeIf { it.exists() }?.let { f ->
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) Device.fromJson(arr.getJSONObject(i)).let { d ->
                    // Aparatos guardados antes de la v0.4: completar fabricante y modelo desde el nombre
                    if (d.name.isNotBlank()) {
                        if (d.model.isBlank()) d.model = d.name
                        if (d.vendor.isBlank()) d.vendor = guessVendor(d.name)
                    }
                    map[d.id] = d
                }
            }
        } catch (_: Exception) { }
    }

    fun all(): List<Device> = synchronized(this) { map.values.toList() }

    fun get(id: String): Device? = synchronized(this) { map[id] }

    fun level(id: String): Level = get(id)?.level ?: Level.BLOQUEADO

    /** Anota un aparato visto (por una búsqueda o por un comando). Si es nuevo, queda BLOQUEADO. */
    fun seen(id: String, name: String? = null, kind: String? = null): Device {
        val now = System.currentTimeMillis()
        val d = synchronized(this) {
            val d = map.getOrPut(id) { Device(id, name.orEmpty(), Level.BLOQUEADO, now, now) }
            d.lastSeen = now
            if (!name.isNullOrBlank()) {
                d.name = name
                if (d.model.isBlank()) d.model = name
                if (d.vendor.isBlank()) d.vendor = guessVendor(name)
            }
            if (!kind.isNullOrBlank()) d.kind = kind
            d
        }
        save()
        return d
    }

    /** Lo ajusta el usuario en la ficha del aparato (o lo descubre una exploración). */
    fun setInfo(id: String, vendor: String? = null, model: String? = null, firmware: String? = null, kind: String? = null) {
        synchronized(this) {
            map[id]?.let { d ->
                vendor?.let { d.vendor = it.trim() }
                model?.let { d.model = it.trim() }
                firmware?.let { d.firmware = it.trim() }
                kind?.let { d.kind = it.trim() }
            }
        }
        save()
    }

    /** Nombre local de presentación. No modifica identidad, perfil ni permisos. */
    fun setAlias(id: String, alias: String): Boolean {
        val changed = synchronized(this) {
            val device = map[id] ?: return false
            val clean = Device.cleanAlias(alias)
            if (device.alias == clean) false else {
                device.alias = clean
                true
            }
        }
        if (changed) save()
        return true
    }

    /** SOLO desde la pantalla del celular. */
    fun setLevel(id: String, level: Level) {
        synchronized(this) { map[id]?.level = level }
        save()
    }

    /** Evita que un selector abierto reemplace un permiso cambiado mientras tanto. */
    fun setLevelIfUnchanged(id: String, expected: Level, level: Level): Boolean {
        synchronized(this) {
            val device = map[id] ?: return false
            if (device.level != expected || level == expected) return false
            device.level = level
        }
        save()
        return true
    }

    /** Cortar todo: lo que estaba en Interactuar baja a Escuchar. Devuelve cuántos cambió. */
    fun downgradeAll(): Int {
        var n = 0
        synchronized(this) {
            for (d in map.values) if (d.level == Level.INTERACTUAR) { d.level = Level.ESCUCHAR; n++ }
        }
        save()
        return n
    }

    fun forget(id: String) {
        synchronized(this) { map.remove(id) }
        save()
    }

    private fun save() {
        try {
            file?.let { f ->
                val arr = JSONArray()
                for (d in all()) arr.put(d.toJson())
                f.parentFile?.mkdirs()
                f.writeText(arr.toString(1))
            }
        } catch (_: Exception) { }
        listener?.invoke()
    }
}

/**
 * Catálogo: la ficha de cada aparato. Cada vez que se escucha o se interactúa con él
 * se agrega una línea: qué se hizo, con qué argumentos, qué pasó y para qué (nota).
 * Con eso se arma después la hoja técnica del aparato.
 */
class Catalog(private val dir: File?) {
    private val mem = HashMap<String, MutableList<JSONObject>>() // solo si dir == null

    fun add(deviceId: String, entry: JSONObject) {
        entry.put("ts", System.currentTimeMillis())
        synchronized(this) {
            if (dir == null) {
                mem.getOrPut(deviceId) { ArrayList() }.add(entry)
                return
            }
            try {
                dir.mkdirs()
                File(dir, fileName(deviceId)).appendText(entry.toString() + "\n")
            } catch (_: Exception) { }
        }
    }

    /** Las últimas [max] entradas de un aparato (las más nuevas al final). */
    fun entries(deviceId: String, max: Int = 200): List<JSONObject> = synchronized(this) {
        if (dir == null) return mem[deviceId]?.takeLast(max) ?: emptyList()
        val f = File(dir, fileName(deviceId))
        if (!f.exists()) return emptyList()
        f.readLines().takeLast(max).mapNotNull { try { JSONObject(it) } catch (_: Exception) { null } }
    }

    fun count(deviceId: String): Int = synchronized(this) {
        if (dir == null) return mem[deviceId]?.size ?: 0
        val f = File(dir, fileName(deviceId))
        if (!f.exists()) 0 else f.readLines().size
    }

    private fun fileName(id: String) = id.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".jsonl"
}
