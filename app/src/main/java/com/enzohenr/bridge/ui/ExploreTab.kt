package com.enzohenr.bridge.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.enzohenr.bridge.App
import com.enzohenr.bridge.Command
import com.enzohenr.bridge.Device
import com.enzohenr.bridge.EventLog
import com.enzohenr.bridge.Level
import com.enzohenr.bridge.explore.Explorer
import com.enzohenr.bridge.explore.FrameAnalyzer
import com.enzohenr.bridge.explore.Guard
import com.enzohenr.bridge.explore.Probes
import org.json.JSONObject

/**
 * Explorar: elige un aparato, qué set de pruebas (automáticas / de usuario) y el nivel de riesgo.
 * Incluye Marcar, consola manual (solo en Interactuar) y el borrador de hoja técnica al final.
 * [focus] muestra esta pestaña arriba de todo (para que no se pierda una pregunta).
 */
class ExploreTab(private val ui: Ui, private val focus: () -> Unit) : Tab {
    override val title = "Explorar"

    private var deviceId: String? = null
    private var auto = true
    private var user = true
    private var level = 0
    private var stopIfNoAnswer = false
    private var lastReport: String? = null
    private val lines = ArrayDeque<String>()

    private val explorer = Explorer(ui.a, object : Explorer.Listener {
        override fun log(line: String) = ui.a.runOnUiThread { addLine(line) }
        override fun progress(text: String) = ui.a.runOnUiThread { progress.text = text; refreshControls() }
        override fun ask(question: String?) = ui.a.runOnUiThread { showQuestion(question) }
        override fun notice(text: String?) = ui.a.runOnUiThread { showNotice(text) }
        override fun finished(report: String) = ui.a.runOnUiThread {
            lastReport = report
            try { refresh() } catch (e: Throwable) { EventLog.add("error", "Explorar: ${e.javaClass.simpleName}: ${e.message}") }
        }
    })

    // ---------- avisos y preguntas (arriba, para que se vean) ----------
    private val noticeText = ui.text(17f, ui.bg, bold = true)
    private val noticeCard = ui.column(noticeText).apply {
        background = ui.filled(ui.amber, 16)
        setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
        layoutParams = ui.full(0).apply { bottomMargin = ui.dp(12) }
        visibility = View.GONE
    }
    private val questionText = ui.text(19f, bold = true)
    private val questionCard = ui.card(
        ui.text(13f, ui.amber, bold = true, s = "PREGUNTA DE LA PRUEBA"),
        questionText,
        ui.row(
            ui.primary("SÍ") { explorer.answer(true) }.apply { layoutParams = ui.weight(12, 8) },
            ui.primary("NO") { explorer.answer(false) }.apply {
                layoutParams = ui.weight(12)
                background = ui.filled(ui.grey, 24)
                setTextColor(ui.bg)
            },
        ),
    ).apply { visibility = View.GONE }

    // ---------- aparato ----------
    private val deviceChips = ui.column()
    private val deviceInfo = ui.hint("")

    // ---------- qué probar ----------
    private val setChips = ui.row()
    private val levelChips = ui.row()
    private val levelHelp = ui.hint("")
    private val noAnswerChip = ui.row()

    // ---------- controles ----------
    private val startButton = ui.primary("INICIAR") { start() }
    private val pauseButton = ui.secondary("Pausar") { if (explorer.paused) explorer.resume() else explorer.pause(); refreshControls() }
    private val stopButton = ui.outline("Detener", ui.red) { explorer.stop() }
    private val progress = ui.text(14f, ui.accent, bold = true)

