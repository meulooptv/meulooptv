package br.com.meulooptv.loop

import br.com.meulooptv.domain.LoopMode
import br.com.meulooptv.domain.LoopPlan
import br.com.meulooptv.domain.LoopSegment
import br.com.meulooptv.playback.PlayerError
import br.com.meulooptv.playback.PlayerStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes automáticos do motor A-B com player simulado (relógio virtual).
 * Exemplo do enunciado: trecho de 02:35 a 03:12 num vídeo de 15 minutos.
 */
class LoopStateMachineTest {

    private val video = "aqz-KE-bpKQ"
    private val start = 155_000L   // 02:35
    private val end = 192_000L     // 03:12
    private val segLen = end - start

    private fun plan(mode: LoopMode = LoopMode.SEGMENT_INFINITE, repeat: Int = 1) =
        LoopPlan.single(LoopSegment(video, start, end), mode, repeat)

    private fun started(player: SimulatedPlayer, p: LoopPlan = plan(), cfg: LoopConfig = LoopConfig()): LoopStateMachine {
        val m = LoopStateMachine(cfg)
        m.start(p, 0)
        return m
    }

    @Test
    fun cem_repeticoes_consecutivas() {
        val player = SimulatedPlayer(startPositionMs = 0) // começa do zero: o motor entra no trecho
        val m = started(player)
        simulate(m, player, 0, 150L * segLen, stopWhen = { it.state.completedLoops >= 100 })

        assertTrue("completou ${m.state.completedLoops}", m.state.completedLoops >= 100)
        assertTrue(m.state.status != LoopStatus.FAILED)
        // 1 seek para entrar no trecho + 1 por volta: nenhum seek duplicado.
        assertEquals((m.state.completedLoops + 1).toInt(), player.seekCount)
        // Retorno: atraso = latência do seek (200 ms) + intervalo de monitoramento.
        val overshoot = player.positionsBeforeSeek.drop(1).maxOf { it - end }
        assertTrue("ultrapassou o fim em $overshoot ms", overshoot < player.seekLatencyMs + 150)
    }

    @Test
    fun oito_horas_simuladas_com_travamentos() {
        val player = SimulatedPlayer(startPositionMs = start)
        val m = started(player)
        val eightHours = 8L * 3600_000L
        var nextStall = 20L * 60_000L
        simulate(m, player, 0, eightHours, hook = { now ->
            if (now >= nextStall) {
                player.injectStall(now, 3_000) // queda de banda de 3 s a cada 20 min
                nextStall += 20L * 60_000L
            }
        })
        val expected = eightHours / segLen
        assertTrue("voltas=${m.state.completedLoops} esperado≈$expected", m.state.completedLoops >= expected * 95 / 100)
        assertTrue(m.state.status == LoopStatus.PLAYING || m.state.status == LoopStatus.SEEKING || m.state.status == LoopStatus.BUFFERING)
        assertEquals(m.state.completedLoops.toInt(), player.seekCount)
        assertEquals(0, player.loadCount)
    }

    @Test
    fun nao_envia_seek_duplicado_enquanto_aguarda_confirmacao() {
        val player = SimulatedPlayer(startPositionMs = end - 1_000, seekLatencyMs = 3_000)
        val m = started(player)
        simulate(m, player, 0, 5_000)
        assertEquals(1L, m.state.completedLoops)
        assertEquals(1, player.seekCount)
    }

    @Test
    fun respeita_pausa_feita_pelo_controle_remoto() {
        val player = SimulatedPlayer(startPositionMs = start)
        val m = started(player)
        val t1 = simulate(m, player, 0, 10_000)
        player.status = PlayerStatus.PAUSED // usuário pausou no próprio player
        val playsBefore = player.playCount
        val t2 = simulate(m, player, t1, t1 + 10 * 60_000L)
        assertEquals(LoopStatus.PAUSED_BY_USER, m.state.status)
        assertEquals(playsBefore, player.playCount)
        val loopsWhilePaused = m.state.completedLoops

        player.status = PlayerStatus.PLAYING // usuário retomou
        simulate(m, player, t2, t2 + 3 * segLen)
        assertTrue(m.state.completedLoops >= loopsWhilePaused + 2)
    }

