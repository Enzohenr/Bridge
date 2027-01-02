package com.enzohenr.bridge

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Ajustes guardados en el celular. El token va cifrado con una llave del chip seguro. */
class Settings(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("bridge", Context.MODE_PRIVATE)

    /** Preferencia local de apariencia: no se envía al buzón. */
    var theme: BridgeTheme
        get() = BridgeTheme.fromKey(p.getString("ui_theme", null))
        set(v) = p.edit().putString("ui_theme", v.key).apply()

    /** Repo PRIVADO del buzón (issues). El código de la app vive aparte y puede ser público. */
    var repo: String
        get() = p.getString("repo", null) ?: "Enzohenr/bridge-buzon"
        set(v) = p.edit().putString("repo", v.trim()).apply()

    /** Único usuario de GitHub cuyos comandos se aceptan. */
    var allowedLogin: String
        get() = p.getString("login", null) ?: "Enzohenr"
        set(v) = p.edit().putString("login", v.trim()).apply()

    /** Issue donde la app avisa que se encendió. */
    var controlIssue: Int
        get() = p.getInt("control", 1)
        set(v) = p.edit().putInt("control", v).apply()

    var token: String
        get() = p.getString("token_enc", null)?.let { Secrets.decrypt(it) } ?: ""
        set(v) = p.edit().putString("token_enc", if (v.isBlank()) null else Secrets.encrypt(v.trim())).apply()

    val hasToken: Boolean get() = token.isNotBlank()

    /** Interruptor principal del puente. */
    var on: Boolean
        get() = p.getBoolean("on", false)
        set(v) = p.edit().putBoolean("on", v).apply()

    /** Aparatos para Alexa (enchufes imitados en el Wi-Fi). Parte apagado. */
    var alexaOn: Boolean
        get() = p.getBoolean("alexa_on", false)
        set(v) = p.edit().putBoolean("alexa_on", v).apply()

    /** Nombres, activos y entradas de los aparatos para Alexa (JSON, ver [AlexaDevice.parse]). */
    /** Último aparato con que se conectó el teclado Bluetooth (dirección). */
    var hidHost: String
        get() = p.getString("hid_host", null) ?: ""
        set(v) = p.edit().putString("hid_host", v).apply()

    /** Aparatos con el interruptor de depuración por red encendido (apagado por defecto). */
    var adbOn: Set<String>
        get() = p.getStringSet("adb_on", emptySet())?.toSet() ?: emptySet()
        set(v) = p.edit().putStringSet("adb_on", v.toSet()).apply()

    /** Aparatos con el interruptor del explorador FTP encendido (apagado por defecto). */
    var ftpOn: Set<String>
        get() = p.getStringSet("ftp_on", emptySet())?.toSet() ?: emptySet()
        set(v) = p.edit().putStringSet("ftp_on", v.toSet()).apply()

    /** Usuario y puerto del FTP de cada aparato. La clave no se guarda. */
    fun ftpUser(id: String): String = p.getString("ftp_user_$id", null) ?: ""
    fun ftpPort(id: String): Int = p.getInt("ftp_port_$id", 3922)
    fun setFtpLogin(id: String, user: String, port: Int) = p.edit().putString("ftp_user_$id", user).putInt("ftp_port_$id", port).apply()

    var alexaConfig: String?
        get() = p.getString("alexa_config", null)
        set(v) = p.edit().putString("alexa_config", v).apply()

    /** Último comentario procesado (para no repetir comandos tras un reinicio). */
    var lastId: Long
        get() = p.getLong("last_id", 0L)
        set(v) = p.edit().putLong("last_id", v).apply()
}

/** Cifra con AES-GCM usando una llave guardada en el almacén seguro de Android (no se puede extraer). */
object Secrets {
    private const val ALIAS = "bridge_token_key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return g.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(c.iv + ct, Base64.NO_WRAP)
    }

    fun decrypt(s: String): String? = try {
        val b = Base64.decode(s, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
        String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8)
    } catch (_: Exception) {
        null
    }
}
