package br.com.meulooptv.domain

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentValidatorTest {
    private val id = "aqz-KE-bpKQ"

    @Test
    fun trecho_valido() {
        assertNull(SegmentValidator.validate(LoopSegment(id, 155_000, 192_000), LoopMode.SEGMENT_INFINITE, 900_000))
        assertNull(SegmentValidator.validate(LoopSegment(id, 0, null), LoopMode.SEGMENT_INFINITE))
    }

    @Test
    fun inicio_maior_que_fim() {
        val msg = SegmentValidator.validate(LoopSegment(id, 192_000, 155_000), LoopMode.SEGMENT_INFINITE)
        assertNotNull(msg)
        assertTrue(msg!!.contains("menor"))
    }

    @Test
    fun trecho_fora_da_duracao() {
        assertNotNull(SegmentValidator.validate(LoopSegment(id, 1_000_000, 1_100_000), LoopMode.SEGMENT_INFINITE, 900_000))
        assertNotNull(SegmentValidator.validate(LoopSegment(id, 800_000, 1_100_000), LoopMode.SEGMENT_INFINITE, 900_000))
    }

    @Test
    fun trecho_curto_demais_e_id_invalido() {
        assertNotNull(SegmentValidator.validate(LoopSegment(id, 1_000, 1_500), LoopMode.SEGMENT_INFINITE))
        assertNotNull(SegmentValidator.validate(LoopSegment("xyz", 0, 10_000), LoopMode.SEGMENT_INFINITE))
    }

    @Test
    fun video_completo_ignora_limites() {
        assertNull(SegmentValidator.validate(LoopSegment(id, 50_000, 10_000), LoopMode.FULL_VIDEO_INFINITE))
    }

    @Test
    fun quantidade_de_repeticoes() {
        val plan = LoopPlan.single(LoopSegment(id, 0, 10_000), LoopMode.REPEAT_COUNT, repeatCount = 0)
        assertNotNull(SegmentValidator.validatePlan(plan))
    }
}
