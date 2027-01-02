package com.enzohenr.bridge

import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher

/**
 * Depuración por red de Android (ADB clásico, puerto 5555), sin librerías: mensajes, clave y sesión.
 * Bridge se presenta con su propia clave RSA; la primera vez el aparato pregunta en pantalla
 * «¿Permitir la depuración?» y solo sigue si alguien acepta ahí.
 * La depuración inalámbrica de Android 11+ (con código de emparejamiento y TLS) no está todavía.
 */
object AdbMsg {
    const val CNXN = 0x4e584e43
    const val AUTH = 0x48545541
    const val OPEN = 0x4e45504f
    const val OKAY = 0x59414b4f
    const val CLSE = 0x45534c43
    const val WRTE = 0x45545257
    const val STLS = 0x534c5453
    const val AUTH_TOKEN = 1
    const val AUTH_SIGNATURE = 2
    const val AUTH_RSAPUBLICKEY = 3
    const val VERSION = 0x01000000
    const val MAX_DATA = 256 * 1024

    class Message(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray = ByteArray(0)) {
        val name: String get() = String(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(command).array(), Charsets.US_ASCII)
    }

    fun encode(m: Message): ByteArray {
        val b = ByteBuffer.allocate(24 + m.data.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(m.command).putInt(m.arg0).putInt(m.arg1).putInt(m.data.size)
        b.putInt(m.data.fold(0) { acc, x -> acc + (x.toInt() and 0xFF) })
        b.putInt(m.command xor -1)
        b.put(m.data)
        return b.array()
    }

    fun read(input: InputStream): Message {
        val d = DataInputStream(input)
        val head = ByteArray(24).also { d.readFully(it) }
        val b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = b.int; val a0 = b.int; val a1 = b.int; val len = b.int; b.int; val magic = b.int
        if (magic != cmd xor -1) throw java.io.IOException("mensaje ADB inválido")
        if (len < 0 || len > MAX_DATA) throw java.io.IOException("mensaje ADB demasiado grande")
        val data = ByteArray(len).also { d.readFully(it) }
        return Message(cmd, a0, a1, data)
    }

    /** SHA-1 DigestInfo: adb firma el token de 20 bytes como si ya fuera el resumen SHA-1. */
    private val SHA1_PREFIX = byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)

    fun sign(key: RSAPrivateKey, token: ByteArray): ByteArray =
        Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.ENCRYPT_MODE, key) }.doFinal(SHA1_PREFIX + token)

    /** Clave pública en el formato de Android (mincrypt RSAPublicKey) en base64, más « nombre» y \0. */
    fun publicKey(key: RSAPublicKey, label: String): ByteArray {
        val words = 64
        val n = key.modulus
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = n.mod(r32).modInverse(r32).negate().mod(r32).toLong().toInt()
        val rr = BigInteger.ONE.shiftLeft(words * 32).modPow(BigInteger.valueOf(2), n)
        val b = ByteBuffer.allocate(4 + 4 + words * 4 * 2 + 4).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(words).putInt(n0inv).put(littleEndian(n, words * 4)).put(littleEndian(rr, words * 4)).putInt(key.publicExponent.toInt())
        return (Base64.getEncoder().encodeToString(b.array()) + " " + label).toByteArray(Charsets.US_ASCII) + 0
    }

    private fun littleEndian(v: BigInteger, size: Int): ByteArray {
        val be = v.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
        require(be.size <= size)
        return ByteArray(size) { i -> if (i < be.size) be[be.size - 1 - i] else 0 }
    }

    fun newKey(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    fun loadKey(pkcs8: ByteArray): KeyPair {
        val kf = KeyFactory.getInstance("RSA")
        val priv = kf.generatePrivate(PKCS8EncodedKeySpec(pkcs8)) as java.security.interfaces.RSAPrivateCrtKey
        val pub = kf.generatePublic(RSAPublicKeySpec(priv.modulus, priv.publicExponent)) as RSAPublicKey
        return KeyPair(pub, priv)
    }
}

/** Resultado de intentar conectarse. */
enum class AdbLink(val message: String) {
    CONNECTED("Conectado."),
    WAITING_ACCEPT("Acepta «¿Permitir la depuración?» en la pantalla del aparato."),
    REFUSED("El aparato no aceptó la conexión."),
    TLS_ONLY("El aparato pide la depuración inalámbrica con código (Android 11+). Bridge todavía usa la depuración por red clásica."),
    NO_PORT("No hay depuración por red abierta en ese puerto."),
    ERROR("No se pudo conectar."),
}

/**
 * Una conexión ADB con un aparato. Un comando a la vez (sincronizado), con tiempo máximo.
 * [onWaiting] avisa cuando el aparato está mostrando el aviso de aceptar la clave.
 */
