package com.enzohenr.bridge.explore

import com.enzohenr.bridge.App
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Arma el borrador de hoja técnica (Markdown) al terminar una exploración. */
object Report {
    fun build(s: Explorer.Session, marks: List<Pair<Long, String>>, started: Long, endNote: String, sets: String): String {
        val d = App.devices.get(s.device.id) ?: s.device
        val fmt = SimpleDateFormat("dd-MM-yyyy HH:mm", Locale.US)
        val sb = StringBuilder()
        sb.append("# ${d.name.ifBlank { d.id }}\n\n")
        sb.append("Borrador generado por Bridge el ${fmt.format(Date(started))}. $endNote\n\n")
        sb.append("| Dato | Valor |\n|---|---|\n")
        sb.append("| Identificador | `${d.id}` |\n")
        sb.append("| Tipo | ${d.kind.ifBlank { "?" }} |\n")
        sb.append("| Fabricante | ${d.vendor.ifBlank { "?" }} |\n")
        sb.append("| Modelo | ${d.model.ifBlank { "?" }} |\n")
        sb.append("| Firmware | ${d.firmware.ifBlank { "?" }} |\n")
        sb.append("| Servicios | ${s.services.joinToString().ifBlank { "?" }} |\n")
        sb.append("| Exploración | nivel ${s.level}, pruebas $sets, ${s.sends} envío(s) |\n\n")

        sb.append("## Pruebas\n\n| Prueba | Resultado | Detalle |\n|---|---|---|\n")
        for (r in s.results.filter { it.result != "no_aplica" }) {
            sb.append("| ${r.probe.title} | ${r.result.replace('_', ' ')} | ${r.detail.replace("|", "/").replace("\n", " ").take(300)} |\n")
        }
        val skipped = s.results.filter { it.result == "no_aplica" }.map { it.probe.title }
        if (skipped.isNotEmpty()) sb.append("\nNo aplicaron: ${skipped.joinToString()}.\n")

        val a = s.analysis
        if (a != null && a.frames.isNotEmpty()) {
            sb.append("\n## Mensajes por el canal de datos\n\n```\n${a.text}\n```\n")
        }

        if (marks.isNotEmpty()) {
            sb.append("\n## Marcas del usuario\n\n")
            val frames = synchronized(s.frames) { s.frames.toList() }
            for ((t, text) in marks) {
                val near = frames.filter { it.first in (t - 1000)..(t + 4000) }.map { FrameAnalyzer.hex(it.second) }
                sb.append("- ${Explorer.time(t)} **$text**" + if (near.isEmpty()) " — sin mensajes cerca\n" else " — mensajes cerca: `${near.joinToString("` `")}`\n")
            }
        }

        if (s.alerts.isNotEmpty()) {
            sb.append("\n## Alertas y bloqueos\n\n")
            s.alerts.forEach { sb.append("- $it\n") }
        }

        val k = App.knowledge.keysFor(d)
        if (k.isNotEmpty()) sb.append("\n## Guardado en el conocimiento\n\nCategorías: ${k.joinToString { "`$it`" }}\n")
        return sb.toString()
    }
}
