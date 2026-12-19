package com.enzohenr.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.junit.Test
import java.io.ByteArrayOutputStream

class NetTest {
    @Test fun soloRedLocal() {
        assertTrue(NetGuard.isLocal("192.168.1.20"))
        assertTrue(NetGuard.isLocal("10.0.0.5"))
        assertTrue(NetGuard.isLocal("172.16.4.1"))
        assertTrue(NetGuard.isLocal("172.31.255.1"))
        assertFalse(NetGuard.isLocal("172.32.0.1"))
        assertFalse(NetGuard.isLocal("8.8.8.8"))
        assertFalse(NetGuard.isLocal("127.0.0.1"))
        assertFalse(NetGuard.isLocal("224.0.0.251"))
        assertFalse(NetGuard.isLocal("192.168.1.256"))
        assertFalse(NetGuard.isLocal("tele.local"))
        assertFalse(NetGuard.isLocal("192.168.1"))
        assertNotNull(NetGuard.refuseAddress("google.com"))
        assertNull(NetGuard.refuseAddress("192.168.0.14"))
    }

    @Test fun palabrasPeligrosas() {
        assertNotNull(NetGuard.refuseText("/api/firmware/start"))
        assertNotNull(NetGuard.refuseText("/factoryReset"))
        assertNotNull(NetGuard.refuseText("/system/reset"))
        assertNotNull(NetGuard.refuseText("{\"cmd\":\"update\"}"))
        assertNotNull(NetGuard.refuseText("/ota/begin"))
        // No confundir palabras comunes que contienen esas letras
        assertNull(NetGuard.refuseText("/query/device-info"))
        assertNull(NetGuard.refuseText("/information/list"))
        assertNull(NetGuard.refuseText("/nota/rotate"))
        assertNull(NetGuard.refuseText("/"))
        assertNotNull(NetGuard.refusePayload(ByteArray(0)))
        assertNotNull(NetGuard.refusePayload(ByteArray(NetGuard.MAX_PAYLOAD + 1) { 0x41 }))
        assertNotNull(NetGuard.refusePayload("RSET0000 reset".toByteArray()))
        assertNull(NetGuard.refusePayload("POWR?   \r".toByteArray()))
    }

    @Test fun puertos() {
        assertEquals(NetGuard.COMMON_PORTS.size, NetGuard.ports(null)!!.size)
        assertTrue(NetGuard.COMMON_PORTS.size <= NetGuard.MAX_PORTS)
        assertEquals(listOf(80, 8080), NetGuard.ports(listOf(80, 8080, 80)))
        assertNull(NetGuard.ports(listOf(0)))
        assertNull(NetGuard.ports((1..40).toList()))
    }

    /** Arma una respuesta mDNS como la de un Chromecast, con compresión de nombres. */
    private fun respuesta(): ByteArray {
        val o = ByteArrayOutputStream()
        fun u16(v: Int) { o.write(v shr 8 and 0xFF); o.write(v and 0xFF) }
        fun u32(v: Int) { u16(v ushr 16); u16(v and 0xFFFF) }
        fun name(vararg labels: String) { for (l in labels) { o.write(l.length); o.write(l.toByteArray()) }; o.write(0) }
        u16(0); u16(0x8400); u16(0); u16(1); u16(0); u16(3)
        // PTR _googlecast._tcp.local → Sala._googlecast._tcp.local
        val typePos = o.size()
        name("_googlecast", "_tcp", "local")
        u16(Dns.PTR); u16(1); u32(120)
        u16(7) // "Sala" + puntero
        o.write(4); o.write("Sala".toByteArray()); u16(0xC000 or typePos)
        val instPos = typePos + "_googlecast._tcp.local".length + 2 + 10
        // SRV Sala... → puerto 8009, objetivo tele.local
        u16(0xC000 or instPos); u16(Dns.SRV); u16(0x8001); u32(120)
        u16(6 + 12); u16(0); u16(0); u16(8009); name("tele", "local")
        // TXT fn=Tele Sharp, md=Google TV
        u16(0xC000 or instPos); u16(Dns.TXT); u16(0x8001); u32(120)
        val t1 = "fn=Tele Sharp"; val t2 = "md=Google TV"
        u16(2 + t1.length + t2.length)
        o.write(t1.length); o.write(t1.toByteArray()); o.write(t2.length); o.write(t2.toByteArray())
        // A tele.local → 192.168.1.30
        name("tele", "local"); u16(Dns.A); u16(0x8001); u32(120); u16(4)
        o.write(192); o.write(168); o.write(1); o.write(30)
        return o.toByteArray()
    }

    @Test fun mdns() {
        val r = Dns.parse(respuesta())
        val ptr = r.first { it.type == Dns.PTR }
        assertEquals("_googlecast._tcp.local", ptr.name)
        assertEquals("Sala._googlecast._tcp.local", ptr.data)
        assertEquals("Sala", Dns.instanceLabel(ptr.data as String, ptr.name))
        assertEquals("_googlecast._tcp", Dns.shortType(ptr.name))
        val srv = r.first { it.type == Dns.SRV }
        assertEquals("Sala._googlecast._tcp.local", srv.name)
        assertEquals(Dns.Srv(8009, "tele.local"), srv.data)
        assertEquals(listOf("fn=Tele Sharp", "md=Google TV"), r.first { it.type == Dns.TXT }.data)
        assertEquals("192.168.1.30", r.first { it.type == Dns.A }.data)
    }

