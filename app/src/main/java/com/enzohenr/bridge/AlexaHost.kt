package com.enzohenr.bridge

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.ServerSocket

/**
 * La parte Android de los aparatos para Alexa: abre los sockets en el Wi-Fi, guarda la configuración
 * y convierte cada orden en teclas fijas para la tele que está en Interactuar.
 * Solo corre con el puente encendido y el interruptor de Ajustes activado.
 */
internal class AlexaHost(private val ctx: Context, private val settings: Settings) {
    val bridge = AlexaBridge(devices = { devices() }, act = ::act, log = { EventLog.add("info", it) })
    private var lock: WifiManager.MulticastLock? = null
    private val actLock = Any()

    fun devices(): List<AlexaDevice> = AlexaDevice.parse(settings.alexaConfig)

    fun save(list: List<AlexaDevice>) {
        settings.alexaConfig = AlexaDevice.toJson(list)
    }

    val running: Boolean get() = bridge.running

    /** Enciende los aparatos. Devuelve el motivo si no se pudo, o null. */
    @Suppress("DEPRECATION")
    fun start(): String? = synchronized(this) {
        if (bridge.running) return null
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return "sin conexión"
        val net = cm.allNetworks.firstOrNull { n ->
            cm.getNetworkCapabilities(n)?.let {
                it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            } == true
        } ?: return "el celular no está en un Wi-Fi"
        val link = cm.getLinkProperties(net)
        val ip = link?.linkAddresses?.firstOrNull { it.address is Inet4Address }?.address
            ?: return "el celular no tiene IPv4 en el Wi-Fi"
        val iface = link.interfaceName?.let { NetworkInterface.getByName(it) }
        val l = ctx.applicationContext.getSystemService(WifiManager::class.java)?.createMulticastLock("bridge-alexa")?.apply {
            setReferenceCounted(false)
            try { acquire() } catch (_: Exception) { }
        }
        val ssdp = try {
            MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(AlexaBridge.SSDP_PORT))
                joinGroup(InetSocketAddress(InetAddress.getByName(AlexaBridge.SSDP_GROUP), AlexaBridge.SSDP_PORT), iface)
            }
        } catch (e: Exception) {
            runCatching { l?.release() }
            return "no pude escuchar el puerto ${AlexaBridge.SSDP_PORT}: ${e.javaClass.simpleName}"
        }
        val servers = LinkedHashMap<Int, ServerSocket>()
        for (d in devices().filter { it.enabled }) {
            try {
                servers[d.kind.port] = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(ip, d.kind.port), 16) }
            } catch (e: Exception) {
                EventLog.add("error", "Alexa: no pude abrir el puerto ${d.kind.port} para «${d.name}»: ${e.javaClass.simpleName}")
            }
        }
        if (servers.isEmpty()) {
            runCatching { ssdp.close() }
            runCatching { l?.release() }
            return "no hay aparatos activos o no pude abrir sus puertos"
        }
        lock = l
        bridge.start(ssdp, servers, ip.hostAddress.orEmpty())
        null
    }

    fun stop() = synchronized(this) {
        bridge.stop()
        runCatching { lock?.release() }
        lock = null
    }

    /** Vuelve a abrir con la configuración nueva, si estaba activo. */
    fun restartIfRunning(): String? {
        if (!bridge.running) return null
        stop()
        return start()
    }

    /** La tele a la que van las órdenes: compatible y en Interactuar. */
    fun targetTv(): Device? = App.devices.all()
        .filter { it.transport == "net" && App.tvRemote.profile(it) != null }
        .firstOrNull { it.level == Level.INTERACTUAR }

    private fun act(d: AlexaDevice, on: Boolean, from: String): Boolean = synchronized(actLock) {
        val keys: List<TvKey> = when (d.kind) {
            AlexaKind.TELE -> listOf(if (on) TvKey.POWER_ON else TvKey.STANDBY)
            AlexaKind.SILENCIO -> listOf(if (on) TvKey.MUTE_ON else TvKey.MUTE_OFF)
            AlexaKind.VOL_UP -> if (on) List(3) { TvKey.VOL_UP } else emptyList()
            AlexaKind.VOL_DOWN -> if (on) List(3) { TvKey.VOL_DOWN } else emptyList()
            AlexaKind.ROKU, AlexaKind.PLAY -> if (on) listOfNotNull(hdmiKey(d.hdmi)) else emptyList()
        }
        if (keys.isEmpty()) return true
        val tv = targetTv()
        if (tv == null) {
            EventLog.add("bloqueo", "Alexa pidió «${d.name}», pero no hay una tele compatible en Interactuar")
            return false
        }
        var ok = true
        for ((i, k) in keys.withIndex()) {
            if (i > 0) Thread.sleep(250)
            val r = App.tvRemote.press(tv.id, k)
            App.catalog.add(tv.id, JSONObject()
                .put("tipo", "interactuar").put("op", "alexa").put("origen", "Alexa")
                .put("args", JSONObject().put("aparato", d.name).put("orden", if (on) "encender" else "apagar").put("tecla", k.name).put("desde", from))
                .put("code", r.name).put("msg", r.message))
            if (r != TvOutcome.OK) { ok = false; break }
        }
        ok
    }

    private fun hdmiKey(n: Int) = when (n) { 1 -> TvKey.HDMI1; 2 -> TvKey.HDMI2; 3 -> TvKey.HDMI3; 4 -> TvKey.HDMI4; else -> null }
}
