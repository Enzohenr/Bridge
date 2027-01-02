package com.enzohenr.bridge

import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

internal enum class TvKey(val label: String) {
    POWER_ON("Encender"), STANDBY("Apagar"), VOL_UP("Vol +"), VOL_DOWN("Vol −"), MUTE("Silenciar / restaurar"),
    SOURCE("Fuente"), MENU("Menú"), UP("Arriba"), DOWN("Abajo"), LEFT("Izquierda"), RIGHT("Derecha"), OK("OK"), BACK("Atrás"),
    // Órdenes directas (sin alternar), usadas por los aparatos para Alexa.
    MUTE_ON("Silenciar"), MUTE_OFF("Quitar silencio"),
    HDMI1("Entrada HDMI 1"), HDMI2("Entrada HDMI 2"), HDMI3("Entrada HDMI 3"), HDMI4("Entrada HDMI 4"),
}

internal interface TvProfile {
    val id: String
    val brand: String
    val family: String
    val modelLabel: String
    val keys: Set<TvKey>
    fun matches(device: Device): Boolean
}

/** Only models verified on hardware are associated, never just a brand name or alias. */
internal object SharpLe661u : TvProfile {
    override val id = "sharp-aquos-le661u"
    override val brand = "Sharp"
    override val family = "AQUOS LE661U"
    override val modelLabel = "LC-80LE661U"
    private val model = Regex("(?<![A-Z0-9])LC[- ]?80LE661U(?![A-Z0-9])")
    private val commands = mapOf(
        TvKey.POWER_ON to "POWR1   ", TvKey.STANDBY to "POWR0   ",
        TvKey.VOL_UP to "RCKY33  ", TvKey.VOL_DOWN to "RCKY32  ", TvKey.MUTE to "RCKY31  ",
        TvKey.SOURCE to "RCKY36  ", TvKey.MENU to "RCKY38  ", TvKey.BACK to "RCKY45  ",
        TvKey.UP to "RCKY41  ", TvKey.DOWN to "RCKY42  ",
        TvKey.LEFT to "RCKY43  ", TvKey.RIGHT to "RCKY44  ", TvKey.OK to "RCKY40  ",
        TvKey.MUTE_ON to "MUTE1   ", TvKey.MUTE_OFF to "MUTE2   ",
        TvKey.HDMI1 to "IAVD1   ", TvKey.HDMI2 to "IAVD2   ", TvKey.HDMI3 to "IAVD3   ", TvKey.HDMI4 to "IAVD4   ",
    )
    override val keys: Set<TvKey> get() = commands.keys
    override fun matches(device: Device): Boolean = device.transport == "net" &&
        (device.model.ifBlank { device.name }).let { model.containsMatchIn(it.uppercase(Locale.ROOT)) }
    fun frame(key: TvKey): ByteArray? = commands[key]?.let { (it + "\r").toByteArray(Charsets.US_ASCII) }

    /** Volumen máximo de la AQUOS LE661U por red (VOLM 0–60). */
    const val MAX_VOLUME = 60
    /** Consulta fija del volumen actual: la tele contesta el número (p. ej. "27"). Verificado el 28 dic 2026. */
    val volumeQuery: ByteArray = "VOLM????\r".toByteArray(Charsets.US_ASCII)
    /** Volumen exacto, parámetro alineado a la izquierda con espacios: VOLM32␠␠. */
    fun volumeFrame(level: Int): ByteArray {
        require(level in 0..MAX_VOLUME)
        return ("VOLM" + level.toString().padEnd(4) + "\r").toByteArray(Charsets.US_ASCII)
    }
}

/** Resultado de un cambio de volumen exacto: [from] es el que leyó (null si la tele no contestó la consulta). */
internal data class VolumeChange(val outcome: TvOutcome, val from: Int?, val to: Int?)

internal data class TvBinding(
    val profile: TvProfile,
    /** Envía una trama fija y devuelve la línea que contesta la tele (sin \r), o null. Solo para volumen exacto. */
    val exchange: ((address: String, frame: ByteArray, allowed: () -> Boolean) -> String?)? = null,
    val send: (address: String, key: TvKey, allowed: () -> Boolean) -> TvOutcome,
)

