package com.enzohenr.bridge

import android.content.Context
import java.io.File

/** Lo que comparten la pantalla y el servicio: la lista de aparatos y sus catálogos. */
object App {
    lateinit var devices: Devices
        private set
    lateinit var catalog: Catalog
        private set

    @Synchronized
    fun init(ctx: Context) {
        if (::devices.isInitialized) return
        val dir = ctx.applicationContext.filesDir
        EventLog.init(ctx)
        devices = Devices(File(dir, "aparatos.json"))
        catalog = Catalog(File(dir, "catalogo"))
        // El aparato de prueba ya no se usa en la app (solo en las pruebas internas)
        devices.get("loop:prueba")?.let { devices.forget(it.id) }
    }
}
