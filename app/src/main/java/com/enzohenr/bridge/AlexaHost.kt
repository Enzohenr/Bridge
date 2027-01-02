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

    private fun act(d: AlexaDevice, on: Boolean, from: String): Boolean {
        if (d.kind == AlexaKind.MUSICA) return music(d, on, from)
        if (d.kind == AlexaKind.SIGUIENTE) return if (on) songJump(d, from, NEXT_KEYS) else true
        if (d.kind == AlexaKind.ANTERIOR) return if (on) songJump(d, from, PREVIOUS_KEYS) else true
        if (d.kind == AlexaKind.REINICIAR) return if (on) songJump(d, from, RESTART_KEYS) else true
        if (d.kind == AlexaKind.PAUSA) return pause(d, on, from)
        val keys: List<TvKey> = when (d.kind) {
            AlexaKind.TELE -> listOf(if (on) TvKey.POWER_ON else TvKey.STANDBY)
            AlexaKind.SILENCIO -> listOf(if (on) TvKey.MUTE_ON else TvKey.MUTE_OFF)
            AlexaKind.VOL_UP -> if (on) List(d.steps.coerceIn(1, AlexaDevice.MAX_STEPS)) { TvKey.VOL_UP } else emptyList()
            AlexaKind.VOL_DOWN -> if (on) List(d.steps.coerceIn(1, AlexaDevice.MAX_STEPS)) { TvKey.VOL_DOWN } else emptyList()
            AlexaKind.ROKU, AlexaKind.PLAY -> if (on) listOfNotNull(hdmiKey(d.hdmi)) else emptyList()
            AlexaKind.MUSICA, AlexaKind.SIGUIENTE, AlexaKind.PAUSA, AlexaKind.ANTERIOR, AlexaKind.REINICIAR -> emptyList()
        }
        if (keys.isEmpty()) return true
        val tv = targetTv()
        if (tv == null) {
            EventLog.add("bloqueo", "Alexa pidió «${d.name}», pero no hay una tele compatible en Interactuar")
            return false
        }
        if (d.usesSteps) return synchronized(actLock) { volume(d, from, tv, keys) }
        return synchronized(actLock) { pressAll(d, on, from, tv, keys) }
    }

    /**
     * Volumen exacto: lee el actual y fija actual ± pasos de una sola vez (VOLM). Si la tele no contesta
     * la consulta, cae a teclas con pausa, que siguen solas para que Alexa reciba el OK al tiro.
     */
    private fun volume(d: AlexaDevice, from: String, tv: Device, keys: List<TvKey>): Boolean {
        val delta = if (d.kind == AlexaKind.VOL_UP) keys.size else -keys.size
        val r = App.tvRemote.adjustVolume(tv.id, delta)
        App.catalog.add(tv.id, JSONObject()
            .put("tipo", "interactuar").put("op", "alexa").put("origen", "Alexa")
            .put("args", JSONObject().put("aparato", d.name).put("orden", "encender").put("volumen_de", r.from ?: JSONObject.NULL)
                .put("volumen_a", r.to ?: JSONObject.NULL).put("pasos", delta).put("desde", from))
            .put("code", r.outcome.name).put("msg", r.outcome.message))
        if (r.outcome == TvOutcome.OK) {
            EventLog.add("info", "Alexa: «${d.name}» · volumen ${r.from} → ${r.to}")
            return true
        }
        if (r.from == null && r.outcome == TvOutcome.NO_ACK) {
            EventLog.add("info", "Alexa: «${d.name}» · la tele no dijo su volumen; uso ${keys.size} teclas con pausa")
            Thread({ synchronized(actLock) { pressAll(d, true, from, tv, keys) } }, "alexa-pasos").apply { isDaemon = true; start() }
            return true
        }
        EventLog.add("error", "Alexa: «${d.name}» · ${r.outcome.message}")
        return false
    }

    private fun pressAll(d: AlexaDevice, on: Boolean, from: String, tv: Device, keys: List<TvKey>): Boolean {
        var ok = true
        for ((i, k) in keys.withIndex()) {
            // La tele junta las teclas de volumen que llegan muy seguidas y las cuenta como una (visto el 28 dic
            // con 3 toques a ~300 ms: subió 1). Con una pausa más larga cuenta cada toque.
            if (i > 0) Thread.sleep(KEY_GAP_MS)
            val r = App.tvRemote.press(tv.id, k)
            App.catalog.add(tv.id, JSONObject()
                .put("tipo", "interactuar").put("op", "alexa").put("origen", "Alexa")
                .put("args", JSONObject().put("aparato", d.name).put("orden", if (on) "encender" else "apagar").put("tecla", k.name).put("desde", from))
                .put("code", r.name).put("msg", r.message))
            if (r != TvOutcome.OK) { ok = false; break }
        }
        if (keys.size > 1) EventLog.add("info", "Alexa: «${d.name}» · ${keys.size} pasos " + if (ok) "enviados" else "cortados por un error")
        return ok
    }

    // ---------- Música: YouTube en el Roku ----------

    /** El Roku de la casa: fabricante Roku, por Wi-Fi y en Interactuar. */
    fun targetRoku(): Device? = App.devices.all()
        .filter { it.transport == "net" && it.vendor.equals("Roku", true) }
        .firstOrNull { it.level == Level.INTERACTUAR }

    /**
     * Encender: lleva el Roku a su inicio y, en segundo plano, espera 3 s, abre el video elegido en YouTube
     * (desde cero YouTube lo reproduce sin pedir perfil; con la app ya abierta ignora la orden), enciende la tele
     * y la pasa a la entrada del Roku. Apagar: vuelve al inicio del Roku (o nada, según Ajustes).
     */
    private fun music(d: AlexaDevice, on: Boolean, from: String): Boolean {
        if (!on && !d.offHome) return true
        val roku = targetRoku()
        if (roku == null) {
            EventLog.add("bloqueo", "Alexa pidió «${d.name}», pero no hay un Roku en Interactuar")
            return false
        }
        val ok = rokuStep(d, on, from, roku, HOME_PATH)
        if (ok && on) {
            val video = AlexaDevice.videoId(d.video) ?: AlexaDevice.DEFAULT_VIDEO
            val hdmi = devices().firstOrNull { it.kind == AlexaKind.ROKU }?.hdmi ?: 1
            Thread({
                Thread.sleep(3000)
                rokuStep(d, true, from, roku, launchPath(video))
                tvToRoku(d, from, hdmi)
            }, "alexa-musica").apply { isDaemon = true; start() }
        }
        return ok
    }

    /** Estado del reproductor del Roku: "play", "pause", "close"… o null si no contesta. */
    private fun rokuPlayer(address: String): String? =
        rokuGet(address, PLAYER_PATH)?.let { Regex("state=\"(\\w+)\"").find(it)?.groupValues?.get(1) }

    private fun rokuOrError(d: AlexaDevice): Device? = targetRoku() ?: run {
        EventLog.add("bloqueo", "Alexa pidió «${d.name}», pero no hay un Roku en Interactuar")
        null
    }

    /**
     * Salta de canción en YouTube con la barra de controles (probado con Enzo el 28 dic 2026):
     * Siguiente = OK (muestra la barra, con Pausa marcado), Derecha, OK.
     * Reiniciar = OK, Izquierda, OK (vuelve al inicio de la canción).
     * Anterior = lo mismo y otro OK enseguida (pasa a la anterior).
     * Si la barra ya estaba a la vista, el primer OK pausa, pero la flecha igual llega al botón; al final, si
     * quedó en pausa, se manda Play para que siga sonando.
     */
    private fun songJump(d: AlexaDevice, from: String, keys: List<Pair<String, Long>>): Boolean {
        val roku = rokuOrError(d) ?: return false
        val state = rokuPlayer(roku.address)
        if (state == null) {
            EventLog.add("error", "Alexa: «${d.name}» · el Roku no contesta")
            return false
        }
        if (state != "play" && state != "pause") {
            EventLog.add("info", "Alexa: «${d.name}» · no hay música sonando en el Roku ($state)")
            return true
        }
        Thread({
            synchronized(actLock) {
                for ((k, wait) in keys) {
                    Thread.sleep(wait)
                    if (!rokuStep(d, true, from, roku, "/keypress/$k")) return@synchronized
                }
                Thread.sleep(1500)
                if (rokuPlayer(roku.address) == "pause") rokuStep(d, true, from, roku, "/keypress/Play")
            }
        }, "alexa-salto").apply { isDaemon = true; start() }
        return true
    }

    /** Pausa (encender) o seguir (apagar), mirando antes el estado para no alternar al revés. */
    private fun pause(d: AlexaDevice, on: Boolean, from: String): Boolean = synchronized(actLock) {
        val roku = rokuOrError(d) ?: return false
        val state = rokuPlayer(roku.address) ?: run {
            EventLog.add("error", "Alexa: «${d.name}» · el Roku no contesta")
            return false
        }
        val needsPress = (on && state == "play") || (!on && state == "pause")
        if (!needsPress) {
            EventLog.add("info", "Alexa: «${d.name}» · ya estaba ${if (state == "pause") "en pausa" else state}")
            return true
        }
        rokuStep(d, on, from, roku, "/keypress/Play")
    }

    private fun rokuStep(d: AlexaDevice, on: Boolean, from: String, roku: Device, path: String): Boolean {
        val code = rokuPost(roku.address, path)
        val ok = code in 200..299
        App.catalog.add(roku.id, JSONObject()
            .put("tipo", "interactuar").put("op", "alexa").put("origen", "Alexa")
            .put("args", JSONObject().put("aparato", d.name).put("orden", if (on) "encender" else "apagar")
                .put("roku", path).put("desde", from))
            .put("code", if (ok) "OK" else "ERROR").put("msg", "HTTP $code"))
        EventLog.add(if (ok) "info" else "error", "Alexa: «${d.name}» · Roku $path · " + if (ok) "OK" else "falló (HTTP $code)")
        return ok
    }

    /** Enciende la tele (si ya estaba encendida no pasa nada) y la cambia a la entrada del Roku, con reintentos. */
    private fun tvToRoku(d: AlexaDevice, from: String, hdmi: Int) = synchronized(actLock) {
        val tv = targetTv() ?: run {
            EventLog.add("bloqueo", "Alexa: «${d.name}» abrió YouTube, pero no hay una tele en Interactuar para cambiar la entrada")
            return@synchronized
        }
        val input = hdmiKey(hdmi) ?: return@synchronized
        pressAll(d, true, from, tv, listOf(TvKey.POWER_ON))
        repeat(4) { i ->
            if (i > 0) Thread.sleep(2000)
            if (App.tvRemote.press(tv.id, input) == TvOutcome.OK) {
                EventLog.add("info", "Alexa: «${d.name}» · tele en HDMI $hdmi")
                return@synchronized
            }
        }
        EventLog.add("error", "Alexa: «${d.name}» · la tele no cambió a HDMI $hdmi")
    }

    /** POST fijo al control por red del Roku (puerto 8060). Solo abrir un video en YouTube o ir al inicio. */
    @Suppress("DEPRECATION")
    private fun rokuPost(address: String, path: String): Int {
        if (path !in KEY_PATHS && !LAUNCH_PATH.matches(path)) return -1
        if (NetGuard.refuseAddress(address) != null) return -1
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return -1
        val net = cm.allNetworks.firstOrNull { n ->
            cm.getNetworkCapabilities(n)?.let {
                it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            } == true
        } ?: return -1
        return try {
            val c = net.openConnection(java.net.URL("http://$address:8060$path")) as java.net.HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 2000
            c.readTimeout = 3000
            c.doOutput = true
            c.setFixedLengthStreamingMode(0)
            c.outputStream.close()
            val code = c.responseCode
            c.disconnect()
            code
        } catch (_: Exception) {
            -1
        }
    }

    /** GET de solo lectura al Roku: únicamente el estado del reproductor. */
    @Suppress("DEPRECATION")
    private fun rokuGet(address: String, path: String): String? {
        if (path != PLAYER_PATH || NetGuard.refuseAddress(address) != null) return null
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
        val net = cm.allNetworks.firstOrNull { n ->
            cm.getNetworkCapabilities(n)?.let {
                it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            } == true
        } ?: return null
        return try {
            val c = net.openConnection(java.net.URL("http://$address:8060$path")) as java.net.HttpURLConnection
            c.connectTimeout = 2000
            c.readTimeout = 3000
            val body = if (c.responseCode in 200..299) c.inputStream.use { it.readBytes().take(8192).toByteArray().toString(Charsets.UTF_8) } else null
            c.disconnect()
            body
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val KEY_GAP_MS = 700L
        const val HOME_PATH = "/keypress/Home"
        const val PLAYER_PATH = "/query/media-player"
        private val KEY_PATHS = setOf(HOME_PATH, "/keypress/Select", "/keypress/Right", "/keypress/Left", "/keypress/Play")
        /** Tecla y espera antes de mandarla (ms). */
        val NEXT_KEYS = listOf("Select" to 0L, "Right" to 1000L, "Select" to 1000L)
        val RESTART_KEYS = listOf("Select" to 0L, "Left" to 1000L, "Select" to 1000L)
        val PREVIOUS_KEYS = listOf("Select" to 0L, "Left" to 1000L, "Select" to 1000L, "Select" to 800L)
        private val LAUNCH_PATH = Regex("^/launch/${AlexaDevice.ROKU_APP_ID}\\?contentId=[A-Za-z0-9_-]{11}&mediaType=video$")
        fun launchPath(video: String) = "/launch/${AlexaDevice.ROKU_APP_ID}?contentId=$video&mediaType=video"
    }

    private fun hdmiKey(n: Int) = when (n) { 1 -> TvKey.HDMI1; 2 -> TvKey.HDMI2; 3 -> TvKey.HDMI3; 4 -> TvKey.HDMI4; else -> null }
}
