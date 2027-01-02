package com.enzohenr.bridge

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.KeyPair

/**
 * Depuración por red (ADB) por aparato, con las mismas reglas que el resto de Bridge:
 * - Interruptor propio por aparato, apagado por defecto. Al apagarlo se corta la conexión.
 * - Escuchar: solo lee (datos del aparato, apps, carpetas).
 * - Interactuar: además teclas, abrir ajustes, instalar y (desde la pantalla, con confirmación) desactivar o quitar apps.
 * Todo queda en el Registro y en el catálogo del aparato.
 */
class AdbHost(private val ctx: Context, private val settings: Settings) {
    enum class Status { OFF, CONNECTING, WAITING_ACCEPT, CONNECTED, FAILED }

    class Outcome(val ok: Boolean, val message: String, val data: String = "")

    private class Link(val session: AdbSession, var status: Status, var message: String)

    private val links = HashMap<String, Link>()
    @Volatile var listener: (() -> Unit)? = null
    private val keyFile = File(ctx.filesDir, "adb/clave_bridge.pk8")

    private val key: KeyPair by lazy {
        runCatching { if (keyFile.exists()) AdbMsg.loadKey(keyFile.readBytes()) else null }.getOrNull() ?: AdbMsg.newKey().also {
            keyFile.parentFile?.mkdirs()
            keyFile.writeBytes(it.private.encoded)
            EventLog.add("info", "Depuración por red: Bridge creó su clave propia")
        }
    }

    fun enabled(id: String) = id in settings.adbOn
    fun status(id: String): Status = synchronized(links) { links[id]?.status } ?: Status.OFF
    fun message(id: String): String = synchronized(links) { links[id]?.message } ?: ""
    fun banner(id: String): String = synchronized(links) { links[id]?.session?.banner } ?: ""
    fun activeIds(): List<String> = synchronized(links) { links.filterValues { it.status == Status.CONNECTED }.keys.toList() }

    private fun notifyChange() = listener?.invoke()
    private fun address(id: String) = id.removePrefix("net:")

    fun setEnabled(id: String, on: Boolean) {
        settings.adbOn = if (on) settings.adbOn + id else settings.adbOn - id
        EventLog.add("info", "Depuración por red: interruptor ${if (on) "encendido" else "apagado"} para ${address(id)}")
        if (!on) disconnect(id)
        notifyChange()
    }

