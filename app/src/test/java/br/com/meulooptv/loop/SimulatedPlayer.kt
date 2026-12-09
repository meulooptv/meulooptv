package br.com.meulooptv.loop

import br.com.meulooptv.playback.PlayerError
import br.com.meulooptv.playback.PlayerSnapshot
import br.com.meulooptv.playback.PlayerStatus
import kotlin.math.max

/**
 * Player simulado, dirigido por um relógio virtual. Imita o comportamento do player do
 * YouTube: seek com latência seguido de buffering, fim de vídeo, pausa, carga de vídeo,
 * erros e indisponibilidade. Permite simular horas de reprodução em milissegundos.
 */
class SimulatedPlayer(
    var videoId: String = "aqz-KE-bpKQ",
    var durationMs: Long = 15 * 60_000L,
    startPositionMs: Long = 0,
    var seekLatencyMs: Long = 200,
    var seekBufferingMs: Long = 150,
    var loadBufferingMs: Long = 600,
) {
    var status = PlayerStatus.PLAYING
    var positionMs = startPositionMs
    var ignoreSeeks = false
    var error: PlayerError? = null
    /** Se verdadeiro, recarregar o vídeo NÃO limpa o erro (falha persistente). */
    var errorSurvivesLoad = false
    var available = true
    var reportVideoId = true
    var title: String? = null
    /** Títulos por vídeo: ao carregar outro vídeo, o título passa a ser o dele. */
    var titles: Map<String, String> = emptyMap()
    /** Como o YouTube oficial: o vídeo antigo continua tocando por um tempo depois do pedido de troca. */
    var loadSwitchDelayMs: Long = 0
    private var pendingSwitchAt: Long? = null
    private var pendingSwitch: LoopAction.Load? = null

    var seekCount = 0; private set
    var playCount = 0; private set
    var pauseCount = 0; private set
    var loadCount = 0; private set
    var lastLoadedVideoId: String? = null; private set

    /** Posição real do vídeo no momento em que cada seek foi aplicado. */
    val positionsBeforeSeek = ArrayList<Long>()

    private var lastAdvance = 0L
    private var pendingSeekAt: Long? = null
    private var pendingSeekTarget = 0L
    private var bufferingUntil: Long? = null

    fun advanceTo(now: Long) {
        val sw = pendingSwitchAt
        if (sw != null && sw <= now) {
            pendingSwitchAt = null
            advanceTo(sw)
            pendingSwitch?.let { switchTo(it, sw) }
            pendingSwitch = null
        }
        var t = lastAdvance
        val seekAt = pendingSeekAt
        if (seekAt != null && seekAt <= now) {
            playFor(seekAt - t)
            t = max(t, seekAt)
            positionsBeforeSeek.add(positionMs)
            positionMs = pendingSeekTarget.coerceIn(0, durationMs)
            pendingSeekAt = null
            if (status == PlayerStatus.ENDED) status = PlayerStatus.PLAYING
            if (status == PlayerStatus.PLAYING) {
                status = PlayerStatus.BUFFERING
                bufferingUntil = t + seekBufferingMs
            }
        }
        val bu = bufferingUntil
        if (status == PlayerStatus.BUFFERING && bu != null && bu <= now) {
            t = max(t, bu)
            status = PlayerStatus.PLAYING
            bufferingUntil = null
        }
        playFor(now - t)
        lastAdvance = now
    }

    private fun playFor(dt: Long) {
        if (status != PlayerStatus.PLAYING || dt <= 0 || error != null) return
        positionMs += dt
        if (positionMs >= durationMs) {
            positionMs = durationMs
            status = PlayerStatus.ENDED
        }
    }

    /** Simula falta de banda: o vídeo para por [ms] em buffering. */
    fun injectStall(now: Long, ms: Long) {
        advanceTo(now)
        status = PlayerStatus.BUFFERING
        bufferingUntil = now + ms
    }

    fun snapshot(now: Long): PlayerSnapshot? {
        advanceTo(now)
        if (!available) return null
        val err = error
        return PlayerSnapshot(
            status = if (err != null) PlayerStatus.ERROR else status,
            positionMs = positionMs,
            durationMs = durationMs,
            videoId = if (reportVideoId) videoId else null,
            title = title,
            error = err,
        )
    }

    fun apply(action: LoopAction, now: Long) {
        advanceTo(now)
        when (action) {
            is LoopAction.Seek -> {
                seekCount++
                if (!ignoreSeeks) {
                    pendingSeekAt = now + seekLatencyMs
                    pendingSeekTarget = action.positionMs
                }
            }
            LoopAction.Play -> {
                playCount++
                when (status) {
                    PlayerStatus.PAUSED, PlayerStatus.UNSTARTED, PlayerStatus.CUED -> status = PlayerStatus.PLAYING
                    PlayerStatus.ENDED -> { positionMs = 0; status = PlayerStatus.PLAYING }
                    else -> Unit
                }
            }
            LoopAction.Pause -> {
                pauseCount++
                if (status == PlayerStatus.PLAYING || status == PlayerStatus.BUFFERING) {
                    status = PlayerStatus.PAUSED
                    bufferingUntil = null
                }
            }
            is LoopAction.Load -> {
                loadCount++
                lastLoadedVideoId = action.videoId
                if (loadSwitchDelayMs > 0) {
                    pendingSwitch = action
                    pendingSwitchAt = now + loadSwitchDelayMs
                } else {
                    switchTo(action, now)
                }
            }
        }
    }

    private fun switchTo(action: LoopAction.Load, now: Long) {
        videoId = action.videoId
        titles[action.videoId]?.let { title = it }
        positionMs = action.startMs
        pendingSeekAt = null
        if (!errorSurvivesLoad) error = null
        status = PlayerStatus.BUFFERING
        bufferingUntil = now + loadBufferingMs
    }
}

/** Avança o relógio virtual chamando a máquina de estados como o LoopEngine faria. */
fun simulate(
    machine: LoopStateMachine,
    player: SimulatedPlayer,
    fromMs: Long,
    toMs: Long,
    jitterMs: Long = 7,
    stopWhen: (LoopStateMachine) -> Boolean = { false },
    hook: (now: Long) -> Unit = {},
): Long {
    var now = fromMs
    while (now < toMs) {
        hook(now)
        val decision = machine.step(player.snapshot(now), now)
        for (a in decision.actions) player.apply(a, now)
        if (stopWhen(machine)) return now
        now += decision.nextDelayMs + jitterMs
    }
    return now
}
