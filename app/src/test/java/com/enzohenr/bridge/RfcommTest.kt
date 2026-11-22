package com.enzohenr.bridge

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RfcommTest {
    @Test fun hex() {
        assertArrayEquals(byteArrayOf(0x48, 0x4F, 0x4C, 0x41), RfcommTransport.parseHex("48 4f:4C41"))
        assertNull(RfcommTransport.parseHex("ABC"))
        assertNull(RfcommTransport.parseHex("ZZ"))
        assertNull(RfcommTransport.parseHex(""))
        assertEquals("48 4F", RfcommTransport.hex(byteArrayOf(0x48, 0x4F)))
        assertEquals("H.", RfcommTransport.ascii(byteArrayOf(0x48, 0x01)))
    }

    @Test fun uuidCorto() {
        assertEquals("00001101-0000-1000-8000-00805f9b34fb", RfcommTransport.longUuid("1101"))
    }

    @Test fun macEnMayusculas() {
        val c = Protocol.parse("""{"t":"rfcomm","op":"info","dev":"aa:bb:cc:dd:ee:ff"}""", 1, 1)
        assertEquals("rfcomm:AA:BB:CC:DD:EE:FF", c.deviceId)
    }

    @Test fun eventosSoloSiNoEstaBloqueado() {
        val dev = Devices(null)
        val cat = Catalog(null)
        val d = Dispatcher(dev, cat)
        val id = "rfcomm:AA:BB:CC:DD:EE:FF"
        val e = { JSONObject().put("tipo", "evento").put("data", "conectado") }
        d.observe(id, e())                 // desconocido: no se anota
        dev.seen(id, "JBL")
        d.observe(id, e())                 // bloqueado: no se anota
        assertEquals(0, cat.count(id))
        dev.setLevel(id, Level.ESCUCHAR)
        d.observe(id, e())
        assertEquals(1, cat.count(id))
    }
}
