package com.enzohenr.bridge.explore

import com.enzohenr.bridge.App
import com.enzohenr.bridge.DeviceKinds
import com.enzohenr.bridge.NetGuard
import com.enzohenr.bridge.guessVendor
import org.json.JSONObject

/**
 * Set de pruebas genérico, agrupado por perfil (general, puerto serie, audio).
 * Cada prueba dice si es automática o de usuario, su nivel de riesgo y cuándo aplica.
 * Para sumar un perfil nuevo (BLE, red…) basta agregar pruebas aquí.
 *
 * Riesgo: 0 = no envía nada propio al aparato · 1 = solo preguntas/controles estándar
 *         2 = le devuelve sus propios tipos de mensaje · 3 = barrido de tipos desconocidos (con vigilancia).
 */
object Probes {
    class Result(val probe: Probe, val result: String, val detail: String)

    abstract class Probe(
        val id: String,
        val title: String,
        val profile: String,
        val risk: Int,
        val user: Boolean,
    ) {
        abstract fun applies(s: Explorer.Session): Boolean
        abstract fun run(s: Explorer.Session): Result
        protected fun ok(d: String = "") = Result(this, "ok", d)
        protected fun no(d: String = "") = Result(this, "no", d)
        protected fun none(d: String = "") = Result(this, "sin_respuesta", d)
        protected fun fromAnswer(a: Boolean?, d: String = "") = when (a) {
            true -> ok(d)
            false -> no(d)
            null -> none(d)
        }
    }

    /** Perfil de audio Bluetooth (parlantes, audífonos, manos libres conectados al celular). */
    private fun isAudio(s: Explorer.Session) = s.device.transport != "net" &&
        (DeviceKinds.isAudio(s.device.kind) || s.services.any { it in setOf("110b", "111e", "1108") })

    private fun ascii(b: ByteArray) = String(b.map { if (it in 32..126) it.toInt().toChar() else '.' }.toCharArray())

    // ================= General =================

    private val ficha = object : Probe("general.ficha", "Ficha del aparato", "general", 0, false) {
        override fun applies(s: Explorer.Session) = s.supports("info")
        override fun run(s: Explorer.Session): Result {
            val r = s.exec("info", JSONObject(), "ficha")
            if (!r.ok) return no(r.msg ?: "")
            val info = r.data as? JSONObject ?: return no("sin datos")
            s.info = info
            val kind = info.optString("tipo_aparato")
            if ((s.device.kind.isBlank() || s.device.kind == DeviceKinds.DESCONOCIDO) && kind.isNotBlank()) {
                App.devices.setInfo(s.device.id, kind = kind)
            }
            // Fabricante y modelo que el aparato declara (p. ej. su descripción UPnP) reemplazan los adivinados del nombre
            val d = App.devices.get(s.device.id) ?: s.device
            val vendor = info.optString("fabricante")
            val model = info.optString("modelo")
            if (vendor.isNotBlank() && (d.vendor.isBlank() || d.vendor == guessVendor(d.name))) App.devices.setInfo(d.id, vendor = vendor)
            if (model.isNotBlank() && (d.model.isBlank() || d.model == d.name)) App.devices.setInfo(d.id, model = model)
            val bat = info.opt("bateria")
            return ok(
                "tipo: ${kind.ifBlank { "?" }} · servicios: ${s.services.joinToString()}" +
                    (if (vendor.isNotBlank() || model.isNotBlank()) " · $vendor $model".trimEnd() else "") +
                    (if (bat is Int) " · batería $bat %" else "")
            )
        }
    }

    // ================= Puerto serie =================

    private val abrir = object : Probe("serie.abrir", "Abrir el puerto serie", "serie", 0, false) {
        override fun applies(s: Explorer.Session) = s.supports("open") && "1101" in s.services
        override fun run(s: Explorer.Session): Result {
            val r = s.exec("open", JSONObject().put("uuid", "1101"), "abrir puerto serie anunciado")
            s.channelOpen = r.ok
            return if (r.ok) ok(r.msg ?: "") else no(r.msg ?: "")
        }
    }

    private val escuchar = object : Probe("serie.escuchar", "Escuchar lo que manda solo", "serie", 0, false) {
        override fun applies(s: Explorer.Session) = s.channelOpen
        override fun run(s: Explorer.Session): Result {
            val got = s.listen(6000, "escuchar al abrir")
            val a = s.analyze()
            // Lo que manda solo antes de enviarle nada = ruido conocido (no cuenta como respuesta después)
            a.format?.typePos?.let { tp -> a.frames.forEach { f -> if (tp < f.size) s.noiseTypes += f[tp].toInt() and 0xFF } }
            return if (got.isEmpty() && a.frames.isEmpty()) no("no mandó nada en 6 s") else ok(a.text)
        }
    }

