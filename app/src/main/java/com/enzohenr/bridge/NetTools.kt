package com.enzohenr.bridge

import java.io.ByteArrayOutputStream

/**
 * Piezas de la red local que no dependen de Android (se prueban en el computador):
 * resguardos, mensajes mDNS (DNS), anuncios SSDP y descripciones UPnP.
 */

/** Resguardos de red: solo la red de la casa, nada de internet, nada que actualice o resetee. */
object NetGuard {
    /** Tope de lo que se envía en un mensaje TCP/UDP o en el cuerpo de una petición HTTP. */
    const val MAX_PAYLOAD = 1024
    const val MAX_HTTP_BODY = 8 * 1024
    /** Tope de lo que se lee de una respuesta HTTP. */
    const val MAX_RESPONSE = 64 * 1024
    /** Máximo de puertos por revisión (no se barre la red ni todos los puertos). */
    const val MAX_PORTS = 32

    /**
     * Puertos comunes de aparatos de la casa (TV, parlantes, impresoras, router, domótica).
     * Es una lista corta a propósito: no se escanean los 65.535 puertos.
     */
    val COMMON_PORTS = linkedMapOf(
        21 to "FTP",
        22 to "SSH",
        23 to "Telnet",
        53 to "DNS",
        80 to "Web (HTTP)",
        443 to "Web segura (HTTPS)",
        554 to "Video en vivo (RTSP)",
        1400 to "Web de parlantes (UPnP)",
        1883 to "MQTT (domótica)",
        1925 to "API web de TV",
        1926 to "API web segura de TV",
        3000 to "Web / control de TV",
        3001 to "Web segura / control de TV",
        5000 to "Web / AirPlay",
        5555 to "Depuración Android por red (ADB)",
        6466 to "Control remoto Android TV",
        6467 to "Emparejamiento control remoto Android TV",
        7000 to "AirPlay",
        7676 to "Web de TV (UPnP)",
        8001 to "Control de TV (web)",
        8002 to "Control de TV (web segura)",
        8008 to "Chromecast (web)",
        8009 to "Chromecast (control)",
        8060 to "Roku (control externo)",
        8080 to "Web alternativa",
        8443 to "Web segura alternativa",
        9080 to "Web de TV",
        9100 to "Impresora (raw)",
        10002 to "Control por IP de TV",
        36866 to "Control de TV (MQTT)",
        49152 to "UPnP",
        49153 to "UPnP",
    )

    /** Puertos que normalmente hablan HTTP (para pedir su página). */
    val HTTP_PORTS = setOf(80, 1400, 1925, 3000, 5000, 7676, 8001, 8008, 8060, 8080, 9080, 49152, 49153)
    val HTTPS_PORTS = setOf(443, 1926, 3001, 8002, 8443)

    /** IPv4 escrita como a.b.c.d (sin nombres: así no se puede llegar a internet por DNS). */
    fun parseIpv4(s: String): IntArray? {
        val p = s.trim().split(".")
        if (p.size != 4) return null
        val out = IntArray(4)
        for (i in 0..3) {
            val t = p[i]
            if (t.isEmpty() || t.length > 3 || !t.all { it.isDigit() }) return null
            val v = t.toInt()
            if (v > 255) return null
            out[i] = v
        }
        return out
    }

    /** ¿Es una dirección de la red local (privada o de enlace local)? */
    fun isLocal(ip: String): Boolean {
        val a = parseIpv4(ip) ?: return false
        return a[0] == 10 ||
            (a[0] == 172 && a[1] in 16..31) ||
            (a[0] == 192 && a[1] == 168) ||
            (a[0] == 169 && a[1] == 254 && a[2] in 1..254)
    }

    /** Motivo para rechazar un aparato de red, o null si sirve. */
    fun refuseAddress(dev: String): String? = when {
        parseIpv4(dev) == null -> "\"$dev\" no es una IPv4 (usa la dirección numérica, ej. 192.168.1.20)"
        !isLocal(dev) -> "$dev no es de la red local: Bridge solo habla con aparatos de tu Wi-Fi (10.x, 172.16–31.x, 192.168.x)"
        else -> null
    }

