package com.enzohenr.bridge

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.enzohenr.bridge.ui.DevicesTab
import com.enzohenr.bridge.ui.ExploreTab
import com.enzohenr.bridge.ui.HomeTab
import com.enzohenr.bridge.ui.LogTab
import com.enzohenr.bridge.ui.SettingsTab
import com.enzohenr.bridge.ui.Tab
import com.enzohenr.bridge.ui.Ui

/** Pantalla principal: encabezado, barra de pestañas y el contenido de la pestaña elegida. */
class MainActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var settings: Settings
    private lateinit var tabs: List<Tab>
    private val tabButtons = ArrayList<TextView>()
    private lateinit var content: FrameLayout
    private lateinit var scroll: ScrollView
    private var current = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        App.init(this)
        settings = Settings(this)
        ui = Ui(this)
        // El puente solo se enciende con el botón: si el servicio no corre (tras actualizar o reiniciar), queda apagado.
        if (settings.on && !BridgeService.running) settings.on = false

        tabs = listOf(
            HomeTab(ui, settings) { select(4) },
            DevicesTab(ui),
            ExploreTab(ui) { if (current != 2) select(2) else scroll.smoothScrollTo(0, 0) },
            LogTab(ui),
            SettingsTab(ui, settings),
        )

        val header = ui.column(
            ui.text(26f, ui.accent, bold = true, s = "BRIDGE"),
            ui.text(13f, ui.grey, s = "Puente Claude ↔ aparatos · v${version()}"),
        ).apply { setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(8)) }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(ui.dp(12), 0, ui.dp(12), ui.dp(8))
        }
        tabs.forEachIndexed { i, t ->
            val b = ui.text(15f, ui.grey, bold = true, s = t.title).apply {
                gravity = Gravity.CENTER
                setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8))
                setOnClickListener { select(i) }
            }
            tabButtons += b
            bar.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(6)
            })
        }

        content = FrameLayout(this).apply { setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(32)) }
        scroll = ScrollView(this).apply { addView(content) }

        val root = ui.column(
            header,
            HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(bar) },
            scroll,
        ).apply {
            setBackgroundColor(ui.bg)
            // Android 15+ dibuja bajo las barras del sistema: se deja el espacio justo arriba y abajo
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars())
                    v.setPadding(0, b.top, 0, b.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
                }
                insets
            }
        }
        setContentView(root)
        select(if (settings.hasToken) 0 else 4)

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

    private fun select(i: Int) {
        if (i != current) tabs[current].onHide()
        current = i
        content.removeAllViews()
        (tabs[i].view.parent as? android.view.ViewGroup)?.removeView(tabs[i].view)
        content.addView(tabs[i].view)
        tabButtons.forEachIndexed { j, b ->
            val on = j == i
            b.setTextColor(if (on) ui.bg else ui.grey)
            b.background = if (on) ui.filled(ui.accent, 18) else null
        }
        scroll.scrollTo(0, 0)
        tabs[i].onShow()
        tabs[i].refresh()
    }

    override fun onResume() {
        super.onResume()
        // El registro cambia seguido: solo redibuja las pestañas que lo muestran
        EventLog.listener = { runOnUiThread { val t = tabs[current]; if (t is HomeTab || t is LogTab) t.refresh() } }
        App.devices.listener = { runOnUiThread { tabs[current].refresh() } }
        tabs[current].refresh()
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

    private fun version(): String = packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
}