    private val botones = object : Probe("serie.botones", "Botones del aparato (por el puerto serie)", "serie", 0, true) {
        override fun applies(s: Explorer.Session) = s.channelOpen
        override fun run(s: Explorer.Session): Result {
            s.ex.notice("Aprieta un botón del aparato ahora (tienes 15 s). Usa \"Marcar\" para decir cuál.")
            val got = s.listen(15_000, "escuchar mientras aprietas botones")
            s.ex.notice(null)
            val a = s.analyze()
            val answer = s.ex.ask("¿Apretaste algún botón del aparato?", false)
            return when {
                answer == true && got.isNotEmpty() -> ok("llegaron ${got.size} mensaje(s): ${got.joinToString(" / ") { FrameAnalyzer.hex(it) }.take(400)}")
                answer == true -> no("apretaste, pero no llegó nada por el puerto serie")
                answer == false -> Result(this, "no_aplica", "no se apretó nada" + if (got.isNotEmpty()) " (igual llegaron ${got.size} mensaje(s))" else "")
                else -> none(a.text.lineSequence().firstOrNull().orEmpty())
            }
        }
    }

    private val at = object : Probe("serie.at", "Saludo estándar \"AT\"", "serie", 1, false) {
        override fun applies(s: Explorer.Session) = s.channelOpen
        override fun run(s: Explorer.Session): Result {
            val answers = ArrayList<String>()
            for (q in listOf("AT\r\n", "ATI\r\n")) {
                val got = s.send(q.toByteArray(), "saludo estándar ${q.trim()}").filter { !s.isNoise(it) }
                got.forEach { answers += "${q.trim()} → ${ascii(it).trim()} (${FrameAnalyzer.hex(it)})" }
            }
            return when {
                answers.any { it.contains("OK") } -> ok(answers.joinToString(" · "))
                answers.isNotEmpty() -> ok("respondió algo distinto: " + answers.joinToString(" · ").take(400))
                else -> no("no respondió a AT")
            }
        }
    }

    private val ecoTipos = object : Probe("serie.eco_tipos", "Preguntar por sus propios tipos de mensaje", "serie", 2, false) {
        override fun applies(s: Explorer.Session): Boolean {
            val f = s.analysis?.format
            return s.channelOpen && f?.lengthPos != null && f.typePos != null
        }

        override fun run(s: Explorer.Session): Result {
            val a = s.analysis!!
            val f = a.format!!
            val tp = f.typePos!!
            val examples = LinkedHashMap<Int, ByteArray>()
            for (fr in a.frames) if (tp < fr.size) examples.putIfAbsent(fr[tp].toInt() and 0xFF, fr)
            val lines = ArrayList<String>()
            var answered = 0
            for ((type, example) in examples.entries.take(8)) {
                val frame = FrameAnalyzer.emptyFrame(f, example, type) ?: continue
                val got = s.send(frame, "pedir tipo ${FrameAnalyzer.hex(type)} vacío") + s.listen(1500, "respuesta a tipo ${FrameAnalyzer.hex(type)}")
                if (got.isNotEmpty()) answered++
                lines += "${FrameAnalyzer.hex(frame)} → " + if (got.isEmpty()) "sin respuesta" else got.joinToString(" / ") { FrameAnalyzer.hex(it) }
            }
            s.analyze()
            return if (answered > 0) ok("respondió a $answered de ${lines.size}: " + lines.joinToString(" · ").take(1500))
            else no("ningún tipo respondió: " + lines.joinToString(" · ").take(800))
        }
    }

    // ================= Audio (parlantes, audífonos, manos libres) =================

    private val bateria = object : Probe("audio.bateria", "Batería informada", "audio", 0, false) {
        override fun applies(s: Explorer.Session) = isAudio(s) && s.info != null
        override fun run(s: Explorer.Session): Result {
            val b = s.info?.opt("bateria")
            return if (b is Int) ok("$b %") else no("el aparato no informa batería al celular")
        }
    }

    private val tono = object : Probe("audio.tono", "Tono de prueba", "audio", 0, true) {
        override fun applies(s: Explorer.Session) = isAudio(s) && s.isConnected() == true
        override fun run(s: Explorer.Session): Result {
            s.ex.notice("Escucha el aparato: va un tono de prueba.")
            s.ex.sleep(1500)
            s.audio.tone()
            s.ex.notice(null)
            return fromAnswer(s.ex.ask("¿Escuchaste el tono en el aparato?", false))
        }
    }

