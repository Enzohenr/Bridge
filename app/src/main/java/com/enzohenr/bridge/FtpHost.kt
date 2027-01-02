package com.enzohenr.bridge

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream

/**
 * Explorador FTP por aparato (0.12.0), con el mismo esquema que la depuración por red:
 * - Interruptor propio por aparato, apagado por defecto; al apagarlo se corta la conexión.
 * - Escuchar: listar y descargar. Interactuar: además subir, crear carpeta, renombrar; borrar con confirmación en pantalla.
 * - La clave se escribe en la app al conectar y no se guarda (en el proyector cambia cada vez que se activa el servicio).
 *   Se guardan el usuario y el puerto. Ni la clave ni el usuario van al Registro ni al buzón.
 */
class FtpHost(private val ctx: Context, private val settings: Settings) {
    class Outcome(val ok: Boolean, val message: String)

    private val sessions = HashMap<String, FtpClient>()
    @Volatile var listener: (() -> Unit)? = null

    private fun address(id: String) = id.removePrefix("net:")
    fun enabled(id: String) = id in settings.ftpOn
    fun connected(id: String) = synchronized(sessions) { sessions[id]?.connected == true }
    fun savedUser(id: String) = settings.ftpUser(id)
    fun savedPort(id: String) = settings.ftpPort(id)

    fun setEnabled(id: String, on: Boolean) {
        settings.ftpOn = if (on) settings.ftpOn + id else settings.ftpOn - id
        EventLog.add("info", "Explorador FTP: interruptor ${if (on) "encendido" else "apagado"} para ${address(id)}")
        if (!on) disconnect(id)
        listener?.invoke()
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

    private fun gate(id: String, level: Level, needSession: Boolean = true): Outcome? {
        val d = App.devices.get(id) ?: return Outcome(false, "Aparato desconocido.")
        if (d.transport != "net") return Outcome(false, "El explorador FTP es solo para aparatos del Wi-Fi.")
        if (!enabled(id)) return Outcome(false, "El interruptor del explorador FTP está apagado.")
        if (d.level == Level.BLOQUEADO) return Outcome(false, "Este aparato está Bloqueado.")
        if (level == Level.INTERACTUAR && d.level != Level.INTERACTUAR) return Outcome(false, "Necesita Interactuar en Permiso.")
        if (needSession && !connected(id)) return Outcome(false, "Sin conexión. Toca Conectar.")
        return null
    }

    /** Llamar fuera del hilo de pantalla. La clave solo vive en esta llamada y en la conexión abierta. */
    fun connect(id: String, port: Int, user: String, pass: String): Outcome {
        gate(id, Level.ESCUCHAR, needSession = false)?.let { return it }
        NetGuard.refuseAddress(address(id))?.let { return Outcome(false, it) }
        val factory = wifiFactory() ?: return Outcome(false, "El celular no está conectado a un Wi-Fi.")
        disconnect(id, log = false)
        settings.setFtpLogin(id, user.trim(), port)
        val c = FtpClient(address(id), port.coerceIn(1, 65535), factory)
        return try {
            c.login(user.trim(), pass)
            synchronized(sessions) { sessions[id] = c }
            EventLog.add("resp", "Explorador FTP: conectado con ${address(id)}:$port")
            note(id, "conectar", "conectado")
            listener?.invoke()
            Outcome(true, "Conectado.")
        } catch (e: Exception) {
            c.close()
            val why = when {
                e is FtpClient.FtpError && e.message?.contains("clave") == true ->
                    "Usuario o clave incorrectos. Si reactivaste el servicio en el aparato, la clave cambió: escribe la nueva."
                e is java.net.ConnectException || e is java.net.SocketTimeoutException ->
                    "No hay servidor FTP en ese puerto. Revisa que el servicio siga activo en el aparato."
                else -> e.message ?: "No se pudo conectar."
            }
            EventLog.add("error", "Explorador FTP: no se pudo conectar con ${address(id)}:$port")
            Outcome(false, why)
        }
    }

    fun disconnect(id: String, log: Boolean = true) {
        val c = synchronized(sessions) { sessions.remove(id) } ?: return
        c.close()
        if (log) EventLog.add("info", "Explorador FTP: se cortó la conexión con ${address(id)}")
        listener?.invoke()
    }

    fun disconnectAll() = synchronized(sessions) { sessions.keys.toList() }.forEach { disconnect(it) }

    private fun <T> use(id: String, level: Level, what: String, work: (FtpClient) -> T): Pair<Outcome, T?> {
        gate(id, level)?.let { return it to null }
        val c = synchronized(sessions) { sessions[id] } ?: return Outcome(false, "Sin conexión.") to null
        return try {
            val r = synchronized(c) { work(c) }
            EventLog.add(if (level == Level.INTERACTUAR) "cmd" else "resp", "Explorador FTP · ${address(id)}: $what")
            note(id, what, "ok")
            Outcome(true, "Listo.") to r
        } catch (e: FtpClient.FtpError) {
            EventLog.add("error", "Explorador FTP · ${address(id)}: $what falló (${e.message})")
            Outcome(false, e.message ?: "No se pudo.") to null
        } catch (e: Exception) {
            EventLog.add("error", "Explorador FTP · ${address(id)}: $what falló, se cortó la conexión")
            disconnect(id, log = false)
            Outcome(false, "Se perdió la conexión. Si reactivaste el servicio, conéctate con la clave nueva.") to null
        }
    }

    private fun note(id: String, what: String, result: String) = runCatching {
        App.catalog.add(id, JSONObject().put("via", "ftp").put("que", what).put("resultado", result))
    }

    // Escuchar
    fun list(id: String, path: String) = use(id, Level.ESCUCHAR, "ver carpeta $path") { it.list(path) }
    fun download(id: String, path: String, out: OutputStream) = use(id, Level.ESCUCHAR, "descargar $path") { it.download(path, out) }

    // Interactuar (borrar solo desde la pantalla, con confirmación)
    fun upload(id: String, path: String, input: InputStream) = use(id, Level.INTERACTUAR, "subir $path") { it.upload(path, input) }
    fun mkdir(id: String, path: String) = use(id, Level.INTERACTUAR, "crear carpeta $path") { it.mkdir(path) }
    fun rename(id: String, from: String, to: String) = use(id, Level.INTERACTUAR, "renombrar $from → $to") { it.rename(from, to) }
    fun delete(id: String, path: String, dir: Boolean) = use(id, Level.INTERACTUAR, "borrar $path") { it.delete(path, dir) }

    fun statusJson(id: String) = JSONObject().put("interruptor", enabled(id)).put("conectado", connected(id)).put("puerto", savedPort(id))
}
