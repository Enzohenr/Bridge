package com.enzohenr.bridge

import android.content.Context
import com.enzohenr.bridge.explore.Explorer
import com.enzohenr.bridge.explore.Knowledge
import org.json.JSONObject
import java.io.File

/**
 * Lo que comparten la pantalla y el servicio: aparatos, catálogos, conocimiento,
 * los transportes (a través del despachador) y la exploración en curso.
 * Así una exploración local y los comandos de Claude pasan por las mismas reglas.
 */
object App {
    lateinit var devices: Devices
        private set
    lateinit var catalog: Catalog
        private set
    lateinit var knowledge: Knowledge
        private set
    lateinit var dispatcher: Dispatcher
        private set
    internal lateinit var tvRemote: TvRemote
        private set
    internal lateinit var tvIdentification: TvIdentification
        private set
    /** Carpeta para la TV: archivos que Bridge puede entregarle a un aparato de la casa. */
    lateinit var fileShare: FileShare

    /** Escucha de búsquedas SSDP en el Wi-Fi (solo escucha). */
    lateinit var netListen: NetListen

    /** Aparatos para Alexa (enchufes imitados). */
    internal lateinit var alexa: AlexaHost
        private set
    /** El celular como teclado y mouse Bluetooth (0.10.0). */
    lateinit var hidRemote: HidRemote
    /** Depuración por red de aparatos Android (0.11.0). */
    lateinit var adb: AdbHost
    /** Explorador FTP de aparatos (0.12.0). */
    lateinit var ftp: FtpHost
    /** Último «Revisar APK» que el usuario dejó para el buzón (solo texto). */
    @Volatile var apkReport: String? = null
    private lateinit var sharpIdentityLan: SharpTvLan
    private lateinit var sharpTvLan: SharpTvLan
    lateinit var reports: File
        private set
    /** Contexto de la aplicación (no de una pantalla). */
    lateinit var context: Context
        private set

    /** Estado del puente para "ping" (lo pone el servicio mientras está encendido). */
    @Volatile var statusProvider: (() -> JSONObject)? = null

    /** Exploración en curso (para poder detenerla con Cortar todo). */
    @Volatile var explorer: Explorer? = null

    @Synchronized
    fun init(ctx: Context) {
        if (::devices.isInitialized) return
        val app = ctx.applicationContext
        context = app
        installCrashCatcher(File(app.filesDir, "ultimo_error.txt"))
        val dir = app.filesDir
        EventLog.init(app)
        devices = Devices(File(dir, "aparatos.json"))
        catalog = Catalog(File(dir, "catalogo"))
        knowledge = Knowledge(File(dir, "conocimiento.json"))
        reports = File(dir, "informes")
        // El aparato de prueba ya no se usa en la app (solo en las pruebas internas)
        devices.get("loop:prueba")?.let { devices.forget(it.id) }

        fileShare = FileShare(File(dir, "compartir"), log = { EventLog.add("info", it) })
        netListen = NetListen(log = { EventLog.add("info", it) })
        val d = Dispatcher(devices, catalog)
        d.register(SysTransport({ statusProvider?.invoke() ?: JSONObject().put("puente", "apagado") }, d, devices, catalog))
        d.register(RfcommTransport(app) { id, e -> d.observe(id, e) })
        d.register(NetTransport(app))
        dispatcher = d
        sharpTvLan = SharpTvLan(app)
        sharpIdentityLan = SharpTvLan(app)
        tvIdentification = TvIdentification(devices::get, listOf(SharpLe661Identity(sharpIdentityLan::query)))
        tvRemote = TvRemote(devices::get, listOf(TvBinding(SharpLe661u, exchange = sharpTvLan::exchange, send = sharpTvLan::send)))
        alexa = AlexaHost(app, Settings(app))
        hidRemote = HidRemote(app, Settings(app))
        adb = AdbHost(app, Settings(app))
        ftp = FtpHost(app, Settings(app))
    }

    /** Detiene cualquier exploración y cierra todas las conexiones. */
    fun cutAll(): Int {
        explorer?.stop()
        alexa.stop()
        hidRemote.stop()
        adb.disconnectAll()
        ftp.disconnectAll()
        val changed = devices.downgradeAll()
        sharpTvLan.cancel()
        sharpIdentityLan.cancel()
        dispatcher.closeAll()
        return changed
    }

    /** Si la app se cae, guarda el motivo (se lee con "sys crash" o en el Registro al volver a abrir). */
    private fun installCrashCatcher(f: File) {
        crashFile = f
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = java.io.StringWriter()
                e.printStackTrace(java.io.PrintWriter(sw))
                f.writeText("${java.util.Date()} · hilo ${t.name}\n$sw".take(20_000))
            } catch (_: Throwable) { }
            prev?.uncaughtException(t, e)
        }
    }

    lateinit var crashFile: File
        private set

    fun lastCrash(): String? = if (::crashFile.isInitialized && crashFile.exists()) crashFile.readText() else null

    fun saveReport(deviceId: String, markdown: String): File {
        reports.mkdirs()
        val f = File(reports, deviceId.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".md")
        f.writeText(markdown)
        return f
    }

    fun lastReport(deviceId: String): String? =
        File(reports, deviceId.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".md").takeIf { it.exists() }?.readText()
}
