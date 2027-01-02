package com.enzohenr.bridge

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * Red local (Wi-Fi): encontrar aparatos de la casa y hablar con ellos por TCP, UDP o HTTP.
 * El aparato ("dev") es su IPv4 de la red local, p. ej. "192.168.1.20" → id "net:192.168.1.20".
 *
 *  general:     discover, local                          → buscar lo que se anuncia en el Wi-Fi; datos de la red
 *  escuchar:    info, ports, get, open, read, close      → ficha, puertos comunes, pedir páginas (GET),
 *                                                          conectarse a un puerto y oír lo que manda
 *  interactuar: write, udp, http                         → enviar bytes por TCP/UDP; peticiones HTTP con cuerpo
 *  alexa (general): estado de los aparatos para Alexa (solo lectura; se encienden en Ajustes)
 *  escuchar quién busca (general): listen, heard → anota las búsquedas SSDP de otros aparatos (p. ej. un Echo)
 *               sin responder ni anunciar nada ([NetListen])
 *  archivos:    put, files, drop, unshare (generales) y share (interactuar con el aparato que lo descarga)
 *               → subir un archivo al teléfono y dejar que UN aparato lo descargue por HTTP un rato ([FileShare])
 *
 * Resguardos ([NetGuard]): solo IPs de la red local (nunca internet ni nombres), lista corta de puertos,
 * nada que hable de actualizar firmware, resetear o borrar, tamaños máximos y pausas entre intentos.
 */
class NetTransport(private val ctx: Context) : Transport {
    override val name = "net"
    override val ops = listOf("discover", "local", "info", "ports", "get", "open", "read", "close", "write", "udp", "http",
        "put", "files", "drop", "share", "unshare", "reports", "listen", "heard", "alexa", "adb", "adbtecla", "ftp", "apk")
    override val generalOps = setOf("discover", "local", "put", "files", "drop", "unshare", "reports", "listen", "heard", "alexa", "apk")
    override val listenOps = setOf("info", "ports", "get", "open", "read", "close", "adb", "ftp")

    override fun refuseDev(dev: String): String? = NetGuard.refuseAddress(dev)

    /** Lo que cada IP anunció en la última búsqueda (solo en memoria). */
    private class Seen(val ip: String) {
        val types = LinkedHashSet<String>()
        val instances = LinkedHashMap<String, JSONObject>()
        val ssdp = LinkedHashMap<String, JSONObject>()
        var host = ""
        var friendly = ""
        var lastSeen = 0L

        fun ssdpText() = ssdp.values.flatMap { listOf(it.optString("st"), it.optString("server")) }
        fun kind() = DeviceKinds.fromNet(types, ssdpText())
        fun name(): String = friendly.ifBlank {
            instances.keys.firstOrNull()?.let { k -> Dns.instanceLabel(k, instances[k]!!.optString("tipo_completo")) }
                ?: ssdp.values.firstOrNull()?.optString("server").orEmpty()
        }

        fun toJson(): JSONObject = JSONObject()
            .put("dev", ip).put("nombre", name()).put("tipo_aparato", kind())
            .put("servicios", JSONArray(types.toList()))
            .apply {
                if (host.isNotBlank()) put("host", host)
                if (instances.isNotEmpty()) put("anuncios_mdns", JSONArray(instances.values.map { JSONObject(it.toString()).apply { remove("tipo_completo") } }))
                if (ssdp.isNotEmpty()) put("anuncios_ssdp", JSONArray(ssdp.values.toList()))
            }
    }

    private val seen = HashMap<String, Seen>()

    private class Link(val socket: Socket, val port: Int, val t0: Long) {
        val rx = StringBuilder()
    }

    private val links = HashMap<String, Link>()

    /** Archivos para entregar a un aparato (solo los subidos con put; nunca carpetas del teléfono). */
    private val fileShare: FileShare get() = App.fileShare

