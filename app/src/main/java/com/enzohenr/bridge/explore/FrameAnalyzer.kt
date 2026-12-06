package com.enzohenr.bridge.explore

import org.json.JSONArray
import org.json.JSONObject

/**
 * Reconoce el "formato" de los mensajes de un aparato sin conocer su protocolo:
 * separador de inicio/fin, byte de largo, byte de tipo y qué bytes cambian.
 * No tiene nada escrito para un aparato concreto: lo deduce de lo recibido.
 */
object FrameAnalyzer {

    data class Format(
        val start: Int?,        // byte que abre cada mensaje (p. ej. 0xBB), o null
        val end: Int?,          // byte que lo cierra, o null
        val lengthPos: Int?,    // posición del byte de largo, o null
        val lengthOffset: Int,  // tamaño total = largo + lengthOffset
        val typePos: Int?,      // posición del byte de tipo, o null
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("inicio", start?.let { hex(it) } ?: JSONObject.NULL)
            .put("fin", end?.let { hex(it) } ?: JSONObject.NULL)
            .put("pos_largo", lengthPos ?: JSONObject.NULL)
            .put("largo_mas", lengthOffset)
            .put("pos_tipo", typePos ?: JSONObject.NULL)

        /** Bytes extra entre los datos y el cierre (p. ej. una suma de control). */
        val trailer: Int
            get() = if (lengthPos == null) 0 else lengthOffset - (lengthPos + 1) - (if (end != null) 1 else 0)
    }

    class Result(val format: Format?, val frames: List<ByteArray>, val json: JSONObject, val text: String)

    /** [chunks] = trozos tal como llegaron (cada lectura). */
    fun analyze(chunks: List<ByteArray>): Result {
        val nonEmpty = chunks.filter { it.isNotEmpty() }
        if (nonEmpty.isEmpty()) {
            return Result(null, emptyList(), JSONObject().put("mensajes", 0), "No llegó ningún dato.")
        }
        val start = dominant(nonEmpty.map { it[0].toInt() and 0xFF })
        val end = dominant(nonEmpty.map { it[it.size - 1].toInt() and 0xFF })
        val frames = split(nonEmpty, start, end)

        val (lengthPos, lengthOffset) = findLength(frames)
        val typePos = findType(frames, lengthPos)
        val format = if (start == null && lengthPos == null) null else Format(start, end, lengthPos, lengthOffset, typePos)

        val types = JSONObject()
        val byType = LinkedHashMap<Int, MutableList<ByteArray>>()
        for (f in frames) {
            val t = if (typePos != null && typePos < f.size) f[typePos].toInt() and 0xFF else -1
            byType.getOrPut(t) { ArrayList() }.add(f)
        }
        val lines = ArrayList<String>()
        for ((t, list) in byType) {
            val varying = varyingPositions(list)
            val key = if (t < 0) "sin_tipo" else hex(t)
            types.put(
                key, JSONObject()
                    .put("veces", list.size)
                    .put("largos", JSONArray(list.map { it.size }.distinct()))
                    .put("ejemplo", hex(list[0]))
                    .put("bytes_que_cambian", JSONArray(varying.map { p ->
                        JSONObject().put("pos", p).put("valores", JSONArray(list.mapNotNull { f -> f.getOrNull(p)?.let { hex(it.toInt() and 0xFF) } }.distinct()))
                    }))
            )
            lines += "tipo $key: ${list.size} vez/veces, ej. ${hex(list[0])}" +
                if (varying.isNotEmpty()) " (cambian posiciones ${varying.joinToString()})" else ""
        }
        val json = JSONObject()
            .put("mensajes", frames.size)
            .put("formato", format?.toJson() ?: JSONObject.NULL)
            .put("tipos", types)
        val head = if (format == null) "No se reconoció un formato fijo (${frames.size} trozos)."
        else "Formato: " + listOfNotNull(
            format.start?.let { "abre con ${hex(it)}" },
            format.end?.let { "cierra con ${hex(it)}" },
            format.lengthPos?.let { "largo en posición $it" },
            format.typePos?.let { "tipo en posición $it" },
            if (format.lengthPos != null && format.trailer > 0) "${format.trailer} byte(s) extra antes del cierre" else null,
        ).joinToString(", ") + ". ${frames.size} mensaje(s)."
        return Result(format, frames, json, (listOf(head) + lines).joinToString("\n"))
    }

    /** Arma un mensaje "vacío" de un tipo, con el mismo formato (para preguntarle al aparato por ese tipo). */
    fun emptyFrame(format: Format, example: ByteArray, type: Int): ByteArray? {
        val lp = format.lengthPos ?: return null
        val tp = format.typePos ?: return null
        if (lp >= example.size || tp >= example.size) return null
        val header = example.copyOfRange(0, lp + 1)
        header[tp] = type.toByte()
        header[lp] = 0
        val out = ArrayList<Byte>()
        out.addAll(header.toList())
        repeat(maxOf(0, format.trailer)) { out.add(0) }
        format.end?.let { out.add(it.toByte()) }
        return out.toByteArray()
    }

