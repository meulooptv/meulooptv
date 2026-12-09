package br.com.meulooptv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeUrlTest {
    private val id = "aqz-KE-bpKQ"

    @Test
    fun extrai_id_de_varios_formatos() {
        assertEquals(id, YouTubeUrl.extractVideoId("https://www.youtube.com/watch?v=$id"))
        assertEquals(id, YouTubeUrl.extractVideoId("https://youtube.com/watch?feature=share&v=$id&t=10"))
        assertEquals(id, YouTubeUrl.extractVideoId("https://youtu.be/$id?si=abcdef"))
        assertEquals(id, YouTubeUrl.extractVideoId("youtu.be/$id"))
        assertEquals(id, YouTubeUrl.extractVideoId("https://m.youtube.com/watch?v=$id"))
        assertEquals(id, YouTubeUrl.extractVideoId("https://www.youtube.com/shorts/$id"))
        assertEquals(id, YouTubeUrl.extractVideoId("https://www.youtube.com/embed/$id?start=5"))
        assertEquals(id, YouTubeUrl.extractVideoId("https://www.youtube.com/live/$id"))
        assertEquals(id, YouTubeUrl.extractVideoId("https://music.youtube.com/watch?v=$id"))
        assertEquals(id, YouTubeUrl.extractVideoId("  $id  "))
    }

    @Test
    fun rejeita_links_invalidos() {
        assertNull(YouTubeUrl.extractVideoId(""))
        assertNull(YouTubeUrl.extractVideoId("https://vimeo.com/123456"))
        assertNull(YouTubeUrl.extractVideoId("https://www.youtube.com/watch?v=curto"))
        assertNull(YouTubeUrl.extractVideoId("https://www.youtube.com/channel/UCabc"))
        assertNull(YouTubeUrl.extractVideoId("não é link"))
    }

    @Test
    fun le_tempo_inicial_do_link() {
        assertEquals(155_000L, YouTubeUrl.extractStartMs("https://youtu.be/$id?t=155"))
        assertEquals(155_000L, YouTubeUrl.extractStartMs("https://www.youtube.com/watch?v=$id&t=2m35s"))
        assertNull(YouTubeUrl.extractStartMs("https://www.youtube.com/watch?v=$id"))
    }

    @Test
    fun monta_links() {
        assertEquals("https://www.youtube.com/watch?v=$id&t=155s", YouTubeUrl.watchUrl(id, 155_400))
        assertEquals("https://www.youtube.com/watch?v=$id", YouTubeUrl.watchUrl(id, 0))
    }
}
