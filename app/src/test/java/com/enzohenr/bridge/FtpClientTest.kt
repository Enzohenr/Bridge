package com.enzohenr.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class FtpClientTest {
    /** Servidor FTP de prueba: una sesión, sin MLSD, anuncia otra IP en PASV (se debe ignorar). */
    private fun fakeServer(password: String, files: Map<String, String>): ServerSocket {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            server.accept().use { s ->
                val r = s.getInputStream().bufferedReader(); val w = s.getOutputStream()
                fun say(l: String) { w.write((l + "\r\n").toByteArray()); w.flush() }
                say("220-Hola\r\n220 Listo")
                var data: ServerSocket? = null
                while (true) {
                    val line = r.readLine() ?: break
                    val (cmd, arg) = line.split(' ', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                    when (cmd) {
                        "USER" -> say("331 clave")
                        "PASS" -> if (arg == password) say("230 ok") else { say("530 Login incorrect"); break }
                        "OPTS", "TYPE" -> say("200 ok")
                        "PASV" -> { data = ServerSocket(0, 1, InetAddress.getLoopbackAddress()); val p = data!!.localPort; say("227 Entering Passive Mode (10,9,8,7,${p / 256},${p % 256})") }
                        "MLSD" -> { data?.close(); say("500 no") }
                        "LIST" -> { say("150 va"); data!!.accept().use { d -> d.getOutputStream().write(files.keys.joinToString("") {
                            "-rw-r--r--   1 user group  ${files[it]!!.length} Jan 01 00:00 $it\r\n" }.plus("drwxr-xr-x   2 user group 4096 Jan 01 00:00 Movies\r\n").toByteArray()) }; say("226 fin") }
                        "RETR" -> { say("150 va"); data!!.accept().use { d -> d.getOutputStream().write(files[arg.removePrefix("/")]!!.toByteArray()) }; say("226 fin") }
                        "QUIT" -> { say("221 chao"); break }
                        else -> say("502 no")
                    }
                }
            }
        }
        return server
    }

    @Test fun entraListaYDescarga() {
        val server = fakeServer("k3y", mapOf("nota.txt" to "hola proyector"))
        val c = FtpClient("127.0.0.1", server.localPort)
        c.login("android", "k3y")
        val l = c.list("/")
        assertEquals(listOf("Movies", "nota.txt"), l.map { it.name })
        assertTrue(l[0].dir)
        assertEquals(14L, l[1].size)
        val out = ByteArrayOutputStream()
        c.download("/nota.txt", out)
        assertEquals("hola proyector", out.toString())
        c.close(); server.close()
    }

    @Test fun claveViejaSeNota() {
        val server = fakeServer("nueva", emptyMap())
        try { FtpClient("127.0.0.1", server.localPort).login("android", "vieja"); fail() }
        catch (e: FtpClient.FtpError) { assertTrue(e.message!!.contains("clave")) }
        server.close()
    }

    @Test fun rutasYListados() {
        try { FtpClient.checkPath("/a\r\nDELE x"); fail() } catch (_: FtpClient.FtpError) {}
        assertEquals("/Movies/a.mp4", FtpClient.join("/Movies", "a.mp4"))
        assertEquals("/", FtpClient.parent("/Movies"))
        assertEquals("/a", FtpClient.parent("/a/b/"))
        val m = FtpClient.parseMlsd("type=cdir; .\r\ntype=dir;modify=1; Fotos\r\ntype=file;size=42; a b.txt\r\n")
        assertEquals(listOf("Fotos", "a b.txt"), m.map { it.name })
        assertEquals(42L, m[1].size)
    }
}
