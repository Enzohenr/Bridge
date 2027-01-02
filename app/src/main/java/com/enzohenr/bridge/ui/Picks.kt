package com.enzohenr.bridge.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri

/** Selectores de archivos de Android que devuelven el resultado a la pantalla que los pidió. */
internal object Picks {
    const val FTP_SAVE = 73
    const val FTP_UPLOAD = 74
    const val APK_REVIEW = 75
    private val pending = HashMap<Int, (Uri) -> Unit>()

    @Suppress("DEPRECATION")
    fun start(a: Activity, intent: Intent, code: Int, done: (Uri) -> Unit): Boolean {
        pending[code] = done
        return runCatching { a.startActivityForResult(intent, code) }.isSuccess.also { if (!it) pending.remove(code) }
    }

    /** true si el resultado era de aquí. */
    fun deliver(code: Int, ok: Boolean, uri: Uri?): Boolean {
        val cb = pending.remove(code) ?: return code == FTP_SAVE || code == FTP_UPLOAD || code == APK_REVIEW
        if (ok && uri != null) cb(uri)
        return true
    }
}
