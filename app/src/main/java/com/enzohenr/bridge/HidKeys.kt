package com.enzohenr.bridge

/**
 * El celular como teclado y mouse Bluetooth (perfil HID, Android 9+), para manejar un proyector o TV Android
 * cuando se pierde el control. Aquí solo lo que no depende de Android: el descriptor y los reportes.
 *
 * Tres reportes en un solo aparato:
 * - 1: teclado (flechas, OK = Enter, Menú = tecla Aplicación).
 * - 2: teclas multimedia de 16 bits (Inicio, Atrás, volumen, silencio, pausa, apagar).
 * - 3: mouse relativo (3 botones, X, Y, rueda).
 * Android las traduce con su distribución genérica: Aplicación → MENU, AC Home → HOME, AC Back → BACK,
 * Power → POWER.
 */
enum class HidKey(val label: String, val usage: Int, val consumer: Boolean) {
    UP("Arriba", 0x52, false),
    DOWN("Abajo", 0x51, false),
    LEFT("Izquierda", 0x50, false),
    RIGHT("Derecha", 0x4F, false),
    OK("OK", 0x28, false),
    MENU("Menú", 0x65, false),
    BACK("Atrás", 0x224, true),
    HOME("Inicio", 0x223, true),
    VOL_UP("Subir volumen", 0xE9, true),
    VOL_DOWN("Bajar volumen", 0xEA, true),
    MUTE("Silencio", 0xE2, true),
    PLAY_PAUSE("Pausa / seguir", 0xCD, true),
    POWER("Apagar", 0x30, true),
    /** AL Control Panel: en algunos Android abre los Ajustes; hay que probarlo en cada aparato. */
    SETTINGS("Ajustes", 0x19F, true);

    val reportId: Int get() = if (consumer) HidReports.CONSUMER_ID else HidReports.KEYBOARD_ID

    companion object {
        fun parse(key: String?): HidKey? = entries.firstOrNull { it.name.equals(key, ignoreCase = true) }
    }
}

object HidReports {
    const val KEYBOARD_ID = 1
    const val CONSUMER_ID = 2
    const val MOUSE_ID = 3

    val DESCRIPTOR: ByteArray = bytes(
        // Teclado
        0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x85, KEYBOARD_ID,
        0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
        0x95, 0x01, 0x75, 0x08, 0x81, 0x01,
        0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x26, 0xFF, 0x00, 0x05, 0x07, 0x19, 0x00, 0x2A, 0xFF, 0x00, 0x81, 0x00,
        0xC0,
        // Teclas multimedia
        0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x85, CONSUMER_ID,
        0x15, 0x00, 0x26, 0xFF, 0x03, 0x19, 0x00, 0x2A, 0xFF, 0x03, 0x75, 0x10, 0x95, 0x01, 0x81, 0x00,
        0xC0,
        // Mouse
        0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x85, MOUSE_ID, 0x09, 0x01, 0xA1, 0x00,
        0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x95, 0x03, 0x75, 0x01, 0x81, 0x02,
        0x95, 0x01, 0x75, 0x05, 0x81, 0x03,
        0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06,
        0xC0, 0xC0,
    )

    /** Reporte de la tecla apretada (down) o soltada (up), sin el número de reporte. */
    fun key(key: HidKey, down: Boolean): ByteArray = if (key.consumer) {
        val u = if (down) key.usage else 0
        byteArrayOf((u and 0xFF).toByte(), (u shr 8 and 0xFF).toByte())
    } else {
        ByteArray(8).also { if (down) it[2] = key.usage.toByte() }
    }

    /** Mouse relativo; cada eje va de -127 a 127 y se recorta si se pasa. */
    fun mouse(dx: Int, dy: Int, wheel: Int = 0, left: Boolean = false, right: Boolean = false): ByteArray =
        byteArrayOf(((if (left) 1 else 0) or (if (right) 2 else 0)).toByte(), clamp(dx), clamp(dy), clamp(wheel))

    /** Un movimiento grande partido en pasos que caben en un reporte. */
    fun split(dx: Int, dy: Int): List<Pair<Int, Int>> {
        val steps = maxOf(1, (maxOf(Math.abs(dx), Math.abs(dy)) + 126) / 127)
        val out = ArrayList<Pair<Int, Int>>(steps)
        var sx = 0; var sy = 0
        for (i in 1..steps) {
            val nx = dx * i / steps; val ny = dy * i / steps
            out += (nx - sx) to (ny - sy)
            sx = nx; sy = ny
        }
        return out
    }

    private fun clamp(v: Int) = v.coerceIn(-127, 127).toByte()
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
}