    override fun handle(cmd: Command): Reply {
        when (cmd.op) {
            "put" -> return fileShare.put(cmd.args)
            "files" -> return fileShare.files()
            "drop" -> return fileShare.drop(cmd.args)
            "unshare" -> return fileShare.unshare()
            "reports" -> return fileShare.reports(cmd.args.optInt("max", 100), cmd.args.optBoolean("clear", false))
            "heard" -> return heard()
            "apk" -> return App.apkReport?.let { Reply(Reply.OK, JSONObject().put("informe", it)) }
                ?: Reply(Reply.ERROR, msg = "no hay una revisión de APK dejada para el buzón")
            "alexa" -> return Reply(Reply.OK, App.alexa.bridge.status()
                .put("interruptor", Settings(ctx).alexaOn)
                .put("tele", App.alexa.targetTv()?.id ?: JSONObject.NULL)
                .put("roku", App.alexa.targetRoku()?.id ?: JSONObject.NULL),
                msg = if (App.alexa.running) "aparatos para Alexa activos" else "aparatos para Alexa apagados")
        }
        val net = wifiNetwork() ?: return Reply(Reply.ERROR, msg = "el celular no está conectado a un Wi-Fi")
        if (cmd.op == "local") return local(net)
        if (cmd.op == "discover") return discover(net, cmd.args.optLong("ms", 4000).coerceIn(1500, 10_000))
        if (cmd.op == "listen") return listen(net, cmd.args)
        val ip = cmd.dev!!.trim()
        NetGuard.refuseAddress(ip)?.let { return Reply(Reply.MAL_FORMADO, msg = it) }
        return when (cmd.op) {
            "info" -> info(net, ip)
            "ports" -> ports(net, ip, cmd.args)
            "get" -> http(net, ip, cmd.args, onlyGet = true)
            "http" -> http(net, ip, cmd.args, onlyGet = false)
            "open" -> open(net, ip, cmd.args)
            "read" -> read(ip, cmd.args.optLong("ms", 0))
            "close" -> { close(ip); Reply(Reply.OK, msg = "conexión cerrada") }
            "write" -> write(net, ip, cmd.args)
            "udp" -> udp(net, ip, cmd.args)
            "share" -> share(net, ip, cmd.args)
            "adb" -> adb("net:$ip", cmd.args)
            "ftp" -> ftp("net:$ip", cmd.args)
            "adbtecla" -> {
                val k = AdbCommands.Key.parse(cmd.args.optString("tecla")) ?: return Reply(Reply.MAL_FORMADO, msg = "tecla desconocida")
                App.adb.key("net:$ip", k, origin = "buzón").let { Reply(if (it.ok) Reply.OK else Reply.ERROR, JSONObject().put("salida", it.data), msg = it.message) }
            }
            else -> Reply(Reply.MAL_FORMADO, msg = "op desconocida: ${cmd.op}")
        }
    }

    /** Depuración por red, solo lectura desde el buzón (el interruptor y las apps se manejan en la pantalla). */
    private fun adb(id: String, args: JSONObject): Reply {
        fun out(o: AdbHost.Outcome, data: JSONObject = JSONObject().put("salida", o.data.take(60_000))) =
            Reply(if (o.ok) Reply.OK else Reply.ERROR, data, msg = o.message)
        return when (args.optString("que", "estado")) {
            "estado" -> Reply(Reply.OK, App.adb.statusJson(id))
            "conectar" -> out(App.adb.connect(id, args.optInt("puerto", 5555)), App.adb.statusJson(id))
            "cortar" -> { App.adb.disconnect(id); Reply(Reply.OK, App.adb.statusJson(id), msg = "conexión cortada") }
            "info" -> App.adb.info(id).let { o ->
                if (!o.ok) out(o) else AdbCommands.info(o.data).let { i ->
                    Reply(Reply.OK, JSONObject().put("marca", i.maker).put("modelo", i.model).put("android", i.android)
                        .put("chip", i.chip).put("version", i.build))
                }
            }
            "apps" -> App.adb.apps(id).let { (o, list) ->
                if (!o.ok) out(o) else Reply(Reply.OK, JSONObject().put("total", list.size).put("apps", JSONArray(list.map {
                    JSONObject().put("paquete", it.pkg).put("sistema", it.system).put("desactivada", it.disabled)
                        .put("quitada", it.removed).put("sospechosa", AdbCommands.suspicious(it.pkg))
                })))
            }
            "ls" -> out(App.adb.list(id, args.optString("ruta", "/sdcard")))
            else -> Reply(Reply.MAL_FORMADO, msg = "que: estado | conectar | cortar | info | apps | ls")
        }
    }

    /** Explorador FTP desde el buzón: solo estado y listar (conectar, la clave y lo demás van en la pantalla). */
    private fun ftp(id: String, args: JSONObject): Reply = when (args.optString("que", "estado")) {
        "estado" -> Reply(Reply.OK, App.ftp.statusJson(id))
        "ls" -> App.ftp.list(id, args.optString("ruta", "/")).let { (o, list) ->
            if (!o.ok) Reply(Reply.ERROR, msg = o.message)
            else Reply(Reply.OK, JSONObject().put("ruta", args.optString("ruta", "/")).put("archivos", JSONArray(list.orEmpty().map {
                JSONObject().put("nombre", it.name).put("carpeta", it.dir).put("tamano", it.size)
            })))
        }
        else -> Reply(Reply.MAL_FORMADO, msg = "que: estado | ls")
    }

    // ---------- red del celular ----------

    private val cm: ConnectivityManager get() = ctx.getSystemService(ConnectivityManager::class.java)