    // Palabras que suelen ir en órdenes de actualizar, resetear o borrar un aparato.
    private val dangerSub = listOf("firmware", "fwupdate", "fw_update", "upgrade", "factory", "softwareupdate", "software_update", "swupdate")
    private val dangerWords = Regex("(?i)(^|[^a-z])(reset|wipe|flash|format|recovery|ota|update|reboot|restore)([^a-z]|$)")

    /** Motivo para NO enviar un texto (ruta, cuerpo o mensaje), o null si se puede. */
    fun refuseText(text: String): String? {
        val low = text.lowercase()
        dangerSub.firstOrNull { it in low }?.let { return "contiene \"$it\" (posible actualización o reset)" }
        dangerWords.find(text)?.let { return "contiene \"${it.groupValues[2].lowercase()}\" (posible actualización, reset o borrado)" }
        return null
    }

    fun refusePayload(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return "mensaje vacío"
        if (bytes.size > MAX_PAYLOAD) return "más de $MAX_PAYLOAD bytes"
        return refuseText(String(bytes.map { if (it in 32..126) it.toInt().toChar() else ' ' }.toCharArray()))
    }

    /** Puertos pedidos (o la lista común). Devuelve null si alguno es inválido o son demasiados. */
    fun ports(requested: List<Int>?): List<Int>? {
        if (requested == null || requested.isEmpty()) return COMMON_PORTS.keys.toList()
        if (requested.size > MAX_PORTS || requested.any { it !in 1..65535 }) return null
        return requested.distinct()
    }

    fun portName(p: Int) = COMMON_PORTS[p] ?: ""
}

/** Mensajes DNS / mDNS: lo justo para preguntar qué servicios anuncian los aparatos. */
object Dns {
    const val A = 1
    const val PTR = 12
    const val TXT = 16
    const val AAAA = 28
    const val SRV = 33

    const val SERVICES = "_services._dns-sd._udp.local"

    data class Srv(val port: Int, val target: String)

    /** [data]: String (PTR, A, AAAA), [Srv] o List<String> (TXT). */
    data class Record(val name: String, val type: Int, val data: Any)

    fun query(names: List<String>, type: Int = PTR): ByteArray {
        val o = ByteArrayOutputStream()
        fun u16(v: Int) { o.write(v shr 8 and 0xFF); o.write(v and 0xFF) }
        u16(0); u16(0); u16(names.size); u16(0); u16(0); u16(0)
        for (n in names) {
            for (label in n.trimEnd('.').split('.')) {
                val b = label.toByteArray(Charsets.UTF_8)
                require(b.size in 1..63) { "etiqueta inválida: $label" }
                o.write(b.size); o.write(b)
            }
            o.write(0)
            u16(type); u16(1)
        }
        return o.toByteArray()
    }

    /** Lee respuestas, autoridad y adicionales. Si el mensaje viene cortado, entrega lo que alcanzó a leer. */
    fun parse(b: ByteArray): List<Record> {
        val out = ArrayList<Record>()
        try {
            if (b.size < 12) return out
            fun u16(i: Int) = (b[i].toInt() and 0xFF shl 8) or (b[i + 1].toInt() and 0xFF)
            val qd = u16(4)
            val rr = u16(6) + u16(8) + u16(10)
            var pos = 12
            repeat(qd) { pos = readName(b, pos).second + 4 }
            repeat(rr) {
                val (name, p) = readName(b, pos)
                val type = u16(p)
                val len = u16(p + 8)
                val start = p + 10
                if (start + len > b.size) return out
                val data: Any? = when (type) {
                    PTR -> readName(b, start).first
                    A -> if (len == 4) (0..3).joinToString(".") { (b[start + it].toInt() and 0xFF).toString() } else null
                    SRV -> Srv(u16(start + 4), readName(b, start + 6).first)
                    TXT -> {
                        val l = ArrayList<String>()
                        var i = start
                        while (i < start + len) {
                            val n = b[i].toInt() and 0xFF
                            if (n > 0 && i + 1 + n <= start + len) l += String(b, i + 1, n, Charsets.UTF_8)
                            i += 1 + n
                        }
                        l
                    }
                    else -> null
                }
                if (data != null) out += Record(name, type, data)
                pos = start + len
            }
        } catch (_: Exception) { }
        return out
    }

