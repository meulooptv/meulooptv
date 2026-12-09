package br.com.meulooptv.playback

import br.com.meulooptv.domain.LoopMode
import br.com.meulooptv.domain.LoopPlan
import br.com.meulooptv.domain.LoopSegment
import org.json.JSONArray
import org.json.JSONObject

/**
 * O que tocar: o plano de loop (um trecho ou uma sequência) e, para cada trecho, o ID do
 * vídeo na lista da nuvem — assim o celular sabe qual vídeo da sequência está na tela.
 * Viaja entre telas e serviço como texto JSON.
 */
data class PlaybackRequest(
    val plan: LoopPlan,
    val cloudIds: List<String?> = List(plan.segments.size) { null },
    val playlistId: String? = null,
) {
    fun cloudIdAt(index: Int): String? = cloudIds.getOrNull(index)

    fun toJson(): String = JSONObject()
        .put("mode", plan.mode.name)
        .put("repeat", plan.repeatCount)
        .put("playlist", playlistId ?: JSONObject.NULL)
        .put(
            "segments",
            JSONArray().apply {
                plan.segments.forEachIndexed { i, s ->
                    put(
                        JSONObject()
                            .put("v", s.videoId)
                            .put("s", s.startMs)
                            .put("e", s.endMs ?: JSONObject.NULL)
                            .put("t", s.title ?: JSONObject.NULL)
                            .put("c", cloudIdAt(i) ?: JSONObject.NULL),
                    )
                }
            },
        )
        .toString()

    companion object {
        fun single(segment: LoopSegment, mode: LoopMode, repeatCount: Int, cloudId: String? = null) =
            PlaybackRequest(LoopPlan.single(segment, mode, repeatCount), listOf(cloudId))

        /** Null quando o texto não é um pedido válido. */
        fun fromJson(json: String?): PlaybackRequest? = runCatching {
            val o = JSONObject(json ?: return null)
            val arr = o.getJSONArray("segments")
            val segs = ArrayList<LoopSegment>()
            val ids = ArrayList<String?>()
            for (i in 0 until arr.length()) {
                val s = arr.getJSONObject(i)
                segs += LoopSegment(
                    videoId = s.getString("v"),
                    startMs = s.optLong("s", 0L),
                    endMs = if (s.isNull("e")) null else s.getLong("e"),
                    title = if (s.isNull("t")) null else s.optString("t"),
                )
                ids += if (s.isNull("c")) null else s.optString("c")
            }
            val mode = runCatching { LoopMode.valueOf(o.optString("mode")) }.getOrDefault(LoopMode.DEFAULT)
            PlaybackRequest(
                LoopPlan(segs, mode, o.optInt("repeat", 1).coerceAtLeast(1)),
                ids,
                if (o.isNull("playlist")) null else o.optString("playlist"),
            )
        }.getOrNull()
    }
}
