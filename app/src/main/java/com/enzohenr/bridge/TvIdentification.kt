package com.enzohenr.bridge

import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

internal data class TvIdentity(val vendor: String, val model: String, val firmware: String?)

internal enum class TvIdentityQuery(private val command: String) {
    MODEL("MNRD1   "), SOFTWARE("SWVN1   ");

    fun frame(): ByteArray = "$command\r".toByteArray(Charsets.US_ASCII)

    fun read(readByte: () -> Int): String? {
        val value = StringBuilder()
        repeat(65) {
            when (val byte = readByte()) {
                13 -> return value.toString().trim().takeIf {
                    it.isNotEmpty() && it !in setOf("OK", "ERR") &&
                        it.matches(Regex("[A-Za-z0-9][A-Za-z0-9 ._+/-]{0,63}"))
                }
                in 32..126 -> if (value.length < 64) value.append(byte.toChar()) else return null
                else -> return null
            }
        }
        return null
    }
}

internal interface TvIdentityAdapter {
    val id: String
    val label: String
    fun matches(d: Device): Boolean
    fun read(address: String, allowed: () -> Boolean): TvIdentity?
}

internal class SharpLe661Identity(
    private val query: (String, TvIdentityQuery, () -> Boolean) -> String?,
) : TvIdentityAdapter {
    override val id = "sharp-le661u"
    override val label = "Sharp AQUOS LE661U (60, 70 u 80 pulgadas)"
    private val family = Regex("(?<![A-Z0-9])LC[- ]?(60|70|80)LE661U(?![A-Z0-9])")
    override fun matches(d: Device): Boolean =
        listOf(d.model, d.name).any { family.containsMatchIn(it.uppercase(Locale.ROOT)) }

    override fun read(address: String, allowed: () -> Boolean): TvIdentity? {
        val model = query(address, TvIdentityQuery.MODEL, allowed)?.uppercase(Locale.ROOT) ?: return null
        val recognized = family.matchEntire(model) ?: return null
        return TvIdentity("Sharp", "LC-${recognized.groupValues[1]}LE661U",
            if (allowed()) query(address, TvIdentityQuery.SOFTWARE, allowed) else null)
    }
}

internal enum class TvIdentityFailure(val message: String) {
    UNSUPPORTED("No hay una consulta compatible para esta ficha."),
    PERMISSION("Activa «Interactuar» para que Bridge pueda enviar la consulta de lectura."),
    UNAVAILABLE("No se pudo confirmar el modelo. Revisa que la TV esté encendida, en el mismo Wi-Fi y con control por red habilitado."),
    BUSY("Ya se está consultando una TV."),
}

internal data class TvIdentityResult(val value: TvIdentity? = null, val failure: TvIdentityFailure? = null)

internal class TvIdentification(
    private val find: (String) -> Device?,
    val adapters: List<TvIdentityAdapter>,
) {
    private val busy = AtomicBoolean()
    fun suggested(device: Device) = adapters.singleOrNull { it.matches(device) }

    fun identify(
        id: String, adapterId: String, confirmedFamily: Boolean, stillRequested: () -> Boolean = { true },
    ): TvIdentityResult {
        val device = find(id) ?: return TvIdentityResult(failure = TvIdentityFailure.PERMISSION)
        val adapter = adapters.singleOrNull { it.id == adapterId }
            ?: return TvIdentityResult(failure = TvIdentityFailure.UNSUPPORTED)
        if (device.transport != "net" || NetGuard.refuseAddress(device.address) != null ||
            (!adapter.matches(device) && (!confirmedFamily || !looksLikeTv(device)))) {
            return TvIdentityResult(failure = TvIdentityFailure.UNSUPPORTED)
        }
        fun allowed() = stillRequested() && find(id)?.let { it === device && it.level == Level.INTERACTUAR } == true
        if (!allowed()) return TvIdentityResult(failure = TvIdentityFailure.PERMISSION)
        if (!busy.compareAndSet(false, true)) return TvIdentityResult(failure = TvIdentityFailure.BUSY)
        return try {
            val identity = adapter.read(device.address, ::allowed)
            when {
                !allowed() -> TvIdentityResult(failure = TvIdentityFailure.PERMISSION)
                identity == null -> TvIdentityResult(failure = TvIdentityFailure.UNAVAILABLE)
                else -> TvIdentityResult(value = identity)
            }
        } finally {
            busy.set(false)
        }
    }
}
