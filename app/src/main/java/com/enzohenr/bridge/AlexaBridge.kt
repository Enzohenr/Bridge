package com.enzohenr.bridge

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/** Qué hace cada aparato para Alexa. Lista cerrada: no hay órdenes libres. */
enum class AlexaKind(val key: String, val defaultName: String, val label: String, val port: Int, val momentary: Boolean) {
    TELE("tele", "Tele", "Encender / apagar la tele", 49401, false),
    SILENCIO("silencio", "Silencio", "Silenciar / quitar el silencio", 49402, false),
    VOL_UP("vol_arriba", "Volumen arriba", "Subir el volumen", 49403, true),
    VOL_DOWN("vol_abajo", "Volumen abajo", "Bajar el volumen", 49404, true),
    ROKU("roku", "Roku", "Cambiar a la entrada del Roku", 49405, true),
    PLAY("play", "Play", "Cambiar a la entrada de la Play", 49406, true),
    MUSICA("musica", "Música", "Poner música de YouTube en el Roku", 49407, false),
    SIGUIENTE("siguiente", "Siguiente", "Pasar a la siguiente canción en el Roku", 49408, true),
    PAUSA("pausa", "Pausa", "Pausar / seguir la música del Roku", 49409, false),
    ANTERIOR("anterior", "Anterior", "Volver a la canción anterior en el Roku", 49410, true),
    REINICIAR("reiniciar", "Reiniciar", "Empezar de nuevo la canción en el Roku", 49411, true);

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key }
    }
}

/**
 * Un aparato para Alexa: nombre que oye Alexa, si está activo, (Roku/Play) la entrada HDMI y
 * (Volumen arriba/abajo) cuántos pasos mueve cada orden.
 */
data class AlexaDevice(
    val kind: AlexaKind, val name: String, val enabled: Boolean = true, val hdmi: Int = 0, val steps: Int = 0,
    /** Solo Música: al apagar, volver al inicio del Roku (true) o no hacer nada (false). */
    val offHome: Boolean = true,
    /** Solo Música: id del video de YouTube que se abre (11 caracteres). */
    val video: String = "",
) {
    val serial: String get() = AlexaBridge.serial(kind.key)
    val usesInput: Boolean get() = kind == AlexaKind.ROKU || kind == AlexaKind.PLAY
    val usesSteps: Boolean get() = kind == AlexaKind.VOL_UP || kind == AlexaKind.VOL_DOWN
    val usesRoku: Boolean get() = kind == AlexaKind.MUSICA
    /** Aparatos que mandan órdenes al Roku (necesitan el Roku en Interactuar). */
    val needsRoku: Boolean get() = kind == AlexaKind.MUSICA || kind == AlexaKind.SIGUIENTE || kind == AlexaKind.PAUSA || kind == AlexaKind.ANTERIOR || kind == AlexaKind.REINICIAR

    fun toJson(): JSONObject = JSONObject().put("key", kind.key).put("nombre", name).put("activo", enabled)
        .apply {
            if (usesInput) put("hdmi", hdmi)
            if (usesSteps) put("pasos", steps)
            if (usesRoku) { put("al_apagar", if (offHome) "inicio" else "nada"); put("video", video) }
        }

    companion object {
        const val MAX_NAME = 32
        const val DEFAULT_STEPS = 5
        const val MAX_STEPS = 10
        /** App de YouTube en el Roku de la casa (leída de /query/apps el 28 dic 2026). */
        const val ROKU_APP_ID = "837"
        const val ROKU_APP_NAME = "YouTube"
        /** Mezcla larga elegida por Enzo el 28 dic 2026. */
        const val DEFAULT_VIDEO = "M5izTDJOw50"
        private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

        /**
         * Id de video de un enlace de YouTube (youtu.be/ID, watch?v=ID, shorts/ID, music.youtube.com) o del id solo.
         * Devuelve null si no se reconoce.
         */
        fun videoId(input: String): String? {
            val t = input.trim()
            if (VIDEO_ID.matches(t)) return t
            val m = Regex("^(?:https?://)?(?:www\\.|m\\.|music\\.)?(?:youtu\\.be/|youtube\\.com/(?:watch\\?(?:[^#]*&)?v=|shorts/|embed/|live/))([A-Za-z0-9_-]{11})(?:[?&#/].*)?$", RegexOption.IGNORE_CASE)
                .find(t) ?: return null
            return m.groupValues[1]
        }

        fun defaults(): List<AlexaDevice> = AlexaKind.entries.map {
            AlexaDevice(it, it.defaultName, true,
                hdmi = when (it) { AlexaKind.ROKU -> 1; AlexaKind.PLAY -> 2; else -> 0 },
                steps = if (it == AlexaKind.VOL_UP || it == AlexaKind.VOL_DOWN) DEFAULT_STEPS else 0,
                video = if (it == AlexaKind.MUSICA) DEFAULT_VIDEO else "")
        }

        /** Lee la configuración guardada; lo que falte o esté mal vuelve al valor de fábrica. */
        fun parse(json: String?): List<AlexaDevice> {
            val saved = HashMap<String, JSONObject>()
            try {
                val arr = JSONArray(json ?: "[]")
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { saved[it.optString("key")] = it }
            } catch (_: Exception) { }
            return defaults().map { d ->
                val o = saved[d.kind.key] ?: return@map d
                val name = o.optString("nombre", d.name).let { if (refuseName(it) == null) cleanName(it) else d.name }
                val hdmi = o.optInt("hdmi", d.hdmi).let { if (d.usesInput && it in 1..4) it else d.hdmi }
                val steps = o.optInt("pasos", d.steps).let { if (d.usesSteps && it in 1..MAX_STEPS) it else d.steps }
                val offHome = if (d.usesRoku) o.optString("al_apagar", "inicio") != "nada" else d.offHome
                val video = if (d.usesRoku) videoId(o.optString("video", "")) ?: d.video else d.video
                d.copy(name = name, enabled = o.optBoolean("activo", true), hdmi = hdmi, steps = steps, offHome = offHome, video = video)
            }.let { list ->
                // Nombres repetidos: el segundo vuelve al de fábrica.
                val seen = HashSet<String>()
                list.map { d -> if (seen.add(d.name.lowercase())) d else d.copy(name = d.kind.defaultName).also { seen.add(it.name.lowercase()) } }
            }
        }

        fun toJson(list: List<AlexaDevice>): String = JSONArray(list.map { it.toJson() }).toString()

        fun cleanName(s: String) = s.trim().replace(Regex("\\s+"), " ")

        /** Motivo para rechazar un nombre, o null si sirve. */
        fun refuseName(s: String): String? {
            val n = cleanName(s)
            return when {
                n.isEmpty() -> "Escribe un nombre."
                n.codePointCount(0, n.length) > MAX_NAME -> "Máximo $MAX_NAME caracteres."
                !Regex("[\\p{L}\\p{N} ]+").matches(n) -> "Usa solo letras, números y espacios."
                else -> null
            }
        }
    }
}

