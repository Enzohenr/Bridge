package com.enzohenr.bridge

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.util.concurrent.Executors

/**
 * El celular como teclado y mouse Bluetooth. Solo queda registrado mientras se usa (pantalla del control abierta,
 * o más adelante los enchufes de Alexa si se activan): al cerrar, Bridge deja de ofrecerse como teclado.
 * Se conecta solo con el aparato que el usuario emparejó y eligió; el último queda guardado.
 */
@SuppressLint("MissingPermission")
class HidRemote(private val ctx: Context, private val settings: Settings) {
    enum class State(val message: String) {
        OFF("Apagado."),
        NO_BLUETOOTH("El Bluetooth del celular está apagado."),
        NO_PERMISSION("Falta el permiso de «Dispositivos cercanos»."),
        UNSUPPORTED("Este celular no deja usarlo como teclado Bluetooth."),
        STARTING("Preparando el teclado…"),
        READY("Listo. Falta conectarlo con el proyector."),
        CONNECTING("Conectando…"),
        CONNECTED("Conectado."),
    }

    @Volatile var state = State.OFF; private set
    @Volatile var host: BluetoothDevice? = null; private set
    @Volatile var listener: (() -> Unit)? = null
    private var hid: BluetoothHidDevice? = null
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "bt-teclado").apply { isDaemon = true } }
    private var mouseLogged = false

    private val adapter: BluetoothAdapter? get() = ctx.getSystemService(BluetoothManager::class.java)?.adapter

    val hostName: String get() = host?.let { nameOf(it) } ?: ""

    private fun allowed() = Build.VERSION.SDK_INT < 31 ||
        ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun set(s: State) { state = s; listener?.invoke() }

    fun nameOf(d: BluetoothDevice): String = runCatching { d.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: d.address

    /** Aparatos ya emparejados con el celular, para elegir a cuál conectarse. */
    fun bonded(): List<BluetoothDevice> = if (!allowed()) emptyList() else
        runCatching { adapter?.bondedDevices?.toList() }.getOrNull().orEmpty().sortedBy { nameOf(it).lowercase() }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (!registered) {
                if (hid != null) { host = null; set(State.STARTING) }
                return
            }
            EventLog.add("info", "Teclado Bluetooth: Bridge se ofrece como teclado y mouse")
            set(State.READY)
            val saved = settings.hidHost.takeIf { it.isNotBlank() }
            val target = pluggedDevice ?: saved?.let { a -> bonded().firstOrNull { it.address == a } }
            if (target != null) connect(target)
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    host = device
                    settings.hidHost = device.address
                    EventLog.add("info", "Teclado Bluetooth: conectado con «${nameOf(device)}»")
                    set(State.CONNECTED)
                }
                BluetoothProfile.STATE_CONNECTING -> set(State.CONNECTING)
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (host?.address == device.address) {
                        EventLog.add("info", "Teclado Bluetooth: se desconectó «${nameOf(device)}»")
                        host = null
                    }
                    if (hid != null) set(State.READY)
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            val size = when (id.toInt()) { HidReports.KEYBOARD_ID -> 8; HidReports.CONSUMER_ID -> 2; else -> 4 }
            hid?.replyReport(device, type, id, ByteArray(size))
        }
    }

    /** Se ofrece como teclado y mouse. Seguro llamarlo varias veces. */
    fun start() {
        if (hid != null || state == State.STARTING) return
        val a = adapter
        when {
            !allowed() -> return set(State.NO_PERMISSION)
            a == null || !a.isEnabled -> return set(State.NO_BLUETOOTH)
        }
        set(State.STARTING)
        val ok = a!!.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                val h = proxy as BluetoothHidDevice
                hid = h
                val sdp = BluetoothHidDeviceAppSdpSettings("Bridge", "Teclado y mouse de Bridge", "Bridge",
                    BluetoothHidDevice.SUBCLASS1_COMBO, HidReports.DESCRIPTOR)
                val registered = runCatching { h.registerApp(sdp, null, null, worker, callback) }.getOrDefault(false)
                if (!registered) {
                    EventLog.add("error", "Teclado Bluetooth: el celular no aceptó registrar el teclado")
                    closeProxy()
                    set(State.UNSUPPORTED)
                }
            }
            override fun onServiceDisconnected(profile: Int) {
                hid = null; host = null
                if (state != State.OFF) set(State.OFF)
            }
        }, BluetoothProfile.HID_DEVICE)
        if (!ok) {
            EventLog.add("error", "Teclado Bluetooth: este celular no ofrece el perfil de teclado")
            set(State.UNSUPPORTED)
        }
    }

    fun connect(device: BluetoothDevice) {
        val h = hid ?: return
        set(State.CONNECTING)
        EventLog.add("info", "Teclado Bluetooth: conectando con «${nameOf(device)}»")
        worker.execute {
            if (!runCatching { h.connect(device) }.getOrDefault(false)) {
                EventLog.add("error", "Teclado Bluetooth: no se pudo pedir la conexión con «${nameOf(device)}»")
                set(State.READY)
            }
        }
    }

    /** Deja de ofrecerse como teclado y suelta la conexión. */
    fun stop() {
        val h = hid ?: run { if (state != State.OFF) set(State.OFF); return }
        runCatching { host?.let { h.disconnect(it) } }
        runCatching { h.unregisterApp() }
        closeProxy()
        host = null
        mouseLogged = false
        EventLog.add("info", "Teclado Bluetooth: apagado")
        set(State.OFF)
    }

    private fun closeProxy() {
        val h = hid ?: return
        hid = null
        runCatching { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, h) }
    }

    /**
     * Aprieta y suelta una tecla. Pensado también para los enchufes de Alexa (todavía no conectados a esto).
     * Devuelve false si no hay nada conectado.
     */
    fun press(key: HidKey, origin: String = "app"): Boolean {
        val h = hid ?: return false
        val d = host ?: return false
        worker.execute {
            val ok = runCatching {
                h.sendReport(d, key.reportId, HidReports.key(key, true)).also {
                    Thread.sleep(40)
                    h.sendReport(d, key.reportId, HidReports.key(key, false))
                }
            }.getOrDefault(false)
            EventLog.add(if (ok) "cmd" else "error", "Teclado Bluetooth → «${nameOf(d)}»: ${key.label}" +
                (if (ok) "" else " (no se pudo mandar)") + " · origen: $origin")
        }
        return true
    }

    /** Mueve el puntero (y la rueda). Sin registro por cada movimiento: solo la primera vez. */
    fun move(dx: Int, dy: Int, wheel: Int = 0) {
        val h = hid ?: return
        val d = host ?: return
        worker.execute {
            if (!mouseLogged) { mouseLogged = true; EventLog.add("cmd", "Teclado Bluetooth → «${nameOf(d)}»: mouse en uso") }
            for ((x, y) in HidReports.split(dx, dy)) runCatching { h.sendReport(d, HidReports.MOUSE_ID, HidReports.mouse(x, y)) }
            if (wheel != 0) runCatching { h.sendReport(d, HidReports.MOUSE_ID, HidReports.mouse(0, 0, wheel)) }
        }
    }

    fun click(right: Boolean = false) {
        val h = hid ?: return
        val d = host ?: return
        worker.execute {
            runCatching {
                h.sendReport(d, HidReports.MOUSE_ID, HidReports.mouse(0, 0, left = !right, right = right))
                Thread.sleep(30)
                h.sendReport(d, HidReports.MOUSE_ID, HidReports.mouse(0, 0))
            }
            EventLog.add("cmd", "Teclado Bluetooth → «${nameOf(d)}»: clic" + if (right) " derecho" else "")
        }
    }
}