    @Test
    fun pausar_e_continuar_pelo_aplicativo() {
        val player = SimulatedPlayer(startPositionMs = start)
        val m = started(player)
        var now = simulate(m, player, 0, 5_000)
        m.userPause(now).forEach { player.apply(it, now) }
        val pos = player.positionMs
        now = simulate(m, player, now, now + 60_000)
        assertEquals(LoopStatus.PAUSED_BY_USER, m.state.status)
        assertEquals(pos, player.positionMs)

        m.userResume(now).forEach { player.apply(it, now) }
        simulate(m, player, now, now + 2 * segLen)
        assertTrue(m.state.completedLoops >= 1)
    }

    @Test
    fun buffering_nao_conta_como_reproducao() {
        val player = SimulatedPlayer(startPositionMs = start)
        val m = started(player)
        val now = simulate(m, player, 0, 10_000)
        player.injectStall(now, 20_000)
        val loopsBefore = m.state.completedLoops
        val seeksBefore = player.seekCount
        val after = simulate(m, player, now, now + 20_000)
        assertEquals(loopsBefore, m.state.completedLoops)
        assertEquals(seeksBefore, player.seekCount)
        // Depois do travamento ainda faltam ~27 s do trecho: a volta só ocorre depois disso.
        simulate(m, player, after, after + 20_000)
        assertEquals(loopsBefore, m.state.completedLoops)
        simulate(m, player, after + 20_000, after + 30_000)
        assertEquals(loopsBefore + 1, m.state.completedLoops)
    }

    @Test
    fun seek_nao_suportado_nao_entra_em_ciclo_infinito() {
        val player = SimulatedPlayer(startPositionMs = end - 2_000)
        player.ignoreSeeks = true
        val cfg = LoopConfig()
        val m = started(player, cfg = cfg)
        simulate(m, player, 0, 10 * 60_000L)
        assertEquals(LoopStatus.FAILED, m.state.status)
        assertEquals(FailureKind.SEEK_UNSUPPORTED, m.state.failure)
        assertTrue("seeks=${player.seekCount}", player.seekCount <= cfg.maxSeekAttempts)
    }

    @Test
    fun erro_permanente_para_sem_repetir() {
        val player = SimulatedPlayer(startPositionMs = start)
        player.error = PlayerError(150, "O dono do vídeo não permite incorporação.", permanent = true)
        val m = started(player)
        simulate(m, player, 0, 5 * 60_000L)
        assertEquals(LoopStatus.FAILED, m.state.status)
        assertEquals(FailureKind.PERMANENT_ERROR, m.state.failure)
        assertEquals(0, player.loadCount)
        assertEquals(0, player.seekCount)
    }

    @Test
    fun erro_temporario_tem_limite_de_tentativas() {
        val player = SimulatedPlayer(startPositionMs = start)
        player.error = PlayerError(5, "Falha de reprodução.", permanent = false)
        player.errorSurvivesLoad = true
        val cfg = LoopConfig()
        val m = started(player, cfg = cfg)
        simulate(m, player, 0, 30 * 60_000L)
        assertEquals(LoopStatus.FAILED, m.state.status)
        assertEquals(FailureKind.RECOVERY_EXHAUSTED, m.state.failure)
        assertEquals(cfg.maxRecoveries, player.loadCount)
    }

    @Test
    fun erro_temporario_se_recupera() {
        val player = SimulatedPlayer(startPositionMs = start)
        val m = started(player)
        val now = simulate(m, player, 0, 10_000)
        player.error = PlayerError(5, "Falha de reprodução.", permanent = false)
        simulate(m, player, now, now + 3 * segLen)
        assertEquals(1, player.loadCount)
        assertTrue(m.state.completedLoops >= 2)
        assertTrue(m.state.status != LoopStatus.FAILED)
    }

    @Test
    fun desconexao_e_reconexao() {
        val player = SimulatedPlayer(startPositionMs = start)
        val m = started(player)
        val t1 = simulate(m, player, 0, 5_000)
        player.available = false
        val t2 = simulate(m, player, t1, t1 + 60_000)
        assertEquals(LoopStatus.DISCONNECTED, m.state.status)
        player.available = true
        simulate(m, player, t2, t2 + 2 * segLen)
        assertTrue(m.state.completedLoops >= 1)
        assertTrue(m.state.status != LoopStatus.DISCONNECTED)
    }

