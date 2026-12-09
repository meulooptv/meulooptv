package br.com.meulooptv.loop

import br.com.meulooptv.domain.LoopPlan
import br.com.meulooptv.domain.LoopSegment
import br.com.meulooptv.playback.EngineType
import br.com.meulooptv.playback.PlaybackEngine
import br.com.meulooptv.playback.PlayerSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Teste em tempo real (≈4 s) do LoopEngine com coroutines. */
class LoopEngineTest {

    private class RealTimeEngine(val sim: SimulatedPlayer, val clock: () -> Long) : PlaybackEngine {
        override val type = EngineType.EMBEDDED
        override suspend fun snapshot(): PlayerSnapshot? = sim.snapshot(clock())
        override suspend fun seekTo(positionMs: Long) = sim.apply(LoopAction.Seek(positionMs), clock())
        override suspend fun play() = sim.apply(LoopAction.Play, clock())
        override suspend fun pause() = sim.apply(LoopAction.Pause, clock())
        override suspend fun load(videoId: String, startMs: Long) = sim.apply(LoopAction.Load(videoId, startMs), clock())
    }

    @Test
    fun motor_em_tempo_real_repete_o_trecho() = runBlocking {
        val t0 = System.nanoTime() / 1_000_000L
        val clock = { System.nanoTime() / 1_000_000L - t0 }
        val sim = SimulatedPlayer(startPositionMs = 10_000, seekLatencyMs = 30, seekBufferingMs = 30)
        val engine = LoopEngine(RealTimeEngine(sim, clock), this, clock = clock)
        engine.start(LoopPlan.single(LoopSegment(sim.videoId, 10_000, 11_000)))
        delay(3_600)
        engine.pause()
        delay(400)
        val pausedLoops = engine.state.value.completedLoops
        assertEquals(LoopStatus.PAUSED_BY_USER, engine.state.value.status)
        engine.stop()
        delay(50)
        assertTrue("voltas=$pausedLoops", pausedLoops >= 2)
        assertEquals(LoopStatus.IDLE, engine.state.value.status)
    }
}
