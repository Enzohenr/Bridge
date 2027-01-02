package com.enzohenr.bridge

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HidKeysTest {
    @Test fun descriptorCierraCadaColeccion() {
        val d = HidReports.DESCRIPTOR.map { it.toInt() and 0xFF }
        var opened = 0
        var i = 0
        while (i < d.size) {
            val prefix = d[i]
            val size = when (prefix and 0x03) { 3 -> 4; else -> prefix and 0x03 }
            if (prefix and 0xFC == 0xA0) opened++
            if (prefix == 0xC0) opened--
            assertTrue(opened >= 0)
            i += 1 + size
        }
        assertEquals(d.size, i)
        assertEquals(0, opened)
        assertEquals(listOf(1, 2, 3), d.indices.filter { d[it] == 0x85 }.map { d[it + 1] })
    }

    @Test fun teclasDeTecladoYMultimedia() {
        assertArrayEquals(byteArrayOf(0, 0, 0x28, 0, 0, 0, 0, 0), HidReports.key(HidKey.OK, true))
        assertArrayEquals(ByteArray(8), HidReports.key(HidKey.OK, false))
        assertArrayEquals(byteArrayOf(0x24, 0x02), HidReports.key(HidKey.BACK, true))
        assertArrayEquals(byteArrayOf(0x23, 0x02), HidReports.key(HidKey.HOME, true))
        assertArrayEquals(byteArrayOf(0, 0), HidReports.key(HidKey.HOME, false))
        assertEquals(HidReports.CONSUMER_ID, HidKey.VOL_UP.reportId)
        assertEquals(HidReports.KEYBOARD_ID, HidKey.UP.reportId)
        assertEquals(HidKey.MENU, HidKey.parse("menu"))
    }

    @Test fun mouseSeRecortaYSeParte() {
        assertArrayEquals(byteArrayOf(1, 127, -127, 0), HidReports.mouse(500, -500, left = true))
        val parts = HidReports.split(300, -40)
        assertEquals(300, parts.sumOf { it.first })
        assertEquals(-40, parts.sumOf { it.second })
        assertTrue(parts.all { Math.abs(it.first) <= 127 && Math.abs(it.second) <= 127 })
        assertEquals(listOf(3 to 0), HidReports.split(3, 0))
    }
}
