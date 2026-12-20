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
}

internal data class TvBinding(
    val profile: TvProfile,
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
}

internal fun looksLikeTv(device: Device): Boolean =
    device.kind.equals(DeviceKinds.TV, true) || device.kind.equals("Televisor", true) ||
        (device.transport == "net" &&
            Regex("(?i)\\b(TV|Televisor|AQUOS|Sharp)\\b").containsMatchIn(device.name))
