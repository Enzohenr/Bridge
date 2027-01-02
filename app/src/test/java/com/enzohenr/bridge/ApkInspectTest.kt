package com.enzohenr.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ApkInspectTest {
    /** Arma un manifiesto binario mínimo, como el de un pedazo (split) de una app. */
    private fun axml(): ByteArray {
        val strings = listOf("versionCode", "versionName", "name", "package", "split", "configForSplit", "manifest",
            "uses-permission", "com.wbd.stream", "config.es", "", "android.permission.INTERNET", "4.2.0")
        // string pool UTF-16
        val pool = ByteArrayOutputStream()
        val offs = ArrayList<Int>()
        for (s in strings) {
            offs += pool.size()
            pool.write(byteArrayOf((s.length and 0xFF).toByte(), (s.length shr 8).toByte()))
            s.forEach { pool.write(byteArrayOf((it.code and 0xFF).toByte(), (it.code shr 8).toByte())) }
            pool.write(byteArrayOf(0, 0))
        }
        while (pool.size() % 4 != 0) pool.write(0)
        val headerSize = 28
        val spSize = headerSize + strings.size * 4 + pool.size()
        val sp = ByteBuffer.allocate(spSize).order(ByteOrder.LITTLE_ENDIAN)
        sp.putShort(1).putShort(headerSize.toShort()).putInt(spSize).putInt(strings.size).putInt(0).putInt(0)
            .putInt(headerSize + strings.size * 4).putInt(0)
        offs.forEach { sp.putInt(it) }; sp.put(pool.toByteArray())
        val rm = ByteBuffer.allocate(8 + 12).order(ByteOrder.LITTLE_ENDIAN)
        rm.putShort(0x0180).putShort(8).putInt(20).putInt(0x0101021b).putInt(0x0101021c).putInt(0x01010003)
        fun element(name: Int, attrs: List<Triple<Int, Int, Pair<Int, Int>>>): ByteArray {
            val size = 36 + attrs.size * 20
            val e = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
            e.putShort(0x0102).putShort(16).putInt(size).putInt(1).putInt(-1)
            e.putInt(-1).putInt(name).putShort(20).putShort(20).putShort(attrs.size.toShort()).putShort(0).putShort(0).putShort(0)
            for ((an, raw, tv) in attrs) { e.putInt(-1).putInt(an).putInt(raw).putShort(8).put(0).put(tv.first.toByte()).putInt(tv.second) }
            return e.array()
        }
        val man = element(6, listOf(Triple(0, -1, 0x10 to 42), Triple(1, 12, 0x03 to 12), Triple(3, 8, 0x03 to 8), Triple(4, 9, 0x03 to 9)))
        val perm = element(7, listOf(Triple(2, 11, 0x03 to 11)))
        val body = sp.array() + rm.array() + man + perm
        val head = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putShort(3).putShort(8).putInt(8 + body.size).array()
        return head + body
    }

    @Test fun leeManifiestoDeUnPedazo() {
        val m = Axml.parse(axml())
        assertEquals("com.wbd.stream", m.attrs["package"])
        assertEquals("config.es", m.attrs["split"])
        assertEquals("42", m.attrs["versionCode"])
        assertEquals("4.2.0", m.attrs["versionName"])
        assertEquals(listOf("android.permission.INTERNET"), m.permissions)
    }

    @Test fun informeDeUnApkSinFirma() {
        val f = File.createTempFile("prueba", ".apk")
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("AndroidManifest.xml")); z.write(axml()); z.closeEntry()
            z.putNextEntry(ZipEntry("resources.arsc")); z.write(ByteArray(10)); z.closeEntry()
        }
        val r = ApkInspect.inspect(f, "x-des.apk")
        assertTrue(r.isSplit)
        assertFalse(r.hasCode)
        assertEquals("sin firma", r.scheme)
        assertTrue(r.text().contains("Es un pedazo (split) «config.es» de com.wbd.stream"))
        f.delete()
    }
}
