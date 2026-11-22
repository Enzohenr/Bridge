package com.enzohenr.bridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import org.json.JSONObject

/**
 * El "motor": sigue funcionando con la pantalla apagada y muestra una notificación fija
 * con el estado y el botón "Cortar todo".
 */
class BridgeService : Service() {
    private var mailbox: Mailbox? = null
    private var gh: GitHub? = null
    private lateinit var dispatcher: Dispatcher
    private var rfcomm: RfcommTransport? = null
    private lateinit var settings: Settings

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        App.init(this)
        settings = Settings(this)
        dispatcher = Dispatcher(App.devices, App.catalog)
        dispatcher.register(SysTransport({ status() }, dispatcher, App.devices, App.catalog))
        dispatcher.register(LoopTransport())
        rfcomm = RfcommTransport(this) { id, e -> dispatcher.observe(id, e) }.also { dispatcher.register(it) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CUT) {
            settings.on = false
            val n = App.devices.downgradeAll()
            EventLog.add("info", "CORTAR TODO desde la notificación ($n aparato(s) bajaron a Escuchar)")
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIF_ID, notification("Iniciando…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: Exception) {
            EventLog.add("error", "Android no dejó iniciar el servicio: ${e.message?.take(100)}")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!settings.on) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (mailbox == null) {
            val token = settings.token
            if (token.isBlank()) {
                EventLog.add("error", "Falta el token de GitHub (Ajustes)")
                settings.on = false
                stopSelf()
                return START_NOT_STICKY
            }
            val g = GitHub(token, settings.repo)
            gh = g
            mailbox = Mailbox(g, settings, version(), { dispatcher.execute(it) }, { setState(it) }).also { it.start() }
        }
        running = true
        return START_STICKY
    }

    override fun onDestroy() {
        mailbox?.stop()
        mailbox = null
        dispatcher.closeAll()
        rfcomm?.shutdown()
        running = false
        state = "Apagado"
        EventLog.add("info", "Puente apagado")
        super.onDestroy()
    }

    /** Lo que responde "ping". */
    private fun status(): JSONObject {
        val m = mailbox
        val g = gh
        return JSONObject()
            .put("app", "Bridge ${version()}")
            .put("android", Build.VERSION.RELEASE)
            .put("modelo", Build.MODEL)
            .put("encendido_hace_s", m?.let { (System.currentTimeMillis() - it.startedAt) / 1000 } ?: 0)
            .put("comandos", m?.commands ?: 0)
            .put("revisa_cada_ms", m?.intervalMs ?: 0)
            .put("github_restantes_hora", g?.rateRemaining ?: -1)
            .put("consultas_sin_cambios", g?.calls304 ?: 0)
            .put("consultas_con_datos", g?.calls200 ?: 0)
            .put("transportes", dispatcher.all().joinToString { it.name })
    }

    private fun setState(s: String) {
        state = s
        if (s.startsWith("Detenido")) {
            settings.on = false
            stopSelf()
            return
        }
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(s))
        EventLog.listener?.invoke()
    }

    private fun notification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Puente", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val cut = PendingIntent.getService(
            this, 1, Intent(this, BridgeService::class.java).setAction(ACTION_CUT), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Bridge activo")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Cortar todo", cut).build())
            .build()
    }

    private fun version(): String = packageManager.getPackageInfo(packageName, 0).versionName ?: "?"

    companion object {
        private const val CHANNEL = "puente"
        private const val NOTIF_ID = 1
        private const val ACTION_CUT = "com.enzohenr.bridge.CORTAR"

        @Volatile var running = false
            private set
        @Volatile var state = "Apagado"
            private set

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, BridgeService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, BridgeService::class.java))
        }
    }
}
