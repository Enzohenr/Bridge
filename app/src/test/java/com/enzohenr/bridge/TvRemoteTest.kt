package com.enzohenr.bridge

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class TvRemoteTest {
    private val tv = Device("net:192.168.10.22", "Televisor", Level.INTERACTUAR, 0, 0,
        kind = "Televisor", vendor = "Sharp", model = "LC-80LE661U")

    @Test fun matchesSupportedModelButNeverBrandOrAliasAlone() {
        assertTrue(SharpLe661u.matches(tv))
        tv.model = "aquos lc80le661u"
        tv.alias = "TV del living"
        assertTrue(SharpLe661u.matches(tv))
        tv.model = "LC-60LE661U"
        assertFalse(SharpLe661u.matches(tv))
        tv.model = "LC-80LE661UX"
        assertFalse(SharpLe661u.matches(tv))
        tv.model = ""
        tv.alias = "LC-80LE661U"
        assertFalse(SharpLe661u.matches(tv))
        tv.name = "Sharp LC-80LE661U"
        assertTrue(SharpLe661u.matches(tv))
        assertFalse(SharpLe661u.matches(Device("rfcomm:example", tv.name, tv.level, 0, 0)))
    }

    @Test fun documentedKeysUseExactFixedFrames() {
        val keys = mapOf(TvKey.POWER_ON to "POWR1   ", TvKey.STANDBY to "POWR0   ",
            TvKey.VOL_UP to "RCKY33  ", TvKey.VOL_DOWN to "RCKY32  ", TvKey.MUTE to "RCKY31  ",
            TvKey.SOURCE to "RCKY36  ", TvKey.MENU to "RCKY38  ", TvKey.BACK to "RCKY45  ",
            TvKey.UP to "RCKY41  ", TvKey.DOWN to "RCKY42  ",
            TvKey.LEFT to "RCKY43  ", TvKey.RIGHT to "RCKY44  ", TvKey.OK to "RCKY40  ",
            TvKey.MUTE_ON to "MUTE1   ", TvKey.MUTE_OFF to "MUTE2   ",
            TvKey.HDMI1 to "IAVD1   ", TvKey.HDMI2 to "IAVD2   ", TvKey.HDMI3 to "IAVD3   ", TvKey.HDMI4 to "IAVD4   ")
        assertEquals(keys.keys, SharpLe661u.keys)
        for ((key, frame) in keys) assertArrayEquals((frame + "\r").toByteArray(Charsets.US_ASCII), SharpLe661u.frame(key))

    }

    @Test fun routesOnlyToSelectedCompatibleDeviceWithInteractPermission() {
        val calls = mutableListOf<Pair<String, TvKey>>()
        val remote = TvRemote({ id -> tv.takeIf { it.id == id } }, listOf(TvBinding(SharpLe661u) { address, key, allowed ->
            assertTrue(allowed())
            calls += address to key
            TvOutcome.OK
        }))
        assertEquals(TvOutcome.PERMISSION, remote.press("net:192.168.10.23", TvKey.MENU))
        tv.model = "Modelo genérico"
        assertEquals(TvOutcome.UNSUPPORTED, remote.press(tv.id, TvKey.OK))
        tv.model = "LC-80LE661U"
        for (level in listOf(Level.BLOQUEADO, Level.ESCUCHAR)) {
            tv.level = level
            assertEquals(TvOutcome.PERMISSION, remote.press(tv.id, TvKey.VOL_UP))
        }
        assertTrue(calls.isEmpty())
        tv.level = Level.INTERACTUAR
        assertEquals(TvOutcome.OK, remote.press(tv.id, TvKey.VOL_UP))
        assertEquals(listOf(tv.address to TvKey.VOL_UP), calls)
    }

    @Test fun genericTvIsVisibleButProfileSelectionDoesNotSendOrGrantPermissions() {
        val devices = Devices(null)
        val generic = devices.seen("net:192.168.10.24", "Intel DLNA DMR", DeviceKinds.TV)
        val other = devices.seen("net:192.168.10.25", "SpotifyConnect", DeviceKinds.AUDIO)
        var sends = 0
        val remote = TvRemote(devices::get, listOf(TvBinding(SharpLe661u) { _, _, _ ->
            sends++
            TvOutcome.OK
        }))
        assertTrue(looksLikeTv(generic))
        assertTrue(looksLikeTv(Device("ble:test", "Equipo", Level.BLOQUEADO, 0, 0, kind = DeviceKinds.TV)))
        assertFalse(looksLikeTv(other))
        assertNull(remote.profile(generic))
        val choice = remote.profiles().single()
        devices.setInfo(generic.id, vendor = choice.brand, model = choice.modelLabel)
        assertEquals(choice, remote.profile(generic))
        assertNull(remote.profile(other))
        assertEquals(Level.BLOQUEADO, generic.level)
        assertEquals(TvOutcome.PERMISSION, remote.press(generic.id, TvKey.OK))
        assertEquals(0, sends)
    }

    @Test fun secondTapIsDiscardedAndRevocationIsVisibleBeforeSend() {
        val enter = CountDownLatch(1)
        val continueSend = CountDownLatch(1)
        var first: TvOutcome? = null
        val remote = TvRemote({ tv }, listOf(TvBinding(SharpLe661u) { _, _, allowed ->
            enter.countDown()
            check(continueSend.await(2, TimeUnit.SECONDS))
            if (allowed()) TvOutcome.OK else TvOutcome.PERMISSION
        }))
        val worker = thread { first = remote.press(tv.id, TvKey.MENU) }
        try {
            assertTrue(enter.await(2, TimeUnit.SECONDS))
            assertEquals(TvOutcome.BUSY, remote.press(tv.id, TvKey.DOWN))
            tv.level = Level.ESCUCHAR
        } finally {
            continueSend.countDown()
            worker.join(3000)
        }
        assertEquals(TvOutcome.PERMISSION, first)
    }

    @Test fun sourceOpensNativeSelectorWithOneCommandOnly() {
        val sent = mutableListOf<TvKey>()
        val remote = TvRemote({ tv }, listOf(TvBinding(SharpLe661u) { _, key, _ ->
            sent += key
            TvOutcome.OK
        }))
        assertEquals(TvOutcome.OK, remote.press(tv.id, TvKey.SOURCE))
        assertEquals(listOf(TvKey.SOURCE), sent)
        assertArrayEquals("RCKY36  \r".toByteArray(Charsets.US_ASCII), SharpLe661u.frame(TvKey.SOURCE))
    }

    @Test fun surfacesFailureWithoutRetry() {
        var calls = 0
        val remote = TvRemote({ tv }, listOf(TvBinding(SharpLe661u) { _, _, _ ->
            calls++
            TvOutcome.NO_ACK
        }))
        assertEquals(TvOutcome.NO_ACK, remote.press(tv.id, TvKey.MUTE))
        assertEquals(1, calls)
    }

    @Test fun volumeExactReadsThenSetsWithinLimits() {
        val sent = mutableListOf<String>()
        var level = "27"
        val remote = TvRemote({ tv }, listOf(TvBinding(SharpLe661u, exchange = { address, frame, allowed ->
            assertEquals(tv.address, address)
            assertTrue(allowed())
            val text = String(frame, Charsets.US_ASCII)
            sent += text
            if (text == "VOLM????\r") level else "OK"
        }) { _, _, _ -> TvOutcome.OK }))
        assertEquals(VolumeChange(TvOutcome.OK, 27, 32), remote.adjustVolume(tv.id, 5))
        assertEquals(listOf("VOLM????\r", "VOLM32  \r"), sent)
        sent.clear(); level = "58"
        assertEquals(VolumeChange(TvOutcome.OK, 58, 60), remote.adjustVolume(tv.id, 5))
        assertEquals("VOLM60  \r", sent.last())
        sent.clear(); level = "3"
        assertEquals(VolumeChange(TvOutcome.OK, 3, 0), remote.adjustVolume(tv.id, -5))
        assertEquals("VOLM0   \r", sent.last())
        sent.clear(); level = "0"
        assertEquals(VolumeChange(TvOutcome.OK, 0, 0), remote.adjustVolume(tv.id, -5))
        assertEquals(1, sent.size)
        sent.clear(); level = "ERR"
        assertEquals(VolumeChange(TvOutcome.NO_ACK, null, null), remote.adjustVolume(tv.id, 5))
        assertEquals(1, sent.size)
        assertThrows(IllegalArgumentException::class.java) { SharpLe661u.volumeFrame(61) }
    }

    @Test fun volumeExactNeedsInteract() {
        val listen = Device("net:192.168.10.23", "Televisor", Level.ESCUCHAR, 0, 0,
            kind = "Televisor", vendor = "Sharp", model = "LC-80LE661U")
        var calls = 0
        val remote = TvRemote({ listen }, listOf(TvBinding(SharpLe661u, exchange = { _, _, _ -> calls++; "27" }) { _, _, _ -> TvOutcome.OK }))
        assertEquals(TvOutcome.PERMISSION, remote.adjustVolume(listen.id, 5).outcome)
        assertEquals(0, calls)
        val noExchange = TvRemote({ tv }, listOf(TvBinding(SharpLe661u) { _, _, _ -> TvOutcome.OK }))
        assertEquals(TvOutcome.UNSUPPORTED, noExchange.adjustVolume(tv.id, 5).outcome)
    }
}