    @Test fun mdnsCortadoNoRevienta() {
        val b = respuesta()
        for (n in listOf(0, 5, 12, 20, 40, b.size - 3)) Dns.parse(b.copyOf(n))
        // Puntero que apunta a sí mismo
        val loop = byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0xC0.toByte(), 12, 0, 12, 0, 1, 0, 0, 0, 0, 0, 0)
        assertTrue(Dns.parse(loop).isEmpty())
    }

    @Test fun consulta() {
        val q = Dns.query(listOf(Dns.SERVICES))
        assertEquals(12 + "_services._dns-sd._udp.local".length + 2 + 4, q.size)
        assertEquals(1, q[5].toInt())
        assertEquals(Dns.PTR, q[q.size - 3].toInt())
    }

    @Test fun ssdp() {
        val txt = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLOCATION: http://192.168.1.30:8008/ssdp/device-desc.xml\r\n" +
            "SERVER: Linux/4.9 UPnP/1.0 Sharp/1.0\r\nST: urn:dial-multiscreen-org:service:dial:1\r\nUSN: uuid:abc::urn:dial\r\n\r\n"
        val h = Ssdp.parse(txt)!!
        assertEquals("http://192.168.1.30:8008/ssdp/device-desc.xml", h["LOCATION"])
        assertEquals("urn:dial-multiscreen-org:service:dial:1", h["ST"])
        assertEquals("192.168.1.30", Ssdp.hostOf(h["LOCATION"]!!))
        assertNull(Ssdp.parse("M-SEARCH * HTTP/1.1\r\n\r\n"))
        assertTrue(Ssdp.search().startsWith("M-SEARCH * HTTP/1.1\r\n"))
        assertTrue(Ssdp.search().endsWith("\r\n\r\n"))
    }

    @Test fun upnp() {
        val xml = """<?xml version="1.0"?><root><device>
            <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
            <friendlyName>Sharp &amp; Co TV</friendlyName><manufacturer>SHARP</manufacturer>
            <modelName>4T-C50FJ1</modelName>
            <serviceList><service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType></service>
            <service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType></service></serviceList>
            </device></root>"""
        val d = Upnp.parse(xml)
        assertEquals("Sharp & Co TV", d["friendlyName"])
        assertEquals("SHARP", d["manufacturer"])
        assertEquals("4T-C50FJ1", d["modelName"])
        assertEquals(2, (d["services"] as List<*>).size)
        assertEquals("Inicio", Upnp.htmlTitle("<html><head><title> Inicio </title></head></html>"))
    }

    @Test fun tipoPorServicios() {
        assertEquals(DeviceKinds.TV, DeviceKinds.fromNet(listOf("_googlecast._tcp", "_androidtvremote2._tcp")))
        assertEquals(DeviceKinds.TV, DeviceKinds.fromNet(emptyList(), listOf("urn:dial-multiscreen-org:service:dial:1")))
        assertEquals(DeviceKinds.TV, DeviceKinds.fromNet(emptyList(), listOf("roku:ecp")))
        assertEquals(DeviceKinds.IMAGEN, DeviceKinds.fromNet(listOf("_ipp._tcp")))
        assertEquals(DeviceKinds.RED, DeviceKinds.fromNet(emptyList(), listOf("urn:schemas-upnp-org:device:InternetGatewayDevice:1")))
        assertEquals(DeviceKinds.DESCONOCIDO, DeviceKinds.fromNet(emptyList()))
    }

    @Test fun ipDeInternetNiSeAnota() {
        val dev = Devices(null)
        val d = Dispatcher(dev, Catalog(null))
        d.register(object : Transport {
            override val name = "net"
            override val ops = listOf("info")
            override val generalOps = emptySet<String>()
            override val listenOps = setOf("info")
            override fun handle(cmd: Command) = Reply(Reply.OK)
            override fun refuseDev(dev: String) = NetGuard.refuseAddress(dev)
        })
        assertEquals(Reply.MAL_FORMADO, d.execute(Command(1, 1, "net", "info", "8.8.8.8", JSONObject())).code)
        assertNull(dev.get("net:8.8.8.8"))
        // Una IP de la casa sí se anota, pero parte Bloqueada
        assertEquals(Reply.BLOQUEADO, d.execute(Command(2, 1, "net", "info", "192.168.1.30", JSONObject())).code)
        assertEquals(Level.BLOQUEADO, dev.level("net:192.168.1.30"))
        dev.setLevel("net:192.168.1.30", Level.ESCUCHAR)
        assertEquals(Reply.OK, d.execute(Command(3, 1, "net", "info", "192.168.1.30", JSONObject())).code)
    }
}
