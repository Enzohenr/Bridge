package com.enzohenr.bridge

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.zip.ZipFile

/**
 * Lee un APK sin instalarlo: el manifiesto binario (paquete, versión, si es un pedazo «split» y de qué app,
 * permisos) y el certificado con que viene firmado (esquema v2/v3, o v1 si no hay otro).
 * No ejecuta nada del archivo.
 */
object ApkInspect {
    data class Report(
        val packageName: String, val versionCode: String, val versionName: String,
        val split: String, val configForSplit: String, val featureSplit: Boolean,
        val minSdk: String, val permissions: List<String>,
        val certSha256: String, val certSubject: String, val scheme: String,
        val hasCode: Boolean, val fileName: String, val fileSize: Long, val fileSha256: String,
    ) {
        val isSplit get() = split.isNotBlank()

        fun text(): String = buildString {
            appendLine("Archivo: $fileName (${fileSize / 1024} KB)")
            appendLine("SHA-256 del archivo: $fileSha256")
            appendLine("Paquete: ${packageName.ifBlank { "(no dice)" }}")
            if (isSplit) appendLine("Es un pedazo (split) «$split» de $packageName" + if (configForSplit.isNotBlank()) ", para «$configForSplit»" else "")
            if (featureSplit) appendLine("Pedazo de función (feature split)")
            appendLine("Versión: ${versionName.ifBlank { "-" }} (código ${versionCode.ifBlank { "-" }})")
            if (minSdk.isNotBlank()) appendLine("Android mínimo: API $minSdk")
            appendLine("Trae código propio (classes.dex): ${if (hasCode) "sí" else "no"}")
            appendLine("Firma ($scheme): ${certSha256.ifBlank { "no encontrada" }}")
            if (certSubject.isNotBlank()) appendLine("Firmado por: $certSubject")
            appendLine("Permisos que pide (${permissions.size}):")
            permissions.forEach { appendLine("  $it") }
        }
    }

    fun inspect(file: File, name: String): Report {
        var manifest = ByteArray(0)
        var hasCode = false
        val v1 = ArrayList<ByteArray>()
        ZipFile(file).use { z ->
            z.getEntry("AndroidManifest.xml")?.let { e -> manifest = z.getInputStream(e).use { it.readBytes() } }
            hasCode = z.entries().asSequence().any { it.name.matches(Regex("classes\\d*\\.dex")) }
            z.entries().asSequence().filter { it.name.startsWith("META-INF/") && Regex("\\.(RSA|DSA|EC)$", RegexOption.IGNORE_CASE).containsMatchIn(it.name) }
                .forEach { e -> v1 += z.getInputStream(e).use { it.readBytes() } }
        }
        val m = if (manifest.isNotEmpty()) Axml.parse(manifest) else Axml.Manifest()
        var scheme = ""
        var cert: X509Certificate? = null
        signingBlockCert(file)?.let { (s, der) -> scheme = s; cert = x509(der) }
        if (cert == null && v1.isNotEmpty()) {
            cert = runCatching { CertificateFactory.getInstance("X.509").generateCertificates(v1[0].inputStream()).firstOrNull() as? X509Certificate }.getOrNull()
            if (cert != null) scheme = "v1"
        }
        return Report(
            m.attrs["package"].orEmpty(), m.attrs["versionCode"].orEmpty(), m.attrs["versionName"].orEmpty(),
            m.attrs["split"].orEmpty(), m.attrs["configForSplit"].orEmpty(), m.attrs["isFeatureSplit"] == "true",
            m.minSdk, m.permissions.distinct().sorted(),
            cert?.let { hex(MessageDigest.getInstance("SHA-256").digest(it.encoded)) }.orEmpty(),
            cert?.subjectX500Principal?.name.orEmpty(), scheme.ifBlank { "sin firma" },
            hasCode, name, file.length(), sha256(file),
        )
    }

    private fun x509(der: ByteArray) = runCatching {
        CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
    }.getOrNull()

    fun hex(b: ByteArray) = b.joinToString(":") { "%02X".format(it) }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val buf = ByteArray(65536); while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Primer certificado del bloque de firma de APK (v3 si está, si no v2). */
    fun signingBlockCert(file: File): Pair<String, ByteArray>? = runCatching {
        RandomAccessFile(file, "r").use { f ->
            val len = f.length()
            val tailSize = minOf(len, 65557L).toInt()
            val tail = ByteArray(tailSize); f.seek(len - tailSize); f.readFully(tail)
            var eocd = -1
            for (i in tailSize - 22 downTo 0) if (le32(tail, i) == 0x06054b50) { eocd = i; break }
            if (eocd < 0) return null
            val cdOffset = le32(tail, eocd + 16).toLong() and 0xFFFFFFFFL
            if (cdOffset < 32) return null
            val footer = ByteArray(24); f.seek(cdOffset - 24); f.readFully(footer)
            if (String(footer, 8, 16, Charsets.US_ASCII) != "APK Sig Block 42") return null
            val size = ByteBuffer.wrap(footer, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long
            if (size < 24 || size > 64L shl 20) return null
            val start = cdOffset - size - 8
            val block = ByteArray((size - 24 + 8).toInt()); f.seek(start); f.readFully(block)
            val b = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN)
            b.position(8)
            val found = HashMap<Int, ByteBuffer>()
            while (b.remaining() >= 12) {
                val pairLen = b.long.toInt()
                if (pairLen < 4 || pairLen > b.remaining()) break
                val id = b.int
                val value = b.slice().order(ByteOrder.LITTLE_ENDIAN).limit(pairLen - 4) as ByteBuffer
                found[id] = value
                b.position(b.position() + pairLen - 4)
            }
            val (scheme, v) = found[0xf05368c0.toInt()]?.let { "v3" to it } ?: found[0x7109871a]?.let { "v2" to it } ?: return null
            val signers = lp(v); val signer = lp(signers); val signed = lp(signer)
            lp(signed) // digests
            val certs = lp(signed)
            val first = lp(certs)
            scheme to ByteArray(first.remaining()).also { first.get(it) }
        }
    }.getOrNull()

