package br.com.meulooptv.cloud

import br.com.meulooptv.domain.LoopMode
import br.com.meulooptv.playback.EngineType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudModelsTest {

    private val json = """
        [
          {"id":"b","youtube_id":"aqz-KE-bpKQ","title":"Segundo","start_ms":155000,"end_ms":192000,
           "mode":"SEGMENT_INFINITE","repeat_count":1,"engine":"OFFICIAL","visible":true,"favorite":false,
           "position":1,"created_at":"2026-12-08T10:00:00Z","updated_at":"2026-12-08T10:00:00Z"},
          {"id":"a","youtube_id":"dQw4w9WgXcQ","title":"Favorito","start_ms":0,"end_ms":null,
           "mode":"FULL_VIDEO_INFINITE","repeat_count":1,"engine":"EMBEDDED","visible":false,"favorite":true,
           "position":5,"created_at":"2026-12-08T09:00:00Z","updated_at":"2026-12-08T09:00:00Z"},
          {"id":"c","youtube_id":"aqz-KE-bpKQ","title":"Modo desconhecido","start_ms":1000,"end_ms":5000,
           "mode":"XYZ","repeat_count":0,"engine":"?","visible":true,"favorite":false,
           "position":0,"created_at":"2026-12-08T11:00:00Z","updated_at":"2026-12-08T11:00:00Z"}
        ]
    """.trimIndent()

    @Test
    fun le_a_lista_e_ordena_favoritos_primeiro() {
        val list = CloudVideo.parseList(json)
        assertEquals(listOf("a", "c", "b"), list.map { it.id })
        val fav = list[0]
        assertNull(fav.endMs)
        assertEquals(LoopMode.FULL_VIDEO_INFINITE, fav.mode)
        assertEquals(EngineType.EMBEDDED, fav.engine)
        assertFalse(fav.visible)
        val desconhecido = list[1]
        assertEquals(LoopMode.SEGMENT_INFINITE, desconhecido.mode)
        assertEquals(EngineType.OFFICIAL, desconhecido.engine)
        assertEquals(1, desconhecido.repeatCount)
    }

    @Test
    fun segmento_do_video_completo_ignora_limites() {
        val fav = CloudVideo.parseList(json).first { it.id == "a" }
        assertEquals(0L, fav.segment().startMs)
        assertNull(fav.segment().endMs)
        val b = CloudVideo.parseList(json).first { it.id == "b" }
        assertEquals(155_000L, b.segment().startMs)
        assertEquals(192_000L, b.segment().endMs)
    }

    @Test
    fun cache_ida_e_volta() {
        val list = CloudVideo.parseList(json)
        assertEquals(list, CloudVideo.parseList(CloudVideo.listToJson(list)))
    }

    @Test
    fun le_o_retorno_do_tv_poll() {
        val p = PollResult.parse(
            """{"paired":true,"family_name":"Família","tv_name":"TV da sala",
               "commands":[{"id":7,"command":"PLAY_VIDEO","video_id":"b"},{"id":8,"command":"PAUSE","video_id":null}]}""",
        )
        assertTrue(p.paired)
        assertEquals("TV da sala", p.tvName)
        assertEquals(2, p.commands.size)
        assertEquals("b", p.commands[0].videoId)
        assertNull(p.commands[1].videoId)
        assertFalse(PollResult.parse("""{"paired":false}""").paired)
        assertEquals("123456", PollResult.parseText("\"123456\""))
    }
}
