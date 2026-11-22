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

    private fun setup(): Triple<Dispatcher, Devices, Catalog> {
        val dev = Devices(null)
        val cat = Catalog(null)
        val d = Dispatcher(dev, cat)
        d.register(SysTransport({ JSONObject() }, d, dev, cat))
        d.register(LoopTransport())
        return Triple(d, dev, cat)
    }

    private fun cmd(s: String) = Protocol.parse(s, 1, 1)

    @Test fun despachador() {
        val (d, _, _) = setup()
        assertEquals(Reply.OK, d.execute(cmd("ping")).code)
        assertEquals(Reply.MAL_FORMADO, d.execute(cmd("""{"t":"ble","op":"scan"}""")).code)
        assertEquals(Reply.MAL_FORMADO, d.execute(cmd("bailar")).code)
        assertEquals(Reply.MAL_FORMADO, d.execute(cmd("""{"t":"loop","op":"read"}""")).code) // sin dev
    }

    @Test fun busquedaAnotaComoBloqueado() {
        val (d, dev, _) = setup()
        assertEquals(Reply.OK, d.execute(cmd("""{"t":"loop","op":"discover"}""")).code)
        assertEquals(Level.BLOQUEADO, dev.level("loop:prueba"))
        assertEquals("Aparato de prueba", dev.get("loop:prueba")!!.name)
    }

    @Test fun niveles() {
        val (d, dev, cat) = setup()
        val read = """{"t":"loop","op":"read","dev":"prueba"}"""
        val write = """{"t":"loop","op":"write","dev":"prueba","args":{"hex":"0A0B"},"nota":"probar eco"}"""
        // nuevo → bloqueado
        assertEquals(Reply.BLOQUEADO, d.execute(cmd(read)).code)
        assertEquals(Reply.BLOQUEADO, d.execute(cmd(write)).code)
        assertEquals(0, cat.count("loop:prueba"))
        // escuchar: lee, no escribe
        dev.setLevel("loop:prueba", Level.ESCUCHAR)
        assertEquals(Reply.OK, d.execute(cmd(read)).code)
        assertEquals(Reply.BLOQUEADO, d.execute(cmd(write)).code)
        assertEquals(1, cat.count("loop:prueba"))
        // interactuar: escribe y el eco vuelve
        dev.setLevel("loop:prueba", Level.INTERACTUAR)
        assertEquals(Reply.OK, d.execute(cmd(write)).code)
        val r = d.execute(cmd(read))
        assertTrue(r.data.toString().contains("ECO 0A0B"))
        val entries = cat.entries("loop:prueba")
        assertEquals(3, entries.size)
        assertEquals("interactuar", entries[1].getString("tipo"))
        assertEquals("probar eco", entries[1].getString("nota"))
        // el catálogo se puede pedir por el buzón
        assertEquals(Reply.OK, d.execute(cmd("""{"op":"catalog","args":{"id":"loop:prueba"}}""")).code)
        // cortar todo
        assertEquals(1, dev.downgradeAll())
        assertEquals(Level.ESCUCHAR, dev.level("loop:prueba"))
        assertEquals(Reply.BLOQUEADO, d.execute(cmd(write)).code)
    }
}