    /** La red Wi-Fi (o Ethernet) del celular, aunque los datos móviles sean la red por defecto. */
    @Suppress("DEPRECATION")
    private fun wifiNetwork(): Network? = cm.allNetworks.firstOrNull { n ->
        cm.getNetworkCapabilities(n)?.let {
            it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } == true
    }

    private fun wifiIpv4(net: Network): InetAddress? =
        cm.getLinkProperties(net)?.linkAddresses?.firstOrNull { it.address is Inet4Address }?.address

    private fun localAddress(net: Network): Pair<String, Int>? =
        cm.getLinkProperties(net)?.linkAddresses?.firstOrNull { it.address is Inet4Address }
            ?.let { it.address.hostAddress.orEmpty() to it.prefixLength }

    private fun local(net: Network): Reply {
        val lp = cm.getLinkProperties(net)
        val addr = localAddress(net)
        return Reply(
            Reply.OK, JSONObject()
                .put("ip_celular", addr?.first ?: JSONObject.NULL)
                .put("prefijo", addr?.second ?: JSONObject.NULL)
                .put("interfaz", lp?.interfaceName ?: JSONObject.NULL)
                .put("puertas_de_enlace", JSONArray(lp?.routes.orEmpty().mapNotNull { r ->
                    r.gateway?.takeIf { it is Inet4Address && !it.isAnyLocalAddress }?.hostAddress
                }.distinct()))
        )
    }

    // ---------- buscar (general): mDNS + SSDP ----------

    private fun discover(net: Network, ms: Long): Reply {
        val lock = (ctx.applicationContext.getSystemService(WifiManager::class.java))?.createMulticastLock("bridge")?.apply {
            setReferenceCounted(false)
            try { acquire() } catch (_: Exception) { }
        }
        val myIp = localAddress(net)?.first
        val found = HashMap<String, Seen>()
        val t0 = System.currentTimeMillis()
        try {
            val threads = listOf(
                Thread({ ssdpSearch(net, ms, found) }, "net-ssdp"),
                Thread({ mdnsSearch(net, ms, found) }, "net-mdns"),
            )
            threads.forEach { it.start() }
            threads.forEach { it.join(ms + 3000) }
        } finally {
            try { lock?.release() } catch (_: Exception) { }
        }
        val list = synchronized(found) { found.values.toList() }.sortedBy { ipKey(it.ip) }
        synchronized(seen) { for (s in list) seen[s.ip] = s }
        val arr = JSONArray()
        val out = ArrayList<Found>()
        for (s in list) {
            val o = s.toJson()
            if (s.ip == myIp) o.put("este_celular", true) else out += Found(s.ip, s.name(), s.kind())
            arr.put(o)
        }
        return Reply(
            Reply.OK, JSONObject().put("ip_celular", myIp ?: JSONObject.NULL)
                .put("segundos", (System.currentTimeMillis() - t0) / 1000.0)
                .put("aparatos", arr),
            msg = "${out.size} aparato(s) en la red; quedan como Bloqueado",
            found = out,
        )
    }

    // ---------- escuchar quién busca (general): solo escucha ----------

    private val netListen: NetListen get() = App.netListen

    private fun nameOf(ip: String): String = App.devices.get(Device.id("net", ip))?.displayName.orEmpty()

