package com.enzohenr.bridge

import com.enzohenr.bridge.explore.FrameAnalyzer
import com.enzohenr.bridge.explore.Knowledge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExploreTest {
    private fun h(s: String) = FrameAnalyzer.parseHex(s)!!

    // Saludo real del EJEAS V6 Pro+ (22-11-2026): el analizador no sabe nada de "BB", lo deduce.
    private val saludo = listOf(
        h("BB 01 06 00 00 00 04 00 00 00 BB"),
        h("BB 03 0A 00 00 00 00 00 00 00 00 00 00 00 BB"),
        h("BB 04 06 01 01 00 FC A3 BA 00 BB"),
        h("BB 0C 08 80 25 90 3D 00 FC A3 BA 00 BB"),
        h("BB 01 06 00 01 00 04 00 00 00 BB"),
    )

    @Test fun reconoceFormato() {
        val r = FrameAnalyzer.analyze(saludo)
        val f = r.format!!
        assertEquals(0xBB, f.start)
        assertEquals(0xBB, f.end)
        assertEquals(2, f.lengthPos)
        assertEquals(5, f.lengthOffset)
        assertEquals(1, f.typePos)
        assertEquals(1, f.trailer)
        assertEquals(5, r.frames.size)
        val t01 = r.json.getJSONObject("tipos").getJSONObject("01")
        assertEquals(2, t01.getInt("veces"))
        assertEquals(4, t01.getJSONArray("bytes_que_cambian").getJSONObject(0).getInt("pos"))
    }

    @Test fun separaMensajesPegados() {
        val pegado = saludo.flatMap { it.toList() }.toByteArray()
        val r = FrameAnalyzer.analyze(listOf(pegado.copyOfRange(0, 20), pegado.copyOfRange(20, pegado.size)))
        // con trozos cortados igual encuentra mensajes que abren con BB
        assertTrue(r.frames.isNotEmpty())
    }

    @Test fun mensajeVacio() {
        val f = FrameAnalyzer.analyze(saludo).format!!
        assertEquals("BB 03 00 00 BB", FrameAnalyzer.hex(FrameAnalyzer.emptyFrame(f, saludo[0], 0x03)!!))
    }

    @Test fun sinDatos() {
        assertNull(FrameAnalyzer.analyze(emptyList()).format)
    }

    @Test fun leeRx() {
        val rx = "+0,52s RX 11: BB 01 06 00 00 00 04 00 00 00 BB | ...........\n(canal cerrado por el aparato o por distancia)"
        assertEquals(1, FrameAnalyzer.chunksFromRx(rx).size)
    }

    @Test fun conocimientoPorCategoria() {
        val k = Knowledge(null)
        val jbl1 = Device("rfcomm:AA", "JBL Go 3", Level.ESCUCHAR, 0, 0, DeviceKinds.PARLANTE, "JBL", "JBL Go 3")
        val jbl2 = Device("rfcomm:BB", "JBL Go 3 (otro)", Level.ESCUCHAR, 0, 0, DeviceKinds.PARLANTE, "JBL", "JBL Go 3")
        val otro = Device("rfcomm:CC", "Bose", Level.ESCUCHAR, 0, 0, DeviceKinds.PARLANTE, "Bose", "SLIII")
        k.recordTest(jbl1, "audio.tono", "ok")
        // otro JBL Go 3 hereda lo del modelo
        assertEquals("modelo:JBL|JBL Go 3", k.known(jbl2, "audio.tono")!!.first)
        // otro parlante hereda solo lo del tipo
        assertEquals("tipo:parlante", k.known(otro, "audio.tono")!!.first)
        // la lista negra es por fabricante/modelo, no por tipo
        k.addBlacklist(jbl1, "BB 09 00 00 BB", "se desconectó")
        assertNotNull(k.isBlacklisted(jbl2, "bb0900 00bb"))
        assertNull(k.isBlacklisted(otro, "BB 09 00 00 BB"))
    }

    @Test fun variantesDelBarrido() {
        val f = FrameAnalyzer.analyze(saludo).format!!
        val ex = saludo[0]
        assertEquals("BB 05 00 00 BB", FrameAnalyzer.hex(FrameAnalyzer.buildFrame(f, ex, 0x05, ByteArray(0), FrameAnalyzer.Check.CERO)!!))
        // suma de 05 01 01 = 07 ; xor = 05
        assertEquals("BB 05 01 01 07 BB", FrameAnalyzer.hex(FrameAnalyzer.buildFrame(f, ex, 0x05, byteArrayOf(1), FrameAnalyzer.Check.SUMA)!!))
        assertEquals("BB 05 01 01 05 BB", FrameAnalyzer.hex(FrameAnalyzer.buildFrame(f, ex, 0x05, byteArrayOf(1), FrameAnalyzer.Check.XOR)!!))
    }

    @Test fun barridoNoRepite() {
        val k = Knowledge(null)
        val v6 = Device("rfcomm:VV", "V6 Pro+", Level.INTERACTUAR, 0, 0, DeviceKinds.AUDIFONOS, "EJEAS", "V6 Pro+")
        k.markSwept(v6, "BB 05 00 00 BB")
        assertTrue(k.wasSwept(v6, "bb050000bb"))
        val otro = Device("rfcomm:WW", "X", Level.INTERACTUAR, 0, 0, DeviceKinds.AUDIFONOS, "EJEAS", "V4")
        assertTrue(!k.wasSwept(otro, "BB 05 00 00 BB"))
    }
}
