package com.enzohenr.bridge

import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Test

class TvIdentificationTest {
    private fun device(name: String = "Sharp LC-80LE661U", id: String = "net:192.168.1.20", level: Level = Level.INTERACTUAR) =
        Device(id, name, level, 0, 0, "Televisor")

    @Test fun onlyFixedReadFramesAndBoundedResponses() {
        assertEquals("MNRD1   \r", String(TvIdentityQuery.MODEL.frame(), Charsets.US_ASCII))
        assertEquals("SWVN1   \r", String(TvIdentityQuery.SOFTWARE.frame(), Charsets.US_ASCII))
        fun read(value: String) = TvIdentityQuery.SOFTWARE.read(ByteArrayInputStream(value.toByteArray())::read)
        assertEquals("2.23", read("2.23  \r"))
        listOf("", "OK\r", "ERR\r", "2.23", "\r", "A".repeat(65) + "\r", "2.\n3\r", "<html>\r").forEach {
            assertNull(read(it))
        }
    }

    @Test fun genericTvNeverProbedWithoutFamilyDecision() {
        val d = device(name = "TV del living")
        d.alias = "Sharp LC-80LE661U"
        var calls = 0
        val a = SharpLe661Identity { _, field, _ ->
            calls++
            if (field == TvIdentityQuery.MODEL) "LC-80LE661U" else "2.23"
        }
        val lookup = TvIdentification({ d }, listOf(a))
        assertNull(lookup.suggested(d))
        assertEquals(TvIdentityFailure.UNSUPPORTED, lookup.identify(d.id, a.id, false).failure)
        assertEquals(0, calls)
        assertEquals(TvIdentity("Sharp", "LC-80LE661U", "2.23"), lookup.identify(d.id, a.id, true).value)
        assertEquals(2, calls)
        assertEquals("", d.model)
        assertEquals("", d.firmware)
    }

    @Test fun refusesPublicAddressAndRequiresInteractuar() {
        val adapter = SharpLe661Identity { _, _, _ -> error("Network must not be touched") }
        val blocked = device(level = Level.ESCUCHAR)
        assertEquals(TvIdentityFailure.PERMISSION,
            TvIdentification({ blocked }, listOf(adapter)).identify(blocked.id, adapter.id, false).failure)
        val public = device(id = "net:8.8.8.8")
        assertEquals(TvIdentityFailure.UNSUPPORTED,
            TvIdentification({ public }, listOf(adapter)).identify(public.id, adapter.id, false).failure)
    }

    @Test fun softwareIsOptionalButModelMustBeFromTheAdapterFamily() {
        val d = device()
        val partial = SharpLe661Identity { _, field, _ ->
            if (field == TvIdentityQuery.MODEL) "LC60LE661U" else null
        }
        val wrong = SharpLe661Identity { _, field, _ ->
            assertEquals(TvIdentityQuery.MODEL, field)
            "UNKNOWN"
        }
        assertEquals(TvIdentity("Sharp", "LC-60LE661U", null),
            TvIdentification({ d }, listOf(partial)).identify(d.id, partial.id, false).value)
        assertEquals(TvIdentityFailure.UNAVAILABLE,
            TvIdentification({ d }, listOf(wrong)).identify(d.id, wrong.id, false).failure)
    }

    @Test fun cancelBetweenReadsDoesNotSendSoftwareQuery() {
        val d = device()
        var active = true
        val adapter = SharpLe661Identity { _, field, allowed ->
            assertTrue(allowed())
            assertEquals(TvIdentityQuery.MODEL, field)
            active = false
            "LC-80LE661U"
        }
        assertEquals(TvIdentityFailure.PERMISSION,
            TvIdentification({ d }, listOf(adapter)).identify(d.id, adapter.id, false) { active }.failure)
    }

    @Test fun permissionSaveDoesNotOverwriteDowngrade() {
        val devices = Devices(null)
        val d = devices.seen("net:192.168.1.20")
        assertTrue(devices.setLevelIfUnchanged(d.id, Level.BLOQUEADO, Level.INTERACTUAR))
        assertEquals(1, devices.downgradeAll())
        assertFalse(devices.setLevelIfUnchanged(d.id, Level.INTERACTUAR, Level.BLOQUEADO))
        assertEquals(Level.ESCUCHAR, devices.level(d.id))
        assertTrue(devices.setLevelIfUnchanged(d.id, Level.ESCUCHAR, Level.BLOQUEADO))
    }
}
