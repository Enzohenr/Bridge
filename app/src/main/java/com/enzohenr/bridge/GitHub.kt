package com.enzohenr.bridge

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class GitHubException(val code: Int, msg: String) : Exception("GitHub $code: $msg")

/**
 * Cliente mínimo de la API de GitHub.
 *
 * Truco para gastar poco: al consultar el buzón se manda la "marca" (ETag) de la última
 * respuesta. Si no hay nada nuevo GitHub contesta 304, que no descuenta del límite de
 * 5.000 consultas por hora.
 */
class GitHub(private val token: String, val repo: String) {
    class Resp(val code: Int, val body: String, val link: String?)

    @Volatile var rateRemaining: Int = -1
        private set
    @Volatile var calls304: Long = 0
        private set
    @Volatile var calls200: Long = 0
        private set

    private val etags = HashMap<String, String>()

    fun request(method: String, path: String, body: String? = null, useEtag: Boolean = false): Resp {
        val url = if (path.startsWith("https://")) path else "https://api.github.com$path"
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000
            c.readTimeout = 15_000
            c.useCaches = false
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            c.setRequestProperty("User-Agent", "bridge-android")
            val etag = if (useEtag) synchronized(etags) { etags[url] } else null
            if (etag != null) c.setRequestProperty("If-None-Match", etag)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            c.getHeaderField("X-RateLimit-Remaining")?.toIntOrNull()?.let { rateRemaining = it }
            if (code == 304) {
                calls304++
                return Resp(304, "", null)
            }
            calls200++
            val text = (if (code < 300) c.inputStream else c.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code >= 300) throw GitHubException(code, text.take(200))
            if (useEtag) {
                c.getHeaderField("ETag")?.let { e ->
                    synchronized(etags) {
                        if (etags.size > 20) etags.clear()
                        etags[url] = e
                    }
                }
            }
            return Resp(code, text, c.getHeaderField("Link"))
        } finally {
            c.disconnect()
        }
    }

    /** Datos del repo (para verificar el token y que el repo sea privado). */
    fun repoInfo(): JSONObject = JSONObject(request("GET", "/repos/$repo").body)

    /**
     * Comentarios de TODOS los issues del repo actualizados desde [since] (formato ISO, UTC).
     * Devuelve null si no hay nada nuevo (304).
     */
    fun commentsSince(since: String): List<JSONObject>? {
        var path: String? = "/repos/$repo/issues/comments?sort=created&direction=asc&per_page=100&since=$since"
        val out = ArrayList<JSONObject>()
        var first = true
        while (path != null) {
            val r = request("GET", path, useEtag = first)
            if (r.code == 304) return null
            val arr = JSONArray(r.body)
            for (i in 0 until arr.length()) out.add(arr.getJSONObject(i))
            path = nextLink(r.link)
            first = false
            if (out.size >= 1000) break // seguro contra un buzón desbordado
        }
        return out
    }

    /** Publica un comentario y devuelve su id. */
    fun postComment(issue: Int, body: String): Long {
        val r = request("POST", "/repos/$repo/issues/$issue/comments", JSONObject().put("body", body).toString())
        return JSONObject(r.body).getLong("id")
    }

    private fun nextLink(link: String?): String? = link?.split(",")
        ?.map { it.trim() }
        ?.firstOrNull { it.endsWith("rel=\"next\"") }
        ?.substringAfter("<")?.substringBefore(">")
}
