package com.enzohenr.bridge

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * El buzón: revisa los comentarios nuevos del repo, ejecuta los comandos y publica las respuestas.
 *
 * Reglas de seguridad:
 *  - Solo arranca si el repo es PRIVADO.
 *  - Solo acepta comentarios escritos por [allowedLogin].
 *  - Ignora comandos escritos antes de encender el puente (no ejecuta pendientes viejos).
 *
 * Ritmo: cada 1 s si hubo un comando en los últimos 3 min; si no, cada 5 s.
 */
class Mailbox(
    private val gh: GitHub,
    private val settings: Settings,
    private val version: String,
    private val onCommand: (Command) -> Reply,
    private val onState: (String) -> Unit,
) {
    @Volatile private var running = false
    private var thread: Thread? = null

    @Volatile var lastPoll: Long = 0
        private set
    @Volatile var lastCommand: Long = 0
        private set
    @Volatile var commands: Int = 0
        private set
    val startedAt = System.currentTimeMillis()

    val intervalMs: Long
        get() = if (System.currentTimeMillis() - lastCommand < ACTIVE_WINDOW) FAST else SLOW

    fun start() {
        running = true
        thread = Thread({ loop() }, "buzon").also { it.start() }
    }

    fun stop() {
        running = false
        thread?.interrupt()
    }

    private fun loop() {
        try {
            val info = gh.repoInfo()
            if (!info.optBoolean("private", false)) {
                fail("El repo ${gh.repo} es PÚBLICO: el puente no arranca (cualquiera podría escribir comandos).")
                return
            }
            val cutoff = iso(System.currentTimeMillis() - 60_000)
            var since = cutoff
            var lastId = settings.lastId
            val login = settings.allowedLogin
            gh.postComment(
                settings.controlIssue,
                "RESP inicio\n```json\n" + JSONObject()
                    .put("app", "Bridge $version")
                    .put("acepta_de", login)
                    .put("protocolo", Protocol.VERSION)
                    .toString(1) + "\n```"
            )
            EventLog.add("info", "Puente activo en ${gh.repo} (acepta comandos de $login)")
            onState("Escuchando")
            var errors = 0
            while (running) {
                try {
                    lastPoll = System.currentTimeMillis()
                    val list = gh.commentsSince(since)
                    if (list != null) {
                        for (c in list) {
                            if (!running) break
                            val id = c.getLong("id")
                            since = maxOf(since, c.optString("updated_at", since))
                            if (id <= lastId) continue
                            lastId = id
                            settings.lastId = id
                            if (c.optString("created_at", "") < cutoff) continue
                            val text = Protocol.commandText(c.optString("body", "")) ?: continue
                            val author = c.optJSONObject("user")?.optString("login", "").orEmpty()
                            val issue = c.optString("issue_url", "").substringAfterLast("/").toIntOrNull() ?: continue
                            if (!author.equals(login, ignoreCase = true)) {
                                EventLog.add("bloqueo", "Ignorado: comando de \"$author\" (no autorizado) en #$issue")
                                continue
                            }
                            handle(id, issue, text)
                        }
                    }
                    if (errors > 0) onState("Escuchando")
                    errors = 0
                    sleep(intervalMs)
                } catch (e: InterruptedException) {
                    break
                } catch (e: GitHubException) {
                    if (e.code == 401 || e.code == 403 && e.message.orEmpty().contains("Resource not accessible")) {
                        fail("GitHub rechazó el token (${e.code}). Revisa el token en Ajustes.")
                        return
                    }
                    errors++
                    backoff(errors, e)
                } catch (e: Exception) {
                    errors++
                    backoff(errors, e)
                }
            }
        } catch (e: InterruptedException) {
            // apagado normal
        } catch (e: Exception) {
            fail("No se pudo iniciar: ${e.message?.take(120)}")
            return
        }
        EventLog.add("info", "Puente detenido")
    }

    private fun handle(id: Long, issue: Int, text: String) {
        lastCommand = System.currentTimeMillis()
        commands++
        val t0 = System.currentTimeMillis()
        EventLog.add("cmd", "#$issue ▶ ${text.take(120)}", JSONObject().put("id", id).put("issue", issue).put("cmd", text))
        val reply = try {
            onCommand(Protocol.parse(text, id, issue))
        } catch (e: IllegalArgumentException) {
            Reply(Reply.MAL_FORMADO, msg = e.message)
        }
        val ms = System.currentTimeMillis() - t0
        EventLog.add(
            if (reply.code == Reply.BLOQUEADO) "bloqueo" else "resp",
            "#$issue ◀ ${reply.code}${reply.msg?.let { ": " + it.take(80) } ?: ""} ($ms ms)",
            JSONObject().put("id", id).put("code", reply.code).put("ms", ms)
        )
        gh.postComment(issue, Protocol.formatReply(id, reply, ms))
    }

    private fun backoff(errors: Int, e: Exception) {
        val wait = minOf(60_000L, 2_000L shl minOf(errors - 1, 5))
        EventLog.add("error", "Error de red (${e.message?.take(60)}); reintento en ${wait / 1000} s")
        onState("Sin conexión, reintentando")
        sleep(wait)
    }

    private fun fail(msg: String) {
        running = false
        EventLog.add("error", msg)
        onState("Detenido: $msg")
    }

    private fun sleep(ms: Long) = Thread.sleep(ms)

    companion object {
        const val FAST = 1_000L
        const val SLOW = 5_000L
        const val ACTIVE_WINDOW = 3 * 60_000L

        fun iso(t: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(t))
    }
}