    @Test
    fun rede_restaurada_recarrega_o_video() {
        val player = SimulatedPlayer(startPositionMs = start)
        val m = started(player)
        val t1 = simulate(m, player, 0, 5_000)
        player.available = false
        val t2 = simulate(m, player, t1, t1 + 30_000)
        player.available = true
        m.onNetworkRestored(t2).forEach { player.apply(it, t2) }
        assertEquals(1, player.loadCount)
        simulate(m, player, t2, t2 + 2 * segLen)
        assertTrue(m.state.completedLoops >= 1)
    }

    @Test
    fun loop_do_video_completo() {
        val player = SimulatedPlayer(durationMs = 60_000, startPositionMs = 0)
        val m = started(player, LoopPlan.single(LoopSegment(video, 0, null), LoopMode.FULL_VIDEO_INFINITE))
        simulate(m, player, 0, 3 * 60_000L + 1_000)
        assertEquals(3L, m.state.completedLoops)
    }

    @Test
    fun repeticao_por_quantidade() {
        val player = SimulatedPlayer(startPositionMs = start)
        val m = started(player, plan(LoopMode.REPEAT_COUNT, repeat = 3))
        simulate(m, player, 0, 10 * segLen)
        assertEquals(LoopStatus.FINISHED, m.state.status)
        assertEquals(3L, m.state.completedLoops)
        assertEquals(PlayerStatus.PAUSED, player.status)
    }

    @Test
    fun reproducao_unica() {
        val player = SimulatedPlayer(startPositionMs = start)
        val m = started(player, plan(LoopMode.PLAY_ONCE))
        simulate(m, player, 0, 3 * segLen)
        assertEquals(LoopStatus.FINISHED, m.state.status)
        assertEquals(1L, m.state.completedLoops)
        assertEquals(0, player.seekCount)
    }

    @Test
    fun sequencia_troca_de_video() {
        val other = "dQw4w9WgXcQ"
        val p = LoopPlan(
            listOf(LoopSegment(video, start, end), LoopSegment(other, 10_000, 20_000)),
            LoopMode.SEQUENCE,
        )
        val player = SimulatedPlayer(startPositionMs = start)
        val m = started(player, p)
        simulate(m, player, 0, segLen + 5_000)
        assertEquals(1, player.loadCount)
        assertEquals(other, player.lastLoadedVideoId)
        assertEquals(1, m.state.segmentIndex)
        simulate(m, player, segLen + 5_000, segLen + 25_000)
        assertEquals(2, player.loadCount) // voltou para o primeiro vídeo
        assertEquals(video, player.lastLoadedVideoId)
    }

    @Test
    fun sequencia_no_youtube_oficial_sem_id_nao_suspende() {
        // YouTube oficial: sem ID do vídeo, só o título; o vídeo antigo segue tocando ~3 s
        // depois do pedido de troca. O motor não pode travar no título antigo.
        val other = "dQw4w9WgXcQ"
        val p = LoopPlan(
            listOf(LoopSegment(video, start, end), LoopSegment(other, 10_000, 20_000)),
            LoopMode.SEQUENCE,
        )
        val player = SimulatedPlayer(startPositionMs = start)
        player.reportVideoId = false
        player.titles = mapOf(video to "Vídeo do trem", other to "Vídeo do bombeiro")
        player.title = "Vídeo do trem"
        player.loadSwitchDelayMs = 3_000
        val m = started(player, p)
        var now = simulate(m, player, 0, segLen + 8_000)
        assertEquals(1, player.loadCount)
        assertEquals("Vídeo do bombeiro", player.title)
        assertEquals(1, m.state.segmentIndex)
        // Três voltas completas pela sequência, sem suspender nem recarregar à toa.
        now = simulate(m, player, now, now + 3 * (segLen + 10_000 + 8_000))
        assertTrue(m.state.status.toString(), m.state.status != LoopStatus.FOREIGN_VIDEO)
        assertTrue(m.state.status.toString(), m.state.status != LoopStatus.FAILED)
        assertTrue("cargas: ${player.loadCount}", player.loadCount in 6..8)
    }