class AdbSession(
    private val host: String, private val port: Int, private val key: KeyPair, private val label: String,
    private val factory: javax.net.SocketFactory = javax.net.SocketFactory.getDefault(),
) : java.io.Closeable {
    private var socket: Socket? = null
    private lateinit var input: InputStream
    private lateinit var output: OutputStream
    private var nextId = 1
    var banner: String = ""; private set
    val connected: Boolean get() = socket?.isConnected == true && socket?.isClosed == false

    private fun send(m: AdbMsg.Message) { output.write(AdbMsg.encode(m)); output.flush() }

    @Synchronized
    fun connect(onWaiting: () -> Unit, acceptTimeoutMs: Int = 60_000): AdbLink {
        close()
        val s: Socket = factory.createSocket()
        try {
            s.connect(InetSocketAddress(host, port), 3000)
        } catch (_: Exception) { runCatching { s.close() }; return AdbLink.NO_PORT }
        socket = s
        s.soTimeout = 5000
        input = s.getInputStream().buffered()
        output = s.getOutputStream()
        return try {
            send(AdbMsg.Message(AdbMsg.CNXN, AdbMsg.VERSION, AdbMsg.MAX_DATA, "host::\u0000".toByteArray()))
            var sentSignature = false
            while (true) {
                val m = AdbMsg.read(input)
                when (m.command) {
                    AdbMsg.CNXN -> { banner = String(m.data, Charsets.UTF_8).trimEnd('\u0000'); s.soTimeout = 15_000; return AdbLink.CONNECTED }
                    AdbMsg.STLS -> { close(); return AdbLink.TLS_ONLY }
                    AdbMsg.AUTH -> if (m.arg0 == AdbMsg.AUTH_TOKEN) {
                        if (!sentSignature) {
                            sentSignature = true
                            send(AdbMsg.Message(AdbMsg.AUTH, AdbMsg.AUTH_SIGNATURE, 0, AdbMsg.sign(key.private as RSAPrivateKey, m.data)))
                        } else {
                            send(AdbMsg.Message(AdbMsg.AUTH, AdbMsg.AUTH_RSAPUBLICKEY, 0, AdbMsg.publicKey(key.public as RSAPublicKey, label)))
                            onWaiting()
                            s.soTimeout = acceptTimeoutMs
                        }
                    }
                }
            }
            @Suppress("UNREACHABLE_CODE") AdbLink.ERROR
        } catch (_: java.net.SocketTimeoutException) {
            close(); AdbLink.REFUSED
        } catch (_: Exception) {
            close(); AdbLink.ERROR
        }
    }

    /** Ejecuta un servicio («shell:…» o «exec:…») y devuelve lo que contestó, hasta [limit] bytes. */
    @Synchronized
    fun run(service: String, stdin: InputStream? = null, stdinSize: Long = 0, limit: Int = 512 * 1024): String {
        check(connected) { "sin conexión" }
        val local = nextId++
        send(AdbMsg.Message(AdbMsg.OPEN, local, 0, (service + "\u0000").toByteArray()))
        var remote = 0
        val out = java.io.ByteArrayOutputStream()
        // Esperar OKAY de apertura
        while (true) {
            val m = AdbMsg.read(input)
            if (m.command == AdbMsg.OKAY && m.arg1 == local) { remote = m.arg0; break }
            if (m.command == AdbMsg.CLSE && m.arg1 == local) return ""
        }
        if (stdin != null) {
            val buf = ByteArray(64 * 1024)
            var sent = 0L
            while (sent < stdinSize) {
                val n = stdin.read(buf, 0, minOf(buf.size.toLong(), stdinSize - sent).toInt())
                if (n <= 0) break
                send(AdbMsg.Message(AdbMsg.WRTE, local, remote, buf.copyOf(n)))
                sent += n
                while (true) {
                    val m = AdbMsg.read(input)
                    if (m.command == AdbMsg.OKAY && m.arg1 == local) break
                    if (m.command == AdbMsg.WRTE && m.arg1 == local) { append(out, m.data, limit); send(AdbMsg.Message(AdbMsg.OKAY, local, remote)) }
                    if (m.command == AdbMsg.CLSE && m.arg1 == local) return out.toString("UTF-8")
                }
            }
        }
        while (true) {
            val m = AdbMsg.read(input)
            if (m.arg1 != local) continue
            when (m.command) {
                AdbMsg.WRTE -> { append(out, m.data, limit); send(AdbMsg.Message(AdbMsg.OKAY, local, remote)) }
                AdbMsg.CLSE -> { runCatching { send(AdbMsg.Message(AdbMsg.CLSE, local, remote)) }; return out.toString("UTF-8") }
            }
        }
    }

    private fun append(out: java.io.ByteArrayOutputStream, data: ByteArray, limit: Int) {
        val room = limit - out.size()
        if (room > 0) out.write(data, 0, minOf(room, data.size))
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null
    }
}
