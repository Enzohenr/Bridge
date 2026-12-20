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
import com.enzohenr.bridge.SharpLe661u
import com.enzohenr.bridge.looksLikeTv
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Aparatos: buscar cercanos / emparejar, y la lista de aparatos conocidos.
 * La lista es compacta: solo el aparato elegido muestra sus opciones.
 */
class DevicesTab(
    private val ui: Ui,
    private val openExplore: () -> Unit,
    private val scrollToTop: () -> Unit,
) : Tab {
    override val title = "Aparatos"

    private var selected: String? = null
    private var demo = false
    private var filter = "Todos"
    private var showScan = ""
    private val examples = listOf(
        Device("net:demo-sharp", "TV Sharp · ejemplo", Level.INTERACTUAR, 0, 3, "Televisor", "Sharp", "AQUOS", "Ejemplo"),
        Device("net:demo-roku", "Roku · ejemplo", Level.ESCUCHAR, 0, 2, "Video"),
        Device("rfcomm:demo-speaker", "Parlante · ejemplo", Level.BLOQUEADO, 0, 1, "Audio"),
    )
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

    private val filters = ui.row()
    private val heading = ui.row(
        ui.text(29f, bold = true, s = "Aparatos").apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        },
        ui.primary("Buscar") { chooseSearch() }.apply {
            isAllCaps = false
            compoundDrawablePadding = ui.dp(6)
            setCompoundDrawablesWithIntrinsicBounds(ui.icon(Glyph.SEARCH, ui.onAction, 18), null, null, null)
            layoutParams = LinearLayout.LayoutParams(-2, -2)
        },
    ).apply { setPadding(0, ui.dp(3), 0, ui.dp(8)) }
    private val detailPage = ui.column()
    private val existingTools = ui.link("Herramientas existentes", openExplore)
    private val browse = ui.column(heading, filters, scanCard, netCard, list, existingTools)
    private val modeHint = ui.hint("Vista de ejemplo · sin conexión ni cambios de permisos")
    private val demoButton = ui.secondary("Probar con ejemplos") {
        if (bt.scanning) bt.stopScan()
        demo = !demo
        filter = "Todos"
        showScan = ""
        selected = null
        refresh()
        scrollToTop()
    }.apply { layoutParams = LinearLayout.LayoutParams(-2, -2) }
    override val view: View = ui.column(modeHint, browse, detailPage, demoButton)

    fun back(): Boolean {
        if (selected == null) return false
        selected = null
        refresh()
        scrollToTop()
        return true
    }

    private fun chooseSearch() {
        if (demo) {
            ui.toast("Estos aparatos son ejemplos. No se inició ninguna búsqueda.")
            return
        }
        AlertDialog.Builder(ui.a).setTitle("Buscar aparatos")
            .setItems(arrayOf("Wi-Fi", "Bluetooth")) { _, which ->
                if (which == 0 && bt.scanning) bt.stopScan()
                showScan = if (which == 0) "Wi-Fi" else "Bluetooth"
                filter = showScan
                if (which == 0) netScan() else if (!bt.scanning) toggleScan()
                refresh()
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun refreshFilters() {
        filters.removeAllViews()
        for (name in listOf("Todos", "Wi-Fi", "Bluetooth")) {
            filters.addView(ui.chip(name, ui.accent, name == filter) {
                filter = name
                if (name != showScan) {
                    if (bt.scanning) bt.stopScan()
                    showScan = ""
                }
                refresh()
            }.apply {
                minHeight = ui.dp(48)
                minimumHeight = ui.dp(48)
                layoutParams = ui.weight(6, 5)
            })
        }
    }

    override fun onShow() = refresh()

    override fun onHide() = bt.stopScan()

    override fun close() = bt.close()

    override fun refresh() {
        refreshScan()
        refreshList()
        refreshFilters()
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
        val all = (if (demo) examples else App.devices.all()).filter {
            filter == "Todos" || (filter == "Wi-Fi" && it.transport == "net") ||
                (filter == "Bluetooth" && it.transport in setOf("rfcomm", "ble"))
        }
        for (d in all) connected[d.id] = if (!demo && d.transport == "rfcomm") BtLocal.isConnected(ui.a, d.address) else null
        val active = all.firstOrNull { it.id == selected }
        if (active == null) selected = null
        detailPage.removeAllViews()
        browse.visibility = if (active == null) View.VISIBLE else View.GONE
        detailPage.visibility = if (active == null) View.GONE else View.VISIBLE
        demoButton.visibility = if (active == null) View.VISIBLE else View.GONE
        demoButton.text = if (demo) "Salir de la vista de ejemplo" else "Probar con ejemplos"
        modeHint.visibility = if (demo) View.VISIBLE else View.GONE
        existingTools.visibility = if (demo) View.GONE else View.VISIBLE
        scanCard.visibility = if (!demo && showScan == "Bluetooth") View.VISIBLE else View.GONE
        netCard.visibility = if (!demo && showScan == "Wi-Fi") View.VISIBLE else View.GONE
        if (active != null) {
            detailPage.addView(ui.secondary("‹  Aparatos") { back() }.apply { layoutParams = LinearLayout.LayoutParams(-2, -2) })
            val headerInfo = ui.column(
                ui.text(23f, bold = true, s = displayName(active)),
                ui.hint(status(active, connected[active.id] == true)),
            ).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
            val renameButton = ui.secondary("Renombrar") { rename(active) }.apply {
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(8) }
                minHeight = ui.dp(48)
                minimumHeight = ui.dp(48)
            }
            detailPage.addView(ui.card(ui.row(ui.iconTile(glyphFor(active), 62, 34), headerInfo), renameButton).apply {
                background = ui.surface(ui.mintSurface)
                (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(8)
            })
            detailPage.addView(detail(active))
            return
        }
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

    private fun glyphFor(d: Device) = when {
        listOf("tele", "tv", "sharp").any { d.displayName.contains(it, ignoreCase = true) } -> Glyph.SCREEN
        listOf("audio", "parlante", "spotify").any { d.kind.contains(it, true) || d.displayName.contains(it, true) } -> Glyph.AUDIO
        else -> Glyph.PLAYER
    }

    private fun permissionBadge(level: Level) = ui.text(12f, levelColor(level), bold = true, s = level.label).apply {
        background = ui.filled(when (level) {
            Level.ESCUCHAR -> ui.mintSurface
            Level.INTERACTUAR -> ui.amberSurface
            Level.BLOQUEADO -> ui.fieldColor
        }, 15)
        setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4))
    }

    private fun item(d: Device, isConnected: Boolean): View {
        val summary = ui.column(
            ui.text(17f, bold = true, s = displayName(d)),
            ui.hint(status(d, isConnected)),
        ).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.dp(6) } }
        val chevron = android.widget.ImageView(ui.a).apply {
            setImageDrawable(ui.icon(Glyph.CHEVRON, ui.grey, 16))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = LinearLayout.LayoutParams(ui.dp(16), ui.dp(20)).apply { marginStart = ui.dp(6) }
        }
        return ui.card(ui.row(ui.iconTile(glyphFor(d)), summary, permissionBadge(d.level), chevron)).apply {
            background = ui.surface(ui.card)
            minimumHeight = ui.dp(76)
            isFocusable = true
            setOnClickListener {
                selected = d.id
                refreshList()
                scrollToTop()
            }
        }
    }

    private fun displayName(d: Device) = d.displayName

    private fun status(d: Device, connected: Boolean): String {
        val transport = when (d.transport) { "net" -> "Wi-Fi"; "rfcomm", "ble" -> "Bluetooth"; else -> "Local" }
        return "$transport · " + if (connected) "Conectado" else if (demo) "Detección de ejemplo" else "Visto anteriormente"
    }

    private fun detail(d: Device): View {
        val findings = if (demo && d.id == "net:demo-sharp") listOf(
            DeviceEvidence.Finding("Modelo y versión", "Consultado"),
            DeviceEvidence.Finding("Volumen", "Orden aceptada"),
        ) else if (demo) emptyList() else DeviceEvidence.summarize(
            runCatching { App.catalog.entries(d.id, 60) }.getOrDefault(emptyList()),
        )
        val evidence = ui.card(ui.text(19f, bold = true, s = "Lo que ya sabemos")).apply {
            background = ui.surface(ui.card)
            if (findings.isEmpty()) addView(ui.hint("Todavía no hay resultados confirmados para mostrar."))
            findings.forEach { finding ->
                addView(ui.row(
                    ui.iconTile(Glyph.CHECK, 34, 18),
                    ui.column(ui.text(15f, bold = true, s = finding.label), ui.hint(finding.state)),
                ).apply { setPadding(0, ui.dp(9), 0, ui.dp(5)) })
            }
        }
        val permissionTitle = ui.text(16f, bold = true, s = "Permiso").apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val permission = ui.card(ui.row(ui.iconTile(Glyph.PERMISSION, 34, 19), permissionTitle, permissionBadge(d.level))).apply {
            background = ui.surface(ui.card)
        }
        val remote = remoteCard(d)
        if (demo) return ui.column(remote, permission, evidence,
            ui.secondary("Explorar registro") { ui.toast("Vista de ejemplo. No se conecta al aparato.") }
                .apply { layoutParams = LinearLayout.LayoutParams(-2, -2) },
        )
        val levels = ui.column()
        for (lv in Level.values()) {
            levels.addView(ui.chip(lv.label, levelColor(lv), d.level == lv) {
                if (d.level != lv) {
                    App.devices.setLevel(d.id, lv)
                    EventLog.add("info", "Permiso: ${d.id} → ${lv.label}")
                    refreshList()
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(-2, -2)
                minHeight = ui.dp(48)
                minimumHeight = ui.dp(48) })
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
                refreshList()
            },
        )
        val actions = ui.column(
            ui.link("Compartir") { shareCatalog(d) },
            ui.link("Olvidar") { forget(d) },
        )
        levels.visibility = View.GONE
        permission.addView(ui.fold("Cambiar permiso", levels))
        permission.addView(levels)
        val advanced = ui.column(ui.hint(d.id), actions, info).apply { visibility = View.GONE }
        return ui.column(remote, permission, evidence,
            ui.primary("Explorar registro") { showCatalog(d) }.apply {
                isAllCaps = false
                compoundDrawablePadding = ui.dp(7)
                setCompoundDrawablesWithIntrinsicBounds(ui.icon(Glyph.SEARCH, ui.onAction, 18), null, null, null)
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = ui.dp(10) }
            },
            ui.card(ui.fold("Avanzado", advanced), advanced).apply { background = ui.surface(ui.card) },
        )
    }

    private fun remoteCard(d: Device): View {
        val profile = if (demo && d.id == "net:demo-sharp") SharpLe661u else if (demo) null else App.tvRemote.profile(d)
        if (profile == null && !looksLikeTv(d)) return View(ui.a).apply { visibility = View.GONE }
        val hint = when {
            d.transport != "net" -> "Este mando funciona por Wi-Fi. Busca la ficha Wi-Fi de tu TV."
            profile == null -> "Elige un perfil que coincida con tu TV. No necesitas escribir el modelo."
            demo -> "Prueba el diseño sin conectarte al aparato."
            d.level != Level.INTERACTUAR -> "Activa Interactuar en Permiso para usar las teclas."
            else -> profile.brand + " · " + profile.family + " · por Wi-Fi"
        }
        val card = ui.card(ui.title("Control remoto"), ui.hint(hint))
        if (profile != null || (d.transport == "net" && !demo)) {
            card.addView(ui.secondary(if (profile != null) "Abrir control" else "Elegir perfil") {
                if (profile != null) TvRemoteDialog(ui, d, profile, demo).show()
                else chooseTvProfile(d)
            }.apply {
                isAllCaps = false
                minHeight = ui.dp(48)
                minimumHeight = ui.dp(48)
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(6) }
            })
        }
        return card
    }

    private fun chooseTvProfile(d: Device) {
        val profiles = App.tvRemote.profiles()
        val choices = (profiles.map { "${it.brand} · ${it.family} (${it.modelLabel})" } + "Mi modelo no aparece").toTypedArray()
        AlertDialog.Builder(ui.a).setTitle("Elige el perfil de tu TV")
            .setItems(choices) { _, index ->
                val profile = profiles.getOrNull(index)
                if (profile == null) {
                    ui.toast("Todavía no hay control compatible para este modelo.")
                } else {
                    AlertDialog.Builder(ui.a).setTitle("¿Es tu ${profile.brand} ${profile.modelLabel}?")
                        .setMessage("Se guardará este modelo en «${d.displayName}». No se enviará ninguna orden ni cambiará su permiso.")
                        .setNegativeButton("Cancelar", null)
                        .setPositiveButton("Guardar perfil") { _, _ ->
                            App.devices.setInfo(d.id, vendor = profile.brand, model = profile.modelLabel)
                            refreshList()
                        }.show()
                }
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun rename(d: Device) {
        val detected = d.name.ifBlank { "Sin nombre detectado" }
        val field = ui.field(d.alias, "Ej. Tele del living")
        field.setSelection(field.text.length)
        val layout = ui.column(
            ui.hint("Nombre detectado: $detected"),
            ui.label("Alias en Bridge (hasta ${Device.MAX_ALIAS_CODE_POINTS} caracteres)"),
            field,
        ).apply { setPadding(ui.dp(24), ui.dp(8), ui.dp(24), 0) }

        fun save(value: String) {
            if (demo) d.alias = Device.cleanAlias(value) else if (!App.devices.setAlias(d.id, value)) {
                ui.toast("Ese aparato ya no está en Bridge.")
            }
            refreshList()
        }

        val dialog = AlertDialog.Builder(ui.a)
            .setTitle("Renombrar aparato")
            .setView(layout)
            .setPositiveButton("Guardar") { _, _ -> save(field.text.toString()) }
            .setNegativeButton("Cancelar", null)
        if (d.alias.isNotEmpty()) dialog.setNeutralButton("Restaurar nombre") { _, _ -> save("") }
        dialog.show()
    }

    private fun forget(d: Device) {
        AlertDialog.Builder(ui.a)
            .setTitle("Olvidar ${displayName(d)}")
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
            .setTitle("Catálogo: ${displayName(d)}")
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
