package com.enzohenr.bridge.explore

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.enzohenr.bridge.App
import com.enzohenr.bridge.BtLocal
import com.enzohenr.bridge.Command
import com.enzohenr.bridge.Device
import com.enzohenr.bridge.EventLog
import com.enzohenr.bridge.Level
import com.enzohenr.bridge.Reply
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Corta la exploración (detenida por el usuario, aparato que dejó de responder, sin respuesta…). */
class Abort(msg: String) : Exception(msg)

/**
 * Motor de exploración genérico. Ejecuta las pruebas (Probes) que aplican al aparato,
 * respetando: el set elegido (automáticas / de usuario), el nivel de riesgo, el permiso del aparato,
 * la lista negra, el límite de envíos y la vigilancia después de cada envío.
 * Todo pasa por el despachador, así que queda en el catálogo igual que los comandos de Claude.
 */
class Explorer(private val ctx: Context, private val out: Listener) {
    interface Listener {
        fun log(line: String)
        fun progress(text: String)
        /** Muestra (o esconde con null) una pregunta Sí/No. */
        fun ask(question: String?)
        /** Aviso de atención (o null para quitarlo). */
        fun notice(text: String?)
        fun finished(report: String)
    }

    class Options(
        val device: Device,
        val auto: Boolean,
        val user: Boolean,
        val level: Int,
        val stopIfNoAnswer: Boolean,
    )

    @Volatile var running = false
        private set
    @Volatile var paused = false
        private set
    @Volatile private var stopped = false
    @Volatile private var answer: Boolean? = null
    @Volatile private var answered = false
    private val marks = ArrayList<Pair<Long, String>>()
    private var session: Session? = null

    fun start(o: Options) {
        if (running) return
        running = true
        stopped = false
        paused = false
        App.explorer = this
        Thread({ run(o) }, "explorar").start()
    }

    fun pause() { paused = true; out.progress("En pausa") }
    fun resume() { paused = false }
    fun stop() { stopped = true; paused = false; answered = true }

    fun answer(yes: Boolean) {
        answer = yes
        answered = true
    }

    fun mark(text: String) {
        val now = System.currentTimeMillis()
        synchronized(marks) { marks += now to text }
        session?.let { App.catalog.add(it.device.id, JSONObject().put("tipo", "marca").put("op", "marca").put("code", "OK").put("nota", text)) }
        out.log("◆ Marca: $text")
    }

    // ---------- ejecución ----------

    private fun run(o: Options) {
        val d = o.device
        val maxLevel = when (App.devices.level(d.id)) {
            Level.BLOQUEADO -> -1
            Level.ESCUCHAR -> 0
            Level.INTERACTUAR -> 3
        }
        val s = Session(this, d, minOf(o.level, maxLevel))
        s.userSet = o.user
        s.stopIfNoAnswer = o.stopIfNoAnswer
        session = s
        val started = System.currentTimeMillis()
        var endNote = "Terminada."
        try {
            if (maxLevel < 0) throw Abort("${d.name.ifBlank { d.id }} está Bloqueado: pásalo a Escuchar o Interactuar.")
            if (o.level > maxLevel) out.log("Nivel limitado a ${s.level} por el permiso del aparato (${App.devices.level(d.id).label}).")
            EventLog.add("info", "Exploración iniciada: ${d.id} (nivel ${s.level}, ${sets(o)})")
            val list = Probes.all.filter { p ->
                (if (p.user) o.user else o.auto) && p.risk <= s.level
            }
            var userNoticeShown = false
            list.forEachIndexed { i, p ->
                checkpoint()
                if (!p.applies(s)) {
                    s.results += Probes.Result(p, "no_aplica", "")
                    return@forEachIndexed
                }
                if (p.user && !userNoticeShown) {
                    userNoticeShown = true
                    notice("Empiezan las pruebas de usuario: mira y escucha el aparato.")
                    sleep(2500)
                    notice(null)
                }
                out.progress("${i + 1}/${list.size} · ${p.title}")
                App.knowledge.known(d, p.id)?.let { (k, t) -> out.log("  (ya conocido en $k: ${t.optString("ultimo")})") }
                val r = try {
                    p.run(s)
                } catch (e: Abort) {
                    throw e
                } catch (e: Throwable) {
                    EventLog.add("error", "Prueba ${p.id}: ${e.javaClass.simpleName}: ${e.message}")
                    Probes.Result(p, "error", "${e.javaClass.simpleName}: ${e.message}")
                }
                s.results += r
                App.knowledge.recordTest(d, p.id, r.result, r.detail)
                App.catalog.add(
                    d.id, JSONObject().put("tipo", "prueba").put("op", p.id).put("code", r.result)
                        .put("nota", p.title).put("data", r.detail.take(2000))
                )
                out.log("${icon(r.result)} ${p.title}: ${r.result.replace('_', ' ')}${if (r.detail.isNotBlank()) " — ${r.detail.take(160)}" else ""}")
            }
        } catch (e: Abort) {
            endNote = "Detenida: ${e.message}"
            out.log("■ $endNote")
        } catch (e: Throwable) {
            endNote = "Error: ${e.javaClass.simpleName}: ${e.message}"
            out.log("■ $endNote")
        } finally {
            out.ask(null)
            out.notice(null)
            val report = try {
                Report.build(s, synchronized(marks) { marks.toList() }, started, endNote, sets(o))
            } catch (e: Throwable) {
                EventLog.add("error", "Informe: ${e.javaClass.simpleName}: ${e.message}")
                "# ${d.name}\n\nNo se pudo armar el informe: ${e.message}\n\n" + s.results.joinToString("\n") { "- ${it.probe.title}: ${it.result} ${it.detail}" }
            }
            try { App.saveReport(d.id, report) } catch (_: Throwable) { }
            EventLog.add("info", "Exploración de ${d.id}: $endNote")
            running = false
            if (App.explorer === this) App.explorer = null
            out.progress(endNote)
            out.finished(report)
        }
    }

