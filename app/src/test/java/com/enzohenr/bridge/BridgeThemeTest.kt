package com.enzohenr.bridge

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.pow

class BridgeThemeTest {
    @Test fun stableKeysAndSafeDefault() {
        assertEquals(6, BridgeTheme.entries.size)
        assertEquals(6, BridgeTheme.entries.map { it.key }.distinct().size)
        BridgeTheme.entries.forEach { assertSame(it, BridgeTheme.fromKey(it.key)) }
        assertSame(BridgeTheme.MINT, BridgeTheme.fromKey(null))
        assertSame(BridgeTheme.MINT, BridgeTheme.fromKey("desconocida"))
        assertEquals("#000000", BridgeTheme.NAVBIE.bg)
        assertEquals("#FF6900", BridgeTheme.NAVBIE.action)
    }

    @Test fun contrastForTextAndControls() {
        fun l(color: String) = color.drop(1).chunked(2).map {
            val c = it.toInt(16) / 255.0
            if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }.zip(listOf(0.2126, 0.7152, 0.0722)).sumOf { (x,w) -> x * w }
        for (p in BridgeTheme.entries) {
            val pairs = listOf(p.text to p.bg, p.text to p.card, p.muted to p.card, p.muted to p.field,
                p.accent to p.selection, p.accent to p.field, p.onAction to p.action,
                p.amber to p.amberSurface, p.stop to p.card)
            for ((a,b) in pairs) {
                val lum = listOf(l(a), l(b)).sorted()
                assertTrue("${p.key}: $a sobre $b", (lum[1] + 0.05) / (lum[0] + 0.05) >= 4.5)
            }
        }
    }
}