    private fun lp(b: ByteBuffer): ByteBuffer {
        val n = b.int
        require(n in 0..b.remaining())
        val s = b.slice().order(ByteOrder.LITTLE_ENDIAN).limit(n) as ByteBuffer
        b.position(b.position() + n)
        return s
    }

    private fun le32(a: ByteArray, i: Int) = (a[i].toInt() and 0xFF) or ((a[i + 1].toInt() and 0xFF) shl 8) or
        ((a[i + 2].toInt() and 0xFF) shl 16) or ((a[i + 3].toInt() and 0xFF) shl 24)
}

/** Lector del XML binario de Android (solo lo necesario del manifiesto). */
object Axml {
    class Manifest(val attrs: Map<String, String> = emptyMap(), val permissions: List<String> = emptyList(), val minSdk: String = "")

    private val KNOWN = mapOf(0x0101021b to "versionCode", 0x0101021c to "versionName", 0x01010003 to "name",
        0x0101020c to "minSdkVersion", 0x0101055b to "isFeatureSplit")

    fun parse(data: ByteArray): Manifest {
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        if (b.short.toInt() != 0x0003) return Manifest()
        b.short; b.int
        var strings = emptyList<String>()
        var resIds = IntArray(0)
        val attrs = HashMap<String, String>()
        val perms = ArrayList<String>()
        var minSdk = ""
        while (b.remaining() >= 8) {
            val start = b.position()
            val type = b.short.toInt() and 0xFFFF
            val headerSize = b.short.toInt() and 0xFFFF
            val size = b.int
            if (size < 8 || start + size > data.size) break
            when (type) {
                0x0001 -> strings = stringPool(b, start, headerSize)
                0x0180 -> resIds = IntArray((size - 8) / 4) { b.getInt(start + 8 + it * 4) }
                0x0102 -> {
                    val nameIdx = b.getInt(start + 20)
                    val attrStart = b.getShort(start + 24).toInt() and 0xFFFF
                    val attrSize = b.getShort(start + 26).toInt() and 0xFFFF
                    val count = b.getShort(start + 28).toInt() and 0xFFFF
                    val tag = strings.getOrElse(nameIdx) { "" }
                    val base = start + 16 + attrStart
                    val here = HashMap<String, String>()
                    for (i in 0 until count) {
                        val p = base + i * attrSize
                        val an = b.getInt(p + 4)
                        val raw = b.getInt(p + 8)
                        val dataType = data[p + 15].toInt() and 0xFF
                        val value = b.getInt(p + 16)
                        val key = resIds.getOrNull(an)?.let { KNOWN[it] } ?: strings.getOrElse(an) { "" }
                        val v = when {
                            raw >= 0 -> strings.getOrElse(raw) { "" }
                            dataType == 0x03 -> strings.getOrElse(value) { "" }
                            dataType == 0x12 -> (value != 0).toString()
                            dataType == 0x10 || dataType == 0x11 -> value.toString()
                            else -> value.toString()
                        }
                        here[key] = v
                    }
                    when (tag) {
                        "manifest" -> attrs += here
                        "uses-permission", "uses-permission-sdk-23" -> here["name"]?.let { perms += it }
                        "uses-sdk" -> minSdk = here["minSdkVersion"].orEmpty()
                    }
                }
            }
            b.position(start + size)
        }
        return Manifest(attrs, perms, minSdk)
    }

    private fun stringPool(b: ByteBuffer, start: Int, headerSize: Int): List<String> {
        val count = b.getInt(start + 8)
        val flags = b.getInt(start + 16)
        val stringsStart = b.getInt(start + 20)
        val utf8 = flags and 0x100 != 0
        val offsets = start + headerSize
        return List(count) { i ->
            val p = start + stringsStart + b.getInt(offsets + i * 4)
            runCatching { if (utf8) utf8At(b, p) else utf16At(b, p) }.getOrDefault("")
        }
    }

    private fun utf16At(b: ByteBuffer, p0: Int): String {
        var p = p0
        var len = b.getShort(p).toInt() and 0xFFFF; p += 2
        if (len and 0x8000 != 0) { len = ((len and 0x7FFF) shl 16) or (b.getShort(p).toInt() and 0xFFFF); p += 2 }
        val chars = CharArray(len) { b.getChar(p + it * 2) }
        return String(chars)
    }

    private fun utf8At(b: ByteBuffer, p0: Int): String {
        var p = p0
        var n = b.get(p).toInt() and 0xFF; p++
        if (n and 0x80 != 0) p++
        n = b.get(p).toInt() and 0xFF; p++
        if (n and 0x80 != 0) { n = ((n and 0x7F) shl 8) or (b.get(p).toInt() and 0xFF); p++ }
        val bytes = ByteArray(n) { b.get(p + it) }
        return String(bytes, Charsets.UTF_8)
    }
}
