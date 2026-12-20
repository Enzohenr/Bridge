package com.enzohenr.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress

class NetListenTest {
    private val echo = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 15\r\n" +
        "ST: urn:Belkin:device:**\r\nUSER-AGENT: Linux/4.4 UPnP/1.0 Echo/1\r\n\r\n"

    @Test fun leeUnaBusqueda() {
        val s = NetListen.parse(echo, "192.168.1.97")
        assertNotNull(s)
        assertEquals("urn:Belkin:device:**", s!!.st)
        assertEquals("15", s.mx)
        assertEquals("\"ssdp:discover\"", s.man)
        assertEquals("Linux/4.4 UPnP/1.0 Echo/1", s.userAgent)
    }

    @Test fun ignoraRespuestasAnunciosYRedesDeAfuera() {
        assertNull(NetListen.parse("HTTP/1.1 200 OK\r\nST: upnp:rootdevice\r\n\r\n", "192.168.1.5"))
        assertNull(NetListen.parse("NOTIFY * HTTP/1.1\r\nNT: upnp:rootdevice\r\n\r\n", "192.168.1.5"))
        assertNull(NetListen.parse(echo, "8.8.8.8"))
        assertNull(NetListen.parse(echo, "no-es-ip"))
    }

    @Test fun limpiaTextoRaro() {
        val s = NetListen.parse("M-SEARCH * HTTP/1.1\r\nST: a\u0007b" + "x".repeat(300) + "\r\n\r\n", "10.0.0.2")!!
        assertFalse(s.st.contains('\u0007'))
        assertEquals(160, s.st.length)
        assertEquals("(sin tipo)", NetListen.parse("M-SEARCH * HTTP/1.1\r\n\r\n", "10.0.0.2")!!.st)
    }

    @Test fun palabrasSimples() {
        assertEquals("enchufes WeMo", NetListen.describe("urn:Belkin:device:controllee:1"))
        assertEquals("luces Hue u otros aparatos básicos", NetListen.describe("urn:schemas-upnp-org:device:basic:1"))
        assertEquals("cualquier aparato", NetListen.describe("ssdp:all"))
        assertEquals("aparatos para enviar video (DIAL)", NetListen.describe("urn:dial-multiscreen-org:service:dial:1"))
        assertEquals("pantallas o parlantes que reproducen (DLNA)", NetListen.describe("urn:schemas-upnp-org:device:MediaRenderer:1"))
        assertEquals("urn:raro:1", NetListen.describe("urn:raro:1"))
    }

    @Test fun agrupaPorAparatoYTipo() {
        val logs = ArrayList<String>()
        val l = NetListen(log = { logs += it })
        val b = echo.toByteArray()
        assertTrue(l.feed(b, b.size, "192.168.1.97"))
        assertFalse(l.feed(b, b.size, "192.168.1.97"))
        val all = "M-SEARCH * HTTP/1.1\r\nST: ssdp:all\r\n\r\n".toByteArray()
        assertTrue(l.feed(all, all.size, "192.168.1.97"))
        val rows = l.list()
        assertEquals(2, rows.size)
        assertEquals(2, rows.first { it.st.startsWith("urn:Belkin") }.count)
        assertEquals(2, logs.size)
        val json = l.toJson { if (it == "192.168.1.97") "Echo Dot de ENZO" else "" }
        assertTrue(json.getBoolean("solo_escucha"))
        val first = json.getJSONArray("busquedas").getJSONObject(0)
        assertEquals("Echo Dot de ENZO", first.getString("nombre"))
    }

    @Test fun topeDeFilas() {
        val l = NetListen()
        for (i in 0 until NetListen.MAX_ROWS + 10) {
            val b = "M-SEARCH * HTTP/1.1\r\nST: tipo-$i\r\n\r\n".toByteArray()
            l.feed(b, b.size, "192.168.1.50")
        }
        assertEquals(NetListen.MAX_ROWS, l.list().size)
    }

    @Test fun escuchaSinResponderYSeApaga() {
        var now = 0L
        val listener = DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
        val port = listener.localPort
        val l = NetListen(clock = { now })
        var done = false
        assertTrue(l.start(listener, 30) { done = true })
        assertFalse(l.start(DatagramSocket(), 30))
        // El que busca: espera respuesta y no debe recibir ninguna.
        val asker = DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).apply { soTimeout = 1500 }
        val b = echo.toByteArray()
        asker.send(DatagramPacket(b, b.size, InetAddress.getLoopbackAddress(), port))
        val deadline = System.currentTimeMillis() + 3000
        while (l.list().isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        // 127.0.0.1 no es red local para Bridge: se ignora.
        assertTrue(l.list().isEmpty())
        var answered = true
        try { asker.receive(DatagramPacket(ByteArray(512), 512)) } catch (_: java.net.SocketTimeoutException) { answered = false }
        assertFalse(answered)
        assertTrue(l.running)
        now = 31_000L
        val end = System.currentTimeMillis() + 3000
        while (l.running && System.currentTimeMillis() < end) Thread.sleep(20)
        assertFalse(l.running)
        assertTrue(done)
        assertTrue(listener.isClosed)
        asker.close()
    }

    @Test fun detenerCierra() {
        val s = DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
        val l = NetListen()
        assertTrue(l.start(s, 60))
        l.stop()
        val end = System.currentTimeMillis() + 3000
        while (l.running && System.currentTimeMillis() < end) Thread.sleep(20)
        assertFalse(l.running)
        assertTrue(s.isClosed)
    }
}