    @Test
    fun inicio_depois_do_fim_do_video_falha_com_mensagem() {
        val player = SimulatedPlayer(durationMs = 10 * 60_000L, startPositionMs = 0)
        val m = started(player, LoopPlan.single(LoopSegment(video, 20 * 60_000L, 21 * 60_000L)))
        simulate(m, player, 0, 10_000)
        assertEquals(LoopStatus.FAILED, m.state.status)
        assertEquals(FailureKind.INVALID_SEGMENT, m.state.failure)
        assertTrue(m.state.message.contains("depois do fim"))
    }

    @Test
    fun loop_desativado_nao_faz_seek() {
        val player = SimulatedPlayer(startPositionMs = start)
        val m = started(player)
        m.setLoopEnabled(false, 0)
        simulate(m, player, 0, 3 * segLen)
        assertEquals(0, player.seekCount)
        assertEquals(LoopStatus.LOOP_DISABLED, m.state.status)
    }

    @Test
    fun usuario_troca_de_video_suspende_o_loop() {
        val player = SimulatedPlayer(startPositionMs = start)
        val m = started(player)
        val now = simulate(m, player, 0, 5_000)
        player.videoId = "dQw4w9WgXcQ"
        player.positionMs = 0
        simulate(m, player, now, now + 3 * segLen)
        assertEquals(LoopStatus.FOREIGN_VIDEO, m.state.status)
        assertEquals(0, player.seekCount)
    }

    @Test
    fun troca_de_titulo_suspende_loop_quando_nao_ha_id() {
        val player = SimulatedPlayer(startPositionMs = start)
        player.reportVideoId = false
        player.title = "Episódio 1"
        val m = started(player)
        val now = simulate(m, player, 0, 5_000)
        player.title = "Outro episódio"
        simulate(m, player, now, now + 2 * segLen)
        assertEquals(LoopStatus.FOREIGN_VIDEO, m.state.status)
    }

    @Test
    fun titulo_que_aparece_depois_nao_suspende_o_loop() {
        // Visto na Mi Box S: o YouTube oficial publica o título alguns segundos depois.
        val player = SimulatedPlayer(startPositionMs = start)
        player.reportVideoId = false
        player.title = ""
        val m = started(player)
        val now = simulate(m, player, 0, 5_000)
        player.title = "Big Buck Bunny"
        simulate(m, player, now, now + 3 * segLen)
        assertTrue(m.state.status != LoopStatus.FOREIGN_VIDEO)
        assertTrue(m.state.completedLoops >= 2)
    }

    @Test
    fun troca_rapida_de_titulo_nao_suspende() {
        val player = SimulatedPlayer(startPositionMs = start)
        player.reportVideoId = false
        player.title = "Episódio 1"
        val m = started(player)
        var now = simulate(m, player, 0, 5_000)
        player.title = "Carregando…"
        now = simulate(m, player, now, now + 1_500)
        player.title = "Episódio 1"
        simulate(m, player, now, now + 2 * segLen)
        assertTrue(m.state.status != LoopStatus.FOREIGN_VIDEO)
        assertTrue(m.state.completedLoops >= 1)
    }

    @Test
    fun precisao_com_seek_rapido() {
        val player = SimulatedPlayer(startPositionMs = start, seekLatencyMs = 50, seekBufferingMs = 0)
        val m = started(player)
        simulate(m, player, 0, 20 * segLen)
        val overshoots = player.positionsBeforeSeek.map { it - end }
        assertTrue(overshoots.isNotEmpty())
        assertTrue("máximo ${overshoots.maxOrNull()} ms", overshoots.all { it in -100..150 })
    }

    @Test
    fun alterar_trecho_durante_a_reproducao() {
        val player = SimulatedPlayer(startPositionMs = start)
        val m = started(player)
        val now = simulate(m, player, 0, 5_000)
        val novo = LoopPlan.single(LoopSegment(video, 300_000, 310_000))
        m.updatePlan(novo, now).forEach { player.apply(it, now) }
        simulate(m, player, now, now + 35_000)
        assertTrue(m.state.completedLoops >= 3)
        assertTrue(player.positionMs in 299_000..311_000)
    }
}
