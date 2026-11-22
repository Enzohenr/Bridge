package com.enzohenr.bridge

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build

/**
 * Bluetooth usado directamente desde la pantalla (no por el buzón): buscar aparatos cercanos,
 * emparejar y saber si un aparato emparejado está conectado. Son acciones del propio usuario.
 */
@SuppressLint("MissingPermission")
class BtLocal(private val ctx: Context, private val onUpdate: () -> Unit) {
    class Item(val address: String, var name: String, var kind: String, var bonded: Boolean, var rssi: Int?)

    val items = LinkedHashMap<String, Item>()
    @Volatile var scanning = false
        private set
    private var registered = false

    private val adapter: BluetoothAdapter?
        get() = ctx.getSystemService(BluetoothManager::class.java)?.adapter

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val d = device(i) ?: return
                    val rssi = i.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt()
                    val it = items.getOrPut(d.address) { Item(d.address, "", "", false, null) }
                    it.name = d.name ?: it.name
                    it.kind = DeviceKinds.fromClass(d.bluetoothClass?.deviceClass)
                    it.bonded = d.bondState == BluetoothDevice.BOND_BONDED
                    if (rssi != Short.MIN_VALUE.toInt()) it.rssi = rssi
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> scanning = false
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val d = device(i) ?: return
                    val bonded = d.bondState == BluetoothDevice.BOND_BONDED
                    items[d.address]?.bonded = bonded
                    if (bonded) {
                        App.devices.seen(Device.id("rfcomm", d.address), d.name, DeviceKinds.fromClass(d.bluetoothClass?.deviceClass))
                        EventLog.add("info", "Emparejado: ${d.name ?: d.address}")
                    }
                }
                else -> return
            }
            onUpdate()
        }
    }

    fun allowed(): Boolean = Build.VERSION.SDK_INT < 31 || (
        ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        )

    /** Empieza a buscar (~12 s). Devuelve un mensaje de error o null si partió. */
    fun startScan(): String? {
        if (!allowed()) return "Falta el permiso \"Dispositivos cercanos\""
        val bt = adapter ?: return "Este celular no tiene Bluetooth"
        if (!bt.isEnabled) return "El Bluetooth está apagado"
        register()
        items.clear()
        // Los ya emparejados aparecen de inmediato
        for (d in bt.bondedDevices.orEmpty()) {
            items[d.address] = Item(d.address, d.name ?: "", DeviceKinds.fromClass(d.bluetoothClass?.deviceClass), true, null)
        }
        if (bt.isDiscovering) bt.cancelDiscovery()
        scanning = bt.startDiscovery()
        onUpdate()
        return if (scanning) null else "Android no dejó iniciar la búsqueda"
    }

    fun stopScan() {
        try { adapter?.cancelDiscovery() } catch (_: Exception) { }
        scanning = false
    }

    fun pair(address: String): String {
        val bt = adapter ?: return "Sin Bluetooth"
        stopScan()
        return if (bt.getRemoteDevice(address).createBond()) "Emparejando… acepta en la ventana de Android" else "No se pudo iniciar el emparejamiento"
    }

    fun close() {
        stopScan()
        if (registered) try { ctx.unregisterReceiver(receiver) } catch (_: Exception) { }
        registered = false
    }

    private fun register() {
        if (registered) return
        val f = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED) else ctx.registerReceiver(receiver, f)
        registered = true
    }

    companion object {
        /** ¿El aparato emparejado está conectado ahora? null si no se puede saber. */
        fun isConnected(ctx: Context, mac: String): Boolean? {
            return try {
                val bt = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
                if (!BluetoothAdapter.checkBluetoothAddress(mac)) return null
                BluetoothDevice::class.java.getMethod("isConnected").invoke(bt.getRemoteDevice(mac)) as Boolean
            } catch (_: Exception) {
                null
            }
        }

        @Suppress("DEPRECATION")
        private fun device(i: Intent): BluetoothDevice? =
            if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            else i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
    }
}
