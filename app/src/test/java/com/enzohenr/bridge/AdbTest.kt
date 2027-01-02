package com.enzohenr.bridge

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.crypto.Cipher
import kotlin.concurrent.thread

class AdbTest {
    private val key = AdbMsg.newKey()

    @Test fun mensajesIdaYVuelta() {
        val m = AdbMsg.Message(AdbMsg.OPEN, 7, 0, "shell:ls\u0000".toByteArray())
        val back = AdbMsg.read(AdbMsg.encode(m).inputStream())
        assertEquals(AdbMsg.OPEN, back.command); assertEquals(7, back.arg0); assertEquals("OPEN", back.name)
        assertArrayEquals(m.data, back.data)
    }

    @Test fun firmaYClavePublicaComoAndroid() {
        val token = ByteArray(20) { it.toByte() }
        val sig = AdbMsg.sign(key.private as java.security.interfaces.RSAPrivateKey, token)
        val plain = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.DECRYPT_MODE, key.public) }.doFinal(sig)
        assertEquals(35, plain.size)
        assertArrayEquals(token, plain.copyOfRange(15, 35))
        val text = String(AdbMsg.publicKey(key.public as RSAPublicKey, "bridge@prueba"), Charsets.US_ASCII)
        assertTrue(text.endsWith(" bridge@prueba\u0000"))
        val raw = Base64.getDecoder().decode(text.substringBefore(' '))
        assertEquals(524, raw.size)
        val b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, b.int)
        val n0inv = b.int.toLong() and 0xFFFFFFFFL
        val n = (key.public as RSAPublicKey).modulus
        val low = n.mod(BigInteger.ONE.shiftLeft(32)).toLong()
        assertEquals(0xFFFFFFFFL, (n0inv * low) and 0xFFFFFFFFL)
        val mod = ByteArray(256).also { b.get(it) }
        assertEquals(n, BigInteger(1, mod.reversedArray()))
        b.position(8 + 512); assertEquals(65537, b.int)
        assertArrayEquals(key.private.encoded, AdbMsg.loadKey(key.private.encoded).private.encoded)
    }

    @Test fun sesionConAparatoDePrueba() {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        var asked = false
        val fake = thread {
            server.accept().use { s ->
                val i = s.getInputStream(); val o = s.getOutputStream()
                fun send(m: AdbMsg.Message) { o.write(AdbMsg.encode(m)); o.flush() }
                assertEquals(AdbMsg.CNXN, AdbMsg.read(i).command)
                val token = ByteArray(20) { 9 }
                send(AdbMsg.Message(AdbMsg.AUTH, AdbMsg.AUTH_TOKEN, 0, token))
                assertEquals(AdbMsg.AUTH_SIGNATURE, AdbMsg.read(i).arg0)
                send(AdbMsg.Message(AdbMsg.AUTH, AdbMsg.AUTH_TOKEN, 0, token)) // clave nueva: pide la pública
                assertEquals(AdbMsg.AUTH_RSAPUBLICKEY, AdbMsg.read(i).arg0)
                send(AdbMsg.Message(AdbMsg.CNXN, AdbMsg.VERSION, 4096, "device::ro.product.model=HY300PRO;\u0000".toByteArray()))
                val open = AdbMsg.read(i)
                assertEquals("shell:echo hola\u0000", String(open.data))
                send(AdbMsg.Message(AdbMsg.OKAY, 55, open.arg0))
                send(AdbMsg.Message(AdbMsg.WRTE, 55, open.arg0, "hola\n".toByteArray()))
                assertEquals(AdbMsg.OKAY, AdbMsg.read(i).command)
                send(AdbMsg.Message(AdbMsg.CLSE, 55, open.arg0))
                assertEquals(AdbMsg.CLSE, AdbMsg.read(i).command)
            }
        }
        val session = AdbSession("127.0.0.1", server.localPort, key, "bridge@prueba")
        assertEquals(AdbLink.CONNECTED, session.connect(onWaiting = { asked = true }))
        assertTrue(asked)
        assertTrue(session.banner.contains("HY300PRO"))
        assertEquals("hola\n", session.run("shell:echo hola"))
        fake.join(5000)
        session.close(); server.close()
    }

    @Test fun sinPuertoAbierto() {
        val port = ServerSocket(0).use { it.localPort }
        assertEquals(AdbLink.NO_PORT, AdbSession("127.0.0.1", port, key, "x").connect({}))
    }

    @Test fun ordenesFijasYValidadas() {
        assertEquals("shell:input keyevent 3", AdbCommands.key(AdbCommands.Key.HOME))
        assertEquals("shell:pm disable-user --user 0 com.hotack.silentsdk", AdbCommands.disable("com.hotack.silentsdk"))
        assertFalse(AdbCommands.validPackage("com.x; reboot"))
        assertFalse(AdbCommands.validPath("/sdcard/'; reboot"))
        assertFalse(AdbCommands.validPath("/sdcard/../data"))
        assertTrue(AdbCommands.validPath("/sdcard/Download"))
        assertEquals("exec:cmd package install -S 1234", AdbCommands.install(1234))
        assertTrue(AdbCommands.suspicious("com.htc.storeos"))
    }

    @Test fun leeAppsYCarpetas() {
        val apps = AdbCommands.apps(
            all = "package:com.a.b\npackage:com.hotack.silentsdk\npackage:com.quitada.x\n",
            installed = "package:com.a.b\npackage:com.hotack.silentsdk\n",
            system = "package:com.hotack.silentsdk\npackage:com.quitada.x\n",
            disabled = "package:com.hotack.silentsdk\n")
        assertEquals(listOf("com.hotack.silentsdk", "com.quitada.x", "com.a.b"), apps.map { it.pkg })
        assertTrue(apps[0].system && apps[0].disabled && !apps[0].removed)
        assertTrue(apps[1].removed)
        val ls = "total 24\ndrwxrwx--x 4 root sdcard_rw 4096 2021-01-01 00:00 Android\n-rw-rw---- 1 root sdcard_rw 123 2021-01-01 00:00 nota.txt\n"
        val e = AdbCommands.entries(ls)
        assertEquals(listOf("Android", "nota.txt"), e.map { it.name })
        assertTrue(e[0].dir); assertFalse(e[1].dir); assertEquals("123", e[1].size)
        val i = AdbCommands.info("Magcubic|HY300PRO|11|sun50iw12p1|v1.2\n")
        assertEquals("sun50iw12p1", i.chip)
    }
}
