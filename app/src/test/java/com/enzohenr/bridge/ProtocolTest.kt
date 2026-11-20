package com.enzohenr.bridge

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    @Test fun soloPrimeraLinea() {
        assertEquals("ping", Protocol.commandText("CMD ping\n\nalgo que agrega GitHub"))
        assertNull(Protocol.commandText("RESP 123\n```"))
        assertNull(Protocol.commandText("hola CMD ping"))
        assertNull(Protocol.commandText("CMD "))
    }

    @Test fun atajo() {
        val c = Protocol.parse("PING", 1, 2)
        assertEquals("sys", c.t)
        assertEquals("ping", c.op)
        assertEquals(2, c.issue)
    }

    @Test fun jsonCompleto() {
        val c = Protocol.parse("""{"v":1,"t":"RFCOMM","op":"write","dev":"AA:BB","args":{"hex":"0102"}}""", 9, 3)
        assertEquals("rfcomm", c.t)
        assertEquals("write", c.op)
        assertEquals("AA:BB", c.dev)
        assertEquals("0102", c.args.getString("hex"))
    }

    @Test fun transportePorDefecto() {
        assertEquals("sys", Protocol.parse("""{"op":"ping"}""", 1, 1).t)
    }

    @Test(expected = IllegalArgumentException::class) fun sinOp() {
        Protocol.parse("""{"t":"sys"}""", 1, 1)
    }

    @Test(expected = IllegalArgumentException::class) fun versionFutura() {
        Protocol.parse("""{"v":2,"op":"ping"}""", 1, 1)
    }

    @Test(expected = IllegalArgumentException::class) fun jsonRoto() {
        Protocol.parse("""{"op":""", 1, 1)
    }

    @Test fun respuesta() {
        val s = Protocol.formatReply(77, Reply(Reply.OK, JSONObject().put("pong", true)), 5)
        assertTrue(s.startsWith("RESP 77\n```json\n"))
        val json = JSONObject(s.substringAfter("```json\n").substringBefore("\n```"))
        assertEquals("OK", json.getString("code"))
        assertTrue(json.getJSONObject("data").getBoolean("pong"))
    }

    @Test fun respuestaGigante() {
        val s = Protocol.formatReply(1, Reply(Reply.OK, "x".repeat(200_000)), 1)
        assertTrue(s.length < 65_536)
        assertTrue(s.contains("truncado"))
    }

    @Test fun despachador() {
        val d = Dispatcher()
        d.register(SysTransport({ JSONObject() }, d))
        assertEquals(Reply.OK, d.execute(Protocol.parse("ping", 1, 1)).code)
        assertEquals(Reply.MAL_FORMADO, d.execute(Protocol.parse("""{"t":"ble","op":"scan"}""", 1, 1)).code)
        assertEquals(Reply.MAL_FORMADO, d.execute(Protocol.parse("bailar", 1, 1)).code)
    }
}
