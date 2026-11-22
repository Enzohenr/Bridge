package com.enzohenr.bridge

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Bluetooth clásico (RFCOMM / SPP): el tipo de canal que usa la KTM y muchos aparatos con
 * "puerto serie" escondido.
 *
 *  general:     bonded                       → aparatos emparejados con el celular
 *  escuchar:    info, open, read, close      → servicios, batería, abrir un canal y leer
 *  interactuar: write, seq                   → enviar bytes; programa de pasos con tiempos
 *
 * Además registra sola las conexiones y desconexiones de los aparatos (eventos) en su catálogo.
 */
@SuppressLint("MissingPermission") // cada operación revisa el permiso antes con [allowed]
class RfcommTransport(
    private val ctx: Context,
    /** Avisa un evento espontáneo de un aparato (el despachador decide si se anota). */
    private val observe: (deviceId: String, entry: JSONObject) -> Unit,
) : Transport {
    override val name = "rfcomm"
    override val ops = listOf("bonded", "info", "open", "read", "close", "write", "seq")
    override val generalOps = setOf("bonded")
    override val listenOps = setOf("info", "open", "read", "close")

    private class Link(val socket: BluetoothSocket, val openArgs: JSONObject, val t0: Long) {
        val rx = StringBuilder()
    }

    private val links = HashMap<String, Link>()

    private val adapter: BluetoothAdapter?
        get() = ctx.getSystemService(BluetoothManager::class.java)?.adapter

    // ---------- eventos espontáneos: conexiones y desconexiones ----------

    private val events = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val d = deviceOf(i) ?: return
            val what = when (i.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> "conectado"
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> "desconectado"
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> "emparejamiento: " + bondText(
                    i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
                )
                else -> return
            }
            observe(
                Device.id(name, d.address),
                JSONObject().put("tipo", "evento").put("op", "evento").put("code", "OK").put("data", what)
            )
        }
    }

    init {
        val f = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        register(events, f)
    }

    override fun handle(cmd: Command): Reply {
        if (!allowed()) {
            return Reply(Reply.ERROR, msg = "falta el permiso \"Dispositivos cercanos\": ábrelo en la app Bridge y acéptalo")
        }
        val bt = adapter ?: return Reply(Reply.ERROR, msg = "este celular no tiene Bluetooth")
        if (!bt.isEnabled) return Reply(Reply.ERROR, msg = "el Bluetooth del celular está apagado")
        if (cmd.op == "bonded") return bonded(bt)

        val mac = cmd.dev!!.uppercase()
        if (!BluetoothAdapter.checkBluetoothAddress(mac)) {
            return Reply(Reply.MAL_FORMADO, msg = "dirección inválida \"$mac\" (formato AA:BB:CC:DD:EE:FF)")
        }
        val dev = bt.getRemoteDevice(mac)
        return when (cmd.op) {
            "info" -> info(dev, cmd.args)
            "open" -> open(bt, dev, cmd.args)
            "read" -> read(mac, cmd.args.optLong("ms", 0))
            "close" -> { close(mac); Reply(Reply.OK, msg = "canal cerrado") }
            "write" -> write(bt, dev, cmd.args)
            "seq" -> seq(bt, dev, cmd.args)
            else -> Reply(Reply.MAL_FORMADO, msg = "op desconocida: ${cmd.op}")
        }
    }

    // ---------- general ----------

    private fun bonded(bt: BluetoothAdapter): Reply {
        val arr = JSONArray()
        val found = ArrayList<Found>()
        for (d in bt.bondedDevices.orEmpty()) {
            val nm = d.name ?: ""
            val kind = DeviceKinds.fromClass(d.bluetoothClass?.deviceClass)
            found += Found(d.address, nm, kind)
            arr.put(
                JSONObject().put("dev", d.address).put("nombre", nm).put("tipo", typeText(d.type))
                    .put("tipo_aparato", kind)
                    .put("conectado", isConnected(d))
                    .put("servicios", uuidList(d.uuids))
            )
        }
        return Reply(Reply.OK, arr, found = found)
    }

    // ---------- escuchar ----------

    private fun info(d: BluetoothDevice, args: JSONObject): Reply {
        // Pide al aparato su lista de servicios actualizada (SDP). Espera hasta 8 s.
        var fresh: Array<ParcelUuid>? = null
        if (args.optBoolean("sdp", true)) {
            val latch = CountDownLatch(1)
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (deviceOf(i)?.address != d.address) return
                    @Suppress("DEPRECATION")
                    val p = i.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID)
                    fresh = p?.mapNotNull { it as? ParcelUuid }?.toTypedArray()
                    latch.countDown()
                }
            }
            register(r, IntentFilter(BluetoothDevice.ACTION_UUID))
            try {
                d.fetchUuidsWithSdp()
                latch.await(8, TimeUnit.SECONDS)
            } finally {
                try { ctx.unregisterReceiver(r) } catch (_: Exception) { }
            }
        }
        val o = JSONObject()
            .put("nombre", d.name ?: "")
            .put("tipo", typeText(d.type))
            .put("emparejado", bondText(d.bondState))
            .put("conectado", isConnected(d))
            .put("clase", d.bluetoothClass?.let { "0x" + Integer.toHexString(it.deviceClass) } ?: JSONObject.NULL)
            .put("tipo_aparato", DeviceKinds.fromClass(d.bluetoothClass?.deviceClass))
            .put("bateria", battery(d))
            .put("servicios", uuidList(fresh ?: d.uuids))
            .put("sdp_actualizado", fresh != null)
            .put("canal_abierto", synchronized(links) { links[d.address]?.socket?.isConnected == true })
        return Reply(Reply.OK, o)
    }

    /**
     * Abre un canal. args:
     *  {"uuid":"00001101-0000-1000-8000-00805F9B34FB"}  servicio por UUID (por defecto SPP)
     *  {"channel":3}                                    canal fijo (método interno de Android)
     *  {"secure":false}                                 sin cifrado/autenticación
     */
    private fun open(bt: BluetoothAdapter, d: BluetoothDevice, args: JSONObject): Reply {
        synchronized(links) { links[d.address] }?.let {
            if (it.socket.isConnected) return Reply(Reply.OK, msg = "ya estaba abierto")
            close(d.address)
        }
        val t = System.currentTimeMillis()
        val s = try {
            connect(bt, d, args)
        } catch (e: Exception) {
            return Reply(Reply.ERROR, msg = "no se pudo abrir el canal: ${e.message}")
        }
        val link = Link(s, args, System.currentTimeMillis())
        synchronized(links) { links[d.address] = link }
        Thread({ readLoop(d.address, link) }, "rfcomm-rx").start()
        return Reply(Reply.OK, JSONObject().put("ms", System.currentTimeMillis() - t), "canal abierto")
    }

    private fun connect(bt: BluetoothAdapter, d: BluetoothDevice, args: JSONObject): BluetoothSocket {
        try { bt.cancelDiscovery() } catch (_: Exception) { }
        val secure = args.optBoolean("secure", true)
        val s: BluetoothSocket = if (args.has("channel")) {
            val ch = args.getInt("channel")
            val m = BluetoothDevice::class.java.getMethod(
                if (secure) "createRfcommSocket" else "createInsecureRfcommSocket", Int::class.javaPrimitiveType
            )
            m.invoke(d, ch) as BluetoothSocket
        } else {
            val uuid = UUID.fromString(longUuid(args.optString("uuid", SPP)))
            if (secure) d.createRfcommSocketToServiceRecord(uuid) else d.createInsecureRfcommSocketToServiceRecord(uuid)
        }
        try {
            s.connect()
        } catch (e: Exception) {
            try { s.close() } catch (_: Exception) { }
            throw e
        }
        return s
    }

    private fun readLoop(mac: String, link: Link) {
        val buf = ByteArray(4096)
        try {
            val input = link.socket.inputStream
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                val b = buf.copyOf(n)
                synchronized(link.rx) {
                    link.rx.append("+%.2fs RX %d: %s | %s\n".format(
                        (System.currentTimeMillis() - link.t0) / 1000.0, n, hex(b), ascii(b)
                    ))
                    if (link.rx.length > 200_000) link.rx.delete(0, link.rx.length - 200_000)
                }
            }
        } catch (_: Exception) { }
        synchronized(link.rx) { link.rx.append("(canal cerrado por el aparato o por distancia)\n") }
    }

    private fun read(mac: String, waitMs: Long): Reply {
        if (waitMs > 0) Thread.sleep(waitMs.coerceIn(0, 20_000))
        val link = synchronized(links) { links[mac] }
            ?: return Reply(Reply.ERROR, msg = "no hay canal abierto con $mac (usa open)")
        return Reply(Reply.OK, JSONObject().put("rx", drain(link)).put("abierto", link.socket.isConnected))
    }

    private fun drain(link: Link): String = synchronized(link.rx) {
        val s = link.rx.toString()
        link.rx.setLength(0)
        s.trimEnd().ifEmpty { "(sin datos)" }
    }

    private fun close(mac: String) {
        val l = synchronized(links) { links.remove(mac) } ?: return
        try { l.socket.close() } catch (_: Exception) { }
    }

    override fun closeAll() {
        val all = synchronized(links) { links.keys.toList() }
        for (m in all) close(m)
    }

    // ---------- interactuar ----------

    /** args: {"hex":"0A 0B","wait":500}  → envía y devuelve lo recibido en los [wait] ms siguientes. */
    private fun write(bt: BluetoothAdapter, d: BluetoothDevice, args: JSONObject): Reply {
        val bytes = parseHex(args.optString("hex", ""))
            ?: return Reply(Reply.MAL_FORMADO, msg = "args.hex inválido (pares hexadecimales, máx 1024 bytes)")
        val link = ensureOpen(bt, d) ?: return Reply(Reply.ERROR, msg = "no hay canal abierto con ${d.address} (usa open)")
        link.socket.outputStream.apply { write(bytes); flush() }
        Thread.sleep(args.optLong("wait", 500).coerceIn(0, 10_000))
        return Reply(Reply.OK, JSONObject().put("tx", hex(bytes)).put("rx", drain(link)))
    }

    /**
     * Programa de pasos, ejecutado de una vez en el celular. args:
     *  {"steps":[{"write":"0102"},{"wait":200},{"read":1000},{"write":"0304"}]}
     * read N = espera N ms y entrega lo recibido. Máx 100 pasos y 30 s de espera en total.
     */
    private fun seq(bt: BluetoothAdapter, d: BluetoothDevice, args: JSONObject): Reply {
        val steps = args.optJSONArray("steps") ?: return Reply(Reply.MAL_FORMADO, msg = "falta args.steps")
        if (steps.length() > 100) return Reply(Reply.MAL_FORMADO, msg = "máximo 100 pasos")
        var totalWait = 0L
        for (i in 0 until steps.length()) {
            val s = steps.optJSONObject(i) ?: return Reply(Reply.MAL_FORMADO, msg = "paso ${i + 1} no es un objeto")
            totalWait += s.optLong("wait", 0) + s.optLong("read", 0)
            if (s.has("write") && parseHex(s.optString("write")) == null) {
                return Reply(Reply.MAL_FORMADO, msg = "paso ${i + 1}: hex inválido")
            }
        }
        if (totalWait > 30_000) return Reply(Reply.MAL_FORMADO, msg = "las esperas suman más de 30 s")
        val link = ensureOpen(bt, d) ?: return Reply(Reply.ERROR, msg = "no hay canal abierto con ${d.address} (usa open)")
        val out = JSONArray()
        val t0 = System.currentTimeMillis()
        for (i in 0 until steps.length()) {
            val s = steps.getJSONObject(i)
            val r = JSONObject().put("paso", i + 1).put("t_ms", System.currentTimeMillis() - t0)
            when {
                s.has("write") -> {
                    val b = parseHex(s.getString("write"))!!
                    try {
                        link.socket.outputStream.apply { write(b); flush() }
                        r.put("tx", hex(b))
                    } catch (e: Exception) {
                        out.put(r.put("error", "canal cortado: ${e.message}"))
                        return Reply(Reply.ERROR, out, "se cortó en el paso ${i + 1}")
                    }
                }
                s.has("wait") -> { Thread.sleep(s.getLong("wait")); r.put("wait", s.getLong("wait")) }
                s.has("read") -> { Thread.sleep(s.getLong("read")); r.put("rx", drain(link)) }
                else -> r.put("error", "paso sin write/wait/read")
            }
            out.put(r)
        }
        return Reply(Reply.OK, out)
    }

    /** Si el canal se cortó, lo reabre una vez con los mismos datos del último open. */
    private fun ensureOpen(bt: BluetoothAdapter, d: BluetoothDevice): Link? {
        val l = synchronized(links) { links[d.address] } ?: return null
        if (l.socket.isConnected) return l
        close(d.address)
        return try {
            val s = connect(bt, d, l.openArgs)
            val n = Link(s, l.openArgs, System.currentTimeMillis())
            synchronized(links) { links[d.address] = n }
            Thread({ readLoop(d.address, n) }, "rfcomm-rx").start()
            EventLog.add("info", "rfcomm: canal con ${d.address} reabierto")
            n
        } catch (_: Exception) {
            null
        }
    }

    // ---------- utilidades ----------

    private fun allowed(): Boolean = Build.VERSION.SDK_INT < 31 ||
        (ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)

    private fun register(r: BroadcastReceiver, f: IntentFilter) {
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(r, f, Context.RECEIVER_EXPORTED)
        else ctx.registerReceiver(r, f)
    }

    fun shutdown() {
        closeAll()
        try { ctx.unregisterReceiver(events) } catch (_: Exception) { }
    }

    @Suppress("DEPRECATION")
    private fun deviceOf(i: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)

    /** Métodos internos de Android: pueden no estar disponibles; si fallan, se informa null. */
    private fun isConnected(d: BluetoothDevice): Any = try {
        BluetoothDevice::class.java.getMethod("isConnected").invoke(d) as Boolean
    } catch (_: Exception) { JSONObject.NULL }

    private fun battery(d: BluetoothDevice): Any = try {
        val v = BluetoothDevice::class.java.getMethod("getBatteryLevel").invoke(d) as Int
        if (v in 0..100) v else JSONObject.NULL
    } catch (_: Exception) { JSONObject.NULL }

    companion object {
        const val SPP = "00001101-0000-1000-8000-00805F9B34FB"

        /** Nombres de los servicios Bluetooth estándar más comunes. */
        private val KNOWN = mapOf(
            "1101" to "Puerto serie (SPP)",
            "1103" to "Acceso telefónico (DUN)",
            "1105" to "Envío de archivos (OPP)",
            "1108" to "Auricular (HSP)",
            "110a" to "Fuente de audio (A2DP)",
            "110b" to "Receptor de audio (A2DP)",
            "110c" to "Control remoto, objetivo (AVRCP)",
            "110d" to "Audio avanzado",
            "110e" to "Control remoto (AVRCP)",
            "110f" to "Control remoto, controlador (AVRCP)",
            "1112" to "Auricular, pasarela (HSP AG)",
            "111e" to "Manos libres (HFP)",
            "111f" to "Manos libres, pasarela (HFP AG)",
            "1124" to "Teclado/ratón (HID)",
            "112f" to "Agenda (PBAP)",
            "1132" to "Mensajes (MAP)",
            "1200" to "Información del aparato (PnP)",
            "1203" to "Audio genérico",
        )

        fun longUuid(s: String): String {
            val t = s.trim().lowercase()
            return if (t.length == 4) "0000$t-0000-1000-8000-00805f9b34fb" else t
        }

        fun uuidList(u: Array<ParcelUuid>?): JSONArray {
            val arr = JSONArray()
            for (p in u.orEmpty().map { it.uuid.toString().lowercase() }.distinct()) {
                val short = if (p.endsWith("-0000-1000-8000-00805f9b34fb") && p.startsWith("0000")) p.substring(4, 8) else null
                arr.put(JSONObject().put("uuid", p).put("que_es", short?.let { KNOWN[it] } ?: "propio del fabricante"))
            }
            return arr
        }

        fun typeText(t: Int) = when (t) {
            BluetoothDevice.DEVICE_TYPE_CLASSIC -> "clásico"
            BluetoothDevice.DEVICE_TYPE_LE -> "LE"
            BluetoothDevice.DEVICE_TYPE_DUAL -> "clásico + LE"
            else -> "desconocido"
        }

        fun bondText(b: Int) = when (b) {
            BluetoothDevice.BOND_BONDED -> "sí"
            BluetoothDevice.BOND_BONDING -> "emparejando"
            else -> "no"
        }

        fun parseHex(s: String): ByteArray? {
            val c = s.replace(" ", "").replace(":", "")
            if (c.isEmpty() || c.length % 2 != 0 || c.length > 2048 || !c.all { it in "0123456789abcdefABCDEF" }) return null
            return ByteArray(c.length / 2) { c.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }

        fun hex(b: ByteArray) = b.joinToString(" ") { "%02X".format(it) }

        fun ascii(b: ByteArray) = String(b.map { if (it in 32..126) it.toInt().toChar() else '.' }.toCharArray())
    }
}
