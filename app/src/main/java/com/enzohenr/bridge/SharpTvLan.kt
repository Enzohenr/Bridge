package com.enzohenr.bridge

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Documented AQUOS control, one fresh connection per deliberate tap. This is not a
 * mailbox operation and does not share a response buffer with any other feature.
 */
internal class SharpTvLan(private val context: Context) {
    private val lock = Any()
    private var active: Socket? = null

    fun cancel() = synchronized(lock) { active?.let { runCatching { it.close() } }; Unit }

    @Suppress("DEPRECATION")
    fun send(address: String, key: TvKey, allowed: () -> Boolean): TvOutcome {
        val frame = SharpLe661u.frame(key) ?: return TvOutcome.UNSUPPORTED
        if (NetGuard.refuseAddress(address) != null) return TvOutcome.UNSUPPORTED
        if (!allowed()) return TvOutcome.PERMISSION
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return TvOutcome.NO_WIFI
        val network = cm.allNetworks.firstOrNull {
            cm.getNetworkCapabilities(it)?.let { caps ->
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            } == true
        } ?: return TvOutcome.NO_WIFI
        val socket = Socket()
        synchronized(lock) {
            if (!allowed()) { socket.close(); return TvOutcome.PERMISSION }
            active = socket
        }
        return try {
            socket.use {
                network.bindSocket(it)
                it.connect(InetSocketAddress(address, 10002), 2000)
                synchronized(lock) {
                    if (!allowed() || it.isClosed) return TvOutcome.PERMISSION
                    it.getOutputStream().apply { write(frame); flush() }
                }
                val input = it.getInputStream()
                val end = SystemClock.elapsedRealtime() + 1800
                val result = StringBuilder()
                repeat(12) {
                    val remaining = end - SystemClock.elapsedRealtime()
                    if (remaining <= 0) return TvOutcome.NO_ACK
                    socket.soTimeout = remaining.toInt()
                    when (val b = input.read()) {
                        -1 -> return TvOutcome.NO_ACK
                        13 -> return when (result.toString()) {
                            "OK" -> TvOutcome.OK
                            "ERR" -> TvOutcome.REJECTED
                            else -> TvOutcome.NO_ACK
                        }
                        else -> result.append(b.toChar())
                    }
                }
                TvOutcome.NO_ACK
            }
        } catch (_: IOException) {
            if (allowed()) TvOutcome.NO_ACK else TvOutcome.PERMISSION
        } catch (_: SecurityException) {
            TvOutcome.NO_WIFI
        } finally {
            synchronized(lock) { if (active === socket) active = null }
        }
    }

    /**
     * Sends one fixed frame built by [SharpLe661u] (volume query or exact volume) and returns the reply line
     * without the trailing CR, or null. Never an arbitrary payload.
     */
    @Suppress("DEPRECATION")
    fun exchange(address: String, frame: ByteArray, allowed: () -> Boolean): String? {
        if (NetGuard.refuseAddress(address) != null || !allowed()) return null
        val text = String(frame, Charsets.US_ASCII)
        if (!Regex("^VOLM(\\?{4}|\\d{1,2} {2,3})\r$").matches(text)) return null
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val network = cm.allNetworks.firstOrNull {
            cm.getNetworkCapabilities(it)?.let { caps ->
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            } == true
        } ?: return null
        val socket = Socket()
        synchronized(lock) {
            if (!allowed()) { socket.close(); return null }
            active = socket
        }
        return try {
            socket.use {
                network.bindSocket(it)
                it.connect(InetSocketAddress(address, 10002), 2000)
                synchronized(lock) {
                    if (!allowed() || it.isClosed) return null
                    it.getOutputStream().apply { write(frame); flush() }
                }
                val input = it.getInputStream()
                val end = SystemClock.elapsedRealtime() + 1800
                val result = StringBuilder()
                repeat(16) {
                    val remaining = end - SystemClock.elapsedRealtime()
                    if (remaining <= 0) return null
                    socket.soTimeout = remaining.toInt()
                    when (val b = input.read()) {
                        -1 -> return null
                        13 -> return result.toString()
                        else -> result.append(b.toChar())
                    }
                }
                null
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } finally {
            synchronized(lock) { if (active === socket) active = null }
        }
    }

    /** Fixed, read-only queries. No authentication fallback or arbitrary payload. */
    @Suppress("DEPRECATION")
    fun query(address: String, field: TvIdentityQuery, allowed: () -> Boolean): String? {
        if (NetGuard.refuseAddress(address) != null || !allowed()) return null
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val network = cm.allNetworks.firstOrNull {
            cm.getNetworkCapabilities(it)?.let { caps ->
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            } == true
        } ?: return null
        val socket = Socket()
        synchronized(lock) {
            if (!allowed()) { socket.close(); return null }
            active = socket
        }
        return try {
            socket.use {
                network.bindSocket(it)
                it.connect(InetSocketAddress(address, 10002), 2000)
                synchronized(lock) {
                    if (!allowed() || it.isClosed) return null
                    it.getOutputStream().apply { write(field.frame()); flush() }
                }
                val input = it.getInputStream()
                val end = SystemClock.elapsedRealtime() + 1800
                field.read {
                    val remaining = end - SystemClock.elapsedRealtime()
                    if (remaining <= 0 || !allowed()) -1 else {
                        it.soTimeout = remaining.toInt()
                        input.read()
                    }
                }
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } finally {
            synchronized(lock) { if (active === socket) active = null }
        }
    }
}
