package com.enzohenr.bridge

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

/**
 * Archivos que Bridge le entrega a un aparato de la casa (p. ej. una imagen para un reproductor DLNA).
 *
 * Solo sirve lo que se subió antes con [put]: nunca carpetas del teléfono. Cada archivo compartido
 * tiene una dirección con una clave al azar, solo la puede descargar la IP autorizada y vence
 * sola. El servidor escucha solo en la IP del Wi-Fi y se apaga cuando no queda nada compartido.
 *
 * No depende de Android (se prueba en el computador).
 */
class FileShare(
    private val dir: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
) {
    companion object {
        /** Tope de lo que se sube por el buzón (en partes). */
        const val MAX_FILE = 8 * 1024 * 1024
        /** Tope de lo que se agrega desde el propio teléfono (fotos y videos pesan más). */
        const val MAX_IMPORT = 1024L * 1024 * 1024
        const val MAX_PARTS = 200
        const val MAX_FILES = 30
        const val MAX_MINUTES = 120
        const val DEFAULT_MINUTES = 10
        /** Nombre especial para compartir toda la carpeta con una sola clave. */
        const val ALL = "*"
        const val MAX_REPORTS = 300

        /** Extensión → tipo. Solo medios que un reproductor de la casa puede mostrar. */
        val TYPES = mapOf(
            "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png",
            "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "mp4" to "video/mp4",
            "html" to "text/html; charset=utf-8", "htm" to "text/html; charset=utf-8",
        )
        /** Puerto fijo para que la dirección sea corta y fácil de escribir con el control; si está ocupado, uno al azar. */
        const val PORT = 8080
        /** Letras para claves cortas: sin 0/o ni 1/l/i, que se confunden en la pantalla de la tele. */
        private const val SHORT_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"
        private val NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")

        /** Motivo para rechazar un nombre de archivo, o null si sirve. */
        fun refuseName(name: String): String? = when {
            !NAME.matches(name) || ".." in name -> "nombre inválido \"$name\" (letras, números, punto, guion; máx 64)"
            typeOf(name) == null -> "tipo no admitido (sirve: ${TYPES.keys.joinToString()})"
            else -> NetGuard.refuseText(name)
        }

        fun typeOf(name: String): String? = TYPES[name.substringAfterLast('.', "").lowercase()]

        private val EXT_BY_TYPE = mapOf(
            "image/jpeg" to "jpg", "image/png" to "png", "audio/mpeg" to "mp3",
            "audio/mp4" to "m4a", "video/mp4" to "mp4", "text/html" to "html",
        )

        /**
         * Nombre seguro a partir del nombre que muestra el teléfono (p. ej. "Foto 1 (2).JPG" → "Foto-1-2.JPG").
         * Si no trae una extensión admitida se usa la del tipo; null si el tipo no se admite.
         */
        fun safeName(display: String?, mime: String?): String? {
            val raw = (display ?: "").substringAfterLast('/').trim()
            var base = raw.substringBeforeLast('.', raw)
            var ext = raw.substringAfterLast('.', "").lowercase()
            if (ext !in TYPES) { ext = EXT_BY_TYPE[(mime ?: "").substringBefore(';').trim().lowercase()] ?: return null; base = raw }
            base = base.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-', '.', '_').take(56).ifEmpty { "archivo" }
            if (!base.first().isLetterOrDigit()) base = "a$base"
            val name = "$base.$ext"
            return name.takeIf { refuseName(it) == null } ?: "archivo.$ext"
        }

        fun sha256(f: File): String = f.inputStream().use { s ->
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(16 * 1024)
            while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            md.digest().joinToString("") { "%02x".format(it) }
        }
    }

    /** [name] == ALL: la clave abre cualquier archivo de la carpeta (sesión de pruebas: solo cambia el final de la dirección). */
    private class Shared(val token: String, val name: String, val allowed: String, val until: Long) {
        var hits = 0
    }

    private val shares = LinkedHashMap<String, Shared>()
    /** Lo que las páginas compartidas reportan (GET /<clave>/_r?t=...), solo en memoria. */
    private val reports = ArrayDeque<String>()
    private var server: ServerSocket? = null
    private var thread: Thread? = null
    private val busy = AtomicInteger()
    private val random = SecureRandom()

    private val parts = File(dir, ".partes")
    init { dir.mkdirs() }

    private fun fileOf(name: String) = File(dir, name)

    // ---------- subir, listar, borrar ----------

    /**
     * Sube un archivo en partes (base64). Al llegar la última se arma y se compara con [sha256].
     * args: {"name":"neo.jpg","part":0,"parts":3,"b64":"...","sha256":"<hex del archivo completo>"}
     */
    @Synchronized
    fun put(args: JSONObject): Reply {
        val name = args.optString("name", "")
        refuseName(name)?.let { return Reply(Reply.MAL_FORMADO, msg = it) }
        val total = args.optInt("parts", 1)
        val part = args.optInt("part", 0)
        val want = args.optString("sha256", "").lowercase()
        if (total !in 1..MAX_PARTS || part !in 0 until total) return Reply(Reply.MAL_FORMADO, msg = "parte $part de $total inválida (máx $MAX_PARTS)")
        if (!want.matches(Regex("[0-9a-f]{64}"))) return Reply(Reply.MAL_FORMADO, msg = "falta args.sha256 (64 hex del archivo completo)")
        val bytes = try {
            Base64.getDecoder().decode(args.optString("b64", "").replace("\n", ""))
        } catch (_: IllegalArgumentException) {
            return Reply(Reply.MAL_FORMADO, msg = "args.b64 no es base64")
        }
        if (bytes.isEmpty()) return Reply(Reply.MAL_FORMADO, msg = "parte vacía")
        if (!fileOf(name).exists() && list().size >= MAX_FILES) return Reply(Reply.ERROR, msg = "ya hay $MAX_FILES archivos; borra alguno con drop")

        val stage = File(parts, "$name.$want").apply { mkdirs() }
        if (part == 0) stage.listFiles()?.forEach { it.delete() }
        val pieces = stage.listFiles()?.filter { it.name.endsWith(".part") }.orEmpty()
        if (pieces.sumOf { it.length() } + bytes.size > MAX_FILE) {
            stage.deleteRecursively()
            return Reply(Reply.MAL_FORMADO, msg = "archivo de más de ${MAX_FILE / 1024 / 1024} MB")
        }
        File(stage, "%03d.part".format(part)).writeBytes(bytes)

        val have = stage.listFiles()?.filter { it.name.endsWith(".part") }?.sortedBy { it.name }.orEmpty()
        if (have.size < total) {
            return Reply(Reply.OK, JSONObject().put("name", name).put("partes_recibidas", have.size).put("partes", total))
        }
        val tmp = File(dir, ".$name.armando")
        tmp.outputStream().use { o -> have.forEach { p -> p.inputStream().use { it.copyTo(o) } } }
        stage.deleteRecursively()
        val got = sha256(tmp)
        if (got != want) {
            tmp.delete()
            return Reply(Reply.ERROR, msg = "sha256 no coincide (llegó $got); vuelve a subirlo desde la parte 0")
        }
        val dest = fileOf(name)
        dest.delete()
        if (!tmp.renameTo(dest)) { tmp.delete(); return Reply(Reply.ERROR, msg = "no se pudo guardar $name") }
        log("archivo listo para compartir: $name (${dest.length()} bytes)")
        return Reply(Reply.OK, JSONObject().put("name", name).put("bytes", dest.length()).put("sha256", got).put("listo", true))
    }

    /**
     * Agrega un archivo desde el teléfono (Compartir con Bridge o Agregar). Nunca lee una carpeta:
     * solo el contenido que el usuario eligió. Si el nombre ya existe, agrega -2, -3…
     */
    fun importFile(display: String?, mime: String?, input: InputStream): Reply {
        val name0 = safeName(display, mime) ?: return Reply(Reply.MAL_FORMADO, msg = "tipo no admitido (sirve: ${TYPES.keys.joinToString()})")
        synchronized(this) { if (list().size >= MAX_FILES) return Reply(Reply.ERROR, msg = "ya hay $MAX_FILES archivos; borra alguno") }
        val tmp = File(dir, ".importando-${System.nanoTime()}")
        var total = 0L
        try {
            tmp.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    total += n
                    if (total > MAX_IMPORT) { o.close(); tmp.delete(); return Reply(Reply.MAL_FORMADO, msg = "archivo de más de ${MAX_IMPORT / 1024 / 1024} MB") }
                    o.write(buf, 0, n)
                }
            }
        } catch (e: Exception) {
            tmp.delete(); return Reply(Reply.ERROR, msg = "no se pudo copiar: ${e.message}")
        }
        synchronized(this) {
            var name = name0
            var i = 2
            while (fileOf(name).exists()) { name = name0.substringBeforeLast('.') + "-$i." + name0.substringAfterLast('.'); i++ }
            if (refuseName(name) != null || !tmp.renameTo(fileOf(name))) { tmp.delete(); return Reply(Reply.ERROR, msg = "no se pudo guardar") }
            log("agregado a la carpeta: $name ($total bytes)")
            return Reply(Reply.OK, JSONObject().put("name", name).put("bytes", total))
        }
    }

    /** Lo compartido ahora con cada archivo (para mostrarlo en la app). */
    @Synchronized
    fun activeShares(): Map<String, List<String>> {
        expire()
        return shares.values.groupBy({ it.name }, { it.token })
    }

    @Synchronized
    fun list(): List<File> = dir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") && refuseName(it.name) == null }
        ?.sortedBy { it.name }.orEmpty()

    @Synchronized
    fun files(): Reply {
        expire()
        val arr = JSONArray()
        for (f in list()) {
            arr.put(JSONObject().put("name", f.name).put("bytes", f.length()).put("tipo", typeOf(f.name)).put("sha256", if (f.length() <= MAX_FILE) sha256(f) else "(archivo grande)")
                .put("compartido", JSONArray(shares.values.filter { it.name == f.name || it.name == ALL }.map {
                    JSONObject().put("para", it.allowed).put("vence_en_s", (it.until - now()) / 1000).put("descargas", it.hits)
                })))
        }
        return Reply(Reply.OK, JSONObject().put("archivos", arr).put("servidor", server?.let { "${it.inetAddress.hostAddress}:${it.localPort}" } ?: JSONObject.NULL))
    }

    /** args: {"name":"neo.jpg"} o {"all":true}. También deja de compartirlo. */
    @Synchronized
    fun drop(args: JSONObject): Reply {
        val targets = if (args.optBoolean("all", false)) list() else {
            val name = args.optString("name", "")
            refuseName(name)?.let { return Reply(Reply.MAL_FORMADO, msg = it) }
            listOfNotNull(fileOf(name).takeIf { it.exists() })
        }
        if (targets.isEmpty()) return Reply(Reply.ERROR, msg = "no hay archivos con ese nombre")
        for (f in targets) {
            shares.values.removeAll { it.name == f.name }
            f.delete()
        }
        if (args.optBoolean("all", false)) parts.deleteRecursively()
        stopIfIdle()
        return Reply(Reply.OK, JSONObject().put("borrados", JSONArray(targets.map { it.name })))
    }

    // ---------- compartir ----------

    /**
     * Comparte [name] con la IP [allowed] por [minutes] minutos y devuelve la dirección para dársela al aparato.
     * [bind] es la IPv4 del teléfono en el Wi-Fi: el servidor no escucha en ninguna otra red.
     */
    @Synchronized
    fun share(name: String, allowed: String, bind: InetAddress, minutes: Int, short: Boolean = false): Reply {
        if (name != ALL) refuseName(name)?.let { return Reply(Reply.MAL_FORMADO, msg = it) }
        NetGuard.refuseAddress(allowed)?.let { return Reply(Reply.MAL_FORMADO, msg = it) }
        return open(name, allowed, bind, minutes, short)
    }

    /** Igual que [share] pero sin revisar que [allowed] sea de la red local (las pruebas usan 127.0.0.1). */
    @Synchronized
    internal fun open(name: String, allowed: String, bind: InetAddress, minutes: Int, short: Boolean = false): Reply {
        if (name != ALL && !fileOf(name).exists()) return Reply(Reply.ERROR, msg = "$name no está subido (usa put)")
        expire()
        val s = server?.takeIf { !it.isClosed && it.inetAddress == bind } ?: run {
            stop()
            start(bind)
        }
        // Clave corta (4 letras) para escribirla con el control; la descarga igual queda limitada a la IP autorizada.
        var token: String
        do {
            token = if (short) String(CharArray(4) { SHORT_ALPHABET[random.nextInt(SHORT_ALPHABET.length)] })
            else ByteArray(12).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        } while (shares.containsKey(token))
        val until = now() + minutes.coerceIn(1, MAX_MINUTES) * 60_000L
        shares[token] = Shared(token, name, allowed, until)
        val tail = if (name == ALL) "" else name
        val url = "http://${bind.hostAddress}:${s.localPort}/$token/$tail"
        val typed = "${bind.hostAddress}:${s.localPort}/$token/$tail"
        log("compartiendo $name con $allowed hasta ${minutes.coerceIn(1, MAX_MINUTES)} min")
        return Reply(Reply.OK, JSONObject().put("url", url).put("para_escribir", typed).put("para", allowed)
            .apply { if (name == ALL) put("archivos", JSONArray(list().map { it.name })) else put("tipo", typeOf(name)).put("bytes", fileOf(name).length()) }
            .put("vence_en_s", (until - now()) / 1000))
    }

    /** Deja de compartir todo y apaga el servidor. */
    @Synchronized
    fun unshare(): Reply {
        val n = shares.size
        shares.clear()
        stop()
        return Reply(Reply.OK, JSONObject().put("dejados_de_compartir", n).put("servidor", "apagado"))
    }

    @Synchronized
    fun close() { shares.clear(); stop() }

    @Synchronized
    fun port(): Int? = server?.localPort

    private fun expire() {
        val t = now()
        shares.values.removeAll { it.until <= t }
    }

    private fun stopIfIdle() { if (shares.isEmpty()) stop() }

    private fun start(addr: InetAddress): ServerSocket {
        val fixed = ServerSocket()
        fixed.reuseAddress = true
        val s = try {
            fixed.bind(InetSocketAddress(addr, PORT), 8); fixed
        } catch (_: Exception) {
            fixed.close()
            ServerSocket().also { it.reuseAddress = true; it.bind(InetSocketAddress(addr, 0), 8) }
        }
        started(s, addr)
        return s
    }

    private fun started(s: ServerSocket, bind: InetAddress) {
        s.soTimeout = 1000
        server = s
        thread = Thread({ loop(s) }, "bridge-compartir").apply { isDaemon = true; start() }
        log("servidor de archivos encendido en ${bind.hostAddress}:${s.localPort}")
    }

    private fun stop() {
        val s = server ?: return
        server = null
        thread = null
        try { s.close() } catch (_: Exception) { }
        log("servidor de archivos apagado")
    }

    private fun loop(s: ServerSocket) {
        while (!s.isClosed) {
            val c = try { s.accept() } catch (_: SocketTimeoutException) {
                synchronized(this) { expire(); if (server === s) stopIfIdle() }
                continue
            } catch (_: Exception) { break }
            if (busy.incrementAndGet() > 4) { busy.decrementAndGet(); runCatching { c.close() }; continue }
            Thread({ try { serve(c) } finally { busy.decrementAndGet() } }, "bridge-compartir-1").apply { isDaemon = true; start() }
        }
    }

    // ---------- HTTP mínimo: GET/HEAD de un archivo, con rango ----------

    private class Request(val method: String, val path: String, val headers: Map<String, String>)

    private fun readRequest(input: InputStream): Request? {
        val head = StringBuilder()
        while (head.length < 8192) {
            val b = input.read()
            if (b < 0) return null
            head.append(b.toChar())
            if (head.endsWith("\r\n\r\n") || head.endsWith("\n\n")) break
        }
        val lines = head.toString().split("\r\n", "\n").filter { it.isNotEmpty() }
        val first = lines.firstOrNull()?.split(" ") ?: return null
        if (first.size < 2) return null
        val headers = lines.drop(1).mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).trim().lowercase() to l.substring(it + 1).trim() } }.toMap()
        return Request(first[0].uppercase(), first[1], headers)
    }

    internal fun serve(c: Socket) { c.use { sock -> serveOn(sock) } }

    private fun serveOn(sock: Socket) {
        sock.soTimeout = 10_000
        val from = sock.inetAddress?.hostAddress.orEmpty()
        val out = sock.getOutputStream()
        val req = readRequest(sock.getInputStream()) ?: return
        if (req.method != "GET" && req.method != "HEAD") return status(out, 405, "Method Not Allowed")
        val segs = req.path.substringBefore('?').trimStart('/').split('/')
        val shared = synchronized(this) {
            expire()
            if (segs.size == 2) shares[segs[0]]?.takeIf { it.name == segs[1] || it.name == ALL } else null
        }
        if (shared == null) return status(out, 404, "Not Found")
        if (shared.allowed != from) {
            log("descarga rechazada: $from pidió ${segs[1]} (solo para ${shared.allowed})")
            return status(out, 403, "Forbidden")
        }
        if (segs[1] == "_r") return report(out, from, req.path.substringAfter('?', ""))
        if (refuseName(segs[1]) != null) return status(out, 404, "Not Found")
        val f = fileOf(segs[1])
        if (!f.exists()) return status(out, 404, "Not Found")
        val len = f.length()
        var start = 0L
        var end = len - 1
        var code = 200
        req.headers["range"]?.let { r ->
            val m = Regex("bytes=(\\d*)-(\\d*)").matchEntire(r.trim()) ?: return status(out, 416, "Range Not Satisfiable")
            val a = m.groupValues[1]; val b = m.groupValues[2]
            if (a.isEmpty() && b.isEmpty()) return status(out, 416, "Range Not Satisfiable")
            if (a.isEmpty()) { start = (len - b.toLong()).coerceAtLeast(0) } else {
                start = a.toLong(); if (b.isNotEmpty()) end = minOf(b.toLong(), len - 1)
            }
            if (start > end || start >= len) return status(out, 416, "Range Not Satisfiable")
            code = 206
        }
        val type = typeOf(f.name) ?: "application/octet-stream"
        val dlnaMode = if (type.startsWith("image/") || type.startsWith("text/")) "Interactive" else "Streaming"
        val h = StringBuilder()
            .append("HTTP/1.1 $code ${if (code == 206) "Partial Content" else "OK"}\r\n")
            .append("Content-Type: $type\r\n")
            .append("Content-Length: ${end - start + 1}\r\n")
            .append("Accept-Ranges: bytes\r\n")
            .append("transferMode.dlna.org: $dlnaMode\r\n")
            .append("contentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0\r\n")
            .append("Connection: close\r\n")
        if (code == 206) h.append("Content-Range: bytes $start-$end/$len\r\n")
        out.write(h.append("\r\n").toString().toByteArray(Charsets.US_ASCII))
        if (req.method == "GET") {
            RandomAccessFile(f, "r").use { raf ->
                raf.seek(start)
                val buf = ByteArray(32 * 1024)
                var left = end - start + 1
                while (left > 0) {
                    val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) break
                    out.write(buf, 0, n); left -= n
                }
            }
            synchronized(this) { shared.hits++ }
            log("$from descargó ${f.name} (${end - start + 1} bytes)")
        }
        out.flush()
    }

    /** Una página compartida reporta algo (p. ej. qué tecla llegó): queda en memoria y en el Registro. */
    private fun report(out: OutputStream, from: String, query: String) {
        val raw = query.split('&').firstOrNull { it.startsWith("t=") }?.substring(2).orEmpty()
        val decoded = try { java.net.URLDecoder.decode(raw, "UTF-8") } catch (_: Exception) { raw }
        val text = decoded.filter { it >= ' ' }.take(2000)
        if (text.isNotEmpty()) {
            val line = "${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(now()))} $from $text"
            synchronized(this) { reports.addLast(line); while (reports.size > MAX_REPORTS) reports.removeFirst() }
            log("página: ${text.take(200)}")
        }
        out.write("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 2\r\nCache-Control: no-store\r\nConnection: close\r\n\r\nok".toByteArray(Charsets.US_ASCII))
        out.flush()
    }

    /** Lo último que reportaron las páginas (más nuevo al final). */
    @Synchronized
    fun reports(max: Int = 100, clear: Boolean = false): Reply {
        val lines = reports.toList().takeLast(max.coerceIn(1, MAX_REPORTS))
        if (clear) reports.clear()
        return Reply(Reply.OK, JSONObject().put("reportes", JSONArray(lines)))
    }

    private fun status(out: OutputStream, code: Int, text: String) {
        out.write("HTTP/1.1 $code $text\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
        out.flush()
    }
}
