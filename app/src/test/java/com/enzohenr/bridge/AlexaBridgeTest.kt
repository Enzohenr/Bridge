package com.enzohenr.bridge

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

class AlexaBridgeTest {
    private val search = { st: String -> "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 3\r\nST: $st\r\n\r\n" }
    private var config = AlexaDevice.defaults()
    private val calls = ArrayList<Triple<AlexaKind, Boolean, String>>()
    private var answer = true
    private val logs = ArrayList<String>()
    private val bridge = AlexaBridge({ config }, { d, on, ip -> calls += Triple(d.kind, on, ip); answer }, { logs += it })
    private val open = ArrayList<java.io.Closeable>()

    @After fun close() { bridge.stop(); open.forEach { runCatching { it.close() } } }

    private fun startAll() {
        val ssdp = DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).also { open += it }
        val servers = AlexaKind.entries.associate { it.port to ServerSocket(0, 4, InetAddress.getLoopbackAddress()).also { s -> open += s } }
        bridge.start(ssdp, servers, "192.168.1.90")
    }

    private fun soap(action: String, body: String = "") = AlexaBridge.Request("POST", "/upnp/control/basicevent1",
        mapOf("SOAPACTION" to "\"urn:Belkin:service:basicevent:1#$action\""),
        "<s:Envelope><s:Body><u:$action xmlns:u=\"urn:Belkin:service:basicevent:1\">$body</u:$action></s:Body></s:Envelope>")

    @Test fun contestaSoloBusquedasQueSirven() {
        assertEquals(listOf("upnp:rootdevice", "urn:Belkin:device:**"), AlexaBridge.answerTypes(search("ssdp:all")))
        assertEquals(listOf("upnp:rootdevice"), AlexaBridge.answerTypes(search("upnp:rootdevice")))
        assertEquals(listOf("urn:Belkin:device:**"), AlexaBridge.answerTypes(search("urn:Belkin:device:**")))
        assertTrue(AlexaBridge.answerTypes(search("urn:schemas-upnp-org:device:MediaRenderer:1")).isEmpty())
        assertTrue(AlexaBridge.answerTypes("M-SEARCH * HTTP/1.1\r\nST: ssdp:all\r\n\r\n").isEmpty())
        assertTrue(AlexaBridge.answerTypes("NOTIFY * HTTP/1.1\r\nNT: upnp:rootdevice\r\n\r\n").isEmpty())
    }

    @Test fun respondeAlEchoConCadaAparato() {
        assertTrue(bridge.answerSearch(search("ssdp:all"), "192.168.1.97").isEmpty())
        startAll()
        val r = bridge.answerSearch(search("ssdp:all"), "192.168.1.97")
        assertEquals(22, r.size)
        assertTrue(r.all { it.startsWith("HTTP/1.1 200 OK\r\n") && it.endsWith("\r\n\r\n") })
        assertTrue(r.any { "LOCATION: http://192.168.1.90:49401/setup.xml" in it })
        assertTrue(r.any { "USN: uuid:Socket-1_0-${AlexaBridge.serial("tele")}::urn:Belkin:device:**" in it })
        assertTrue(bridge.answerSearch(search("ssdp:all"), "8.8.8.8").isEmpty())
        assertTrue(bridge.answerSearch(search("ssdp:all"), "192.168.1.90").isEmpty())
        config = config.map { if (it.kind == AlexaKind.PLAY) it.copy(enabled = false) else it }
        assertEquals(10, bridge.answerSearch(search("upnp:rootdevice"), "192.168.1.97").size)
        assertEquals(1, logs.count { it.startsWith("Alexa: 192.168.1.97") })
    }

    @Test fun fichaDelAparato() {
        startAll()
        config = config.map { if (it.kind == AlexaKind.TELE) it.copy(name = "Tele & <living>") else it }
        val r = bridge.handle(AlexaBridge.Request("GET", "/setup.xml", emptyMap(), ""), 49401, "192.168.1.97")
        assertEquals(200, r.status)
        assertTrue("<friendlyName>Tele &amp; &lt;living&gt;</friendlyName>" in r.body)
        assertTrue("urn:Belkin:device:controllee:1" in r.body)
        bridge.handle(AlexaBridge.Request("GET", "/setup.xml", emptyMap(), ""), 49401, "192.168.1.97")
        assertEquals(1, logs.count { "pidió la ficha" in it })
        assertEquals(200, bridge.handle(AlexaBridge.Request("GET", "/eventservice.xml", emptyMap(), ""), 49401, "192.168.1.97").status)
        assertEquals(404, bridge.handle(AlexaBridge.Request("GET", "/otra", emptyMap(), ""), 49401, "192.168.1.97").status)
        assertEquals(403, bridge.handle(AlexaBridge.Request("GET", "/setup.xml", emptyMap(), ""), 49401, "8.8.8.8").status)
        assertEquals(404, bridge.handle(AlexaBridge.Request("GET", "/setup.xml", emptyMap(), ""), 50000, "192.168.1.97").status)
    }

    @Test fun serieFijaPorAparato() {
        assertEquals(AlexaBridge.serial("tele"), AlexaBridge.serial("tele"))
        assertNotEquals(AlexaBridge.serial("tele"), AlexaBridge.serial("silencio"))
        assertEquals(15, AlexaBridge.serial("tele").length)
    }

    @Test fun ordenesDeEncendidoYEstado() {
        startAll()
        val get = bridge.handle(soap("GetBinaryState"), 49401, "192.168.1.97")
        assertTrue("<BinaryState>0</BinaryState>" in get.body)
        val on = bridge.handle(soap("SetBinaryState", "<BinaryState>1</BinaryState>"), 49401, "192.168.1.97")
        assertEquals(200, on.status)
        assertTrue("<BinaryState>1</BinaryState>" in on.body)
        assertEquals(Triple(AlexaKind.TELE, true, "192.168.1.97"), calls.last())
        assertTrue(bridge.stateOf(AlexaKind.TELE))
        // Música recuerda encendido/apagado como la Tele.
        bridge.handle(soap("SetBinaryState", "<BinaryState>1</BinaryState>"), 49407, "192.168.1.97")
        assertEquals(Triple(AlexaKind.MUSICA, true, "192.168.1.97"), calls.last())
        assertTrue(bridge.stateOf(AlexaKind.MUSICA))
        // Los de un paso vuelven a 0 para que la próxima orden los dispare otra vez.
        val vol = bridge.handle(soap("SetBinaryState", "<BinaryState>1</BinaryState>"), 49403, "192.168.1.97")
        assertTrue("<BinaryState>0</BinaryState>" in vol.body)
        answer = false
        assertEquals(500, bridge.handle(soap("SetBinaryState", "<BinaryState>0</BinaryState>"), 49401, "192.168.1.97").status)
        assertTrue(bridge.stateOf(AlexaKind.TELE))
        assertEquals(400, bridge.handle(soap("SetBinaryState", "<Otra>1</Otra>"), 49401, "192.168.1.97").status)
        assertTrue(logs.any { "«Tele» → encender · OK" in it })
        assertTrue(logs.any { "no se pudo" in it })
    }

    @Test fun configuracionGuardada() {
        assertEquals(AlexaDevice.defaults(), AlexaDevice.parse(null))
        assertEquals(AlexaDevice.defaults(), AlexaDevice.parse("no es json"))
        val saved = AlexaDevice.toJson(AlexaDevice.defaults().map {
            when (it.kind) {
                AlexaKind.ROKU -> it.copy(hdmi = 3, name = "  Roku   del living ")
                AlexaKind.PLAY -> it.copy(hdmi = 9)
                AlexaKind.SILENCIO -> it.copy(name = "Tele")
                AlexaKind.VOL_UP -> it.copy(name = "<script>")
                AlexaKind.VOL_DOWN -> it.copy(enabled = false, steps = 99)
                AlexaKind.MUSICA -> it.copy(offHome = false)
                else -> it
            }
        })
        val p = AlexaDevice.parse(saved).associateBy { it.kind }
        assertEquals(3, p[AlexaKind.ROKU]!!.hdmi)
        assertEquals("Roku del living", p[AlexaKind.ROKU]!!.name)
        assertEquals(2, p[AlexaKind.PLAY]!!.hdmi)
        assertEquals("Silencio", p[AlexaKind.SILENCIO]!!.name)
        assertEquals("Volumen arriba", p[AlexaKind.VOL_UP]!!.name)
        assertFalse(p[AlexaKind.VOL_DOWN]!!.enabled)
        assertEquals(AlexaDevice.DEFAULT_STEPS, p[AlexaKind.VOL_DOWN]!!.steps)
        assertFalse(p[AlexaKind.MUSICA]!!.offHome)
        assertTrue(AlexaDevice.parse(null).first { it.kind == AlexaKind.MUSICA }.offHome)
        assertEquals("Música", AlexaDevice.parse(null).first { it.kind == AlexaKind.MUSICA }.name)
        assertEquals(49407, AlexaKind.MUSICA.port)
        assertEquals((49401..49411).toList(), AlexaKind.entries.map { it.port })
        val roku = AlexaDevice.defaults().filter { it.needsRoku }.map { it.kind }
        assertEquals(listOf(AlexaKind.MUSICA, AlexaKind.SIGUIENTE, AlexaKind.PAUSA, AlexaKind.ANTERIOR, AlexaKind.REINICIAR), roku)
        assertFalse(AlexaKind.PAUSA.momentary)
        assertTrue(AlexaKind.SIGUIENTE.momentary && AlexaKind.ANTERIOR.momentary && AlexaKind.REINICIAR.momentary)
        assertEquals(5, AlexaDevice.parse(null).first { it.kind == AlexaKind.VOL_UP }.steps)
        val eight = AlexaDevice.toJson(AlexaDevice.defaults().map { if (it.kind == AlexaKind.VOL_UP) it.copy(steps = 8) else it })
        assertEquals(8, AlexaDevice.parse(eight).first { it.kind == AlexaKind.VOL_UP }.steps)
        assertEquals(0, AlexaDevice.parse(eight).first { it.kind == AlexaKind.TELE }.steps)
        assertNull(AlexaDevice.refuseName("Tele del living 2"))
        assertNotNull(AlexaDevice.refuseName(""))
        assertNotNull(AlexaDevice.refuseName("x".repeat(33)))
    }

    @Test fun leePeticionesConTope() {
        val ok = "POST /upnp/control/basicevent1 HTTP/1.1\r\nSOAPACTION: \"x#SetBinaryState\"\r\nContent-Length: 4\r\n\r\nabcd"
        val r = bridge.readRequest(ByteArrayInputStream(ok.toByteArray()))!!
        assertEquals("POST", r.method)
        assertEquals("abcd", r.body)
        assertNull(bridge.readRequest(ByteArrayInputStream("POST / HTTP/1.1\r\nContent-Length: 999999\r\n\r\n".toByteArray())))
        assertNull(bridge.readRequest(ByteArrayInputStream(("GET / HTTP/1.1\r\nX: " + "a".repeat(9000)).toByteArray())))
    }

    @Test fun servidorDeVerdadRechazaFueraDeLaRed() {
        val ssdp = DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).also { open += it }
        val srv = ServerSocket(0, 4, InetAddress.getLoopbackAddress()).also { open += it }
        bridge.start(ssdp, mapOf(49401 to srv), "192.168.1.90")
        Socket(InetAddress.getLoopbackAddress(), srv.localPort).use { s ->
            s.soTimeout = 3000
            s.getOutputStream().write("GET /setup.xml HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray())
            val resp = s.getInputStream().readBytes().toString(Charsets.UTF_8)
            assertTrue(resp.startsWith("HTTP/1.1 403"))
        }
        assertTrue(calls.isEmpty())
        bridge.stop()
        assertTrue(srv.isClosed)
        assertTrue(ssdp.isClosed)
    }

    @Test fun videoDeMusica() {
        assertEquals("M5izTDJOw50", AlexaDevice.parse(null).first { it.kind == AlexaKind.MUSICA }.video)
        assertEquals("M5izTDJOw50", AlexaDevice.videoId("https://youtu.be/M5izTDJOw50?si=LF3Ycirj7-vPYG7e"))
        assertEquals("60-LAr6y-L0", AlexaDevice.videoId("https://www.youtube.com/watch?v=60-LAr6y-L0&list=PLAVNTwblTSMI"))
        assertEquals("60-LAr6y-L0", AlexaDevice.videoId("https://music.youtube.com/watch?v=60-LAr6y-L0"))
        assertEquals("abcdefghijk", AlexaDevice.videoId("youtube.com/shorts/abcdefghijk"))
        assertEquals("M5izTDJOw50", AlexaDevice.videoId("  M5izTDJOw50 "))
        assertNull(AlexaDevice.videoId("https://youtube.com/playlist?list=PLAVNTwblTSMI"))
        assertNull(AlexaDevice.videoId("https://example.com/watch?v=M5izTDJOw50"))
        assertNull(AlexaDevice.videoId("M5izTDJOw50&x=1"))
        val saved = AlexaDevice.toJson(AlexaDevice.defaults().map { if (it.kind == AlexaKind.MUSICA) it.copy(video = "60-LAr6y-L0") else it })
        assertEquals("60-LAr6y-L0", AlexaDevice.parse(saved).first { it.kind == AlexaKind.MUSICA }.video)
        val bad = AlexaDevice.toJson(AlexaDevice.defaults().map { if (it.kind == AlexaKind.MUSICA) it.copy(video = "no sirve") else it })
        assertEquals("M5izTDJOw50", AlexaDevice.parse(bad).first { it.kind == AlexaKind.MUSICA }.video)
    }
}
