package com.enzohenr.bridge

import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketTimeoutException

/**
 * Escuchar quién busca en el Wi-Fi: anota las búsquedas SSDP (M-SEARCH) que hacen otros aparatos,
 * por ejemplo un Echo cuando le dices «Alexa, descubre dispositivos».
 *
 * SOLO ESCUCHA: nunca responde, nunca anuncia y nunca envía un paquete. Se apaga sola al terminar el
 * tiempo (máx. [MAX_SECONDS]) y guarda solo lo necesario, en memoria: IP local, qué buscó, cuántas veces
 * y el programa que preguntó. Las IPs que no son de la red local se ignoran.
 */
class NetListen(
    private val log: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    companion object {
        const val MIN_SECONDS = 10
        const val DEFAULT_SECONDS = 60
        const val MAX_SECONDS = 120
        const val MAX_ROWS = 64
        const val PORT = 1900
        const val GROUP = "239.255.255.250"

        /** Una búsqueda M-SEARCH, o null si el texto no lo es. */
        fun parse(text: String, ip: String): Search? {
            val lines = text.split("\r\n", "\n")
            val first = lines.firstOrNull()?.trim()?.uppercase() ?: return null
            if (!first.startsWith("M-SEARCH")) return null
            if (!NetGuard.isLocal(ip) || NetGuard.parseIpv4(ip) == null) return null
            val h = HashMap<String, String>()
            for (l in lines.drop(1)) {
                val i = l.indexOf(':')
                if (i > 0) h[l.substring(0, i).trim().uppercase()] = l.substring(i + 1).trim()
            }
            return Search(
                ip = ip,
                st = clean(h["ST"], 160).ifBlank { "(sin tipo)" },
                mx = clean(h["MX"], 8),
                man = clean(h["MAN"], 40),
                userAgent = clean(h["USER-AGENT"], 120),
            )
        }

        private fun clean(s: String?, max: Int) =
            s.orEmpty().filter { it.code in 0x20..0x7e }.trim().take(max)

        /** Qué buscó, en palabras simples. */
        fun describe(st: String): String {
            val s = st.lowercase()
            return when {
                "belkin" in s || "wemo" in s || "controllee" in s -> "enchufes WeMo"
                "hue" in s || "philips" in s -> "luces Hue"
                s == "urn:schemas-upnp-org:device:basic:1" -> "luces Hue u otros aparatos básicos"
                s == "ssdp:all" -> "cualquier aparato"
                s == "upnp:rootdevice" -> "cualquier aparato (equipos principales)"
                "dial-multiscreen" in s || "urn:dial" in s -> "aparatos para enviar video (DIAL)"
                "roku" in s -> "aparatos Roku"
                "mediarenderer" in s -> "pantallas o parlantes que reproducen (DLNA)"
                "mediaserver" in s -> "servidores de fotos y música (DLNA)"
                "internetgatewaydevice" in s || "wanipconnection" in s -> "el router"
                "zoneplayer" in s || "sonos" in s -> "parlantes Sonos"
                "avtransport" in s || "renderingcontrol" in s -> "reproductores de música o video"
                else -> st
            }
        }
    }

    data class Search(val ip: String, val st: String, val mx: String, val man: String, val userAgent: String)

    class Heard(val ip: String, val st: String) {
        var count = 0
        var first = 0L
        var last = 0L
        var mx = ""
        var userAgent = ""
        val what: String get() = describe(st)
    }

    private val heard = LinkedHashMap<String, Heard>()
    private var socket: DatagramSocket? = null
    private var thread: Thread? = null
    @Volatile private var endsAt = 0L
    @Volatile var running = false
        private set
    @Volatile var lastError: String? = null
        private set
    @Volatile var startedAt = 0L
        private set

    val secondsLeft: Int get() = if (!running) 0 else ((endsAt - clock()).coerceAtLeast(0) + 999).toInt() / 1000

    /** Anota una búsqueda. Devuelve true si es la primera vez que esa IP busca ese tipo. */
    fun record(s: Search): Boolean = synchronized(heard) {
        val key = s.ip + " " + s.st
        var h = heard[key]
        val isNew = h == null
        if (h == null) {
            if (heard.size >= MAX_ROWS) return false
            h = Heard(s.ip, s.st).also { it.first = clock(); heard[key] = it }
        }
        h.count++
        h.last = clock()
        if (s.mx.isNotBlank()) h.mx = s.mx
        if (s.userAgent.isNotBlank()) h.userAgent = s.userAgent
        if (isNew) log("Escucha: ${s.ip} buscó ${describe(s.st)} (${s.st})")
        isNew
    }

    /** Procesa un paquete recibido. */
    fun feed(data: ByteArray, length: Int, ip: String): Boolean {
        val s = parse(String(data, 0, length, Charsets.UTF_8), ip) ?: return false
        return record(s)
    }

    fun list(): List<Heard> = synchronized(heard) {
        heard.values.sortedWith(compareBy<Heard>({ it.ip }, { -it.count }))
    }

    /**
     * Empieza a escuchar con un socket ya abierto (en el Wi-Fi: puerto 1900, unido al grupo SSDP).
     * Borra lo escuchado antes. Nunca envía nada por [s]. [onDone] corre al terminar, en el hilo de escucha.
     */
    fun start(s: DatagramSocket, seconds: Int, onDone: () -> Unit = {}): Boolean {
        synchronized(this) {
            if (running) { try { s.close() } catch (_: Exception) { }; return false }
            synchronized(heard) { heard.clear() }
            lastError = null
            socket = s
            startedAt = clock()
            endsAt = startedAt + seconds.coerceIn(MIN_SECONDS, MAX_SECONDS) * 1000L
            running = true
        }
        log("Escucha de búsquedas iniciada (${seconds.coerceIn(MIN_SECONDS, MAX_SECONDS)} s, solo escucha)")
        thread = Thread({ loop(s, onDone) }, "escucha-ssdp").apply { isDaemon = true; start() }
        return true
    }

    private fun loop(s: DatagramSocket, onDone: () -> Unit) {
        val buf = ByteArray(2048)
        try {
            s.soTimeout = 500
            while (!s.isClosed && clock() < endsAt) {
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                val ip = p.address?.hostAddress ?: continue
                feed(p.data, p.length, ip)
            }
        } catch (e: Exception) {
            if (!s.isClosed) lastError = "${e.javaClass.simpleName}: ${e.message}"
        } finally {
            try { s.close() } catch (_: Exception) { }
            synchronized(this) { if (socket === s) { running = false; socket = null } }
            val rows = list()
            log("Escucha terminada: ${rows.sumOf { it.count }} búsqueda(s) de ${rows.map { it.ip }.distinct().size} aparato(s)" +
                (lastError?.let { " · error: $it" } ?: ""))
            try { onDone() } catch (_: Exception) { }
        }
    }

    /** Detiene la escucha (lo escuchado se conserva hasta la próxima). */
    fun stop() {
        val s = synchronized(this) { if (!running) return; running = false; socket }
        try { s?.close() } catch (_: Exception) { }
    }

    /** Resumen para el buzón. [nameOf] da el nombre del aparato si ya está en Bridge. */
    fun toJson(nameOf: (String) -> String = { "" }): JSONObject = JSONObject()
        .put("escuchando", running)
        .put("quedan_s", secondsLeft)
        .put("solo_escucha", true)
        .apply { lastError?.let { put("error", it) } }
        .put("busquedas", JSONArray(list().map { h ->
            JSONObject()
                .put("dev", h.ip)
                .put("nombre", nameOf(h.ip))
                .put("que_busca", h.what)
                .put("st", h.st)
                .put("veces", h.count)
                .put("mx", h.mx)
                .put("user_agent", h.userAgent)
                .put("primera_ms", h.first - startedAt)
                .put("ultima_ms", h.last - startedAt)
        }))
}
