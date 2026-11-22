package com.enzohenr.bridge.explore

import com.enzohenr.bridge.App
import com.enzohenr.bridge.Device

/**
 * Resguardos comunes a todos los envíos de exploración y de la consola manual.
 * Genéricos: no dependen de un aparato concreto.
 */
object Guard {
    /** Tamaño máximo de un envío de prueba. */
    const val MAX_BYTES = 256

    /**
     * Comienzos de mensaje de protocolos de ACTUALIZACIÓN DE FIRMWARE conocidos.
     * Nunca se envían: un error ahí puede dejar inservible el aparato.
     */
    private val firmwareUpdate = listOf(
        byteArrayOf(0xFF.toByte(), 0x01) to "protocolo de actualización de firmware (GAIA)",
    )

    /** Devuelve el motivo para NO enviar, o null si se puede. */
    fun refuse(d: Device, bytes: ByteArray): String? {
        if (bytes.isEmpty()) return "mensaje vacío"
        if (bytes.size > MAX_BYTES) return "más de $MAX_BYTES bytes"
        for ((prefix, why) in firmwareUpdate) {
            if (bytes.size >= prefix.size && prefix.indices.all { bytes[it] == prefix[it] }) return why
        }
        App.knowledge.isBlacklisted(d, FrameAnalyzer.hex(bytes))?.let { return "lista negra ($it)" }
        return null
    }
}
