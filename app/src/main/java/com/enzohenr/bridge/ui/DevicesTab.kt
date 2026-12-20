package com.enzohenr.bridge.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.provider.Settings as AndroidSettings
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.enzohenr.bridge.App
import com.enzohenr.bridge.BtLocal
import com.enzohenr.bridge.Command
import com.enzohenr.bridge.Device
import com.enzohenr.bridge.EventLog
import com.enzohenr.bridge.Level
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Aparatos: buscar cercanos / emparejar, y la lista de aparatos conocidos.
 * La lista es compacta: solo el aparato elegido muestra sus opciones.
 */
class DevicesTab(private val ui: Ui, private val openExplore: () -> Unit) : Tab {
    override val title = "Aparatos"

    private var selected: String? = null
    private val bt = BtLocal(ui.a) { ui.a.runOnUiThread { refreshScan() } }

    // ---------- Buscar cercanos ----------
    private val scanButton = ui.secondary("Buscar aparatos cercanos") { toggleScan() }
    private val scanStatus = ui.hint("")
    private val scanList = ui.column()
    private val scanCard = ui.card(
        ui.title("Buscar cercanos"),
        ui.hint("Encuentra aparatos Bluetooth cerca, empareja los nuevos y agrégalos a Bridge."),
        scanButton, scanStatus, scanList,
        ui.link("Abrir Bluetooth de Android (para conectar audio)") {
            ui.a.startActivity(Intent(AndroidSettings.ACTION_BLUETOOTH_SETTINGS))
        },
    )

    // ---------- Buscar en el Wi-Fi ----------
    private var netBusy = false
    private val netButton = ui.secondary("Buscar en el Wi-Fi") { netScan() }
    private val netStatus = ui.hint("")
    private val netCard = ui.card(
        ui.title("Buscar en el Wi-Fi"),
        ui.hint("Escucha lo que se anuncia en tu red (TV, parlantes, impresora, router). Solo escucha: no les envía nada. " +
            "Los que aparecen quedan abajo como Bloqueado."),
        netButton, netStatus,
    )

    // ---------- Mis aparatos ----------
    private val list = ui.column()

    override val view: View = ui.column(
        scanCard,
        netCard,
        ui.card(
            ui.title("Mis aparatos"),
            ui.hint("Toca un aparato para ver sus opciones. Todo aparato nuevo parte Bloqueado."),
            list,
            ui.link("Explorar un aparato", openExplore),
        ),
    )

    override fun onShow() = refresh()

    override fun onHide() = bt.stopScan()

    override fun close() = bt.close()

    override fun refresh() {
        refreshScan()
        refreshList()
    }

    // ---------- búsqueda ----------

    private fun toggleScan() {
        if (bt.scanning) {
            bt.stopScan()
        } else {
            bt.startScan()?.let { ui.toast(it) }
        }
        refreshScan()
    }

    private fun refreshScan() {
        scanButton.text = if (bt.scanning) "Detener búsqueda" else "Buscar aparatos cercanos"
        scanStatus.text = when {
            bt.scanning -> "Buscando… (${bt.items.size} encontrados)"
            bt.items.isEmpty() -> ""
            else -> "${bt.items.size} aparato(s)"
        }
        scanList.removeAllViews()
        val items = bt.items.values.sortedWith(compareByDescending<BtLocal.Item> { it.rssi ?: -999 })
        for (it in items) {
            val inBridge = App.devices.get("rfcomm:${it.address}") != null
            val name = ui.text(15f, bold = true, s = it.name.ifBlank { it.address })
            val sub = ui.hint(
                listOfNotNull(
                    it.kind.takeIf { k -> k.isNotBlank() },
                    if (it.bonded) "emparejado" else "no emparejado",
                    it.rssi?.let { r -> "señal ${signal(r)}" },
                ).joinToString(" · ")
            )
            val action = when {
                !it.bonded -> ui.link("Emparejar") { ui.toast(bt.pair(it.address)) }
                !inBridge -> ui.link("Agregar a Bridge") {
                    App.devices.seen("rfcomm:${it.address}", it.name, it.kind)
                    EventLog.add("info", "Agregado a Bridge: ${it.name.ifBlank { it.address }} (Bloqueado)")
                    refresh()
                }
                else -> ui.hint("ya está en Bridge").apply { setPadding(0, ui.dp(10), 0, ui.dp(6)) }
            }
            scanList.addView(ui.column(name, sub, action).apply { setPadding(0, ui.dp(10), 0, 0) })
        }
    }

    private fun netScan() {
        if (netBusy) return
        netBusy = true
        netButton.isEnabled = false
        netStatus.text = "Buscando en el Wi-Fi… (unos 5 s)"
        Thread {
            val r = App.dispatcher.execute(Command(0, 0, "net", "discover", null, JSONObject().put("ms", 5000), "búsqueda desde la app"))
            ui.a.runOnUiThread {
                netBusy = false
                netButton.isEnabled = true
                netStatus.text = if (r.ok) (r.msg ?: "Listo") else "No se pudo: ${r.msg}"
                EventLog.add("info", "Búsqueda en el Wi-Fi: ${r.msg}")
                refreshList()
            }
        }.start()
    }

    private fun signal(rssi: Int) = when {
        rssi >= -60 -> "fuerte"
        rssi >= -75 -> "media"
        else -> "débil"
    }

