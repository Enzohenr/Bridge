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

    @Test fun onlyVerifiedKeysUseExactFixedFrames() {
        val keys = mapOf(TvKey.POWER_ON to "POWR1   ", TvKey.STANDBY to "POWR0   ",
            TvKey.VOL_UP to "RCKY33  ", TvKey.VOL_DOWN to "RCKY32  ", TvKey.MUTE to "RCKY31  ",
            TvKey.MENU to "RCKY38  ", TvKey.DOWN to "RCKY42  ", TvKey.BACK to "RCKY45  ")
        assertEquals(keys.keys, SharpLe661u.keys)
        for ((key, frame) in keys) assertArrayEquals((frame + "\r").toByteArray(Charsets.US_ASCII), SharpLe661u.frame(key))
        for (key in listOf(TvKey.OK, TvKey.UP, TvKey.LEFT, TvKey.RIGHT)) assertNull(SharpLe661u.frame(key))
    }

    @Test fun routesOnlyToSelectedCompatibleDeviceWithInteractPermission() {
        val calls = mutableListOf<Pair<String, TvKey>>()
        val remote = TvRemote({ id -> tv.takeIf { it.id == id } }, listOf(TvBinding(SharpLe661u) { address, key, allowed ->
            assertTrue(allowed())
            calls += address to key
            TvOutcome.OK
        }))
        assertEquals(TvOutcome.PERMISSION, remote.press("net:192.168.10.23", TvKey.MENU))
        assertEquals(TvOutcome.UNSUPPORTED, remote.press(tv.id, TvKey.OK))
        for (level in listOf(Level.BLOQUEADO, Level.ESCUCHAR)) {
            tv.level = level
            assertEquals(TvOutcome.PERMISSION, remote.press(tv.id, TvKey.VOL_UP))
        }
        assertTrue(calls.isEmpty())
        tv.level = Level.INTERACTUAR
        assertEquals(TvOutcome.OK, remote.press(tv.id, TvKey.VOL_UP))
        assertEquals(listOf(tv.address to TvKey.VOL_UP), calls)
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

    @Test fun surfacesFailureWithoutRetry() {
        var calls = 0
        val remote = TvRemote({ tv }, listOf(TvBinding(SharpLe661u) { _, _, _ ->
            calls++
            TvOutcome.NO_ACK
        }))
        assertEquals(TvOutcome.NO_ACK, remote.press(tv.id, TvKey.MUTE))
        assertEquals(1, calls)
    }
}