internal enum class TvOutcome(val message: String) {
    OK("La TV aceptó la orden."),
    UNSUPPORTED("Este botón no está disponible para esta TV."),
    PERMISSION("Esta TV necesita permiso «Interactuar»."),
    BUSY("Espera la respuesta de la orden anterior."),
    NO_WIFI("Conéctate al Wi-Fi de la TV."),
    REJECTED("La TV rechazó la orden."),
    NO_ACK("No se pudo confirmar la orden. Revisa la TV."),
}

internal class TvRemote(
    private val find: (String) -> Device?,
    private val bindings: List<TvBinding>,
) {
    private val busy = AtomicBoolean()
    fun profiles(): List<TvProfile> = bindings.map { it.profile }
    fun profile(device: Device): TvProfile? = bindings.firstOrNull { it.profile.matches(device) }?.profile

    fun press(id: String, key: TvKey): TvOutcome {
        val device = find(id) ?: return TvOutcome.PERMISSION
        val binding = bindings.firstOrNull { it.profile.matches(device) } ?: return TvOutcome.UNSUPPORTED
        if (key !in binding.profile.keys) return TvOutcome.UNSUPPORTED
        fun allowed() = find(id)?.let { it.level == Level.INTERACTUAR && binding.profile.matches(it) } == true
        if (!allowed()) return TvOutcome.PERMISSION
        if (!busy.compareAndSet(false, true)) return TvOutcome.BUSY
        return try {
            if (!allowed()) TvOutcome.PERMISSION else binding.send(device.address, key, ::allowed)
        } finally {
            busy.set(false)
        }
    }

    /**
     * Sube o baja el volumen [delta] pasos de una vez: lee el actual (VOLM????) y fija actual+delta (VOLMnn),
     * con tope 0–60. Solo la LE661U y solo en Interactuar.
     */
    fun adjustVolume(id: String, delta: Int): VolumeChange {
        val device = find(id) ?: return VolumeChange(TvOutcome.PERMISSION, null, null)
        val binding = bindings.firstOrNull { it.profile.matches(device) } ?: return VolumeChange(TvOutcome.UNSUPPORTED, null, null)
        val exchange = binding.exchange
        if (exchange == null || binding.profile !== SharpLe661u) return VolumeChange(TvOutcome.UNSUPPORTED, null, null)
        fun allowed() = find(id)?.let { it.level == Level.INTERACTUAR && binding.profile.matches(it) } == true
        if (!allowed()) return VolumeChange(TvOutcome.PERMISSION, null, null)
        if (!busy.compareAndSet(false, true)) return VolumeChange(TvOutcome.BUSY, null, null)
        return try {
            val now = exchange(device.address, SharpLe661u.volumeQuery, ::allowed)?.trim()?.toIntOrNull()
                ?.takeIf { it in 0..SharpLe661u.MAX_VOLUME }
                ?: return VolumeChange(if (allowed()) TvOutcome.NO_ACK else TvOutcome.PERMISSION, null, null)
            val target = (now + delta).coerceIn(0, SharpLe661u.MAX_VOLUME)
            if (target == now) return VolumeChange(TvOutcome.OK, now, now)
            if (!allowed()) return VolumeChange(TvOutcome.PERMISSION, now, null)
            val outcome = when (exchange(device.address, SharpLe661u.volumeFrame(target), ::allowed)?.trim()) {
                "OK" -> TvOutcome.OK
                "ERR" -> TvOutcome.REJECTED
                else -> if (allowed()) TvOutcome.NO_ACK else TvOutcome.PERMISSION
            }
            VolumeChange(outcome, now, if (outcome == TvOutcome.OK) target else null)
        } finally {
            busy.set(false)
        }
    }
}

internal fun looksLikeTv(device: Device): Boolean =
    device.kind.equals(DeviceKinds.TV, true) || device.kind.equals("Televisor", true) ||
        (device.transport == "net" &&
            Regex("(?i)\\b(TV|Televisor|AQUOS|Sharp)\\b").containsMatchIn(device.name))
