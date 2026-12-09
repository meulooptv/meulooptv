package br.com.meulooptv.cloud

import br.com.meulooptv.domain.LoopMode
import br.com.meulooptv.domain.LoopSegment
import br.com.meulooptv.playback.EngineType
import org.json.JSONArray
import org.json.JSONObject

/** Um vídeo da lista da família (tabela public.videos). */
data class CloudVideo(
    val id: String,
    val youtubeId: String,
    val title: String,
    val startMs: Long,
    val endMs: Long?,
    val mode: LoopMode,
    val repeatCount: Int,
    val engine: EngineType,
    val visible: Boolean,
    val favorite: Boolean,
    val position: Int,
    val createdAt: String,
    val updatedAt: String,
) {
    fun segment(): LoopSegment =
        if (mode == LoopMode.FULL_VIDEO_INFINITE) {
            LoopSegment(youtubeId, 0L, null, title)
        } else {
            LoopSegment(youtubeId, startMs, endMs, title)
        }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("youtube_id", youtubeId)
        .put("title", title)
        .put("start_ms", startMs)
        .put("end_ms", endMs ?: JSONObject.NULL)
        .put("mode", mode.name)
        .put("repeat_count", repeatCount)
        .put("engine", engine.name)
        .put("visible", visible)
        .put("favorite", favorite)
        .put("position", position)
        .put("created_at", createdAt)
        .put("updated_at", updatedAt)

    companion object {
        fun fromJson(o: JSONObject) = CloudVideo(
            id = o.getString("id"),
            youtubeId = o.getString("youtube_id"),
            title = o.optString("title"),
            startMs = o.optLong("start_ms", 0L),
            endMs = if (o.isNull("end_ms")) null else o.getLong("end_ms"),
            mode = runCatching { LoopMode.valueOf(o.optString("mode")) }.getOrDefault(LoopMode.DEFAULT),
            repeatCount = o.optInt("repeat_count", 1).coerceAtLeast(1),
            engine = if (o.optString("engine") == "EMBEDDED") EngineType.EMBEDDED else EngineType.OFFICIAL,
            visible = o.optBoolean("visible", true),
            favorite = o.optBoolean("favorite", false),
            position = o.optInt("position", 0),
            createdAt = o.optString("created_at"),
            updatedAt = o.optString("updated_at"),
        )

        /** Ordem da TV: favoritos primeiro, depois a posição e a data de inclusão. */
        fun parseList(json: String): List<CloudVideo> {
            val arr = JSONArray(json)
            return (0 until arr.length())
                .map { fromJson(arr.getJSONObject(it)) }
                .sortedWith(compareByDescending<CloudVideo> { it.favorite }.thenBy { it.position }.thenBy { it.createdAt })
        }

        fun listToJson(list: List<CloudVideo>): String =
            JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()
    }
}

/** Uma sequência: vários vídeos da lista tocados um depois do outro, em loop (tabela public.playlists). */
data class CloudPlaylist(
    val id: String,
    val title: String,
    val videoIds: List<String>,
    val visible: Boolean,
    val position: Int,
    val createdAt: String,
) {
    /** Os vídeos na ordem da sequência, pulando os escondidos e os que foram apagados. */
    fun playableVideos(library: List<CloudVideo>): List<CloudVideo> {
        val byId = library.associateBy { it.id }
        return videoIds.mapNotNull { byId[it] }.filter { it.visible }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("video_ids", JSONArray(videoIds))
        .put("visible", visible)
        .put("position", position)
        .put("created_at", createdAt)

    companion object {
        fun fromJson(o: JSONObject): CloudPlaylist {
            val ids = o.optJSONArray("video_ids") ?: JSONArray()
            return CloudPlaylist(
                id = o.getString("id"),
                title = o.optString("title"),
                videoIds = (0 until ids.length()).map { ids.getString(it) },
                visible = o.optBoolean("visible", true),
                position = o.optInt("position", 0),
                createdAt = o.optString("created_at"),
            )
        }

        fun parseList(json: String): List<CloudPlaylist> {
            val arr = JSONArray(json)
            return (0 until arr.length())
                .map { fromJson(arr.getJSONObject(it)) }
                .sortedWith(compareBy<CloudPlaylist> { it.position }.thenBy { it.createdAt })
        }

        fun listToJson(list: List<CloudPlaylist>): String =
            JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()
    }
}

data class TvCommand(val id: Long, val command: String, val videoId: String?, val playlistId: String? = null)

data class PollResult(
    val paired: Boolean,
    val familyName: String?,
    val tvName: String?,
    val commands: List<TvCommand>,
) {
    companion object {
        fun parse(json: String): PollResult {
            val o = JSONObject(json)
            val cmds = o.optJSONArray("commands") ?: JSONArray()
            return PollResult(
                paired = o.optBoolean("paired", false),
                familyName = if (o.isNull("family_name")) null else o.optString("family_name"),
                tvName = if (o.isNull("tv_name")) null else o.optString("tv_name"),
                commands = (0 until cmds.length()).map {
                    val c = cmds.getJSONObject(it)
                    TvCommand(
                        id = c.optLong("id"),
                        command = c.optString("command"),
                        videoId = if (c.isNull("video_id")) null else c.optString("video_id"),
                        playlistId = if (c.isNull("playlist_id")) null else c.optString("playlist_id"),
                    )
                },
            )
        }

        /** Funções que retornam texto chegam como string JSON: "\"123456\"". */
        fun parseText(json: String): String {
            val t = json.trim()
            return if (t.startsWith("\"")) org.json.JSONTokener(t).nextValue().toString() else t
        }
    }
}