    private val volumen = object : Probe("audio.volumen", "Volumen desde el celular", "audio", 1, true) {
        override fun applies(s: Explorer.Session) = isAudio(s) && s.isConnected() == true
        override fun run(s: Explorer.Session): Result {
            val before = s.audio.volume
            val max = s.audio.maxVolume
            try {
                s.ex.notice("Van dos tonos: fíjate si el segundo suena más fuerte.")
                s.ex.sleep(1500)
                s.audio.volume = (max * 0.3).toInt().coerceAtLeast(1)
                s.audio.tone()
                s.ex.sleep(600)
                s.audio.volume = (max * 0.75).toInt()
                s.audio.tone()
            } catch (e: SecurityException) {
                return no("Android no dejó cambiar el volumen (${e.message})")
            } finally {
                try { s.audio.volume = before } catch (_: Throwable) { }
                s.ex.notice(null)
            }
            return fromAnswer(s.ex.ask("¿El segundo tono sonó más fuerte que el primero?", false))
        }
    }

    private val botonesAudio = object : Probe("audio.botones", "Botones multimedia del aparato", "audio", 0, true) {
        override fun applies(s: Explorer.Session) = isAudio(s) && s.isConnected() == true
        override fun run(s: Explorer.Session): Result {
            s.ex.notice("Durante 15 s aprieta EN EL APARATO: play/pausa, siguiente o volumen.")
            val got = s.audio.listenButtons(15_000) { true.also { s.ex.checkpoint() } }
            s.ex.notice(null)
            if (got.isNotEmpty()) return ok("llegaron: " + got.distinct().joinToString(", "))
            val a = s.ex.ask("¿Apretaste algún botón del aparato?", false)
            return when (a) {
                true -> no("apretaste, pero al celular no llegó ninguna orden")
                false -> Result(this, "no_aplica", "no se apretó nada")
                null -> none()
            }
        }
    }

    private val barrido = object : Probe("serie.barrido", "Barrido de tipos desconocidos", "serie", 3, false) {
        override fun applies(s: Explorer.Session): Boolean {
            val f = s.analysis?.format
            return s.channelOpen && f?.lengthPos != null && f.typePos != null
        }

        override fun run(s: Explorer.Session): Result {
            val a = s.analysis!!
            val f = a.format!!
            val tp = f.typePos!!
            val example = a.frames.first()
            val known = a.frames.mapNotNull { fr -> if (tp < fr.size) fr[tp].toInt() and 0xFF else null }.toSet()
            // Variantes de menos a más: vacío → con 1 byte → byte de control calculado
            val checks = if (f.trailer > 0) listOf(FrameAnalyzer.Check.CERO, FrameAnalyzer.Check.SUMA, FrameAnalyzer.Check.XOR)
            else listOf(FrameAnalyzer.Check.CERO)
            val types = (0x00..0x7F).filter { it !in known && it != f.start && it != f.end }
            val plan = ArrayList<Pair<String, ByteArray>>()
            for (data in listOf(ByteArray(0), byteArrayOf(0), byteArrayOf(1))) for (c in checks) for (t in types) {
                val fr = FrameAnalyzer.buildFrame(f, example, t, data, c) ?: continue
                plan += "tipo ${FrameAnalyzer.hex(t)}, ${data.size} dato(s), control ${c.name.lowercase()}" to fr
            }
            val distinct = plan.distinctBy { FrameAnalyzer.hex(it.second) }
            val pending = distinct.filter { !App.knowledge.wasSwept(s.device, FrameAnalyzer.hex(it.second)) }
            s.ex.log("  Barrido: ${pending.size} variantes pendientes (${distinct.size - pending.size} ya probadas antes en este modelo).")
            val hits = ArrayList<String>()
            var tried = 0
            for ((label, fr) in pending) {
                if (s.sends >= s.maxSends) break
                val hex = FrameAnalyzer.hex(fr)
                val got = (s.send(fr, "barrido: $label") + s.listen(700, "respuesta barrido")).filter { !s.isNoise(it) }
                tried++
                if (got.isNotEmpty()) {
                    val line = "$hex ($label) → ${got.joinToString(" / ") { FrameAnalyzer.hex(it) }}"
                    hits += line
                    s.ex.log("  ★ respondió: $line")
                } else {
                    App.knowledge.markSwept(s.device, hex)
                }
                if (s.userSet && tried % 10 == 0) {
                    val seen = s.ex.ask("¿El aparato dijo, sonó o hizo algo en el último rato?", s.stopIfNoAnswer)
                    if (seen == true) {
                        hits += "el usuario notó algo entre los envíos ${tried - 9} y $tried (último: $hex)"
                        s.ex.log("  ★ notaste algo cerca de $hex")
                    }
                }
            }
            val left = pending.size - tried
            val summary = "probadas $tried de ${pending.size} pendientes" + (if (left > 0) " (quedan $left para otra pasada)" else "")
            return if (hits.isNotEmpty()) ok("$summary. Respuestas: " + hits.joinToString(" · ").take(1800))
            else no("$summary. Ninguna variante respondió.")
        }
    }