    // ---------- marcar ----------
    private val markField = ui.field("", "¿qué hiciste? (ej. botón B)")
    private val markCard = ui.card(
        ui.title("Marcar"),
        ui.hint("Haz algo en el aparato y márcalo: Bridge lo relaciona con los mensajes que lleguen."),
        ui.row(*listOf("botón", "volumen", "encendido", "voz/sonido", "luz").map { w ->
            ui.chip(w, ui.accent, false) { markField.setText(w) }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.dp(6) }
            }
        }.toTypedArray()).let { r -> android.widget.HorizontalScrollView(ui.a).apply { addView(r) } },
        markField,
        ui.secondary("Marcar") { mark() },
    )

    // ---------- consola ----------
    private val consoleField = ui.field("", "bytes en hexadecimal, ej. BB 01 00 00 BB")
    /** Puerto (solo aparatos de red). */
    private val portField = ui.field("", "puerto de red, ej. 8080")
    private val consoleOut = ui.mono()
    private val consoleCard = ui.card(
        ui.title("Consola manual"),
        ui.hint("Solo con el aparato en Interactuar. Respeta la lista negra y los resguardos."),
        ui.row(
            ui.secondary("Abrir canal") { consoleOpen() }.apply { layoutParams = ui.weight(8, 6) },
            ui.secondary("Leer") { console("read", JSONObject().put("ms", 500)) }.apply { layoutParams = ui.weight(8, 6) },
            ui.secondary("Cerrar") { console("close", JSONObject()) }.apply { layoutParams = ui.weight(8) },
        ),
        portField,
        consoleField,
        ui.primary("Enviar") { consoleSend() },
        consoleOut,
    )

    // ---------- en vivo e informe ----------
    private val live = ui.mono()
    private val reportRow = ui.row(
        ui.link("Ver borrador de hoja técnica") { showReport() },
        ui.link("Compartir") { shareReport() },
    )

    override val view: View = ui.column(
        noticeCard,
        questionCard,
        ui.card(ui.title("Aparato"), deviceChips, deviceInfo),
        ui.card(
            ui.title("Qué probar"),
            ui.label("Set de pruebas"), setChips,
            ui.label("Nivel de riesgo"), levelChips, levelHelp,
            noAnswerChip,
        ),
        ui.card(progress, startButton, pauseButton, stopButton),
        markCard,
        consoleCard,
        ui.card(ui.title("En vivo"), reportRow, live),
        ui.card(ui.title("Revisar APK (sin instalar)"),
            ui.hint("Lee un APK del celular sin instalarlo: paquete, versión, si es un pedazo de otra app, permisos y firma."),
            ui.secondary("Elegir APK") { ApkReview(ui).pick() }),
    )

    override fun onShow() = refresh()

    /** El nivel 3 solo corre con esta pantalla abierta: al salir se pausa. */
    override fun onHide() {
        if (explorer.running && level >= 3 && !explorer.paused) {
            explorer.pause()
            EventLog.add("info", "Barrido en pausa: saliste de Explorar")
        }
    }

    override fun refresh() {
        refreshDevices()
        refreshOptions()
        refreshControls()
        val d = selected()
        consoleCard.visibility = if (d != null && d.level == Level.INTERACTUAR) View.VISIBLE else View.GONE
        portField.visibility = if (d?.transport == "net") View.VISIBLE else View.GONE
        markCard.visibility = if (d != null) View.VISIBLE else View.GONE
        reportRow.visibility = if (d != null && App.lastReport(d.id) != null) View.VISIBLE else View.GONE
    }

    private fun selected(): Device? = deviceId?.let { App.devices.get(it) }

    // ---------- aparato ----------

    private fun refreshDevices() {
        deviceChips.removeAllViews()
        val list = App.devices.all().filter { it.level != Level.BLOQUEADO }.sortedByDescending { it.lastSeen }
        if (list.isEmpty()) {
            deviceChips.addView(ui.hint("Para explorar, pon un aparato en Escuchar o Interactuar (pestaña Aparatos)."))
            deviceInfo.text = ""
            deviceId = null
            return
        }
        if (deviceId == null || list.none { it.id == deviceId }) deviceId = list.first().id
        for (d in list) {
            deviceChips.addView(ui.chip("${d.name.ifBlank { d.address }} · ${d.level.label}", ui.accent, d.id == deviceId) {
                if (!explorer.running) { deviceId = d.id; level = minOf(level, maxLevel(d)); refresh() }
            }.apply { layoutParams = ui.full(6) })
        }
        val d = selected()!!
        val known = App.knowledge.forDevice(d)
        val n = known.keys().asSequence().sumOf { k -> known.optJSONObject(k)?.optJSONObject("pruebas")?.length() ?: 0 }
        deviceInfo.text = "Tipo: ${d.kind.ifBlank { "?" }} · Fabricante: ${d.vendor.ifBlank { "?" }} · Modelo: ${d.model.ifBlank { "?" }}" +
            "\nConocimiento guardado para sus categorías: $n resultado(s) de pruebas."
        deviceInfo.setPadding(0, ui.dp(8), 0, 0)
    }

    private fun maxLevel(d: Device) = if (d.level == Level.INTERACTUAR) 3 else 0

    // ---------- opciones ----------

    private fun refreshOptions() {
        setChips.removeAllViews()
        setChips.addView(ui.chip("Automáticas", ui.accent, auto) { auto = !auto; if (!auto && !user) user = true; refreshOptions() }
            .apply { layoutParams = ui.weight(0, 6) })
        setChips.addView(ui.chip("De usuario", ui.accent, user) { user = !user; if (!auto && !user) auto = true; refreshOptions() }
            .apply { layoutParams = ui.weight(0) })

        val d = selected()
        val max = d?.let { maxLevel(it) } ?: 0
        levelChips.removeAllViews()
        for (l in 0..3) {
            val enabled = l <= max
            levelChips.addView(ui.chip(l.toString(), if (enabled) ui.amber else ui.grey, level == l) {
                if (enabled) { level = l; refreshOptions() }
                else ui.toast("Para niveles 1 a 3 el aparato debe estar en Interactuar")
            }.apply { layoutParams = ui.weight(0, if (l < 3) 6 else 0) })
        }
        levelHelp.text = when (level) {
            0 -> "0 · Escuchar: ficha, abrir canales y grabar lo que manda (en red: puertos comunes y sus páginas). No le envía nada propio."
            1 -> "1 · Controles estándar: volumen, saludo \"AT\"… pensados para cualquier aparato."
            2 -> "2 · Le devuelve sus propios tipos de mensaje (vacíos), con vigilancia y lista negra."
            else -> "3 · Barrido: prueba tipos desconocidos con variantes (vacío, 1 dato, byte de control). " +
                "Hasta 60 envíos, se pausa si sales de esta pantalla. Peor caso: un reset de fábrica del aparato."
        } + "\nPruebas incluidas: " + Probes.all.count { (if (it.user) user else auto) && it.risk <= level }
        levelHelp.setPadding(0, ui.dp(6), 0, 0)

        noAnswerChip.removeAllViews()
        noAnswerChip.addView(ui.chip(
            if (stopIfNoAnswer) "Si no respondo: detener" else "Si no respondo: seguir",
            ui.grey, false,
        ) { stopIfNoAnswer = !stopIfNoAnswer; refreshOptions() }.apply { layoutParams = ui.full(10) })
        noAnswerChip.visibility = if (user) View.VISIBLE else View.GONE
    }

    private fun refreshControls() {
        val running = explorer.running
        startButton.visibility = if (running) View.GONE else View.VISIBLE
        pauseButton.visibility = if (running) View.VISIBLE else View.GONE
        stopButton.visibility = if (running) View.VISIBLE else View.GONE
        pauseButton.text = if (explorer.paused) "Reanudar" else "Pausar"
        startButton.isEnabled = selected() != null
        if (!running && progress.text.isNullOrEmpty()) progress.text = "Listo para explorar"
    }

    // ---------- acciones ----------

    private fun start() {
        val d = selected() ?: return ui.toast("Elige un aparato")
        val go = {
            lines.clear()
            live.text = ""
            lastReport = null
            explorer.start(Explorer.Options(d, auto, user, level, stopIfNoAnswer))
            refreshControls()
        }
        if (level >= 3) {
            AlertDialog.Builder(ui.a)
                .setTitle("Nivel 3: barrido")
                .setMessage("Se enviarán hasta 60 mensajes desconocidos a ${d.name.ifBlank { d.id }}, uno cada ~3 s. " +
                    "Si deja de responder, se detiene. Lo peor probable es un reset de fábrica (hay que volver a emparejarlo). " +
                    "Quédate en esta pantalla con Detener a mano.")
                .setPositiveButton("Iniciar") { _, _ -> go() }
                .setNegativeButton("Cancelar", null)
                .show()
        } else go()
    }

    private fun mark() {
        val t = markField.text.toString().trim()
        if (t.isEmpty()) return ui.toast("Escribe o elige qué hiciste")
        if (explorer.running) explorer.mark(t)
        else selected()?.let {
            App.catalog.add(it.id, JSONObject().put("tipo", "marca").put("op", "marca").put("code", "OK").put("nota", t))
            addLine("◆ Marca: $t")
        }
        markField.setText("")
    }

    private fun console(op: String, args: JSONObject) {
        val d = selected() ?: return
        Thread {
            val r = App.dispatcher.execute(Command(0, 0, d.transport, op, d.address, args, "consola manual"))
            ui.a.runOnUiThread { consoleOut.text = "$op → ${r.code}${r.msg?.let { " · $it" } ?: ""}\n${r.data?.toString()?.take(1500) ?: ""}" }
        }.start()
    }

    /** Puerto escrito en la consola (aparatos de red), o null si falta. */
    private fun port(): Int? = portField.text.toString().trim().toIntOrNull()?.takeIf { it in 1..65535 }

    private fun consoleOpen() {
        val d = selected() ?: return
        if (d.transport == "net") {
            val p = port() ?: return ui.toast("Escribe el puerto (ej. 8080)")
            console("open", JSONObject().put("port", p))
        } else console("open", JSONObject().put("uuid", "1101"))
    }

    private fun consoleSend() {
        val d = selected() ?: return
        val bytes = FrameAnalyzer.parseHex(consoleField.text.toString()) ?: return ui.toast("Hexadecimal inválido")
        Guard.refuse(d, bytes)?.let { return ui.toast("No se envía: $it") }
        EventLog.add("info", "Consola → ${d.id}: ${FrameAnalyzer.hex(bytes)}")
        val args = JSONObject().put("hex", FrameAnalyzer.hex(bytes)).put("wait", 1500)
        if (d.transport == "net") port()?.let { args.put("port", it) }
        console("write", args)
    }

    private fun addLine(s: String) {
        lines.addFirst("${Explorer.time(System.currentTimeMillis())}  $s")
        while (lines.size > 80) lines.removeLast()
        live.text = lines.joinToString("\n")
    }

    private fun showNotice(text: String?) {
        noticeCard.visibility = if (text == null) View.GONE else View.VISIBLE
        noticeText.text = text ?: ""
        if (text != null) focus()
    }

    private fun showQuestion(q: String?) {
        questionCard.visibility = if (q == null) View.GONE else View.VISIBLE
        questionText.text = q ?: ""
        if (q != null) focus()
    }

    private fun reportText(): String? = lastReport ?: selected()?.let { App.lastReport(it.id) }

    private fun showReport() {
        val r = reportText() ?: return ui.toast("Todavía no hay informe")
        val tv = TextView(ui.a).apply {
            text = r
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8))
        }
        AlertDialog.Builder(ui.a)
            .setTitle("Borrador de hoja técnica")
            .setView(ScrollView(ui.a).apply { addView(tv) })
            .setPositiveButton("Cerrar", null)
            .show()
    }

    private fun shareReport() {
        val r = reportText() ?: return ui.toast("Todavía no hay informe")
        val d = selected()
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Hoja técnica Bridge: ${d?.name ?: ""}")
            putExtra(Intent.EXTRA_TEXT, r)
        }
        ui.a.startActivity(Intent.createChooser(send, "Compartir informe"))
    }

    override fun close() = explorer.stop()
}