/**
 * Enchufes WeMo imitados para que el Echo de la casa los encuentre (como fauxmo):
 * contesta las búsquedas SSDP del Echo y atiende setup.xml y Get/SetBinaryState por HTTP.
 *
 * Resguardos: solo contesta a IPs de la red local, cada aparato tiene puerto fijo (49401–49406) y una
 * acción fija ([AlexaKind]); la acción real la decide [act] (que exige la tele en Interactuar).
 * No tiene dependencias de Android: los sockets los abre quien la usa.
 */
class AlexaBridge(
    private val devices: () -> List<AlexaDevice>,
    private val act: (AlexaDevice, Boolean, String) -> Boolean,
    private val log: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    companion object {
        const val SSDP_PORT = 1900
        const val SSDP_GROUP = "239.255.255.250"
        private const val BELKIN_ST = "urn:Belkin:device:**"
        private const val ROOT_ST = "upnp:rootdevice"
        private const val MAX_HEADER = 8 * 1024
        private const val MAX_BODY = 8 * 1024

        /** Serie fija por aparato: Alexa lo reconoce aunque cambie el nombre. */
        fun serial(key: String): String {
            val d = MessageDigest.getInstance("SHA-256").digest("bridge-alexa-$key".toByteArray())
            return "BRG" + d.take(6).joinToString("") { "%02X".format(it) }
        }

        fun udn(d: AlexaDevice) = "uuid:Socket-1_0-${d.serial}"

        /** Tipos que contesta para una búsqueda M-SEARCH, o vacío si no corresponde. */
        fun answerTypes(search: String): List<String> {
            val lines = search.split("\r\n", "\n")
            if (lines.firstOrNull()?.trim()?.uppercase()?.startsWith("M-SEARCH") != true) return emptyList()
            val h = HashMap<String, String>()
            for (l in lines.drop(1)) {
                val i = l.indexOf(':')
                if (i > 0) h[l.substring(0, i).trim().uppercase()] = l.substring(i + 1).trim()
            }
            if (!h["MAN"].orEmpty().contains("ssdp:discover", ignoreCase = true)) return emptyList()
            val st = h["ST"].orEmpty()
            return when {
                st.equals(BELKIN_ST, true) || st.startsWith("urn:Belkin:device", true) -> listOf(BELKIN_ST)
                st.equals(ROOT_ST, true) -> listOf(ROOT_ST)
                st.equals("ssdp:all", true) -> listOf(ROOT_ST, BELKIN_ST)
                else -> emptyList()
            }
        }

        private fun httpDate(t: Long): String = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("GMT") }.format(Date(t))

        fun ssdpResponse(d: AlexaDevice, st: String, host: String, now: Long): String =
            "HTTP/1.1 200 OK\r\n" +
                "CACHE-CONTROL: max-age=86400\r\n" +
                "DATE: ${httpDate(now)}\r\n" +
                "EXT:\r\n" +
                "LOCATION: http://$host:${d.kind.port}/setup.xml\r\n" +
                "OPT: \"http://schemas.upnp.org/upnp/1/0/\"; ns=01\r\n" +
                "01-NLS: ${UUID.nameUUIDFromBytes(d.serial.toByteArray())}\r\n" +
                "SERVER: Unspecified, UPnP/1.0, Unspecified\r\n" +
                "ST: $st\r\n" +
                "USN: ${udn(d)}::$st\r\n" +
                "X-User-Agent: redsonic\r\n\r\n"

        private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&apos;")

        fun setupXml(d: AlexaDevice, state: Boolean): String = """<?xml version="1.0"?>
<root xmlns="urn:Belkin:device-1-0">
<specVersion><major>1</major><minor>0</minor></specVersion>
<device>
<deviceType>urn:Belkin:device:controllee:1</deviceType>
<friendlyName>${xml(d.name)}</friendlyName>
<manufacturer>Belkin International Inc.</manufacturer>
<modelName>Socket</modelName>
<modelNumber>3.1415</modelNumber>
<modelDescription>Belkin Plugin Socket 1.0</modelDescription>
<UDN>${udn(d)}</UDN>
<serialNumber>${d.serial}</serialNumber>
<binaryState>${if (state) 1 else 0}</binaryState>
<serviceList>
<service>
<serviceType>urn:Belkin:service:basicevent:1</serviceType>
<serviceId>urn:Belkin:serviceId:basicevent1</serviceId>
<controlURL>/upnp/control/basicevent1</controlURL>
<eventSubURL>/upnp/event/basicevent1</eventSubURL>
<SCPDURL>/eventservice.xml</SCPDURL>
</service>
</serviceList>
</device>
</root>
"""

        const val EVENT_XML = """<?xml version="1.0"?>
<scpd xmlns="urn:Belkin:service-1-0">
<specVersion><major>1</major><minor>0</minor></specVersion>
<actionList>
<action><name>SetBinaryState</name><argumentList><argument><retval/><name>BinaryState</name><relatedStateVariable>BinaryState</relatedStateVariable><direction>in</direction></argument></argumentList></action>
<action><name>GetBinaryState</name><argumentList><argument><retval/><name>BinaryState</name><relatedStateVariable>BinaryState</relatedStateVariable><direction>out</direction></argument></argumentList></action>
</actionList>
<serviceStateTable>
<stateVariable sendEvents="yes"><name>BinaryState</name><dataType>Boolean</dataType><defaultValue>0</defaultValue></stateVariable>
</serviceStateTable>
</scpd>
"""

        fun soap(action: String, state: Boolean) =
            "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
                "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>" +
                "<u:${action}Response xmlns:u=\"urn:Belkin:service:basicevent:1\">" +
                "<BinaryState>${if (state) 1 else 0}</BinaryState></u:${action}Response></s:Body></s:Envelope>"
    }

    class Request(val method: String, val path: String, val headers: Map<String, String>, val body: String)
    class Response(val status: Int, val type: String, val body: String)

    private val state = HashMap<AlexaKind, Boolean>()
    private val lastAnswer = HashMap<String, Long>()
    private val recent = ArrayDeque<JSONObject>()
    private val sockets = ArrayList<java.io.Closeable>()
    @Volatile var running = false
        private set
    @Volatile var host = ""
        private set
    @Volatile var startedAt = 0L
        private set
    var ports = emptyList<Int>()
        private set

    fun stateOf(kind: AlexaKind): Boolean = synchronized(state) { if (kind.momentary) false else state[kind] == true }

    private fun deviceOn(port: Int): AlexaDevice? = devices().firstOrNull { it.enabled && it.kind.port == port }

    /** Contesta una búsqueda SSDP: lista de (respuesta) para enviar a quien preguntó. */
    fun answerSearch(text: String, srcIp: String): List<String> {
        if (!running || !NetGuard.isLocal(srcIp) || NetGuard.parseIpv4(srcIp) == null || srcIp == host) return emptyList()
        val types = answerTypes(text)
        if (types.isEmpty()) return emptyList()
        val list = devices().filter { it.enabled && it.kind.port in ports }
        val now = clock()
        val first = synchronized(lastAnswer) { (lastAnswer.put(srcIp, now) ?: 0L) < now - 10_000 }
        if (first) log("Alexa: ${srcIp} buscó aparatos; le contesté con ${list.size} (${list.joinToString { it.name }})")
        return list.flatMap { d -> types.map { ssdpResponse(d, it, host, now) } }
    }

    /** Atiende una petición HTTP de [srcIp] al aparato de [port]. */
    fun handle(req: Request, port: Int, srcIp: String): Response {
        if (!NetGuard.isLocal(srcIp)) return Response(403, "text/plain", "solo red local")
        val d = deviceOn(port) ?: return Response(404, "text/plain", "sin aparato")
        val path = req.path.substringBefore('?')
        return when {
            req.method == "GET" && path == "/setup.xml" -> {
                noteFetch(d, srcIp)
                Response(200, "text/xml", setupXml(d, stateOf(d.kind)))
            }
            req.method == "GET" && path == "/eventservice.xml" -> Response(200, "text/xml", EVENT_XML)
            req.method == "POST" && path == "/upnp/control/basicevent1" -> control(d, req, srcIp)
            else -> Response(404, "text/plain", "no existe")
        }
    }

    private fun control(d: AlexaDevice, req: Request, srcIp: String): Response {
        val action = req.headers["SOAPACTION"].orEmpty() + " " + req.body
        return when {
            "GetBinaryState" in action -> Response(200, "text/xml", soap("GetBinaryState", stateOf(d.kind)))
            "SetBinaryState" in action -> {
                val m = Regex("<BinaryState>\\s*([01])").find(req.body)
                    ?: return Response(400, "text/plain", "falta BinaryState")
                val on = m.groupValues[1] == "1"
                val ok = try { act(d, on, srcIp) } catch (_: Exception) { false }
                note(d, on, srcIp, ok)
                if (!ok) return Response(500, "text/plain", "la tele no aceptó la orden")
                if (!d.kind.momentary) synchronized(state) { state[d.kind] = on }
                Response(200, "text/xml", soap("SetBinaryState", stateOf(d.kind)))
            }
            else -> Response(400, "text/plain", "acción desconocida")
        }
    }

    private val fetched = HashMap<String, Long>()

    /** Anota (máx. una vez por minuto por aparato) que el Echo pidió la ficha: así se ve si lo está agregando. */
    private fun noteFetch(d: AlexaDevice, srcIp: String) {
        val now = clock()
        val key = "$srcIp ${d.kind.key}"
        val first = synchronized(fetched) { (fetched.put(key, now) ?: 0L) < now - 60_000 }
        if (first) log("Alexa: $srcIp pidió la ficha de «${d.name}»")
    }

    private fun note(d: AlexaDevice, on: Boolean, srcIp: String, ok: Boolean) {
        val word = if (on) "encender" else "apagar"
        log("Alexa ($srcIp): «${d.name}» → $word · ${if (ok) "OK" else "no se pudo"}")
        synchronized(recent) {
            recent.addFirst(JSONObject().put("aparato", d.name).put("orden", word).put("desde", srcIp).put("ok", ok).put("t", clock()))
            while (recent.size > 20) recent.removeLast()
        }
    }

    // ---------- sockets ----------

    /**
     * Empieza con los sockets ya abiertos: [ssdp] unido al grupo en el puerto 1900 y un [ServerSocket] por puerto.
     * Contesta las búsquedas por el mismo socket, solo a quien preguntó (unicast).
     */
    fun start(ssdp: DatagramSocket, servers: Map<Int, ServerSocket>, hostIp: String) {
        synchronized(this) {
            if (running) { servers.values.forEach { runCatching { it.close() } }; runCatching { ssdp.close() }; return }
            host = hostIp
            ports = servers.keys.sorted()
            startedAt = clock()
            running = true
            sockets.clear(); sockets += ssdp; sockets += servers.values
        }
        Thread({ ssdpLoop(ssdp) }, "alexa-ssdp").apply { isDaemon = true; start() }
        for ((port, s) in servers) Thread({ httpLoop(port, s) }, "alexa-$port").apply { isDaemon = true; start() }
        log("Aparatos para Alexa activos en $hostIp (${ports.size} aparato(s), puertos ${ports.joinToString()})")
    }

    fun stop() {
        val all = synchronized(this) {
            if (!running) return
            running = false
            sockets.toList().also { sockets.clear() }
        }
        all.forEach { runCatching { it.close() } }
        log("Aparatos para Alexa detenidos")
    }

    private fun ssdpLoop(s: DatagramSocket) {
        val buf = ByteArray(2048)
        try {
            s.soTimeout = 1000
            while (running && !s.isClosed) {
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                val ip = p.address?.hostAddress ?: continue
                val replies = answerSearch(String(p.data, 0, p.length, Charsets.UTF_8), ip)
                for (r in replies) {
                    val b = r.toByteArray(Charsets.UTF_8)
                    try { s.send(DatagramPacket(b, b.size, p.address, p.port)) } catch (_: Exception) { }
                }
            }
        } catch (e: Exception) {
            if (running) log("Alexa: la escucha de búsquedas se cortó: ${e.javaClass.simpleName}")
        }
    }

    private fun httpLoop(port: Int, server: ServerSocket) {
        while (running && !server.isClosed) {
            val c = try { server.accept() } catch (_: Exception) { break }
            Thread({ serve(port, c) }, "alexa-http").apply { isDaemon = true; start() }
        }
    }

    private fun serve(port: Int, c: Socket) {
        c.use {
            try {
                it.soTimeout = 5000
                val ip = it.inetAddress?.hostAddress.orEmpty()
                val req = readRequest(it.getInputStream()) ?: return
                val r = handle(req, port, ip)
                val body = r.body.toByteArray(Charsets.UTF_8)
                val reason = when (r.status) { 200 -> "OK"; 400 -> "Bad Request"; 403 -> "Forbidden"; 404 -> "Not Found"; else -> "Error" }
                val head = "HTTP/1.1 ${r.status} $reason\r\n" +
                    "Content-Type: ${r.type}; charset=\"utf-8\"\r\n" +
                    "Content-Length: ${body.size}\r\n" +
                    "Date: ${httpDate(clock())}\r\n" +
                    "EXT:\r\nSERVER: Unspecified, UPnP/1.0, Unspecified\r\nX-User-Agent: redsonic\r\n" +
                    "Connection: close\r\n\r\n"
                it.getOutputStream().apply { write(head.toByteArray(Charsets.US_ASCII)); write(body); flush() }
            } catch (_: Exception) { }
        }
    }

    /** Lee una petición HTTP simple con tope de tamaño. */
    fun readRequest(input: InputStream): Request? {
        val head = ByteArrayOutputStream()
        var last4 = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            head.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0d0a0d0a) break
            if (head.size() > MAX_HEADER) return null
        }
        val lines = head.toString("ISO-8859-1").split("\r\n")
        val parts = lines.first().split(" ")
        if (parts.size < 2) return null
        val headers = HashMap<String, String>()
        for (l in lines.drop(1)) {
            val i = l.indexOf(':')
            if (i > 0) headers[l.substring(0, i).trim().uppercase()] = l.substring(i + 1).trim()
        }
        val len = headers["CONTENT-LENGTH"]?.toIntOrNull() ?: 0
        if (len < 0 || len > MAX_BODY) return null
        val body = ByteArray(len)
        var n = 0
        while (n < len) {
            val r = input.read(body, n, len - n)
            if (r < 0) break
            n += r
        }
        return Request(parts[0].uppercase(), parts[1], headers, String(body, 0, n, Charsets.UTF_8))
    }

    fun status(): JSONObject = JSONObject()
        .put("activo", running)
        .put("ip", host)
        .put("puertos", JSONArray(ports))
        .put("aparatos", JSONArray(devices().map { it.toJson().put("puerto", it.kind.port).put("estado", stateOf(it.kind)) }))
        .put("ultimas_ordenes", synchronized(recent) { JSONArray(recent.toList()) })
        .put("fichas_pedidas", synchronized(fetched) { JSONArray(fetched.keys.sorted()) })
}
