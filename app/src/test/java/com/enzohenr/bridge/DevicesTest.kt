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

    @Test fun aliasPersistsAndDiscoveryDoesNotOverwriteIt() {
        val file = kotlin.io.path.createTempFile("bridge-devices", ".json").toFile()
        try {
            val id = "net:demo"
            val first = Devices(file)
            first.seen(id, "Genérico")
            first.setLevel(id, Level.ESCUCHAR)
            first.setInfo(id, model = "Modelo original")
            assertTrue(first.setAlias(id, "  Tele  del living  "))
            first.seen(id, "Nombre descubierto")
            val restored = Devices(file)
            val d = restored.get(id)!!
            assertEquals("Tele del living", d.displayName)
            assertEquals("Nombre descubierto", d.name)
            assertEquals("Modelo original", d.model)
            assertEquals(Level.ESCUCHAR, d.level)
            assertTrue(restored.setAlias(id, "   "))
            assertEquals("Nombre descubierto", Devices(file).get(id)!!.displayName)
        } finally {
            file.delete()
        }
    }

    @Test fun legacyNamesAndUnicodeAliases() {
        val legacy = org.json.JSONObject().put("id", "net:demo").put("nombre", "Tele")
        assertEquals("Tele", Device.fromJson(legacy).displayName)
        assertEquals("Sala TV", Device.cleanAlias(" Sala\nTV "))
        assertEquals("📺".repeat(48), Device.cleanAlias("📺".repeat(50)))
        assertEquals(false, Devices(null).setAlias("net:no-existe", "Otro"))
    }
}
