package com.enzohenr.bridge.explore

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import kotlin.math.PI
import kotlin.math.sin

/**
 * Herramientas de audio estándar para probar parlantes y audífonos sin nada propio del fabricante:
 * tono de prueba, volumen del sistema y escuchar los botones multimedia del aparato.
 */
class AudioTools(private val ctx: Context) {
    private val am = ctx.getSystemService(AudioManager::class.java)

    /** Reproduce un tono (sale por el aparato de audio conectado, como cualquier música). */
    fun tone(ms: Int = 900, freq: Double = 660.0, gain: Double = 0.6) {
        val rate = 44_100
        val n = rate * ms / 1000
        val pcm = ShortArray(n) { i ->
            val fade = minOf(1.0, minOf(i, n - i) / (rate * 0.02)) // sin "clic" al inicio y al final
            (sin(2 * PI * freq * i / rate) * gain * fade * Short.MAX_VALUE).toInt().toShort()
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(n * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        try {
            track.write(pcm, 0, n)
            track.play()
            Thread.sleep(ms + 150L)
        } finally {
            try { track.stop() } catch (_: Exception) { }
            track.release()
        }
    }

    val maxVolume: Int get() = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    var volume: Int
        get() = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        set(v) = am.setStreamVolume(AudioManager.STREAM_MUSIC, v.coerceIn(0, maxVolume), 0)

    /**
     * Escucha durante [ms] los botones multimedia (play, pausa, siguiente…) y los cambios de volumen
     * que lleguen desde el aparato. Mientras tanto suena un tono muy bajo para que Android
     * mande los botones a Bridge. Devuelve lo detectado, en texto.
     */
    fun listenButtons(ms: Long, stillRunning: () -> Boolean): List<String> {
        val got = ArrayList<String>()
        val session = MediaSession(ctx, "bridge-prueba")
        session.setCallback(object : MediaSession.Callback() {
            override fun onMediaButtonEvent(i: Intent): Boolean {
                val ev = keyEvent(i) ?: return true
                if (ev.action == KeyEvent.ACTION_DOWN) synchronized(got) { got += keyName(ev.keyCode) }
                return true
            }
            override fun onPlay() { synchronized(got) { got += "play" } }
            override fun onPause() { synchronized(got) { got += "pausa" } }
            override fun onSkipToNext() { synchronized(got) { got += "siguiente" } }
            override fun onSkipToPrevious() { synchronized(got) { got += "anterior" } }
        }, Handler(Looper.getMainLooper())) // el hilo de exploración no tiene "Looper": los avisos llegan por el principal
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
                )
                .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                .build()
        )
        session.isActive = true
        val startVol = volume
        var lastVol = startVol
        val t0 = System.currentTimeMillis()
        try {
            while (System.currentTimeMillis() - t0 < ms && stillRunning()) {
                tone(700, 440.0, 0.03) // casi inaudible: mantiene a Bridge como reproductor activo
                val v = volume
                if (v != lastVol) {
                    synchronized(got) { got += if (v > lastVol) "volumen +" else "volumen −" }
                    lastVol = v
                }
            }
        } finally {
            session.isActive = false
            session.release()
        }
        return synchronized(got) { got.toList() }
    }

    @Suppress("DEPRECATION")
    private fun keyEvent(i: Intent): KeyEvent? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        else i.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)

    private fun keyName(code: Int) = when (code) {
        KeyEvent.KEYCODE_MEDIA_PLAY -> "play"
        KeyEvent.KEYCODE_MEDIA_PAUSE -> "pausa"
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> "play/pausa"
        KeyEvent.KEYCODE_MEDIA_NEXT -> "siguiente"
        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "anterior"
        KeyEvent.KEYCODE_MEDIA_STOP -> "detener"
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "adelantar"
        KeyEvent.KEYCODE_MEDIA_REWIND -> "retroceder"
        else -> "tecla $code"
    }
}
