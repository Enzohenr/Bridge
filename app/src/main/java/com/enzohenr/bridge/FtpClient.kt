package com.enzohenr.bridge

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.SocketFactory

/**
 * Cliente FTP mínimo (modo pasivo) para explorar un aparato de la casa.
 * Los datos siempre van a la misma IP del aparato: se ignora la dirección que el servidor anuncie en PASV.
 * Usuario y clave nunca se escriben en el registro.
 */
class FtpClient(
    private val host: String, private val port: Int,
    private val factory: SocketFactory = SocketFactory.getDefault(),
) : java.io.Closeable {
    class FtpError(msg: String) : Exception(msg)

    data class Entry(val name: String, val dir: Boolean, val size: Long)

    private var control: Socket? = null
    private lateinit var reader: BufferedReader
    private lateinit var writer: OutputStream
    val connected: Boolean get() = control?.isClosed == false

    private fun send(line: String) {
        require('\r' !in line && '\n' !in line) { "línea inválida" }
        writer.write((line + "\r\n").toByteArray(Charsets.UTF_8)); writer.flush()
    }

    /** Lee una respuesta completa (también las de varias líneas «123-… 123 …»). */
    private fun reply(): Pair<Int, String> {
        val first = reader.readLine() ?: throw FtpError("el aparato cerró la conexión")
        if (first.length < 3) throw FtpError("respuesta rara")
        val code = first.take(3).toIntOrNull() ?: throw FtpError("respuesta rara")
        val text = StringBuilder(first)
        if (first.length > 3 && first[3] == '-') {
            while (true) {
                val l = reader.readLine() ?: break
                text.append('\n').append(l)
                if (l.startsWith("$code ")) break
            }
        }
        return code to text.toString()
    }

    private fun cmd(line: String, vararg ok: Int): Pair<Int, String> {
        send(line)
        val r = reply()
        if (ok.isNotEmpty() && r.first !in ok) throw FtpError(r.second.lineSequence().last().drop(4).ifBlank { "error ${r.first}" })
        return r
    }

    fun login(user: String, pass: String) {
        close()
        val s = factory.createSocket()
        s.connect(InetSocketAddress(host, port), 4000)
        s.soTimeout = 15_000
        control = s
        reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
        writer = s.getOutputStream()
        val hello = reply()
        if (hello.first != 220) throw FtpError("el aparato no aceptó la conexión")
        val u = cmd("USER $user")
        if (u.first == 331 || u.first == 332) {
            val p = cmd("PASS $pass")
            if (p.first != 230 && p.first != 202) throw FtpError("usuario o clave incorrectos")
        } else if (u.first != 230) throw FtpError("usuario no aceptado")
        runCatching { cmd("OPTS UTF8 ON") }
        cmd("TYPE I", 200)
    }

    /** Abre la conexión de datos del modo pasivo, siempre hacia la IP del aparato. */
    private fun data(): Socket {
        val (code, text) = cmd("PASV")
        if (code != 227) throw FtpError("el aparato no ofrece modo pasivo")
        val nums = Regex("(\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)").find(text)?.groupValues?.drop(1)?.map { it.toInt() }
            ?: throw FtpError("respuesta de modo pasivo rara")
        val dataPort = nums[4] * 256 + nums[5]
        return factory.createSocket().apply { connect(InetSocketAddress(host, dataPort), 4000); soTimeout = 20_000 }
    }

    private fun transferDone() {
        val r = reply()
        if (r.first !in setOf(226, 250)) throw FtpError(r.second.drop(4).ifBlank { "la transferencia no terminó bien" })
    }

    fun list(path: String): List<Entry> {
        checkPath(path)
        val text = runCatching { readListing("MLSD $path") }.getOrNull()
        if (text != null) return parseMlsd(text)
        return parseList(readListing("LIST $path"))
    }

    private fun readListing(command: String): String {
        val d = data()
        val (code, t) = cmd(command)
        if (code != 150 && code != 125) { d.close(); throw FtpError(t.drop(4)) }
        val text = d.getInputStream().use { it.readBytes().toString(Charsets.UTF_8) }
        d.close()
        transferDone()
        return text
    }

    fun download(path: String, out: OutputStream): Long {
        checkPath(path)
        val d = data()
        val (code, t) = cmd("RETR $path")
        if (code != 150 && code != 125) { d.close(); throw FtpError(t.drop(4)) }
        val n = d.getInputStream().use { it.copyTo(out) }
        d.close(); transferDone()
        return n
    }

    fun upload(path: String, input: InputStream): Long {
        checkPath(path)
        val d = data()
        val (code, t) = cmd("STOR $path")
        if (code != 150 && code != 125) { d.close(); throw FtpError(t.drop(4)) }
        val n = d.getOutputStream().use { input.copyTo(it) }
        d.close(); transferDone()
        return n
    }

    fun rename(from: String, to: String) { checkPath(from); checkPath(to); cmd("RNFR $from", 350); cmd("RNTO $to", 250) }
    fun delete(path: String, dir: Boolean) { checkPath(path); cmd(if (dir) "RMD $path" else "DELE $path", 250) }
    fun mkdir(path: String) { checkPath(path); cmd("MKD $path", 257) }

    override fun close() {
        runCatching { if (connected) { send("QUIT") } }
        runCatching { control?.close() }
        control = null
    }

    companion object {
        fun checkPath(p: String) {
            if (p.isEmpty() || p.length > 500 || p.any { it == '\r' || it == '\n' || it == '\u0000' }) throw FtpError("ruta inválida")
        }

        fun join(dir: String, name: String) = (if (dir.endsWith("/")) dir else "$dir/") + name
        fun parent(dir: String) = dir.trimEnd('/').substringBeforeLast('/', "").ifBlank { "/" }

        fun parseMlsd(text: String): List<Entry> = text.lineSequence().mapNotNull { line ->
            val sp = line.indexOf(' ')
            if (sp <= 0) return@mapNotNull null
            val facts = line.substring(0, sp).split(';').mapNotNull { f -> f.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].lowercase() to it[1] } }.toMap()
            val name = line.substring(sp + 1).trimEnd('\r')
            val type = facts["type"]?.lowercase() ?: return@mapNotNull null
            if (type == "cdir" || type == "pdir" || name == "." || name == "..") return@mapNotNull null
            Entry(name, type == "dir", facts["size"]?.toLongOrNull() ?: 0)
        }.sortedWith(compareBy({ !it.dir }, { it.name.lowercase() })).toList()

        /** Formato «ls -l» de Unix, el más común en servidores FTP de Android. */
        fun parseList(text: String): List<Entry> = text.lineSequence().mapNotNull { raw ->
            val line = raw.trimEnd('\r')
            val parts = line.trim().split(Regex("\\s+"), limit = 9)
            if (parts.size < 9 || parts[0].length < 10) return@mapNotNull null
            val name = parts[8].substringBefore(" -> ")
            if (name == "." || name == "..") return@mapNotNull null
            Entry(name, parts[0][0] == 'd', parts[4].toLongOrNull() ?: 0)
        }.sortedWith(compareBy({ !it.dir }, { it.name.lowercase() })).toList()
    }
}
