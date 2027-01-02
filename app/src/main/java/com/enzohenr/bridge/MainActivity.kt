package com.enzohenr.bridge

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.enzohenr.bridge.ui.DevicesTab
import com.enzohenr.bridge.ui.ExploreTab
import com.enzohenr.bridge.ui.HomeTab
import com.enzohenr.bridge.ui.Glyph
import com.enzohenr.bridge.ui.LogTab
import com.enzohenr.bridge.ui.SettingsTab
import com.enzohenr.bridge.ui.Tab
import com.enzohenr.bridge.ui.TvFolder
import com.enzohenr.bridge.ui.Ui

/** Pantalla principal: encabezado, barra de pestañas y el contenido de la pestaña elegida. */
class MainActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var settings: Settings
    private lateinit var tabs: List<Tab>
    private val tabButtons = LinkedHashMap<Int, TextView>()
    private lateinit var bridgeStatus: TextView
    private lateinit var stopButton: View
    private lateinit var home: HomeTab

    private companion object {
        const val HOME = 0
        const val DEVICES = 1
        const val EXPLORE = 2
        const val LOG = 3
        const val SETTINGS = 4
    }
    private lateinit var content: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var subpageBack: View
    private var current = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        settings = Settings(this)
        val theme = settings.theme
        setTheme(when (theme) {
            BridgeTheme.MINT -> R.style.Theme_Bridge_Dark
            BridgeTheme.ICE -> R.style.Theme_Bridge_Ice
            BridgeTheme.LAVENDER -> R.style.Theme_Bridge_Lavender
            BridgeTheme.OLIVE -> R.style.Theme_Bridge_Olive
            BridgeTheme.RED -> R.style.Theme_Bridge_Red
            BridgeTheme.NAVBIE -> R.style.Theme_Bridge_NavBie
        })
        super.onCreate(savedInstanceState)
        App.init(this)
        ui = Ui(this, theme)
        // El puente solo se enciende con el botón: si el servicio no corre (tras actualizar o reiniciar), queda apagado.
        if (savedInstanceState == null && settings.on && !BridgeService.running) settings.on = false

        home = HomeTab(ui, settings) { select(SETTINGS) }
        tabs = listOf(
            home,
            DevicesTab(ui, { select(EXPLORE) }, { scroll.scrollTo(0, 0) }),
            ExploreTab(ui) { if (current != EXPLORE) select(EXPLORE) else scroll.smoothScrollTo(0, 0) },
            LogTab(ui),
            SettingsTab(ui, settings) { selected ->
                if (App.explorer?.running == true) {
                    ui.toast("Detén la exploración local antes de cambiar el tema.")
                } else if (selected != settings.theme) {
                    settings.theme = selected
                    recreate()
                }
            },
        )

        bridgeStatus = ui.hint("").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        stopButton = ui.outline("Cortar todo", ui.red) {
            home.cutAll()
            updateBridgeStatus()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(-2, -2)
            minHeight = ui.dp(48)
            minimumHeight = ui.dp(48)
        }
        val brand = ui.row(
            ui.iconTile(Glyph.BRIDGE, 38, 23),
            ui.text(26f, ui.white, bold = true, s = "Bridge"),
            ui.text(12f, ui.grey, s = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()?.let { "  $it" } ?: "").apply {
                contentDescription = "Versión"
            },
        ).apply { setPadding(0, 0, 0, ui.dp(8)); gravity = Gravity.CENTER_VERTICAL }
        bridgeStatus.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        val livePanel = ui.row(bridgeStatus, stopButton).apply {
            background = ui.surface(ui.card)
            setPadding(ui.dp(12), ui.dp(2), ui.dp(6), ui.dp(2))
            minimumHeight = ui.dp(50)
        }
        val header = ui.column(brand, livePanel).apply {
            setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(12))
        }
        val bar = ui.row().apply {
            setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6))
            setBackgroundColor(ui.card)
        }
        for (i in listOf(HOME, DEVICES, LOG, SETTINGS)) {
            val b = ui.text(12f, ui.grey, bold = true, s = tabs[i].title).apply {
                gravity = Gravity.CENTER
                minHeight = ui.dp(52)
                setPadding(ui.dp(2), ui.dp(4), ui.dp(2), ui.dp(4))
                isFocusable = true
                setOnClickListener { select(i) }
            }
            tabButtons[i] = b
            bar.addView(b, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = ui.dp(2) })
        }

        content = FrameLayout(this).apply { setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(24)) }
        scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            addView(content)
        }
        val backFromExplore = ui.secondary("Volver a Aparatos") { select(DEVICES) }.apply {
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = ui.dp(16) }
            visibility = View.GONE
        }
        subpageBack = backFromExplore
        val root = ui.column(header, backFromExplore, scroll, bar).apply {
            setBackgroundColor(ui.bg)
            // Respeta las barras de Android también con navegación por gestos.
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(b.left, b.top, b.right, b.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
                }
                insets
            }
        }
        setContentView(root)
        val restoredTab = savedInstanceState?.getInt("ui_tab", SETTINGS)
        select(restoredTab?.takeIf { it in tabs.indices } ?: if (settings.hasToken) HOME else SETTINGS)
        if (savedInstanceState != null) return
        handleShared(intent)

        // Permisos de Android: notificaciones y "Dispositivos cercanos" (Bluetooth)
        val wanted = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT >= 31) {
            wanted += Manifest.permission.BLUETOOTH_CONNECT
            wanted += Manifest.permission.BLUETOOTH_SCAN
        }
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShared(intent)
    }

    /** «Compartir con Bridge» desde otra app: copia lo elegido a la Carpeta para la TV. */
    @Suppress("DEPRECATION")
    private fun handleShared(i: Intent?) {
        val uris = when (i?.action) {
            Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            else -> return
        }
        if (uris.isEmpty()) { ui.toast("No llegó ningún archivo"); return }
        importUris(uris)
    }

    @Deprecated("Selector de archivos de la Carpeta para la TV")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (com.enzohenr.bridge.ui.Picks.deliver(requestCode, resultCode == RESULT_OK, data?.data)) return
        if (requestCode == com.enzohenr.bridge.ui.AdbDialog.REQ_APK) {
            val pick = com.enzohenr.bridge.ui.AdbDialog.pendingPick
            com.enzohenr.bridge.ui.AdbDialog.pendingPick = null
            if (resultCode == RESULT_OK) data?.data?.let { pick?.invoke(it) }
            return
        }
        if (requestCode != TvFolder.REQ_ADD || resultCode != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        data.data?.let { uris += it }
        data.clipData?.let { c -> for (k in 0 until c.itemCount) c.getItemAt(k).uri?.let { if (it !in uris) uris += it } }
        importUris(uris)
    }

    private fun importUris(uris: List<Uri>) {
        select(HOME)
        ui.toast("Copiando ${uris.size} archivo(s) a la Carpeta para la TV…")
        Thread {
            val msgs = ArrayList<String>()
            for (u in uris) {
                val name = try {
                    contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                } catch (_: Exception) { null } ?: u.lastPathSegment
                val type = try { contentResolver.getType(u) } catch (_: Exception) { null }
                val r = try {
                    contentResolver.openInputStream(u)?.use { App.fileShare.importFile(name, type, it) }
                } catch (e: Exception) { Reply(Reply.ERROR, msg = e.message) } ?: Reply(Reply.ERROR, msg = "no se pudo abrir")
                if (!r.ok) msgs += "${name ?: "archivo"}: ${r.msg ?: r.code}"
            }
            runOnUiThread {
                ui.toast(if (msgs.isEmpty()) "Listo: ya está en la Carpeta para la TV" else msgs.joinToString("\n"))
                home.refresh()
            }
        }.start()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("ui_tab", current)
        super.onSaveInstanceState(outState)
    }

    private fun select(i: Int) {
        if (i != current) tabs[current].onHide()
        current = i
        content.removeAllViews()
        (tabs[i].view.parent as? android.view.ViewGroup)?.removeView(tabs[i].view)
        content.addView(tabs[i].view)
        subpageBack.visibility = if (i == EXPLORE) View.VISIBLE else View.GONE
        tabButtons.forEach { (j, b) ->
            val on = j == i || (i == EXPLORE && j == DEVICES)
            b.isSelected = on
            val color = if (on) ui.accent else ui.grey
            val glyph = when (j) {
                HOME -> Glyph.HOME
                DEVICES -> Glyph.SCREEN
                LOG -> Glyph.LOG
                else -> Glyph.SETTINGS
            }
            b.setTextColor(color)
            b.compoundDrawablePadding = ui.dp(4)
            b.setCompoundDrawablesWithIntrinsicBounds(null, ui.icon(glyph, color, 21), null, null)
            b.background = if (on) ui.filled(ui.mintSurface, 14) else null
        }
        scroll.scrollTo(0, 0)
        tabs[i].onShow()
        tabs[i].refresh()
        updateBridgeStatus()
    }

    private fun updateBridgeStatus() {
        bridgeStatus.text = if (settings.on) "● Puente activo" else "○ Puente apagado"
        bridgeStatus.setTextColor(if (settings.on) ui.green else ui.grey)
        stopButton.visibility = if (settings.on || App.devices.all().any { it.level == Level.INTERACTUAR }) View.VISIBLE else View.GONE
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (current == EXPLORE) select(DEVICES)
        else if (current != DEVICES || !(tabs[DEVICES] as DevicesTab).back()) super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        // El registro cambia seguido: solo redibuja las pestañas que lo muestran
        EventLog.listener = { runOnUiThread { val t = tabs[current]; if (t is HomeTab || t is LogTab) t.refresh(); updateBridgeStatus() } }
        App.devices.listener = { runOnUiThread { tabs[current].refresh(); updateBridgeStatus() } }
        tabs[current].refresh()
        updateBridgeStatus()
    }

    override fun onPause() {
        EventLog.listener = null
        App.devices.listener = null
        tabs[current].onHide()
        super.onPause()
    }

    override fun onDestroy() {
        tabs.forEach { it.close() }
        super.onDestroy()
    }

}
