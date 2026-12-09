package br.com.meulooptv.core

import java.net.URI
import java.net.URLDecoder

/** Utilidades para links do YouTube. Não acessa a rede. */
object YouTubeUrl {

    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val PATH_PREFIXES = setOf("embed", "shorts", "live", "v", "e")

    fun isValidId(id: String): Boolean = VIDEO_ID.matches(id)

    /**
     * Extrai o ID de 11 caracteres de links como:
     * youtube.com/watch?v=ID, youtu.be/ID, youtube.com/shorts/ID, /embed/ID, /live/ID,
     * m.youtube.com, music.youtube.com, youtube-nocookie.com — ou o próprio ID.
     */
    fun extractVideoId(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        if (isValidId(text)) return text
        val uri = parse(text) ?: return null
        val host = normalizedHost(uri) ?: return null
        val segments = (uri.rawPath ?: "").split('/').filter { it.isNotEmpty() }

        val candidate = when {
            host == "youtu.be" -> segments.firstOrNull()
            isYouTubeHost(host) -> when {
                segments.firstOrNull() == "watch" -> queryParam(uri.rawQuery, "v")
                segments.size >= 2 && segments[0] in PATH_PREFIXES -> segments[1]
                else -> queryParam(uri.rawQuery, "v")
            }
            else -> null
        }
        return candidate?.takeIf { isValidId(it) }
    }

    /** Lê o parâmetro t= ou start= (ex.: "155", "155s", "2m35s"). */
    fun extractStartMs(input: String): Long? {
        val uri = parse(input.trim()) ?: return null
        val raw = queryParam(uri.rawQuery, "t")
            ?: queryParam(uri.rawQuery, "start")
            ?: return null
        val value = if (raw.all { it.isDigit() }) "${raw}s" else raw
        return TimeFormat.parseToMs(value)
    }

    fun thumbnailUrl(videoId: String): String = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

    fun watchUrl(videoId: String, startMs: Long? = null): String {
        val base = "https://www.youtube.com/watch?v=$videoId"
        val sec = (startMs ?: 0L) / 1000
        return if (sec > 0) "$base&t=${sec}s" else base
    }

    private fun parse(text: String): URI? {
        val withScheme = if (text.startsWith("http://", true) || text.startsWith("https://", true)) {
            text
        } else {
            "https://$text"
        }
        return try {
            URI(withScheme.replace(" ", "%20"))
        } catch (e: Exception) {
            null
        }
    }

    private fun normalizedHost(uri: URI): String? {
        var host = uri.host?.lowercase() ?: return null
        for (prefix in listOf("www.", "m.", "music.")) {
            host = host.removePrefix(prefix)
        }
        return host
    }

    private fun isYouTubeHost(host: String): Boolean =
        host == "youtube.com" || host == "youtube-nocookie.com" || host.endsWith(".youtube.com")

    private fun queryParam(rawQuery: String?, name: String): String? {
        if (rawQuery.isNullOrEmpty()) return null
        for (pair in rawQuery.split('&')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            if (pair.substring(0, idx) == name) {
                return try {
                    URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                } catch (e: Exception) {
                    null
                }
            }
        }
        return null
    }
}
