package com.enzohenr.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DevicesTest {
    @Test fun tipos() {
        assertEquals(DeviceKinds.PARLANTE, DeviceKinds.fromClass(0x414))   // JBL Go 3
        assertEquals(DeviceKinds.AUDIFONOS, DeviceKinds.fromClass(0x418))  // EJEAS V6 Pro+
        assertEquals(DeviceKinds.TELEFONO, DeviceKinds.fromClass(0x20C))
        assertEquals(DeviceKinds.DESCONOCIDO, DeviceKinds.fromClass(null))
        assertTrue(DeviceKinds.isAudio(DeviceKinds.PARLANTE))
    }

    @Test fun fabricanteProbable() {
        assertEquals("JBL", guessVendor("JBL Go 3"))
        assertEquals("Bose", guessVendor("Bose SLIII"))
        assertEquals("", guessVendor("My_Radiosat"))
        assertEquals("", guessVendor("Bluetooth music"))
    }

    @Test fun identificacion() {
        val d = Devices(null)
        d.seen("rfcomm:AA", "JBL Go 3", DeviceKinds.PARLANTE)
        val x = d.get("rfcomm:AA")!!
        assertEquals("JBL", x.vendor)
        assertEquals("JBL Go 3", x.model)
        assertEquals(DeviceKinds.PARLANTE, x.kind)
        d.setInfo("rfcomm:AA", firmware = "1.2")
        assertEquals("1.2", d.get("rfcomm:AA")!!.firmware)
        assertEquals("JBL", d.get("rfcomm:AA")!!.vendor) // lo no indicado no cambia
    }
}