    // ================= Red (aparatos del Wi-Fi) =================
    // Todo nivel 0: solo se conecta y lee, no envía nada propio.

    private fun isNet(s: Explorer.Session) = s.device.transport == "net"

    private val puertos = object : Probe("red.puertos", "Puertos abiertos (lista corta)", "red", 0, false) {
        override fun applies(s: Explorer.Session) = isNet(s) && s.supports("ports")
        override fun run(s: Explorer.Session): Result {
            val r = s.exec("ports", JSONObject(), "puertos comunes")
            if (!r.ok) return no(r.msg ?: "")
            val arr = (r.data as? JSONObject)?.optJSONArray("abiertos") ?: return no("sin datos")
            s.openPorts = (0 until arr.length()).map { arr.getJSONObject(it).optInt("puerto") }
            if (s.openPorts.isEmpty()) return no("ninguno de los ${NetGuard.COMMON_PORTS.size} puertos comunes está abierto")
            return ok(s.openPorts.joinToString(", ") { p -> NetGuard.portName(p).let { n -> if (n.isBlank()) "$p" else "$p ($n)" } })
        }
    }

    private val paginas = object : Probe("red.paginas", "Páginas web del aparato (solo leer)", "red", 0, false) {
        private fun web(s: Explorer.Session) = s.openPorts.filter { it in NetGuard.HTTP_PORTS || it in NetGuard.HTTPS_PORTS }
        override fun applies(s: Explorer.Session) = isNet(s) && s.supports("get") && web(s).isNotEmpty()
        override fun run(s: Explorer.Session): Result {
            val lines = ArrayList<String>()
            for (p in web(s).take(6)) {
                val r = s.exec("get", JSONObject().put("port", p).put("path", "/"), "página principal del puerto $p")
                val d = r.data as? JSONObject
                lines += "$p → " + when {
                    d == null || d.has("error") -> "sin respuesta (${r.msg ?: d?.optString("error")})"
                    else -> "HTTP ${d.optInt("status")}" +
                        d.optJSONObject("encabezados")?.optString("Server")?.takeIf { it.isNotBlank() }?.let { " · servidor $it" }.orEmpty() +
                        d.optString("titulo").takeIf { it.isNotBlank() }?.let { " · \"$it\"" }.orEmpty() +
                        " · ${d.optInt("bytes")} bytes"
                }
                s.ex.sleep(500)
            }
            return ok(lines.joinToString(" · "))
        }
    }

    private val saludoRed = object : Probe("red.saludo", "Lo que manda al conectarse (puertos sin web)", "red", 0, false) {
        private fun raw(s: Explorer.Session) = s.openPorts.filter { it !in NetGuard.HTTP_PORTS && it !in NetGuard.HTTPS_PORTS }
        override fun applies(s: Explorer.Session) = isNet(s) && s.supports("open") && raw(s).isNotEmpty()
        override fun run(s: Explorer.Session): Result {
            val lines = ArrayList<String>()
            for (p in raw(s).take(6)) {
                val o = s.exec("open", JSONObject().put("port", p), "conectarse al puerto $p")
                if (!o.ok) { lines += "$p → no se pudo conectar"; continue }
                val r = s.exec("read", JSONObject().put("ms", 2500), "escuchar el puerto $p")
                s.exec("close", JSONObject(), "cerrar el puerto $p")
                val rx = (r.data as? JSONObject)?.optString("rx").orEmpty()
                lines += "$p → " + if (rx.isBlank() || rx == "(sin datos)") "no mandó nada" else rx.lineSequence().take(3).joinToString(" / ").take(300)
                s.ex.sleep(500)
            }
            return ok(lines.joinToString(" · "))
        }
    }

    /** Orden de ejecución: primero lo que no envía nada, luego lo estándar, al final lo de más riesgo. */
    val all: List<Probe> = listOf(ficha, puertos, paginas, saludoRed, bateria, abrir, escuchar, tono, botonesAudio, botones, volumen, at, ecoTipos, barrido)
}
