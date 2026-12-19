package com.enzohenr.bridge

/**
 * Tipos de aparato genéricos, deducidos de lo que el aparato anuncia de sí mismo.
 * Para Bluetooth clásico se usa la "clase" estándar (Class of Device): mayor + menor.
 * Los nombres son los mismos para todos los transportes, así un perfil de pruebas
 * ("audio", "serie"…) sirve igual para Bluetooth, BLE o red.
 */
object DeviceKinds {
    const val PARLANTE = "parlante"
    const val AUDIFONOS = "audífonos"
    const val MANOS_LIBRES = "manos libres"
    const val AUDIO_AUTO = "audio de auto"
    const val AUDIO = "audio"
    const val TV = "tv / video"
    const val TELEFONO = "teléfono"
    const val COMPUTADOR = "computador"
    const val PERIFERICO = "teclado / ratón / control"
    const val VESTIBLE = "vestible"
    const val SALUD = "salud"
    const val IMAGEN = "cámara / impresora"
    const val JUGUETE = "juguete"
    const val RED = "red"
    const val DOMOTICA = "domótica"
    const val DESCONOCIDO = "desconocido"

    /** [deviceClass] = BluetoothClass.getDeviceClass() (mayor | menor). */
    fun fromClass(deviceClass: Int?): String {
        if (deviceClass == null) return DESCONOCIDO
        val major = deviceClass and 0x1F00
        return when (major) {
            0x0400 -> when (deviceClass and 0x1FFC) {
                0x0404, 0x0408 -> MANOS_LIBRES   // auricular / manos libres
                0x0414 -> PARLANTE
                0x0418 -> AUDIFONOS
                0x0420 -> AUDIO_AUTO
                0x043C, 0x0440, 0x0444, 0x0448 -> TV
                else -> AUDIO
            }
            0x0200 -> TELEFONO
            0x0100 -> COMPUTADOR
            0x0300 -> RED
            0x0500 -> PERIFERICO
            0x0600 -> IMAGEN
            0x0700 -> VESTIBLE
            0x0800 -> JUGUETE
            0x0900 -> SALUD
            else -> DESCONOCIDO
        }
    }

    /**
     * Tipo de un aparato de red según los servicios que anuncia (mDNS: "_googlecast._tcp"…)
     * y sus anuncios SSDP/UPnP (tipo de aparato o servidor). Lo más específico gana: TV primero.
     */
    fun fromNet(services: Collection<String>, ssdp: Collection<String> = emptyList()): String {
        val all = (services + ssdp).joinToString(" ").lowercase()
        fun any(vararg k: String) = k.any { it in all }
        return when {
            all.isBlank() -> DESCONOCIDO
            any("_googlecast", "_androidtvremote", "roku", "dial-multiscreen", "mediarenderer", "_viziocast", "_amzn-wplay",
                "tvdevice", "_lgtv", "webos") -> TV
            any("_ipp", "_printer", "_pdl-datastream", "_scanner", "_uscan", "printer:") -> IMAGEN
            any("_spotify-connect", "_raop", "_sonos", "zoneplayer", "_amzn-alexa", "_alexa") -> AUDIO
            any("_hap", "_matter", "_hue", "_homekit", "_miio", "_tuya") -> DOMOTICA
            any("internetgatewaydevice", "wanipconnection", "_router") -> RED
            any("_companion-link", "_apple-mobdev", "_androidremote") -> TELEFONO
            any("_workstation", "_smb", "_ssh", "_sftp", "_afpovertcp", "_rdp") -> COMPUTADOR
            else -> DESCONOCIDO
        }
    }

    /** ¿Es un aparato de audio? (usa el perfil de pruebas de audio). */
    fun isAudio(kind: String) = kind in setOf(PARLANTE, AUDIFONOS, MANOS_LIBRES, AUDIO_AUTO, AUDIO, TV)
}
