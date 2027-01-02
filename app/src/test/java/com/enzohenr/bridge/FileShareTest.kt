package com.enzohenr.bridge

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.Socket
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64

class FileShareTest {
    private val loop: InetAddress = InetAddress.getByName("127.0.0.1")

    private fun tmp(): File = Files.createTempDirectory("compartir").toFile()
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)

    private fun upload(fs: FileShare, name: String, data: ByteArray, parts: Int = 1): Reply {
        val size = (data.size + parts - 1) / parts
        var last = Reply(Reply.ERROR)
        for (i in 0 until parts) {
            val piece = data.copyOfRange(i * size, minOf(data.size, (i + 1) * size))
            last = fs.put(JSONObject().put("name", name).put("part", i).put("parts", parts).put("b64", b64(piece)).put("sha256", sha(data)))
        }
        return last
    }

    /** Pide una ruta al servidor por un socket simple; devuelve (código, cabeceras, cuerpo). */
    private fun fetch(port: Int, path: String, method: String = "GET", extra: String = ""): Triple<Int, String, ByteArray> {
        Socket(loop, port).use { s ->
            s.getOutputStream().write("$method $path HTTP/1.1\r\nHost: x\r\n$extra\r\n".toByteArray())
            val all = s.getInputStream().readBytes()
            val cut = String(all, Charsets.ISO_8859_1).indexOf("\r\n\r\n")
            val head = String(all, 0, cut, Charsets.ISO_8859_1)
            return Triple(head.split(" ")[1].toInt(), head, all.copyOfRange(cut + 4, all.size))
        }
    }

    @Test fun nombres() {
        assertNull(FileShare.refuseName("neo.jpg"))
        assertNull(FileShare.refuseName("menu-1_v2.PNG"))
        assertNotNull(FileShare.refuseName("../etc/passwd.jpg"))
        assertNotNull(FileShare.refuseName("a/b.jpg"))
        assertNotNull(FileShare.refuseName(".oculto.jpg"))
        assertNotNull(FileShare.refuseName("script.sh"))
        assertNotNull(FileShare.refuseName("firmware.mp4"))
        assertNotNull(FileShare.refuseName(""))
    }

    @Test fun subirEnPartesYComprobar() {
        val fs = FileShare(tmp())
        val data = ByteArray(100_000) { (it % 251).toByte() }
        val r = upload(fs, "neo.jpg", data, parts = 3)
        assertEquals(Reply.OK, r.code)
        assertTrue((r.data as JSONObject).getBoolean("listo"))
        assertEquals(1, fs.list().size)
        assertEquals(data.size.toLong(), fs.list()[0].length())
    }

    @Test fun shaDistintoNoGuarda() {
        val fs = FileShare(tmp())
        val r = fs.put(JSONObject().put("name", "neo.jpg").put("b64", b64(byteArrayOf(1, 2, 3))).put("sha256", "0".repeat(64)))
        assertEquals(Reply.ERROR, r.code)
        assertTrue(fs.list().isEmpty())
    }

    @Test fun sirveSoloALaIpAutorizada() {
        val fs = FileShare(tmp())
        val data = "imagen de prueba".toByteArray()
        upload(fs, "neo.jpg", data)
        val url = (fs.open("neo.jpg", "127.0.0.1", loop, 5).data as JSONObject).getString("url")
        val path = url.substringAfter(":${fs.port()}")
        val (code, head, body) = fetch(fs.port()!!, path)
        assertEquals(200, code)
        assertTrue(head.contains("Content-Type: image/jpeg"))
        assertEquals(String(data), String(body))

        // Otra ruta, otra clave o un método distinto: nada
        assertEquals(404, fetch(fs.port()!!, "/neo.jpg").first)
        assertEquals(404, fetch(fs.port()!!, path.replaceAfterLast('/', "otro.jpg")).first)
        assertEquals(405, fetch(fs.port()!!, path, method = "POST").first)
        val head2 = fetch(fs.port()!!, path, method = "HEAD")
        assertEquals(200, head2.first)
        assertEquals(0, head2.third.size)

        // Compartido con otra IP: el teléfono mismo (127.0.0.1) no lo puede bajar
        val other = (fs.open("neo.jpg", "192.168.1.50", loop, 5).data as JSONObject).getString("url")
        assertEquals(403, fetch(fs.port()!!, other.substringAfter(":${fs.port()}")).first)
        fs.close()
    }

    @Test fun rango() {
        val fs = FileShare(tmp())
        upload(fs, "pista.mp3", "0123456789".toByteArray())
        val url = (fs.open("pista.mp3", "127.0.0.1", loop, 5).data as JSONObject).getString("url")
        val (code, head, body) = fetch(fs.port()!!, url.substringAfter(":${fs.port()}"), extra = "Range: bytes=2-5\r\n")
        assertEquals(206, code)
        assertTrue(head.contains("Content-Range: bytes 2-5/10"))
        assertEquals("2345", String(body))
        fs.close()
    }

    @Test fun venceYSeApaga() {
        var t = 0L
        val fs = FileShare(tmp(), now = { t })
        upload(fs, "neo.jpg", byteArrayOf(9))
        val url = (fs.open("neo.jpg", "127.0.0.1", loop, 1).data as JSONObject).getString("url")
        val port = fs.port()!!
        t += 61_000
        assertEquals(404, fetch(port, url.substringAfter(":$port")).first)
        // El servidor se apaga solo al quedar sin nada compartido
        val end = System.currentTimeMillis() + 5000
        while (fs.port() != null && System.currentTimeMillis() < end) Thread.sleep(100)
        assertNull(fs.port())
    }

    @Test fun borrarDejaDeCompartir() {
        val fs = FileShare(tmp())
        upload(fs, "neo.jpg", byteArrayOf(1))
        fs.open("neo.jpg", "127.0.0.1", loop, 5)
        assertNotNull(fs.port())
        assertEquals(Reply.OK, fs.drop(JSONObject().put("name", "neo.jpg")).code)
        assertTrue(fs.list().isEmpty())
        assertNull(fs.port())
        assertFalse(fs.drop(JSONObject().put("name", "neo.jpg")).ok)
    }

    @Test fun compartirExigeRedLocal() {
        val fs = FileShare(tmp())
        upload(fs, "neo.jpg", byteArrayOf(1))
        assertEquals(Reply.MAL_FORMADO, fs.share("neo.jpg", "8.8.8.8", loop, 5).code)
        assertEquals(Reply.ERROR, fs.share("falta.jpg", "192.168.1.50", loop, 5).code)
        assertNull(fs.port())
    }

    @Test fun paginaConDireccionCorta() {
        val fs = FileShare(tmp())
        upload(fs, "p.html", "<html><body>hola</body></html>".toByteArray())
        val d = fs.open("p.html", "127.0.0.1", loop, 5, short = true).data as JSONObject
        val typed = d.getString("para_escribir")
        val key = typed.substringAfter('/').substringBefore('/')
        assertEquals(4, key.length)
        assertTrue(key.all { it in "abcdefghjkmnpqrstuvwxyz23456789" })
        val (code, head, body) = fetch(fs.port()!!, "/$key/p.html")
        assertEquals(200, code)
        assertTrue(head.contains("Content-Type: text/html"))
        assertEquals("<html><body>hola</body></html>", String(body))
        fs.close()
    }

    @Test fun nombresDesdeElTelefono() {
        assertEquals("Foto-1-2.jpg", FileShare.safeName("Foto 1 (2).JPG", "image/jpeg"))
        assertEquals("IMG_2026.jpg", FileShare.safeName("IMG_2026", "image/jpeg"))
        assertEquals("menu.html", FileShare.safeName("menu.html", null))
        assertEquals("dot.mp4", FileShare.safeName("-dot.mp4", "video/mp4"))
        assertNull(FileShare.safeName("script.sh", "text/x-sh"))
        assertNull(FileShare.safeName("doc.pdf", "application/pdf"))
        assertEquals("archivo.jpg", FileShare.safeName("firmware.jpg", "image/jpeg"))
    }

    @Test fun agregarDesdeElTelefono() {
        val fs = FileShare(tmp())
        assertEquals(Reply.OK, fs.importFile("Mi foto.jpg", "image/jpeg", "abc".toByteArray().inputStream()).code)
        val r2 = fs.importFile("Mi foto.jpg", "image/jpeg", "def".toByteArray().inputStream())
        assertEquals("Mi-foto-2.jpg", (r2.data as JSONObject).getString("name"))
        assertEquals(Reply.MAL_FORMADO, fs.importFile("x.pdf", "application/pdf", "x".toByteArray().inputStream()).code)
        assertEquals(listOf("Mi-foto-2.jpg", "Mi-foto.jpg"), fs.list().map { it.name })
    }

    @Test fun sesionConUnaClaveYReportes() {
        val fs = FileShare(tmp())
        upload(fs, "a.html", "A".toByteArray())
        upload(fs, "b.html", "B".toByteArray())
        val d = fs.open(FileShare.ALL, "127.0.0.1", loop, 60, short = true).data as JSONObject
        val key = d.getString("para_escribir").substringAfter('/').substringBefore('/')
        assertTrue(d.getString("para_escribir").endsWith("/$key/"))
        assertEquals("A", String(fetch(fs.port()!!, "/$key/a.html").third))
        assertEquals("B", String(fetch(fs.port()!!, "/$key/b.html").third))
        assertEquals(404, fetch(fs.port()!!, "/$key/../x.html").first)
        assertEquals(404, fetch(fs.port()!!, "/$key/nada.html").first)
        assertEquals(200, fetch(fs.port()!!, "/$key/_r?t=tecla%3D38%20(Arriba)").first)
        val r = (fs.reports().data as JSONObject).getJSONArray("reportes")
        assertEquals(1, r.length())
        assertTrue(r.getString(0).endsWith("127.0.0.1 tecla=38 (Arriba)"))
        fs.close()
    }
}
