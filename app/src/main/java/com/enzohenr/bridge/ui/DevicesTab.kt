package com.enzohenr.bridge.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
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
import com.enzohenr.bridge.NetListen
import com.enzohenr.bridge.SharpLe661u
import com.enzohenr.bridge.TvIdentity
import com.enzohenr.bridge.TvIdentityAdapter
import com.enzohenr.bridge.looksLikeTv
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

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

    // ---------- Escuchar quién busca (solo escucha) ----------
    private val listenButton = ui.secondary("Escuchar quién busca (60 s)") { toggleListen() }
    private val listenStatus = ui.hint("")
    private val listenProgress = android.widget.ProgressBar(ui.a, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = NetListen.DEFAULT_SECONDS
        progressTintList = ColorStateList.valueOf(ui.accent)
        progressBackgroundTintList = ColorStateList.valueOf(ui.fieldColor)
        layoutParams = ui.full(6)
        visibility = View.GONE
    }
    private val listenList = ui.column()
    private val listenCard = ui.card(
        ui.title("Escuchar quién busca"),
        ui.hint("Solo escucha: no responde ni anuncia nada. Úsalo mientras le pides a Alexa que descubra dispositivos."),
        listenButton, listenStatus, listenProgress, listenList,
    )
    private val ticker = android.os.Handler(android.os.Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val was = App.netListen.running
            refreshListen()
            // Una vuelta más tras terminar, para mostrar el resultado final.
            if (was) ticker.postDelayed(this, 1000)
        }
    }

    // ---------- Mis aparatos ----------
    private val list = ui.column()

    private val filters = ui.row().apply {
        background = ui.filled(ui.fieldColor, 14)
        setPadding(ui.dp(4), 0, ui.dp(4), 0)
        layoutParams = ui.full(4).apply { bottomMargin = ui.dp(14) }
    }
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
    private val browse = ui.column(heading, filters, scanCard, netCard, listenCard, list, existingTools)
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
            val active = name == filter
            filters.addView(ui.secondary(name, if (active) ui.accent else ui.grey) {
                filter = name
                if (name != showScan) {
                    if (bt.scanning) bt.stopScan()
                    showScan = ""
                }
                refresh()
            }.apply {
                minHeight = ui.dp(48)
                minimumHeight = ui.dp(48)
                textSize = 13f
                setPadding(ui.dp(3), 0, ui.dp(3), 0)
                isSelected = active
                setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                background = InsetDrawable(
                    ripple(if (active) ui.mintSurface else Color.TRANSPARENT),
                    ui.dp(2), ui.dp(5), ui.dp(2), ui.dp(5),
                )
                layoutParams = ui.weight(0)
            })
        }
    }

    override fun onShow() = refresh()

    override fun onHide() {
        bt.stopScan()
        ticker.removeCallbacks(tick)
    }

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

    private fun toggleListen() {
        if (demo) { ui.toast("Vista de ejemplo. No se escuchó nada."); return }
        val stop = App.netListen.running
        listenButton.isEnabled = false
        if (!stop) listenStatus.text = "Abriendo la escucha…"
        Thread {
            val args = if (stop) JSONObject().put("detener", true) else JSONObject().put("s", NetListen.DEFAULT_SECONDS)
            val r = App.dispatcher.execute(Command(0, 0, "net", "listen", null, args, "escucha desde la app"))
            ui.a.runOnUiThread {
                listenButton.isEnabled = true
                if (!r.ok) {
                    listenStatus.text = "No se pudo: ${r.msg}"
                    EventLog.add("error", "Escucha: ${r.msg}")
                }
                ticker.removeCallbacks(tick)
                tick.run()
            }
        }.start()
    }

    private fun refreshListen() {
        val l = App.netListen
        val rows = l.list()
        val running = l.running
        listenButton.text = if (running) "Detener" else "Escuchar quién busca (60 s)"
        listenButton.setTextColor(if (running) ui.red else ui.accent)
        listenProgress.visibility = if (running) View.VISIBLE else View.GONE
        listenProgress.progress = NetListen.DEFAULT_SECONDS - l.secondsLeft
        when {
            running -> listenStatus.text = "Escuchando… ${l.secondsLeft} s"
            l.lastError != null -> listenStatus.text = "La escucha se cortó: ${l.lastError}"
            l.startedAt > 0 && rows.isEmpty() -> listenStatus.text = "Listo: nadie salió a buscar mientras escuchaba."
            l.startedAt > 0 -> listenStatus.text = "Listo: escuché a ${rows.map { it.ip }.distinct().size} aparato(s). Todo quedó en el Registro."
            else -> if (!listenStatus.text.startsWith("No se pudo")) listenStatus.text = ""
        }
        listenStatus.visibility = if (listenStatus.text.isEmpty()) View.GONE else View.VISIBLE
        listenList.removeAllViews()
        for (h in rows) listenList.addView(heardRow(h))
    }

    private fun heardRow(h: NetListen.Heard): View {
        val known = App.devices.get(Device.id("net", h.ip))
        val title = (known?.displayName ?: "Aparato sin nombre") + " · " + h.ip
        val times = if (h.count == 1) "1 vez" else "${h.count} veces"
        val summary = ui.column(
            ui.text(15f, bold = true, s = title),
            ui.hint("Buscó ${h.what} · $times"),
        ).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        val chevron = android.widget.ImageView(ui.a).apply {
            setImageDrawable(ui.icon(Glyph.CHEVRON, ui.grey, 16))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = LinearLayout.LayoutParams(ui.dp(16), ui.dp(20)).apply { marginStart = ui.dp(6) }
        }
        return ui.row(summary, chevron).apply {
            minimumHeight = ui.dp(52)
            setPadding(0, ui.dp(8), 0, ui.dp(8))
            isFocusable = true
            contentDescription = "$title. Buscó ${h.what}, $times"
            setOnClickListener {
                val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                AlertDialog.Builder(ui.a).setTitle(title)
                    .setMessage(
                        "Buscó: ${h.what}\n" +
                            "Tipo buscado (ST): ${h.st}\n" +
                            "Veces: ${h.count}\n" +
                            (if (h.mx.isNotBlank()) "Espera de respuesta (MX): ${h.mx} s\n" else "") +
                            (if (h.userAgent.isNotBlank()) "Programa que preguntó: ${h.userAgent}\n" else "") +
                            "Primera: ${fmt.format(Date(h.first))} · Última: ${fmt.format(Date(h.last))}\n\n" +
                            "Bridge solo escuchó: no le respondió."
                    )
                    .setPositiveButton("Cerrar", null).show()
            }
        }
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
        listenCard.visibility = netCard.visibility
        if (listenCard.visibility == View.VISIBLE) {
            refreshListen()
            if (App.netListen.running) { ticker.removeCallbacks(tick); ticker.postDelayed(tick, 1000) }
        }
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
        permission.addView(ui.secondary("Cambiar permiso") { changePermission(d.id) }.apply {
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(6) }
            minimumHeight = ui.dp(48)
        })
        val isTv = looksLikeTv(d) || App.tvIdentification.suggested(d) != null
        val advanced = ui.column(ui.hint(d.id), actions).apply {
            if (!isTv) addView(info)
            visibility = View.GONE
        }
        val identity = if (isTv) identificationCard(d, info) else View(ui.a).apply { visibility = View.GONE }
        return ui.column(remote, btKeyboardCard(d), adbCard(d), ftpCard(d), permission, identity, evidence,
            ui.primary("Explorar registro") { showCatalog(d) }.apply {
                isAllCaps = false
                compoundDrawablePadding = ui.dp(7)
                setCompoundDrawablesWithIntrinsicBounds(ui.icon(Glyph.SEARCH, ui.onAction, 18), null, null, null)
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = ui.dp(10) }
            },
            ui.card(ui.fold("Avanzado", advanced), advanced).apply { background = ui.surface(ui.card) },
        )
    }

    private fun ripple(color: Int) = RippleDrawable(
        ColorStateList.valueOf((ui.accent and 0x00ffffff) or 0x33000000),
        ui.filled(color, 10), ui.filled(Color.WHITE, 10),
    )

    private fun changePermission(id: String) {
        val current = App.devices.get(id)?.level ?: return
        val choices = ui.column().apply { setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(4)) }
        var pending = current
        val dialog = AlertDialog.Builder(ui.a).setTitle("Cambiar permiso")
            .setView(ScrollView(ui.a).apply { addView(choices) })
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Guardar") { _, _ ->
                if (pending != current && App.devices.setLevelIfUnchanged(id, current, pending)) {
                    EventLog.add("info", "Permiso: ${id} → ${pending.label}")
                } else if (pending != current) {
                    ui.toast("El permiso cambió. Vuelve a abrir el selector.")
                }
                refreshList()
            }.create()
        val options = mutableMapOf<Level, Pair<View, TextView>>()
        for (level in Level.values()) {
            val description = when (level) {
                Level.BLOQUEADO -> "Sin acceso"
                Level.ESCUCHAR -> "Solo lectura"
                Level.INTERACTUAR -> "Puede enviar órdenes"
            }
            val label = ui.column(
                ui.text(15f, if (level == Level.INTERACTUAR) ui.amber else ui.white, true, level.label),
                ui.hint(description),
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            val currentMark = ui.text(13f, levelColor(level), true)
                .apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            val option = ui.row(label, currentMark).apply {
                layoutParams = ui.full(4)
                minimumHeight = ui.dp(52)
                setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6))
                contentDescription = "${level.label}. $description" + if (level == current) ". Permiso actual" else ""
                isFocusable = true
                setOnClickListener {
                    pending = level
                    options.forEach { (item, row) -> stylePermissionOption(row.first, row.second, item, current, pending) }
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = pending != current
                }
            }
            options[level] = option to currentMark
            stylePermissionOption(option, currentMark, level, current, current)
            choices.addView(option)
        }
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false }
        dialog.show()
    }

    private fun stylePermissionOption(view: View, mark: TextView, option: Level, current: Level, pending: Level) {
        mark.text = when (option) {
            current -> "✓ Actual"
            pending -> "Por guardar"
            else -> ""
        }
        view.isSelected = option == pending
        val surface = when {
            option != pending -> ui.fieldColor
            option == Level.INTERACTUAR -> ui.amberSurface
            else -> ui.mintSurface
        }
        view.background = ripple(surface)
    }

    private fun identificationCard(d: Device, manual: View): View {
        val label = ui.title("Identificación de TV")
        val model = d.model.ifBlank { "Sin registrar" }
        val software = d.firmware.ifBlank { "Sin registrar" }
        val card = ui.card(label, ui.hint("Modelo registrado: $model"), ui.hint("Software registrado: $software"))
        val adapter = App.tvIdentification.suggested(d)
        val canQuery = d.transport == "net" && App.tvIdentification.adapters.isNotEmpty()
        if (canQuery) {
            val button = ui.secondary(if (adapter == null) "Elegir familia para consultar" else "Consultar modelo y software") {
                if (App.devices.level(d.id) != Level.INTERACTUAR) {
                    ui.toast("Elige «Interactuar» en Permiso para enviar la consulta de lectura.")
                } else if (adapter != null) {
                    queryIdentification(d, adapter, false)
                } else {
                    val adapters = App.tvIdentification.adapters
                    AlertDialog.Builder(ui.a).setTitle("¿De qué familia es tu TV?")
                        .setItems(adapters.map { it.label }.toTypedArray()) { _, index ->
                            val choice = adapters[index]
                            AlertDialog.Builder(ui.a).setTitle(choice.label)
                                .setMessage("Confirma si tu TV es de esta familia. Bridge solo pedirá el modelo y la versión de software.")
                                .setNegativeButton("Cancelar", null)
                                .setPositiveButton("Consultar") { _, _ -> queryIdentification(d, choice, true) }.show()
                        }.setNegativeButton("Mi familia no aparece") { _, _ ->
                            ui.toast("Puedes registrar el modelo a mano en esta ficha.")
                        }.show()
                }
            }.apply {
                minimumHeight = ui.dp(48)
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(6) }
            }
            card.addView(button)
        }
        manual.visibility = View.GONE
        card.addView(ui.fold("Editar identificación a mano", manual))
        card.addView(manual)
        return card
    }

    private fun queryIdentification(d: Device, adapter: TvIdentityAdapter, confirmedFamily: Boolean) {
        val requested = AtomicBoolean(true)
        val loading = AlertDialog.Builder(ui.a).setTitle("Consultando TV")
            .setMessage("Solo modelo y versión de software.")
            .setNegativeButton("Cerrar", null).create()
        loading.setOnDismissListener { requested.set(false) }
        loading.show()
        Thread {
            val result = App.tvIdentification.identify(d.id, adapter.id, confirmedFamily, requested::get)
            ui.a.runOnUiThread {
                if (!loading.isShowing || ui.a.isFinishing || ui.a.isDestroyed) return@runOnUiThread
                loading.dismiss()
                if (selected != d.id || demo || App.devices.get(d.id) !== d) return@runOnUiThread
                val value = result.value
                if (value == null) ui.toast(result.failure?.message ?: "No se pudo identificar la TV.")
                else confirmIdentification(d, value)
            }
        }.start()
    }

    private fun confirmIdentification(d: Device, value: TvIdentity) {
        val candidate = Device(d.id, d.name, d.level, d.firstSeen, d.lastSeen, d.kind, value.vendor, value.model)
        val profile = App.tvRemote.profile(candidate)
        val hint = if (profile == null) "No hay perfil de mando verificado para este modelo."
            else "Perfil disponible: ${profile.brand} ${profile.family}."
        val sw = value.firmware ?: "La TV no lo informó; se conserva el dato registrado."
        AlertDialog.Builder(ui.a).setTitle("Datos obtenidos de la TV")
            .setMessage("Modelo: ${value.model}\nSoftware: $sw\n\n$hint No cambia el permiso del aparato.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Guardar") { _, _ ->
                if (App.devices.get(d.id) === d) {
                    App.devices.setInfo(d.id, vendor = value.vendor, model = value.model, firmware = value.firmware)
                    refreshList()
                }
            }.show()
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

    /** Depuración por red (0.11.0): interruptor propio por aparato, apagado por defecto. */
    private fun adbCard(d: Device): View {
        if (demo || d.transport != "net") return View(ui.a).apply { visibility = View.GONE }
        val on = App.adb.enabled(d.id)
        val active = App.adb.status(d.id) == com.enzohenr.bridge.AdbHost.Status.CONNECTED
        val sw = android.widget.Switch(ui.a).apply {
            text = "Depuración por red (Android)"
            setTextColor(ui.white)
            isChecked = on
            setOnCheckedChangeListener { _, value ->
                if (value) { App.adb.setEnabled(d.id, true); refreshList() }
                else if (App.adb.status(d.id) == com.enzohenr.bridge.AdbHost.Status.CONNECTED && d.level == Level.INTERACTUAR) {
                    AlertDialog.Builder(ui.a).setTitle("¿Apagar la depuración de ${d.displayName}?")
                        .setMessage("Bridge corta su conexión. El aparato puede seguir con la depuración abierta para otros en el Wi-Fi. " +
                            "¿Quieres también cerrarla en el aparato? Para volver a abrirla habrá que activarla a mano en él.")
                        .setNegativeButton("Solo cortar Bridge") { _, _ -> App.adb.setEnabled(d.id, false); refreshList() }
                        .setPositiveButton("Cerrarla también en el aparato") { _, _ ->
                            kotlin.concurrent.thread(name = "adb-cerrar") {
                                val r = App.adb.closeOnDevice(d.id)
                                App.adb.setEnabled(d.id, false)
                                ui.a.runOnUiThread { ui.toast(r.message); refreshList() }
                            }
                        }.setCancelable(false).show()
                } else { App.adb.setEnabled(d.id, false); refreshList() }
            }
        }
        val hint = when {
            !on -> "Apagado. Sirve para aparatos Android con la depuración activada: ver apps y carpetas (Escuchar), y mandar teclas o instalar (Interactuar)."
            active -> "● Conectado: la depuración está abierta. Córtala cuando termines."
            else -> "Encendido, sin conexión."
        }
        val card = ui.card(ui.title("Depuración por red"), sw, ui.hint(hint).apply { if (active) setTextColor(ui.red) })
        if (on) card.addView(ui.secondary("Abrir depuración") { AdbDialog(ui, d).show() }.apply {
            isAllCaps = false
            minHeight = ui.dp(48); minimumHeight = ui.dp(48)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(6) }
        })
        return card
    }

    /** Explorador FTP (0.12.0): interruptor propio por aparato, apagado por defecto. */
    private fun ftpCard(d: Device): View {
        if (demo || d.transport != "net") return View(ui.a).apply { visibility = View.GONE }
        val on = App.ftp.enabled(d.id)
        val sw = android.widget.Switch(ui.a).apply {
            text = "Explorador FTP"
            setTextColor(ui.white)
            isChecked = on
            setOnCheckedChangeListener { _, value -> App.ftp.setEnabled(d.id, value); refreshList() }
        }
        val hint = when {
            !on -> "Apagado. Para aparatos que comparten sus carpetas por FTP: ver y descargar (Escuchar), y subir, renombrar o borrar (Interactuar)."
            App.ftp.connected(d.id) -> "● Conectado. Córtalo al terminar y detén el servicio en el aparato."
            else -> "Encendido, sin conexión. La clave se escribe al conectar y no se guarda."
        }
        val card = ui.card(ui.title("Explorador FTP"), sw, ui.hint(hint).apply { if (App.ftp.connected(d.id)) setTextColor(ui.red) })
        if (on) card.addView(ui.secondary("Abrir explorador") { FtpDialog(ui, d).show() }.apply {
            isAllCaps = false
            minHeight = ui.dp(48); minimumHeight = ui.dp(48)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(6) }
        })
        return card
    }

    /** Teclado y mouse Bluetooth (0.10.0): para proyectores o TV Android sin control. */
    private fun btKeyboardCard(d: Device): View {
        if (demo || !looksLikeTv(d)) return View(ui.a).apply { visibility = View.GONE }
        val hint = if (d.level != Level.INTERACTUAR) "Activa Interactuar en Permiso para usar las teclas."
        else "El celular se empareja por Bluetooth como teclado y mouse: flechas, OK, Atrás, Inicio, volumen y touchpad."
        return ui.card(ui.title("Control por Bluetooth"), ui.hint(hint), ui.secondary("Abrir teclado y mouse") {
            BtKeyboardDialog(ui, d).show()
        }.apply {
            isAllCaps = false
            minHeight = ui.dp(48); minimumHeight = ui.dp(48)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(6) }
        })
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