    @Suppress("DEPRECATION")
    private fun wifiFactory(): javax.net.SocketFactory? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
        return cm.allNetworks.firstOrNull { n ->
            cm.getNetworkCapabilities(n)?.let {
                it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            } == true
        }?.socketFactory
    }

    /** Se conecta (puede tardar hasta un minuto si el aparato muestra el aviso de aceptar). Llamar fuera del hilo de pantalla. */
    fun connect(id: String, port: Int = 5555): Outcome {
        val d = App.devices.get(id) ?: return Outcome(false, "Aparato desconocido.")
        if (d.transport != "net") return Outcome(false, "La depuración por red es solo para aparatos del Wi-Fi.")
        if (!enabled(id)) return Outcome(false, "Enciende el interruptor de depuración por red de este aparato.")
        if (d.level == Level.BLOQUEADO) return Outcome(false, "Este aparato está Bloqueado.")
        NetGuard.refuseAddress(address(id))?.let { return Outcome(false, it) }
        val factory = wifiFactory() ?: return Outcome(false, "El celular no está conectado a un Wi-Fi.")
        disconnect(id, log = false)
        val session = AdbSession(address(id), port.coerceIn(1, 65535), key, "bridge@" + Build.MODEL.replace(' ', '_'), factory)
        val link = Link(session, Status.CONNECTING, "Conectando…")
        synchronized(links) { links[id] = link }
        notifyChange()
        EventLog.add("cmd", "Depuración por red: conectando con ${address(id)}:$port")
        val r = session.connect(onWaiting = {
            link.status = Status.WAITING_ACCEPT; link.message = AdbLink.WAITING_ACCEPT.message
            EventLog.add("info", "Depuración por red: ${address(id)} muestra el aviso para aceptar a Bridge")
            notifyChange()
        })
        link.status = if (r == AdbLink.CONNECTED) Status.CONNECTED else Status.FAILED
        link.message = r.message
        note(id, "conectar", r.message)
        EventLog.add(if (r == AdbLink.CONNECTED) "resp" else "error", "Depuración por red · ${address(id)}: ${r.message}")
        notifyChange()
        return Outcome(r == AdbLink.CONNECTED, r.message)
    }

    fun disconnect(id: String, log: Boolean = true) {
        val l = synchronized(links) { links.remove(id) } ?: return
        l.session.close()
        if (log) EventLog.add("info", "Depuración por red: se cortó la conexión con ${address(id)}")
        notifyChange()
    }

    fun disconnectAll() = synchronized(links) { links.keys.toList() }.forEach { disconnect(it) }

    private fun need(id: String, level: Level): Outcome? {
        val d = App.devices.get(id) ?: return Outcome(false, "Aparato desconocido.")
        if (!enabled(id)) return Outcome(false, "El interruptor de depuración por red está apagado.")
        if (level == Level.INTERACTUAR && d.level != Level.INTERACTUAR) return Outcome(false, "Necesita Interactuar en Permiso.")
        if (d.level == Level.BLOQUEADO) return Outcome(false, "Este aparato está Bloqueado.")
        if (status(id) != Status.CONNECTED) return Outcome(false, "Sin conexión. Toca Conectar.")
        return null
    }

    private fun exec(id: String, level: Level, what: String, service: String, stdin: InputStream? = null, size: Long = 0): Outcome {
        need(id, level)?.let { return it }
        val s = synchronized(links) { links[id]?.session } ?: return Outcome(false, "Sin conexión.")
        return try {
            val out = s.run(service, stdin, size)
            note(id, what, out.take(300))
            EventLog.add(if (level == Level.INTERACTUAR) "cmd" else "resp", "Depuración por red · ${address(id)}: $what")
            Outcome(true, "Listo.", out)
        } catch (e: Exception) {
            EventLog.add("error", "Depuración por red · ${address(id)}: $what falló (${e.message})")
            disconnect(id, log = false)
            Outcome(false, "Se perdió la conexión.")
        }
    }

    private fun note(id: String, what: String, result: String) = runCatching {
        App.catalog.add(id, JSONObject().put("ts", System.currentTimeMillis()).put("via", "adb").put("que", what).put("resultado", result))
    }

    // ---- Escuchar: solo leer ----
    fun info(id: String) = exec(id, Level.ESCUCHAR, "datos del aparato", AdbCommands.INFO)

    fun apps(id: String): Pair<Outcome, List<AdbCommands.App>> {
        val all = exec(id, Level.ESCUCHAR, "lista de apps", AdbCommands.APPS_ALL)
        if (!all.ok) return all to emptyList()
        val inst = exec(id, Level.ESCUCHAR, "apps instaladas", AdbCommands.APPS_INSTALLED)
        val sys = exec(id, Level.ESCUCHAR, "apps del sistema", AdbCommands.APPS_SYSTEM)
        val dis = exec(id, Level.ESCUCHAR, "apps desactivadas", AdbCommands.APPS_DISABLED)
        return all to AdbCommands.apps(all.data, inst.data, sys.data, dis.data)
    }

    fun list(id: String, path: String): Outcome =
        if (!AdbCommands.validPath(path)) Outcome(false, "Esa carpeta no es válida.")
        else exec(id, Level.ESCUCHAR, "ver carpeta $path", AdbCommands.list(path))

    // ---- Interactuar ----
    fun key(id: String, k: AdbCommands.Key, origin: String = "app") = exec(id, Level.INTERACTUAR, "tecla ${k.label} · origen: $origin", AdbCommands.key(k))
    fun openSettings(id: String) = exec(id, Level.INTERACTUAR, "abrir Ajustes de Android", AdbCommands.OPEN_SETTINGS)
    fun openDeveloper(id: String) = exec(id, Level.INTERACTUAR, "abrir Opciones de desarrollador", AdbCommands.OPEN_DEVELOPER)
    fun install(id: String, name: String, size: Long, input: InputStream) =
        exec(id, Level.INTERACTUAR, "instalar $name", AdbCommands.install(size), input, size)

    /** Solo desde la pantalla, después de la confirmación. */
    fun disable(id: String, pkg: String) = exec(id, Level.INTERACTUAR, "desactivar $pkg", AdbCommands.disable(pkg))
    fun enable(id: String, pkg: String) = exec(id, Level.INTERACTUAR, "activar $pkg", AdbCommands.enable(pkg))
    fun uninstall(id: String, pkg: String) = exec(id, Level.INTERACTUAR, "quitar $pkg (solo para el usuario)", AdbCommands.uninstall(pkg))
    fun restore(id: String, pkg: String) = exec(id, Level.INTERACTUAR, "devolver $pkg", AdbCommands.restore(pkg))

    /** Apaga la depuración en el aparato. Después hay que volver a activarla a mano en el aparato. */
    fun closeOnDevice(id: String): Outcome {
        need(id, Level.INTERACTUAR)?.let { return it }
        val s = synchronized(links) { links[id]?.session } ?: return Outcome(false, "Sin conexión.")
        runCatching { s.run(AdbCommands.CLOSE_DEBUGGING) }
        note(id, "cerrar la depuración en el aparato", "enviado")
        EventLog.add("cmd", "Depuración por red · ${address(id)}: se pidió cerrar la depuración en el aparato")
        disconnect(id)
        return Outcome(true, "Pedido enviado. Para volver a usarla hay que activarla a mano en el aparato.")
    }

    fun statusJson(id: String) = JSONObject().put("interruptor", enabled(id)).put("estado", status(id).name.lowercase())
        .put("mensaje", message(id)).put("banner", banner(id))
}