    // ---------- lista ----------

    private fun refreshList() {
        list.removeAllViews()
        val connected = HashMap<String, Boolean?>()
        val all = App.devices.all()
        for (d in all) connected[d.id] = if (d.transport == "rfcomm") BtLocal.isConnected(ui.a, d.address) else null
        val sorted = all.sortedWith(
            compareByDescending<Device> { connected[it.id] == true }
                .thenByDescending { it.level.ordinal }
                .thenByDescending { it.lastSeen }
        )
        if (sorted.isEmpty()) {
            list.addView(ui.hint("Todavía no hay aparatos. Búscalos arriba o aparecen cuando Claude los nombra."))
            return
        }
        for (d in sorted) list.addView(item(d, connected[d.id] == true))
    }

    private fun levelColor(l: Level) = when (l) {
        Level.BLOQUEADO -> ui.grey
        Level.ESCUCHAR -> ui.accent
        Level.INTERACTUAR -> ui.amber
    }

    private fun item(d: Device, isConnected: Boolean): View {
        val open = selected == d.id
        val dot = if (isConnected) "● " else ""
        val head = ui.row(
            ui.text(16f, if (isConnected) ui.accent else ui.white, bold = true, s = dot + d.name.ifBlank { d.address }).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            },
            ui.text(13f, levelColor(d.level), bold = true, s = d.level.label),
        )
        val sub = ui.hint(listOf(d.kind.ifBlank { "tipo desconocido" }, d.transport, if (isConnected) "conectado" else "").filter { it.isNotBlank() }.joinToString(" · "))
        val box = ui.column(head, sub).apply {
            setPadding(0, ui.dp(12), 0, ui.dp(8))
            setOnClickListener {
                selected = if (open) null else d.id
                refreshList()
            }
        }
        if (open) box.addView(detail(d))
        return box
    }

    private fun detail(d: Device): View {
        val levels = ui.row()
        for (lv in Level.values()) {
            levels.addView(ui.chip(lv.label, levelColor(lv), d.level == lv) {
                if (d.level != lv) {
                    App.devices.setLevel(d.id, lv)
                    EventLog.add("info", "Permiso: ${d.id} → ${lv.label}")
                    refreshList()
                }
            }.apply { layoutParams = ui.weight(8, if (lv != Level.INTERACTUAR) 6 else 0) })
        }
        val vendor = ui.field(d.vendor, "fabricante")
        val model = ui.field(d.model, "modelo")
        val fw = ui.field(d.firmware, "firmware (si se conoce)")
        val info = ui.column(
            ui.label("Identificación (sirve para reutilizar lo aprendido con aparatos parecidos)"),
            vendor, model, fw,
            ui.secondary("Guardar identificación") {
                App.devices.setInfo(d.id, vendor.text.toString(), model.text.toString(), fw.text.toString())
                ui.toast("Guardado")
            },
        )
        val actions = ui.row(
            ui.link("Ver catálogo (${App.catalog.count(d.id)})") { showCatalog(d) },
            ui.link("Compartir") { shareCatalog(d) },
            ui.link("Olvidar") { forget(d) },
        )
        return ui.column(
            ui.hint(d.id).apply { setPadding(0, ui.dp(4), 0, 0) },
            levels, actions, info,
        ).apply { setPadding(0, 0, 0, ui.dp(8)) }
    }

    private fun forget(d: Device) {
        AlertDialog.Builder(ui.a)
            .setTitle("Olvidar ${d.name.ifBlank { d.id }}")
            .setMessage("Se quita de la lista de Bridge y vuelve a Bloqueado si aparece de nuevo. Su catálogo se conserva. No se desempareja del celular.")
            .setPositiveButton("Olvidar") { _, _ ->
                App.devices.forget(d.id)
                EventLog.add("info", "Olvidado: ${d.id}")
                selected = null
                refreshList()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showCatalog(d: Device) {
        val fmt = SimpleDateFormat("dd-MM HH:mm:ss", Locale.US)
        val lines = App.catalog.entries(d.id, 100).asReversed().joinToString("\n\n") { e ->
            fmt.format(Date(e.optLong("ts"))) + "  " + e.optString("tipo") + " · " + e.optString("op") +
                " → " + e.optString("code") +
                (if (e.has("nota")) "\n  nota: " + e.optString("nota") else "") +
                (if ((e.optJSONObject("args")?.length() ?: 0) > 0) "\n  args: " + e.optString("args") else "") +
                (if (e.has("data")) "\n  " + e.optString("data").take(300) else "")
        }.ifEmpty { "(vacío)" }
        val tv = TextView(ui.a).apply {
            text = lines
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8))
        }
        AlertDialog.Builder(ui.a)
            .setTitle("Catálogo: ${d.name.ifBlank { d.id }}")
            .setView(ScrollView(ui.a).apply { addView(tv) })
            .setPositiveButton("Cerrar", null)
            .show()
    }

    private fun shareCatalog(d: Device) {
        val body = App.catalog.entries(d.id, 500).joinToString("\n") { it.toString() }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Catálogo Bridge: ${d.id}")
            putExtra(Intent.EXTRA_TEXT, d.toJson().toString() + "\n" + body.take(200_000))
        }
        ui.a.startActivity(Intent.createChooser(send, "Compartir catálogo"))
    }
}