    private fun sets(o: Options) = listOfNotNull(if (o.auto) "automáticas" else null, if (o.user) "de usuario" else null).joinToString(" + ")

    private fun icon(r: String) = when (r) {
        "ok" -> "✓"
        "no" -> "✗"
        "no_aplica" -> "·"
        "sin_respuesta" -> "?"
        else -> "!"
    }

    // ---------- servicios para las pruebas ----------

    /** Revisa pausa y detención. */
    fun checkpoint() {
        while (paused && !stopped) Thread.sleep(200)
        if (stopped) throw Abort("detenida por el usuario")
    }

    fun sleep(ms: Long) {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < ms) {
            checkpoint()
            Thread.sleep(minOf(200L, ms))
        }
    }

    fun log(line: String) = out.log(line)

    fun notice(text: String?) {
        out.notice(text)
        if (text != null) vibrate()
    }

    /** Pregunta Sí/No. Devuelve null si no hubo respuesta en 60 s. */
    fun ask(question: String, stopIfNoAnswer: Boolean): Boolean? {
        answered = false
        answer = null
        out.ask(question)
        vibrate()
        val t0 = System.currentTimeMillis()
        while (!answered && System.currentTimeMillis() - t0 < 60_000) {
            checkpoint()
            Thread.sleep(150)
        }
        out.ask(null)
        checkpoint()
        if (!answered && stopIfNoAnswer) throw Abort("no hubo respuesta a: $question")
        return if (answered) answer else null
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        try {
            val v: Vibrator = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(VibratorManager::class.java).defaultVibrator
            else ctx.getSystemService(Vibrator::class.java)
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 120, 80, 120), -1))
        } catch (_: Exception) { }
    }

    /** Lo que una exploración sabe y puede hacer con el aparato. */
    class Session(val ex: Explorer, val device: Device, val level: Int) {
        val results = ArrayList<Probes.Result>()
        var info: JSONObject? = null
        /** Mensajes recibidos con su hora (para relacionarlos con las marcas). */
        val frames = ArrayList<Pair<Long, ByteArray>>()
        var analysis: FrameAnalyzer.Result? = null
        var channelOpen = false
        /** Puertos de red abiertos (perfil red). */
        var openPorts: List<Int> = emptyList()
        var sends = 0
        /** Límite de envíos: 20 en niveles 1–2, 60 en el nivel 3 (barrido). */
        val maxSends: Int get() = if (level >= 3) 60 else 20
        /** Tipos que el aparato manda solo (vistos antes de enviarle nada): no cuentan como respuesta. */
        val noiseTypes = HashSet<Int>()
        /** Opciones del usuario que las pruebas necesitan. */
        var userSet = false
        var stopIfNoAnswer = false

        /** ¿Este mensaje es "ruido" conocido (un tipo que el aparato manda solo)? */
        fun isNoise(frame: ByteArray): Boolean {
            val tp = analysis?.format?.typePos ?: return false
            return tp < frame.size && (frame[tp].toInt() and 0xFF) in noiseTypes
        }
        val alerts = ArrayList<String>()
        val audio by lazy { AudioTools(App.context) }

        /** Servicios anunciados, en forma corta ("1101", "110b"…). */
        val services: Set<String>
            get() {
                val arr = info?.optJSONArray("servicios") ?: return emptySet()
                return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { it.optString("uuid").ifEmpty { it.optString("servicio") } }?.ifEmpty { null } }
                    .map { if (it.startsWith("0000") && it.endsWith("-0000-1000-8000-00805f9b34fb")) it.substring(4, 8) else it }
                    .toSet()
            }

        fun supports(op: String) = App.dispatcher.all().firstOrNull { it.name == device.transport }?.ops?.contains(op) == true

        fun isConnected(): Boolean? = if (device.transport == "rfcomm") BtLocal.isConnected(App.context, device.address) else null

        fun exec(op: String, args: JSONObject = JSONObject(), nota: String): Reply {
            ex.checkpoint()
            return App.dispatcher.execute(Command(0, 0, device.transport, op, device.address, args, "exploración: $nota"))
        }

        /** Una lectura: guarda lo recibido. Devuelve los trozos nuevos. */
        fun readOnce(ms: Long, nota: String): List<ByteArray> {
            val r = exec("read", JSONObject().put("ms", ms), nota)
            val data = r.data as? JSONObject ?: return emptyList()
            if (!data.optBoolean("abierto", true)) channelOpen = false
            val chunks = FrameAnalyzer.chunksFromRx(data.optString("rx"))
            val now = System.currentTimeMillis()
            synchronized(frames) { chunks.forEach { frames += now to it } }
            return chunks
        }

        fun listen(ms: Long, nota: String): List<ByteArray> {
            val got = ArrayList<ByteArray>()
            val t0 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t0 < ms && channelOpen) {
                got += readOnce(minOf(1000L, ms - (System.currentTimeMillis() - t0)).coerceAtLeast(1), nota)
            }
            return got
        }

        fun analyze(): FrameAnalyzer.Result {
            val a = FrameAnalyzer.analyze(synchronized(frames) { frames.map { it.second } })
            analysis = a
            if (a.frames.isNotEmpty()) App.knowledge.recordFormat(device, a.json)
            return a
        }

        /**
         * Envía bytes con todos los resguardos: lista negra, protocolos de actualización,
         * límite de envíos y vigilancia después del envío. Si el aparato deja de responder,
         * el envío queda en la lista negra y la exploración se detiene.
         */
        fun send(bytes: ByteArray, nota: String): List<ByteArray> {
            val hex = FrameAnalyzer.hex(bytes)
            Guard.refuse(device, bytes)?.let { reason ->
                alerts += "No enviado ($reason): $hex"
                ex.log("  ⊘ no enviado: $reason")
                return emptyList()
            }
            if (sends >= maxSends) throw Abort("se alcanzó el límite de $maxSends envíos por exploración")
            sends++
            ex.sleep(SEND_GAP_MS)
            val r = exec("write", JSONObject().put("hex", hex).put("wait", 1500), nota)
            val chunks = ((r.data as? JSONObject)?.optString("rx") ?: "").let(FrameAnalyzer::chunksFromRx)
            val now = System.currentTimeMillis()
            synchronized(frames) { chunks.forEach { frames += now to it } }
            // Vigilancia: ¿sigue conectado y con el canal abierto?
            val problem = when {
                !r.ok -> "el envío falló (${r.msg})"
                readOnce(300, "vigilancia").let { !channelOpen } -> "el aparato cerró el canal"
                isConnected() == false -> "el aparato se desconectó"
                else -> null
            }
            if (problem != null) {
                App.knowledge.addBlacklist(device, hex, problem)
                alerts += "$hex → $problem (agregado a la lista negra)"
                throw Abort("después de enviar $hex $problem")
            }
            return chunks
        }

        companion object {
            const val SEND_GAP_MS = 2500L
        }
    }

    companion object {
        fun time(t: Long): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(t))
    }
}
