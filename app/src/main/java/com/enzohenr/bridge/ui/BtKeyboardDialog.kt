package com.enzohenr.bridge.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.Dialog
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.enzohenr.bridge.App
import com.enzohenr.bridge.Device
import com.enzohenr.bridge.HidKey
import com.enzohenr.bridge.HidRemote
import com.enzohenr.bridge.EventLog
import com.enzohenr.bridge.Level

/**
 * Control por Bluetooth: el celular se empareja con el proyector como teclado y mouse.
 * Vive en la ficha del aparato (regla 2) y solo manda teclas con el aparato en Interactuar.
 * Al cerrar, Bridge deja de ofrecerse como teclado.
 */
internal class BtKeyboardDialog(private val ui: Ui, private val device: Device) {
    private val hid get() = App.hidRemote
    private val buttons = ArrayList<View>()
    private val status = ui.hint("").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private lateinit var dialog: Dialog
    private lateinit var connectButton: Button

    fun show() {
        val body = ui.column().apply { setPadding(ui.dp(20), ui.dp(14), ui.dp(20), ui.dp(22)) }
        val title = ui.text(22f, ui.white, bold = true, s = device.displayName).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; isAccessibilityHeading = true
        }
        val identity = ui.column(ui.text(11f, ui.accent, bold = true, s = "TECLADO Y MOUSE BLUETOOTH"), title,
            ui.hint("El celular hace de teclado y mouse. No usa el Wi-Fi.")).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val close = ui.secondary("×") { dialog.dismiss() }.apply {
            contentDescription = "Cerrar"; textSize = 25f
            layoutParams = LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)).apply { marginStart = ui.dp(8) }
        }
        body.addView(ui.row(identity, close).apply { gravity = Gravity.TOP })
        body.addView(status.apply { setPadding(0, ui.dp(10), 0, ui.dp(4)) })

        val visible = ui.secondary("Hacer visible (2 min)") { makeVisible() }
        connectButton = ui.secondary("Conectar…") { chooseHost() }
        body.addView(ui.row(visible.apply { layoutParams = ui.weight(0, 8) }, connectButton.apply { layoutParams = ui.weight(0) }))

        body.addView(keyRow(12, HidKey.UP))
        body.addView(keyRow(6, HidKey.LEFT, HidKey.OK, HidKey.RIGHT))
        body.addView(keyRow(6, HidKey.DOWN))
        body.addView(keyRow(14, HidKey.BACK, HidKey.HOME, HidKey.MENU))
        body.addView(keyRow(8, HidKey.VOL_DOWN, HidKey.MUTE, HidKey.VOL_UP))
        body.addView(keyRow(8, HidKey.PLAY_PAUSE, HidKey.POWER))
        body.addView(ui.label("Touchpad: arrastra para mover, toca para hacer clic, dos dedos para la rueda"))
        body.addView(touchpad())

        val scroll = ScrollView(ui.a).apply {
            isVerticalScrollBarEnabled = false
            background = ui.surface(ui.bg, ui.edge, radius = 30)
            addView(body)
        }
        dialog = Dialog(ui.a).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(scroll)
            setOnDismissListener { hid.listener = null; hid.stop() }
        }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            setDimAmount(.62f)
            setLayout(minOf(ui.a.resources.displayMetrics.widthPixels, ui.dp(460)), (ui.a.resources.displayMetrics.heightPixels * .92f).toInt())
        }
        hid.listener = { ui.a.runOnUiThread { if (dialog.isShowing) refresh() } }
        if (askPermissions()) hid.start()
        refresh()
    }

    private fun missingPermissions(): List<String> = if (Build.VERSION.SDK_INT < 31) emptyList() else
        listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
            .filter { ui.a.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    /** true si ya están todos; si no, los pide y hay que volver a tocar Conectar. */
    private fun askPermissions(): Boolean {
        val missing = missingPermissions()
        if (missing.isEmpty()) return true
        ui.a.requestPermissions(missing.toTypedArray(), 7)
        return false
    }

    @SuppressLint("MissingPermission")
    private fun makeVisible() {
        if (!askPermissions()) { ui.toast("Acepta el permiso y vuelve a tocar el botón."); return }
        hid.start()
        EventLog.add("info", "Teclado Bluetooth: celular visible 2 minutos para emparejar")
        runCatching {
            ui.a.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120))
        }.onFailure { ui.toast("No se pudo hacer visible el celular.") }
        AlertDialog.Builder(ui.a).setTitle("Emparejar con el proyector")
            .setMessage("En el proyector: Ajustes → Bluetooth → buscar aparatos, y elige el nombre de este celular. " +
                "Si pide confirmar un código, acéptalo en los dos. Cuando se conecte, aquí dirá «Conectado».")
            .setPositiveButton("Entendido", null).show()
    }

    private fun chooseHost() {
        if (!askPermissions()) { ui.toast("Acepta el permiso y vuelve a tocar el botón."); return }
        if (hid.state == HidRemote.State.OFF || hid.state == HidRemote.State.NO_PERMISSION ||
            hid.state == HidRemote.State.NO_BLUETOOTH) hid.start()
        if (hid.state == HidRemote.State.CONNECTED) {
            AlertDialog.Builder(ui.a).setTitle("¿Desconectar de «${hid.hostName}»?")
                .setNegativeButton("Cancelar", null).setPositiveButton("Desconectar") { _, _ -> hid.stop(); hid.start() }.show()
            return
        }
        val list = hid.bonded()
        if (list.isEmpty()) { ui.toast("No hay aparatos emparejados. Usa «Hacer visible» y emparéjalo desde el proyector."); return }
        AlertDialog.Builder(ui.a).setTitle("Conectar con…")
            .setItems(list.map { hid.nameOf(it) }.toTypedArray()) { _, i -> hid.connect(list[i]) }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun keyRow(top: Int, vararg keys: HidKey) = ui.row().apply {
        gravity = Gravity.CENTER
        layoutParams = ui.full(top)
        keys.forEachIndexed { i, k ->
            val b = ui.secondary(symbol(k), if (k == HidKey.POWER) ui.red else ui.white) {
                if (k == HidKey.POWER) AlertDialog.Builder(ui.a).setTitle("¿Apagar el proyector?")
                    .setMessage("Se manda la tecla de encendido. Para volver a prenderlo hará falta su botón o un control.")
                    .setNegativeButton("Cancelar", null).setPositiveButton("Apagar") { _, _ -> press(k) }.show()
                else press(k)
            }.apply {
                contentDescription = k.label
                isAllCaps = false
                minHeight = ui.dp(52); minimumHeight = ui.dp(52)
                textSize = if (symbol(k).length <= 2) 20f else 14f
                layoutParams = if (keys.size == 1) LinearLayout.LayoutParams(ui.dp(110), -2)
                else ui.weight(0, if (i < keys.lastIndex) 8 else 0)
            }
            buttons += b
            addView(b)
        }
    }

    private fun symbol(k: HidKey) = when (k) {
        HidKey.UP -> "▲"; HidKey.DOWN -> "▼"; HidKey.LEFT -> "◀"; HidKey.RIGHT -> "▶"
        HidKey.VOL_DOWN -> "−"; HidKey.VOL_UP -> "+"; HidKey.PLAY_PAUSE -> "⏯"
        else -> k.label
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun touchpad(): View {
        val pad = TextView(ui.a).apply {
            text = "Touchpad"
            gravity = Gravity.CENTER
            setTextColor(ui.grey)
            background = ui.surface(ui.card, ui.edge, radius = 20)
            layoutParams = LinearLayout.LayoutParams(-1, ui.dp(190)).apply { topMargin = ui.dp(4) }
            contentDescription = "Touchpad del mouse"
        }
        var lastX = 0f; var lastY = 0f; var downAt = 0L; var travel = 0f; var fingers = 1
        var restX = 0f; var restY = 0f
        pad.setOnTouchListener { _, e ->
            if (!enabled()) return@setOnTouchListener true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y; downAt = e.eventTime; travel = 0f; fingers = 1 }
                MotionEvent.ACTION_POINTER_DOWN -> { fingers = e.pointerCount; lastX = e.getX(0); lastY = e.getY(0) }
                MotionEvent.ACTION_MOVE -> {
                    val x = e.getX(0); val y = e.getY(0)
                    val dx = x - lastX + restX; val dy = y - lastY + restY
                    lastX = x; lastY = y
                    travel += Math.abs(dx) + Math.abs(dy)
                    if (fingers >= 2) {
                        val w = (-dy / ui.dp(14)).toInt()
                        if (w != 0) { hid.move(0, 0, w); restY = 0f } else restY = dy
                        restX = 0f
                    } else {
                        val mx = (dx * SPEED).toInt(); val my = (dy * SPEED).toInt()
                        restX = dx - mx / SPEED; restY = dy - my / SPEED
                        if (mx != 0 || my != 0) hid.move(mx, my)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (fingers == 1 && e.eventTime - downAt < 220 && travel < ui.dp(12)) hid.click()
                    restX = 0f; restY = 0f
                }
            }
            true
        }
        buttons += pad
        return pad
    }

    private fun enabled() = hid.state == HidRemote.State.CONNECTED && App.devices.level(device.id) == Level.INTERACTUAR

    private fun press(k: HidKey) {
        if (!enabled()) { refresh(); return }
        if (!hid.press(k)) refresh()
    }

    private fun refresh() {
        val level = App.devices.level(device.id)
        status.text = when {
            level != Level.INTERACTUAR -> "Activa Interactuar en Permiso para usar las teclas."
            hid.state == HidRemote.State.CONNECTED -> "Conectado con «${hid.hostName}»."
            else -> hid.state.message
        }
        connectButton.text = if (hid.state == HidRemote.State.CONNECTED) "Desconectar" else "Conectar…"
        val on = enabled()
        buttons.forEach { it.isEnabled = on; it.alpha = if (on) 1f else .5f }
    }

    private companion object { const val SPEED = 0.55f }
}