    /**
     * args: {"s":60} empieza a escuchar las búsquedas SSDP del Wi-Fi durante s segundos (10–120);
     * {"detener":true} la detiene. Nunca responde ni anuncia nada: el socket solo recibe.
     */
    private fun listen(net: Network, args: JSONObject): Reply {
        if (args.optBoolean("detener", false)) {
            netListen.stop()
            return Reply(Reply.OK, netListen.toJson(::nameOf), msg = "escucha detenida")
        }
        if (netListen.running) {
            return Reply(Reply.OK, netListen.toJson(::nameOf), msg = "ya estaba escuchando; quedan ${netListen.secondsLeft} s")
        }
        val seconds = args.optInt("s", NetListen.DEFAULT_SECONDS).coerceIn(NetListen.MIN_SECONDS, NetListen.MAX_SECONDS)
        val lock = (ctx.applicationContext.getSystemService(WifiManager::class.java))?.createMulticastLock("bridge-escucha")?.apply {
            setReferenceCounted(false)
            try { acquire() } catch (_: Exception) { }
        }
        val socket = try {
            val iface = cm.getLinkProperties(net)?.interfaceName?.let { NetworkInterface.getByName(it) }
            MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(NetListen.PORT))
                joinGroup(InetSocketAddress(InetAddress.getByName(NetListen.GROUP), NetListen.PORT), iface)
            }
        } catch (e: Exception) {
            try { lock?.release() } catch (_: Exception) { }
            return Reply(Reply.ERROR, msg = "no pude escuchar el puerto ${NetListen.PORT}: ${e.javaClass.simpleName}: ${e.message}")
        }
        if (!netListen.start(socket, seconds) { try { lock?.release() } catch (_: Exception) { } }) {
            try { lock?.release() } catch (_: Exception) { }
            return Reply(Reply.OK, netListen.toJson(::nameOf), msg = "ya estaba escuchando")
        }
        return Reply(Reply.OK, netListen.toJson(::nameOf),
            msg = "escuchando $seconds s (solo escucha: no responde ni anuncia nada). Usa \"heard\" para ver quién buscó")
    }

    private fun heard(): Reply {
        val rows = netListen.list()
        val msg = when {
            netListen.running -> "escuchando; quedan ${netListen.secondsLeft} s · ${rows.size} búsqueda(s) distinta(s)"
            rows.isEmpty() -> "nadie buscó en la última escucha (o no se ha escuchado)"
            else -> "${rows.size} búsqueda(s) distinta(s) de ${rows.map { it.ip }.distinct().size} aparato(s)"
        }
        return Reply(Reply.OK, netListen.toJson(::nameOf), msg = msg)
    }

    private fun seenFor(found: HashMap<String, Seen>, ip: String): Seen? {
        if (!NetGuard.isLocal(ip)) return null
        return found.getOrPut(ip) { Seen(ip) }.also { it.lastSeen = System.currentTimeMillis() }
    }

    private fun ssdpSearch(net: Network, ms: Long, found: HashMap<String, Seen>) {
        try {
            DatagramSocket().use { s ->
                net.bindSocket(s)
                s.soTimeout = 300
                val msg = Ssdp.search(mx = 2).toByteArray()
                val group = InetAddress.getByName(Ssdp.GROUP)
                repeat(2) {
                    s.send(DatagramPacket(msg, msg.size, group, Ssdp.PORT))
                    Thread.sleep(200)
                }
                val buf = ByteArray(4096)
                val end = System.currentTimeMillis() + ms
                while (System.currentTimeMillis() < end) {
                    val p = DatagramPacket(buf, buf.size)
                    try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                    val h = Ssdp.parse(String(p.data, 0, p.length, Charsets.UTF_8)) ?: continue
                    val ip = p.address?.hostAddress ?: continue
                    synchronized(found) {
                        val sn = seenFor(found, ip) ?: return@synchronized
                        val key = h["USN"] ?: h["ST"] ?: return@synchronized
                        if (sn.ssdp.size < 16) sn.ssdp[key] = JSONObject()
                            .put("st", h["ST"].orEmpty()).put("server", h["SERVER"].orEmpty())
                            .put("location", h["LOCATION"].orEmpty())
                    }
                }
            }
        } catch (e: Exception) {
            EventLog.add("error", "net: búsqueda SSDP: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun mdnsSearch(net: Network, ms: Long, found: HashMap<String, Seen>) {
        val group = InetAddress.getByName("224.0.0.251")
        val asked = HashSet<String>()
        // 1) Consulta "unicast heredada" desde un puerto cualquiera: los aparatos contestan directo a este puerto.
        val uni = try { DatagramSocket().apply { net.bindSocket(this); soTimeout = 300 } } catch (e: Exception) {
            EventLog.add("error", "net: mDNS: ${e.message}"); return
        }
        // 2) Si se puede, también escuchar el grupo en 5353 (algunos aparatos solo contestan ahí).
        val multi: MulticastSocket? = try {
            val ifName = cm.getLinkProperties(net)?.interfaceName
            MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(5353))
                soTimeout = 300
                joinGroup(InetSocketAddress(group, 5353), ifName?.let { NetworkInterface.getByName(it) })
            }
        } catch (_: Exception) { null }

        fun ask(name: String) {
            if (synchronized(asked) { !asked.add(name) || asked.size > 24 }) return
            val q = Dns.query(listOf(name))
            try { uni.send(DatagramPacket(q, q.size, group, 5353)) } catch (_: Exception) { }
            try { multi?.send(DatagramPacket(q, q.size, group, 5353)) } catch (_: Exception) { }
        }

        fun handle(p: DatagramPacket) {
            val ip = p.address?.hostAddress ?: return
            val records = Dns.parse(p.data.copyOf(p.length))
            val newTypes = ArrayList<String>()
            synchronized(found) {
                val sn = seenFor(found, ip) ?: return
                for (r in records) when (r.type) {
                    Dns.PTR -> {
                        val data = r.data as String
                        if (r.name.equals(Dns.SERVICES, true)) newTypes += data
                        else if (!r.name.startsWith("_services.")) {
                            sn.types += Dns.shortType(r.name)
                            sn.instances.getOrPut(data) { JSONObject() }
                                .put("nombre", Dns.instanceLabel(data, r.name))
                                .put("servicio", Dns.shortType(r.name))
                                .put("tipo_completo", r.name)
                        }
                    }
                    Dns.SRV -> {
                        val srv = r.data as Dns.Srv
                        sn.instances.getOrPut(r.name) { JSONObject().put("nombre", r.name.substringBefore('.')) }
                            .put("puerto", srv.port).put("host", srv.target)
                    }
                    Dns.TXT -> {
                        @Suppress("UNCHECKED_CAST")
                        val txt = (r.data as List<String>).filter { it.isNotBlank() }.take(12).map { it.take(80) }
                        if (txt.isNotEmpty()) sn.instances.getOrPut(r.name) { JSONObject().put("nombre", r.name.substringBefore('.')) }
                            .put("txt", JSONArray(txt))
                        txt.firstOrNull { it.startsWith("fn=") }?.let { sn.friendly = it.removePrefix("fn=") }
                    }
                    Dns.A -> if (r.data == ip && r.name.isNotBlank()) sn.host = r.name
                }
            }
            newTypes.forEach { ask(it) }
        }

        val listener = multi?.let { m ->
            Thread({
                val buf = ByteArray(9000)
                val end = System.currentTimeMillis() + ms
                while (System.currentTimeMillis() < end) {
                    val p = DatagramPacket(buf, buf.size)
                    try { m.receive(p); handle(p) } catch (_: SocketTimeoutException) { } catch (_: Exception) { break }
                }
            }, "net-mdns-grupo").apply { start() }
        }
        try {
            ask(Dns.SERVICES)
            val buf = ByteArray(9000)
            val end = System.currentTimeMillis() + ms
            var resent = false
            while (System.currentTimeMillis() < end) {
                if (!resent && System.currentTimeMillis() > end - ms / 2) {
                    // Segunda pregunta a mitad de camino (los paquetes UDP se pierden)
                    resent = true
                    val q = Dns.query(listOf(Dns.SERVICES))
                    try { uni.send(DatagramPacket(q, q.size, group, 5353)) } catch (_: Exception) { }
                }
                val p = DatagramPacket(buf, buf.size)
                try { uni.receive(p); handle(p) } catch (_: SocketTimeoutException) { }
            }
        } catch (e: Exception) {
            EventLog.add("error", "net: búsqueda mDNS: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            listener?.join(1000)
            try { uni.close() } catch (_: Exception) { }
            try { multi?.close() } catch (_: Exception) { }
        }
    }

    // ---------- escuchar ----------

    /** Ficha: lo que anunció en la última búsqueda + su descripción UPnP (si la anuncia). */
    private fun info(net: Network, ip: String): Reply {
        if (synchronized(seen) { seen[ip] } == null) discover(net, 2500)
        val s = synchronized(seen) { seen[ip] }
        val o = s?.toJson() ?: JSONObject().put("dev", ip).put("tipo_aparato", DeviceKinds.DESCONOCIDO)
            .put("nota", "no anunció nada por mDNS ni SSDP en la búsqueda")
        val descs = JSONArray()
        val locations = s?.ssdp?.values?.map { it.optString("location") }?.filter { it.isNotBlank() }?.distinct().orEmpty()
        for (loc in locations.take(4)) {
            val u = try { URL(loc) } catch (_: Exception) { continue }
            if (u.host != ip || NetGuard.refuseText(u.file) != null) continue
            val r = request(net, ip, u.port.takeIf { it > 0 } ?: 80, u.file.ifBlank { "/" }, u.protocol == "https", "GET", null, null)
            if (r.optInt("status") in 200..299) {
                val d = Upnp.parse(r.optString("cuerpo"))
                if (d.isNotEmpty()) descs.put(JSONObject(d).put("location", loc))
            }
        }
        if (descs.length() > 0) {
            o.put("descripciones_upnp", descs)
            val first = descs.getJSONObject(0)
            first.optString("manufacturer").takeIf { it.isNotBlank() }?.let { o.put("fabricante", it) }
            first.optString("modelName").takeIf { it.isNotBlank() }?.let { o.put("modelo", it) }
            if (o.optString("nombre").isBlank()) o.put("nombre", first.optString("friendlyName"))
            if (o.optString("tipo_aparato") == DeviceKinds.DESCONOCIDO) {
                val types = (0 until descs.length()).map { descs.getJSONObject(it).optString("deviceType") }
                o.put("tipo_aparato", DeviceKinds.fromNet(emptyList(), types))
            }
        }
        // Mismo formato que Bluetooth para la exploración: lista de servicios con "servicio" y "que_es"
        o.put("servicios", JSONArray(s?.types.orEmpty().map { JSONObject().put("servicio", it).put("que_es", serviceName(it)) }))
        return Reply(Reply.OK, o)
    }

    /** Revisa una lista corta de puertos (por defecto los comunes de la casa), uno a la vez y despacio. */
    private fun ports(net: Network, ip: String, args: JSONObject): Reply {
        val req = args.optJSONArray("ports")?.let { a -> (0 until a.length()).map { a.optInt(it, -1) } }
        val list = NetGuard.ports(req)
            ?: return Reply(Reply.MAL_FORMADO, msg = "args.ports: máximo ${NetGuard.MAX_PORTS} puertos entre 1 y 65535")
        val timeout = args.optInt("timeout", 400).coerceIn(150, 2000)
        val open = JSONArray()
        var closed = 0
        for (p in list) {
            val ok = try {
                Socket().use { s ->
                    net.bindSocket(s)
                    s.connect(InetSocketAddress(ip, p), timeout)
                    true
                }
            } catch (_: Exception) { false }
            if (ok) open.put(JSONObject().put("puerto", p).put("que_es", NetGuard.portName(p))) else closed++
            Thread.sleep(80)
        }
        return Reply(Reply.OK, JSONObject().put("abiertos", open).put("cerrados", closed).put("revisados", list.size))
    }

    /**
     * Petición HTTP. args: {"port":80,"path":"/","https":false}. En "http" (interactuar) además:
     * {"method":"POST","headers":{"Content-Type":"application/json"},"body":"{...}"}.
     * No sigue redirecciones (nunca sale de la IP pedida).
     */
    private fun http(net: Network, ip: String, args: JSONObject, onlyGet: Boolean): Reply {
        val port = args.optInt("port", 80)
        if (port !in 1..65535) return Reply(Reply.MAL_FORMADO, msg = "args.port inválido")
        val path = args.optString("path", "/").ifBlank { "/" }
        if (!path.startsWith("/") || path.contains("://") || path.any { it.isWhitespace() }) {
            return Reply(Reply.MAL_FORMADO, msg = "args.path debe empezar con / (ej. \"/\" o \"/descripcion.xml\")")
        }
        val method = if (onlyGet) "GET" else args.optString("method", "GET").uppercase()
        if (method !in setOf("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")) {
            return Reply(Reply.MAL_FORMADO, msg = "método no permitido: $method")
        }
        val body = if (onlyGet) null else args.optString("body", "").takeIf { it.isNotEmpty() }
        if ((body?.length ?: 0) > NetGuard.MAX_HTTP_BODY) return Reply(Reply.MAL_FORMADO, msg = "cuerpo de más de ${NetGuard.MAX_HTTP_BODY} caracteres")
        NetGuard.refuseText(path)?.let { return Reply(Reply.BLOQUEADO, msg = "no se envía: la ruta $it") }
        body?.let { b -> NetGuard.refuseText(b)?.let { return Reply(Reply.BLOQUEADO, msg = "no se envía: el cuerpo $it") } }
        val headers = if (onlyGet) null else args.optJSONObject("headers")
        if ((headers?.length() ?: 0) > 12) return Reply(Reply.MAL_FORMADO, msg = "máximo 12 encabezados")
        val https = if (args.has("https")) args.optBoolean("https") else port in NetGuard.HTTPS_PORTS
        val r = request(net, ip, port, path, https, method, headers, body)
        return if (r.has("error")) Reply(Reply.ERROR, r, r.optString("error")) else Reply(Reply.OK, r)
    }

    private fun request(net: Network, ip: String, port: Int, path: String, https: Boolean, method: String, headers: JSONObject?, body: String?): JSONObject {
        val o = JSONObject().put("url", "${if (https) "https" else "http"}://$ip:$port$path").put("metodo", method)
        val t0 = System.currentTimeMillis()
        try {
            val url = URL(if (https) "https" else "http", ip, port, path)
            val c = net.openConnection(url) as HttpURLConnection
            if (c is HttpsURLConnection) {
                // Las TVs y routers usan certificados propios: solo dentro de la red local se acepta cualquiera.
                c.sslSocketFactory = trustAll
                c.setHostnameVerifier { _, _ -> true }
            }
            c.instanceFollowRedirects = false
            c.connectTimeout = 3000
            c.readTimeout = 5000
            c.requestMethod = method
            c.setRequestProperty("User-Agent", "Bridge")
            headers?.keys()?.forEach { k -> c.setRequestProperty(k, headers.optString(k)) }
            if (body != null) {
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = c.responseCode
            o.put("status", status)
            val h = JSONObject()
            for (k in listOf("Server", "Content-Type", "Content-Length", "Location", "WWW-Authenticate", "Application-URL")) {
                c.getHeaderField(k)?.let { h.put(k, it.take(300)) }
            }
            o.put("encabezados", h)
            val stream: InputStream? = try { if (status >= 400) c.errorStream else c.inputStream } catch (_: Exception) { c.errorStream }
            val (bytes, cut) = stream?.use { readCapped(it, NetGuard.MAX_RESPONSE) } ?: (ByteArray(0) to false)
            o.put("bytes", bytes.size)
            if (cut) o.put("recortado", true)
            val printable = bytes.count { it in 32..126 || it == 9.toByte() || it == 10.toByte() || it == 13.toByte() || it < 0 }
            if (bytes.isEmpty() || printable >= bytes.size * 0.9) {
                val text = String(bytes, Charsets.UTF_8)
                o.put("cuerpo", text.take(20_000))
                Upnp.htmlTitle(text)?.let { o.put("titulo", it) }
            } else {
                o.put("cuerpo_hex", RfcommTransport.hex(bytes.copyOf(minOf(bytes.size, 512))))
            }
            c.disconnect()
        } catch (e: Exception) {
            o.put("error", "${e.javaClass.simpleName}: ${e.message}")
        }
        return o.put("ms", System.currentTimeMillis() - t0)
    }

    private fun readCapped(input: InputStream, max: Int): Pair<ByteArray, Boolean> {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (out.size() < max) {
            val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) return out.toByteArray() to false
            out.write(buf, 0, n)
        }
        return out.toByteArray() to (input.read() >= 0)
    }

    /** Conecta a un puerto TCP y guarda lo que el aparato mande. args: {"port":10002} */
    private fun open(net: Network, ip: String, args: JSONObject): Reply {
        val port = args.optInt("port", -1)
        if (port !in 1..65535) return Reply(Reply.MAL_FORMADO, msg = "falta args.port (ej. {\"port\":8080})")
        synchronized(links) { links[ip] }?.let {
            if (it.port == port && it.socket.isConnected && !it.socket.isClosed) return Reply(Reply.OK, msg = "ya estaba abierto")
            close(ip)
        }
        val t = System.currentTimeMillis()
        val s = Socket()
        try {
            net.bindSocket(s)
            s.connect(InetSocketAddress(ip, port), 3000)
        } catch (e: Exception) {
            try { s.close() } catch (_: Exception) { }
            return Reply(Reply.ERROR, msg = "no se pudo conectar a $ip:$port: ${e.message}")
        }
        val link = Link(s, port, System.currentTimeMillis())
        synchronized(links) { links[ip] = link }
        Thread({ readLoop(link) }, "net-rx").start()
        return Reply(Reply.OK, JSONObject().put("ms", System.currentTimeMillis() - t).put("puerto", port), "conexión abierta")
    }

    private fun readLoop(link: Link) {
        val buf = ByteArray(4096)
        try {
            val input = link.socket.getInputStream()
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                append(link.rx, link.t0, buf.copyOf(n))
            }
        } catch (_: Exception) { }
        synchronized(link.rx) { link.rx.append("(conexión cerrada por el aparato)\n") }
    }

    private fun append(rx: StringBuilder, t0: Long, b: ByteArray) = synchronized(rx) {
        rx.append("+%.2fs RX %d: %s | %s\n".format(
            (System.currentTimeMillis() - t0) / 1000.0, b.size, RfcommTransport.hex(b), RfcommTransport.ascii(b)
        ))
        if (rx.length > 200_000) rx.delete(0, rx.length - 200_000)
    }

    private fun alive(l: Link) = l.socket.isConnected && !l.socket.isClosed && !l.socket.isInputShutdown

    private fun read(ip: String, waitMs: Long): Reply {
        if (waitMs > 0) Thread.sleep(waitMs.coerceIn(0, 20_000))
        val link = synchronized(links) { links[ip] } ?: return Reply(Reply.ERROR, msg = "no hay conexión abierta con $ip (usa open)")
        return Reply(Reply.OK, JSONObject().put("rx", drain(link)).put("abierto", alive(link)).put("puerto", link.port))
    }

    private fun drain(link: Link): String = synchronized(link.rx) {
        val s = link.rx.toString()
        link.rx.setLength(0)
        s.trimEnd().ifEmpty { "(sin datos)" }
    }

    private fun close(ip: String) {
        val l = synchronized(links) { links.remove(ip) } ?: return
        try { l.socket.close() } catch (_: Exception) { }
    }

    override fun closeAll() {
        val all = synchronized(links) { links.keys.toList() }
        for (ip in all) close(ip)
        fileShare.close()
        netListen.stop()
    }

    /** args: {"name":"neo.jpg","minutes":10,"corta":true} → dirección que solo [ip] puede descargar, por un rato. */
    private fun share(net: Network, ip: String, args: JSONObject): Reply {
        val bind = wifiIpv4(net) ?: return Reply(Reply.ERROR, msg = "el celular no tiene IPv4 en el Wi-Fi")
        return fileShare.share(args.optString("name", ""), ip, bind, args.optInt("minutes", FileShare.DEFAULT_MINUTES),
            short = args.optBoolean("corta", false))
    }

    // ---------- interactuar ----------

    /** args: {"hex":"0A0B","wait":500,"port":10002} → envía por la conexión TCP (la abre si das el puerto). */
    private fun write(net: Network, ip: String, args: JSONObject): Reply {
        val bytes = RfcommTransport.parseHex(args.optString("hex", ""))
            ?: return Reply(Reply.MAL_FORMADO, msg = "args.hex inválido (pares hexadecimales, máx ${NetGuard.MAX_PAYLOAD} bytes)")
        NetGuard.refusePayload(bytes)?.let { return Reply(Reply.BLOQUEADO, msg = "no se envía: $it") }
        var link = synchronized(links) { links[ip] }
        val port = args.optInt("port", -1)
        if (link == null || !alive(link) || (port > 0 && link.port != port)) {
            val p = if (port > 0) port else link?.port ?: return Reply(Reply.ERROR, msg = "no hay conexión abierta con $ip (usa open o da args.port)")
            val r = open(net, ip, JSONObject().put("port", p))
            if (!r.ok) return r
            link = synchronized(links) { links[ip] } ?: return Reply(Reply.ERROR, msg = "no se pudo abrir la conexión")
        }
        link.socket.getOutputStream().apply { write(bytes); flush() }
        Thread.sleep(args.optLong("wait", 500).coerceIn(0, 10_000))
        return Reply(Reply.OK, JSONObject().put("puerto", link.port).put("tx", RfcommTransport.hex(bytes)).put("rx", drain(link)))
    }

    /** args: {"port":1234,"hex":"0A0B","wait":1000} → envía un datagrama y junta lo que conteste esa IP. */
    private fun udp(net: Network, ip: String, args: JSONObject): Reply {
        val port = args.optInt("port", -1)
        if (port !in 1..65535) return Reply(Reply.MAL_FORMADO, msg = "falta args.port")
        val bytes = RfcommTransport.parseHex(args.optString("hex", ""))
            ?: return Reply(Reply.MAL_FORMADO, msg = "args.hex inválido")
        NetGuard.refusePayload(bytes)?.let { return Reply(Reply.BLOQUEADO, msg = "no se envía: $it") }
        val wait = args.optLong("wait", 1000).coerceIn(100, 5000)
        val rx = StringBuilder()
        DatagramSocket().use { s ->
            net.bindSocket(s)
            s.soTimeout = 200
            val t0 = System.currentTimeMillis()
            s.send(DatagramPacket(bytes, bytes.size, InetAddress.getByName(ip), port))
            val buf = ByteArray(4096)
            while (System.currentTimeMillis() - t0 < wait) {
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                if (p.address?.hostAddress == ip) append(rx, t0, p.data.copyOf(p.length))
            }
        }
        return Reply(Reply.OK, JSONObject().put("puerto", port).put("tx", RfcommTransport.hex(bytes)).put("rx", rx.toString().trimEnd().ifEmpty { "(sin datos)" }))
    }

    // ---------- utilidades ----------

    private fun ipKey(ip: String) = NetGuard.parseIpv4(ip)?.fold(0L) { a, b -> a * 256 + b } ?: Long.MAX_VALUE

    private val trustAll: SSLSocketFactory by lazy {
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        }
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), SecureRandom()) }.socketFactory
    }

    companion object {
        /** Nombre en palabras de los servicios mDNS más comunes. */
        private val KNOWN = mapOf(
            "_googlecast._tcp" to "Chromecast / Google TV",
            "_androidtvremote._tcp" to "Control remoto Android TV",
            "_androidtvremote2._tcp" to "Control remoto Android TV",
            "_airplay._tcp" to "AirPlay",
            "_raop._tcp" to "AirPlay audio",
            "_spotify-connect._tcp" to "Spotify Connect",
            "_http._tcp" to "Página web",
            "_https._tcp" to "Página web segura",
            "_ipp._tcp" to "Impresora (IPP)",
            "_ipps._tcp" to "Impresora segura (IPP)",
            "_printer._tcp" to "Impresora",
            "_pdl-datastream._tcp" to "Impresora (raw)",
            "_hap._tcp" to "HomeKit",
            "_matter._tcp" to "Matter",
            "_matterc._udp" to "Matter (sin configurar)",
            "_amzn-wplay._tcp" to "Amazon (Fire TV / Alexa)",
            "_sonos._tcp" to "Sonos",
            "_ssh._tcp" to "SSH",
            "_smb._tcp" to "Carpetas compartidas",
            "_workstation._tcp" to "Computador",
            "_companion-link._tcp" to "Apple",
            "_device-info._tcp" to "Información del aparato",
        )

        fun serviceName(type: String) = KNOWN[type] ?: ""
    }
}