    /** Cómo calcular el byte extra antes del cierre (si el formato lo tiene). */
    enum class Check { CERO, SUMA, XOR }

    /**
     * Arma un mensaje del [type] con [data], copiando la cabecera de [example] y calculando
     * el byte extra según [check] (sobre los bytes entre el inicio y el byte extra, sin incluirlos).
     */
    fun buildFrame(format: Format, example: ByteArray, type: Int, data: ByteArray, check: Check): ByteArray? {
        val lp = format.lengthPos ?: return null
        val tp = format.typePos ?: return null
        if (lp >= example.size || tp >= example.size || data.size > 255) return null
        val header = example.copyOfRange(0, lp + 1)
        header[tp] = type.toByte()
        header[lp] = data.size.toByte()
        val body = header.toList() + data.toList()
        val out = ArrayList<Byte>(body)
        val from = if (format.start != null) 1 else 0
        repeat(maxOf(0, format.trailer)) { i ->
            val v = when (check) {
                Check.CERO -> 0
                Check.SUMA -> body.drop(from).sumOf { it.toInt() and 0xFF } and 0xFF
                Check.XOR -> body.drop(from).fold(0) { a, b -> a xor (b.toInt() and 0xFF) }
            }
            out.add(if (i == 0) v.toByte() else 0)
        }
        format.end?.let { out.add(it.toByte()) }
        return out.toByteArray()
    }

    // ---------- piezas ----------

    /** El valor que aparece en al menos el 70 % (y en 2 o más) de los casos. */
    private fun dominant(values: List<Int>): Int? {
        if (values.size < 2) return null
        val best = values.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return null
        return if (best.value >= 2 && best.value >= values.size * 0.7) best.key else null
    }

    private fun split(chunks: List<ByteArray>, start: Int?, end: Int?): List<ByteArray> {
        if (start == null) return chunks
        // Si cada trozo ya es un mensaje completo, se usan tal cual
        if (chunks.all { (it[0].toInt() and 0xFF) == start && (end == null || (it[it.size - 1].toInt() and 0xFF) == end) }) return chunks
        val stream = chunks.flatMap { it.toList() }.toByteArray()
        val out = ArrayList<ByteArray>()
        var i = 0
        while (i < stream.size) {
            if ((stream[i].toInt() and 0xFF) != start) { i++; continue }
            var j = i + 1
            val stop = end ?: start
            while (j < stream.size && (stream[j].toInt() and 0xFF) != stop) j++
            if (j >= stream.size) { out += stream.copyOfRange(i, stream.size); break }
            val last = if (end != null) j + 1 else j
            out += stream.copyOfRange(i, last)
            i = last
        }
        return out
    }

    /** Busca una posición cuyo valor + una constante = tamaño del mensaje, igual en todos. */
    private fun findLength(frames: List<ByteArray>): Pair<Int?, Int> {
        if (frames.size < 2 || frames.map { it.size }.distinct().size < 2) return null to 0
        val minLen = frames.minOf { it.size }
        for (p in 1..minOf(4, minLen - 2)) {
            val offsets = frames.map { it.size - (it[p].toInt() and 0xFF) }.distinct()
            if (offsets.size == 1 && offsets[0] > p) return p to offsets[0]
        }
        return null to 0
    }

    /** Primera posición de la cabecera (que no sea el largo) con pocos valores distintos. */
    private fun findType(frames: List<ByteArray>, lengthPos: Int?): Int? {
        if (frames.isEmpty()) return null
        val minLen = frames.minOf { it.size }
        val candidates = (1..minOf(3, minLen - 1)).filter { it != lengthPos }
        if (lengthPos != null) {
            // con largo conocido, el tipo suele estar justo antes o justo después
            for (p in listOf(lengthPos - 1, lengthPos + 1)) if (p in candidates) return p
        }
        return candidates.firstOrNull()
    }

    private fun varyingPositions(list: List<ByteArray>): List<Int> {
        if (list.size < 2) return emptyList()
        val maxLen = list.maxOf { it.size }
        return (0 until maxLen).filter { p -> list.mapNotNull { it.getOrNull(p) }.distinct().size > 1 }
    }

    fun hex(b: Int) = "%02X".format(b and 0xFF)

    fun hex(b: ByteArray) = b.joinToString(" ") { "%02X".format(it) }

    fun parseHex(s: String): ByteArray? {
        val c = s.replace(" ", "").replace(":", "")
        if (c.isEmpty() || c.length % 2 != 0 || !c.all { it in "0123456789abcdefABCDEF" }) return null
        return ByteArray(c.length / 2) { c.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    /** Saca los bytes de las líneas "+0,52s RX 11: BB 01 … | ascii" que entrega rfcomm read. */
    fun chunksFromRx(rx: String): List<ByteArray> {
        val re = Regex("RX \\d+: ([0-9A-F ]+?) \\|")
        return rx.lineSequence().mapNotNull { re.find(it)?.groupValues?.get(1)?.let(::parseHex) }.toList()
    }
}