    /** Nombre con compresión de punteros. Devuelve el nombre y la posición siguiente. */
    private fun readName(b: ByteArray, start: Int): Pair<String, Int> {
        val labels = ArrayList<String>()
        var pos = start
        var next = -1
        var jumps = 0
        while (true) {
            val len = b[pos].toInt() and 0xFF
            when {
                len == 0 -> { pos++; break }
                len and 0xC0 == 0xC0 -> {
                    if (++jumps > 20) throw IllegalStateException("nombre con demasiados saltos")
                    if (next < 0) next = pos + 2
                    pos = (len and 0x3F shl 8) or (b[pos + 1].toInt() and 0xFF)
                }
                else -> {
                    labels += String(b, pos + 1, len, Charsets.UTF_8)
                    pos += 1 + len
                }
            }
        }
        return labels.joinToString(".") to if (next >= 0) next else pos
    }

    /** "_googlecast._tcp.local" → "_googlecast._tcp". */
    fun shortType(t: String) = t.removeSuffix(".").removeSuffix(".local")

    /** "Sala._googlecast._tcp.local" con tipo "_googlecast._tcp.local" → "Sala". */
    fun instanceLabel(instance: String, type: String) = instance.removeSuffix(".$type").removeSuffix(".local")
}

/** SSDP (UPnP): cómo se anuncian TVs, routers y parlantes que no usan mDNS. */
object Ssdp {
    const val GROUP = "239.255.255.250"
    const val PORT = 1900

    fun search(st: String = "ssdp:all", mx: Int = 2) =
        "M-SEARCH * HTTP/1.1\r\nHOST: $GROUP:$PORT\r\nMAN: \"ssdp:discover\"\r\nMX: $mx\r\nST: $st\r\n\r\n"

    /** Encabezados de una respuesta o anuncio (claves en mayúsculas), o null si no es SSDP. */
    fun parse(text: String): Map<String, String>? {
        val lines = text.split("\r\n", "\n")
        val first = lines.firstOrNull()?.trim()?.uppercase() ?: return null
        if (!first.startsWith("HTTP/1.1 200") && !first.startsWith("NOTIFY")) return null
        val h = LinkedHashMap<String, String>()
        for (l in lines.drop(1)) {
            val i = l.indexOf(':')
            if (i > 0) h[l.substring(0, i).trim().uppercase()] = l.substring(i + 1).trim()
        }
        return h
    }

    /** Host de una URL "http://192.168.1.5:8080/desc.xml" → "192.168.1.5". */
    fun hostOf(url: String): String? = Regex("^https?://([^/:]+)", RegexOption.IGNORE_CASE).find(url.trim())?.groupValues?.get(1)
}

/** Descripción UPnP (XML) de un aparato: nombre, fabricante, modelo y servicios. */
object Upnp {
    private val fields = listOf("friendlyName", "manufacturer", "modelName", "modelNumber", "modelDescription", "deviceType")

    fun parse(xml: String): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        for (f in fields) tag(xml, f)?.let { out[f] = it }
        val services = Regex("<serviceType>\\s*([^<]+?)\\s*</serviceType>").findAll(xml).map { unescape(it.groupValues[1]) }.distinct().toList()
        if (services.isNotEmpty()) out["services"] = services
        return out
    }

    private fun tag(xml: String, name: String): String? =
        Regex("<$name>\\s*([^<]*?)\\s*</$name>").find(xml)?.groupValues?.get(1)?.let(::unescape)?.takeIf { it.isNotBlank() }

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&apos;", "'").replace("&amp;", "&")

    /** Título de una página HTML, si tiene. */
    fun htmlTitle(html: String): String? =
        Regex("<title[^>]*>\\s*([^<]{1,120}?)\\s*</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.let(::unescape)
}
