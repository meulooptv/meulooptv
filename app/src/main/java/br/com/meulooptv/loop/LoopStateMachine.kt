package br.com.meulooptv.loop

import br.com.meulooptv.core.TimeFormat
import br.com.meulooptv.domain.LoopMode
import br.com.meulooptv.domain.LoopPlan
import br.com.meulooptv.domain.LoopSegment
import br.com.meulooptv.playback.PlayerError
import br.com.meulooptv.playback.PlayerSnapshot
import br.com.meulooptv.playback.PlayerStatus
import kotlin.math.max
import kotlin.math.min

/**
 * Núcleo do motor de repetição A-B.
 *
 * É uma máquina de estados pura: recebe uma fotografia do player e o instante atual
 * (relógio monotônico, em ms) e devolve os comandos a enviar e quando olhar de novo.
 * Não usa threads, Android nem coroutines — por isso pode ser testada de forma
 * determinística, simulando horas de reprodução em milissegundos.
 *
 * Não é thread-safe: o [LoopEngine] serializa todas as chamadas.
 */
class LoopStateMachine(private val config: LoopConfig = LoopConfig()) {

    private enum class Command { PLAY, PAUSE }

    private data class PendingSeek(val targetMs: Long, val issuedAt: Long, val attempts: Int)
    /**
     * [previousTitle]: título do vídeo que está sendo trocado. Quando o player não informa o
     * ID (YouTube oficial), é por ele que se sabe se o vídeo novo já entrou.
     */
    private data class PendingLoad(
        val videoId: String,
        val startMs: Long,
        val issuedAt: Long,
        val attempts: Int,
        val previousTitle: String? = null,
    )

    private var plan: LoopPlan? = null
    private var index = 0
    private var active = false
    private var loopEnabled = true

    private var completedLoops = 0L
    private var seeksIssued = 0L
    private var maxOvershootMs = 0L

    private var pendingSeek: PendingSeek? = null
    private var pendingLoad: PendingLoad? = null

    private var userPaused = false
    private var lastCommand: Command? = null
    private var lastCommandAt = 0L
    private var lastPlayRequestAt: Long? = null
    private var autoPlayRequests = 0

    private var misses = 0
    private var bufferingSince: Long? = null
    private var playingSince: Long? = null
    private var recoveries = 0
    private var nextRecoveryAt = 0L
    private var lastGoodPositionMs: Long? = null
    private var lockedTitle: String? = null
    private var foreignSince: Long? = null

    private var lastLoopSeekAt: Long? = null
    private var suspiciousLoops = 0

    private var finished = false
    private var failure: FailureKind? = null

    var state: LoopState = LoopState()
        private set

    private companion object {
        const val STALE_ENDED_MARGIN_MS = 2_000L
    }

    val isActive: Boolean get() = active

    // ------------------------------------------------------------------ comandos

    /**
     * Inicia um plano. O chamador já deve ter carregado o vídeo no player
     * (a primeira leitura corrige a posição se necessário).
     */
    fun start(newPlan: LoopPlan, now: Long): List<LoopAction> {
        resetRuntime()
        plan = newPlan
        index = 0
        active = true
        loopEnabled = true
        publish(LoopStatus.WAITING_PLAYER, "Aguardando o player…", now)
        return emptyList()
    }

    fun stop() {
        resetRuntime()
        active = false
        plan = null
        state = LoopState()
    }

    /** Troca o trecho/plano sem parar o motor (ex.: "Alterar trecho"). */
    fun updatePlan(newPlan: LoopPlan, now: Long): List<LoopAction> {
        if (!active) return start(newPlan, now)
        val previous = currentSegment()
        plan = newPlan
        index = 0
        completedLoops = 0
        finished = false
        failure = null
        suspiciousLoops = 0
        lastLoopSeekAt = null
        pendingSeek = null
        val seg = newPlan.first
        return if (previous != null && previous.videoId != seg.videoId) {
            issueLoad(seg.videoId, startOf(seg), now, attempts = 1)
        } else {
            issueSeek(startOf(seg), now, playAfter = !userPaused)
        }
    }

    fun userPause(now: Long): List<LoopAction> {
        if (!active) return emptyList()
        userPaused = true
        markCommand(Command.PAUSE, now)
        publish(LoopStatus.PAUSED_BY_USER, "Pausado", now)
        return listOf(LoopAction.Pause)
    }

    fun userResume(now: Long): List<LoopAction> {
        if (!active) return emptyList()
        userPaused = false
        autoPlayRequests = 0
        if (finished) return restartSegment(now)
        markCommand(Command.PLAY, now)
        publish(LoopStatus.PLAYING, "Continuando…", now)
        return listOf(LoopAction.Play)
    }

    fun togglePause(now: Long): List<LoopAction> =
        if (userPaused || finished) userResume(now) else userPause(now)

    /** "Reiniciar trecho": volta ao início e continua tocando. */
    fun restartSegment(now: Long): List<LoopAction> {
        val seg = currentSegment() ?: return emptyList()
        finished = false
        userPaused = false
        if (failure == FailureKind.SEEK_UNSUPPORTED || failure == FailureKind.RECOVERY_EXHAUSTED) {
            failure = null
            suspiciousLoops = 0
        }
        if (failure != null) return emptyList()
        if (plan?.mode == LoopMode.REPEAT_COUNT || plan?.mode == LoopMode.PLAY_ONCE) completedLoops = 0
        return issueSeek(startOf(seg), now, playAfter = true)
    }

    fun setLoopEnabled(enabled: Boolean, now: Long): List<LoopAction> {
        loopEnabled = enabled
        if (!active) return emptyList()
        if (!enabled) {
            pendingSeek = null
            publish(LoopStatus.LOOP_DISABLED, "Loop desativado: o vídeo segue normalmente.", now)
        } else {
            publish(LoopStatus.PLAYING, "Loop ativado", now)
        }
        return emptyList()
    }

    /** Chamado quando a rede volta: tenta retomar se o player estava com problema. */
    fun onNetworkRestored(now: Long): List<LoopAction> {
        if (!active || finished) return emptyList()
        if (failure == FailureKind.PERMANENT_ERROR || failure == FailureKind.INVALID_SEGMENT) return emptyList()
        val troubled = failure != null ||
            state.status == LoopStatus.DISCONNECTED ||
            state.status == LoopStatus.RECOVERING ||
            state.status == LoopStatus.BUFFERING ||
            state.status == LoopStatus.LOADING
        if (!troubled) return emptyList()
        val seg = currentSegment() ?: return emptyList()
        failure = null
        recoveries = 0
        nextRecoveryAt = 0
        return issueLoad(seg.videoId, resumePosition(seg), now, attempts = 1)
    }

    // ------------------------------------------------------------------ ciclo principal

    fun step(snap: PlayerSnapshot?, now: Long): LoopDecision {
        val p = plan
        if (!active || p == null) return LoopDecision(emptyList(), config.slowPollMs)

        if (snap == null) return onMissingSnapshot(now)
        misses = 0

        val seg = p.segments[index]
        updateTelemetry(snap)

        if (snap.status != PlayerStatus.BUFFERING) bufferingSince = null
        if (snap.status != PlayerStatus.PLAYING) playingSince = null

        if (failure != null) return onFailedState(snap, seg, now)
        if (finished) return LoopDecision(emptyList(), config.slowPollMs)

        // 1) Erros do player
        if (snap.status == PlayerStatus.ERROR || snap.error != null) {
            return onPlayerError(snap, seg, now)
        }

        // 2) Carregamento em andamento
        pendingLoad?.let { pl -> onPendingLoad(pl, snap, now)?.let { return it } }

        // 3) Vídeo diferente na tela (usuário trocou de vídeo): não brigar com ele.
        //    Só conclui depois de alguns segundos, porque o título/ID pode mudar enquanto o
        //    player ainda está carregando as informações do vídeo.
        if (isForeignVideo(snap, seg)) {
            val since = foreignSince ?: now.also { foreignSince = it }
            if (now - since >= config.foreignVideoConfirmMs) {
                pendingSeek = null
                publish(LoopStatus.FOREIGN_VIDEO, "Outro vídeo está em reprodução; o loop foi suspenso.", now)
            }
            return LoopDecision(emptyList(), config.slowPollMs)
        }
        foreignSince = null

        // 4) Seek pendente: nunca enviar outro antes de confirmar ou expirar.
        pendingSeek?.let { ps -> onPendingSeek(ps, snap, seg, now)?.let { return it } }

        // 5) Estado do player
        return when (snap.status) {
            PlayerStatus.PAUSED -> onPaused(now)
            PlayerStatus.BUFFERING -> onBuffering(seg, now)
            PlayerStatus.UNSTARTED, PlayerStatus.CUED, PlayerStatus.UNKNOWN -> onNotStarted(snap, now)
            PlayerStatus.ENDED -> onEnded(snap, seg, now)
            PlayerStatus.PLAYING -> onPlaying(snap, seg, now)
            PlayerStatus.ERROR -> onPlayerError(snap, seg, now)
        }
    }

    // ------------------------------------------------------------------ tratadores

    private fun onMissingSnapshot(now: Long): LoopDecision {
        misses++
        val threshold = config.missesBeforeDisconnected
        return if (misses >= threshold) {
            publish(LoopStatus.DISCONNECTED, "Player indisponível. Tentando reconectar…", now)
            val backoff = config.slowPollMs * (misses - threshold + 1)
            LoopDecision(emptyList(), min(config.maxDisconnectedPollMs, backoff))
        } else {
            if (state.status == LoopStatus.IDLE) publish(LoopStatus.WAITING_PLAYER, "Aguardando o player…", now)
            LoopDecision(emptyList(), config.slowPollMs)
        }
    }

    private fun onFailedState(snap: PlayerSnapshot, seg: LoopSegment, now: Long): LoopDecision {
        // Falhas temporárias se resolvem sozinhas se o player voltar a tocar o vídeo certo.
        val recoverable = failure == FailureKind.RECOVERY_EXHAUSTED || failure == FailureKind.LOAD_FAILED
        if (recoverable && snap.status == PlayerStatus.PLAYING && snap.error == null && !isForeignVideo(snap, seg)) {
            failure = null
            recoveries = 0
            pendingLoad = null
            publish(LoopStatus.PLAYING, "Reprodução retomada.", now)
        }
        return LoopDecision(emptyList(), config.slowPollMs)
    }

    private fun onPlayerError(snap: PlayerSnapshot, seg: LoopSegment, now: Long): LoopDecision {
        val err = snap.error ?: PlayerError(-1, "Erro desconhecido do player.", permanent = false)
        state = state.copy(lastError = err)
        pendingSeek = null

        // Erro "velho" logo após pedirmos recarga: aguarda o player processar.
        val pl = pendingLoad
        if (pl != null && now - pl.issuedAt < config.commandGraceMs) {
            return LoopDecision(emptyList(), config.fastPollMs)
        }

        if (err.permanent) {
            pendingLoad = null
            fail(FailureKind.PERMANENT_ERROR, err.message, now)
            return LoopDecision(emptyList(), config.slowPollMs)
        }
        if (recoveries >= config.maxRecoveries) {
            pendingLoad = null
            fail(FailureKind.RECOVERY_EXHAUSTED, "O vídeo falhou repetidamente: ${err.message}", now)
            return LoopDecision(emptyList(), config.slowPollMs)
        }
        if (now >= nextRecoveryAt) {
            recoveries++
            val backoff = min(config.recoveryBackoffMaxMs, config.recoveryBackoffBaseMs shl (recoveries - 1))
            nextRecoveryAt = now + backoff
            val actions = issueLoad(seg.videoId, resumePosition(seg), now, attempts = 1)
            publish(
                LoopStatus.RECOVERING,
                "Erro no player (${err.message}). Tentativa $recoveries de ${config.maxRecoveries}…",
                now,
            )
            return LoopDecision(actions, config.slowPollMs)
        }
        val waitSec = max(1L, (nextRecoveryAt - now + 999) / 1000)
        publish(LoopStatus.RECOVERING, "Erro no player. Nova tentativa em ${waitSec}s…", now)
        return LoopDecision(emptyList(), config.slowPollMs)
    }

    private fun onPendingLoad(pl: PendingLoad, snap: PlayerSnapshot, now: Long): LoopDecision? {
        val sameVideo = if (snap.videoId != null) {
            snap.videoId == pl.videoId
        } else {
            // Sem ID: enquanto o título ainda for o do vídeo antigo (ou estiver vazio), a troca
            // não aconteceu. Depois de um tempo aceita mesmo assim (vídeos com o mesmo nome).
            val old = pl.previousTitle
            old == null || now - pl.issuedAt >= config.titleSwitchWaitMs ||
                (!snap.title.isNullOrBlank() && snap.title != old)
        }
        if (sameVideo && snap.status == PlayerStatus.PLAYING) {
            pendingLoad = null
            lockedTitle = null
            // Se o player não respeitou a posição inicial, o tratamento normal corrige.
            return null
        }
        if (sameVideo && snap.status == PlayerStatus.PAUSED && userPaused) {
            pendingLoad = null
            return null
        }
        if (now - pl.issuedAt >= config.loadTimeoutMs) {
            return if (pl.attempts < config.maxLoadAttempts) {
                val actions = issueLoad(pl.videoId, pl.startMs, now, pl.attempts + 1, pl.previousTitle)
                LoopDecision(actions, config.slowPollMs)
            } else {
                pendingLoad = null
                fail(FailureKind.LOAD_FAILED, "Não foi possível carregar o vídeo. Verifique a conexão.", now)
                LoopDecision(emptyList(), config.slowPollMs)
            }
        }
        if (snap.status == PlayerStatus.UNSTARTED || snap.status == PlayerStatus.CUED) {
            // Alguns players carregam sem iniciar: pede play com moderação.
            val actions = maybeRequestPlay(now)
            publish(LoopStatus.LOADING, "Carregando vídeo…", now)
            return LoopDecision(actions, config.slowPollMs)
        }
        publish(LoopStatus.LOADING, "Carregando vídeo…", now)
        return LoopDecision(emptyList(), config.slowPollMs)
    }

    private fun onPendingSeek(ps: PendingSeek, snap: PlayerSnapshot, seg: LoopSegment, now: Long): LoopDecision? {
        val elapsed = now - ps.issuedAt
        val tolerance = landingTolerance(seg)
        val landed = snap.positionMs >= ps.targetMs - tolerance &&
            snap.positionMs <= ps.targetMs + elapsed + tolerance
        if (landed) {
            pendingSeek = null
            return null
        }
        if (elapsed >= config.seekTimeoutMs) {
            return if (ps.attempts < config.maxSeekAttempts) {
                pendingSeek = PendingSeek(ps.targetMs, now, ps.attempts + 1)
                seeksIssued++
                publish(LoopStatus.SEEKING, "Reposicionando (tentativa ${ps.attempts + 1})…", now)
                LoopDecision(listOf(LoopAction.Seek(ps.targetMs)), config.fastPollMs)
            } else {
                pendingSeek = null
                fail(
                    FailureKind.SEEK_UNSUPPORTED,
                    "O player não respondeu ao comando de posicionamento (seekTo).",
                    now,
                )
                LoopDecision(emptyList(), config.slowPollMs)
            }
        }
        publish(LoopStatus.SEEKING, "Voltando ao início do trecho…", now)
        return LoopDecision(emptyList(), config.fastPollMs)
    }

    private fun onPaused(now: Long): LoopDecision {
        if (!userPaused) {
            if (lastCommand == Command.PLAY && now - lastCommandAt < config.commandGraceMs) {
                // Ainda processando o nosso "play".
                return LoopDecision(emptyList(), config.fastPollMs)
            }
            // Pausa feita pelo controle remoto ou pelos controles do próprio player: respeitar.
            userPaused = true
        }
        publish(LoopStatus.PAUSED_BY_USER, "Pausado", now)
        return LoopDecision(emptyList(), config.slowPollMs)
    }

    private fun onBuffering(seg: LoopSegment, now: Long): LoopDecision {
        val since = bufferingSince ?: now.also { bufferingSince = it }
        val duration = now - since
        if (duration >= config.stallRecoveryMs && recoveries < config.maxRecoveries && now >= nextRecoveryAt) {
            recoveries++
            nextRecoveryAt = now + min(config.recoveryBackoffMaxMs, config.recoveryBackoffBaseMs shl (recoveries - 1))
            bufferingSince = null
            val actions = issueLoad(seg.videoId, resumePosition(seg), now, attempts = 1)
            publish(LoopStatus.RECOVERING, "O vídeo travou carregando. Recarregando…", now)
            return LoopDecision(actions, config.slowPollMs)
        }
        val msg = if (duration >= config.stallWarningMs) {
            "Conexão lenta: aguardando o vídeo carregar…"
        } else {
            "Carregando…"
        }
        publish(LoopStatus.BUFFERING, msg, now)
        return LoopDecision(emptyList(), config.slowPollMs)
    }

    private fun onNotStarted(snap: PlayerSnapshot, now: Long): LoopDecision {
        if (userPaused) {
            publish(LoopStatus.PAUSED_BY_USER, "Pausado", now)
            return LoopDecision(emptyList(), config.slowPollMs)
        }
        val actions = maybeRequestPlay(now)
        val msg = if (snap.autoplayBlocked) {
            "A reprodução automática foi bloqueada. Pressione OK para iniciar."
        } else {
            "Aguardando o vídeo começar…"
        }
        publish(LoopStatus.WAITING_PLAYER, msg, now)
        return LoopDecision(actions, config.slowPollMs)
    }

    private fun onEnded(snap: PlayerSnapshot, seg: LoopSegment, now: Long): LoopDecision {
        if (!loopEnabled) {
            publish(LoopStatus.LOOP_DISABLED, "Vídeo terminou (loop desativado).", now)
            return LoopDecision(emptyList(), config.slowPollMs)
        }
        val end = snap.durationMs ?: snap.positionMs
        if (snap.durationMs != null && snap.positionMs < end - STALE_ENDED_MARGIN_MS) {
            // Estado "terminado" desatualizado (a posição já não está no fim): só garante o play.
            return LoopDecision(maybeRequestPlay(now), config.fastPollMs)
        }
        return onSegmentEnd(snap.positionMs, end, seg, now, playerEnded = true)
    }

    private fun onPlaying(snap: PlayerSnapshot, seg: LoopSegment, now: Long): LoopDecision {
        if (userPaused) {
            if (lastCommand == Command.PAUSE && now - lastCommandAt < config.commandGraceMs) {
                return LoopDecision(emptyList(), config.fastPollMs)
            }
            // O usuário retomou pelo próprio player.
            userPaused = false
        }
        autoPlayRequests = 0
        if (lockedTitle == null && !snap.title.isNullOrBlank()) lockedTitle = snap.title

        val since = playingSince ?: now.also { playingSince = it }
        if (recoveries > 0 && now - since >= config.stablePlaybackResetMs) recoveries = 0

        if (!loopEnabled) {
            publish(LoopStatus.LOOP_DISABLED, "Loop desativado: o vídeo segue normalmente.", now)
            return LoopDecision(emptyList(), config.slowPollMs)
        }

        val mode = plan?.mode ?: LoopMode.DEFAULT
        val duration = snap.durationMs?.takeIf { it > 0 }
        if (duration != null && mode != LoopMode.FULL_VIDEO_INFINITE && seg.startMs >= duration) {
            fail(
                FailureKind.INVALID_SEGMENT,
                "O início do trecho (${TimeFormat.format(seg.startMs)}) está depois do fim do vídeo " +
                    "(${TimeFormat.format(duration)}).",
                now,
            )
            return LoopDecision(listOf(LoopAction.Pause), config.slowPollMs)
        }

        val start = startOf(seg)
        val end = endOf(seg, duration)
        val pos = snap.positionMs

        if (pos < start - config.outOfWindowGraceMs) {
            // Fora da janela (início do vídeo, ou o usuário voltou demais): entra no trecho.
            return LoopDecision(issueSeek(start, now, playAfter = false), config.fastPollMs)
        }
        if (end != null && pos >= end - config.endToleranceMs) {
            return onSegmentEnd(pos, end, seg, now, playerEnded = false)
        }

        lastGoodPositionMs = pos
        publish(LoopStatus.PLAYING, "Reproduzindo em loop", now)
        return LoopDecision(emptyList(), playingDelay(pos, end))
    }

    private fun onSegmentEnd(
        pos: Long,
        end: Long,
        seg: LoopSegment,
        now: Long,
        playerEnded: Boolean,
    ): LoopDecision {
        val p = plan ?: return LoopDecision(emptyList(), config.slowPollMs)
        maxOvershootMs = max(maxOvershootMs, pos - end)
        completedLoops++

        // Proteção contra "seek que não funciona": voltas mais rápidas que o próprio trecho.
        val segLength = end - startOf(seg)
        val lastSeek = lastLoopSeekAt
        if (lastSeek != null && now - lastSeek < max(300L, segLength / 2)) {
            suspiciousLoops++
            if (suspiciousLoops >= config.suspiciousLoopsBeforeFail) {
                fail(
                    FailureKind.SEEK_UNSUPPORTED,
                    "O player não está voltando ao início do trecho (seekTo sem efeito).",
                    now,
                )
                return LoopDecision(emptyList(), config.slowPollMs)
            }
        } else {
            suspiciousLoops = 0
        }

        val actions: List<LoopAction> = when (p.mode) {
            LoopMode.SEGMENT_INFINITE, LoopMode.FULL_VIDEO_INFINITE ->
                issueLoopSeek(startOf(seg), now, playerEnded)

            LoopMode.REPEAT_COUNT ->
                if (completedLoops >= p.repeatCount) finish(now, playerEnded)
                else issueLoopSeek(startOf(seg), now, playerEnded)

            LoopMode.PLAY_ONCE -> finish(now, playerEnded)

            LoopMode.SEQUENCE -> {
                index = (index + 1) % p.segments.size
                val next = p.segments[index]
                if (next.videoId == seg.videoId) {
                    issueLoopSeek(startOf(next), now, playerEnded)
                } else {
                    lastLoopSeekAt = null
                    issueLoad(next.videoId, startOf(next), now, attempts = 1, previousTitle = lockedTitle)
                }
            }
        }
        return LoopDecision(actions, config.fastPollMs)
    }

    // ------------------------------------------------------------------ auxiliares

    private fun issueLoopSeek(target: Long, now: Long, playerEnded: Boolean): List<LoopAction> {
        lastLoopSeekAt = now
        return issueSeek(target, now, playAfter = playerEnded)
    }

    private fun issueSeek(target: Long, now: Long, playAfter: Boolean): List<LoopAction> {
        pendingSeek = PendingSeek(target, now, attempts = 1)
        seeksIssued++
        publish(LoopStatus.SEEKING, "Voltando ao início do trecho…", now)
        return if (playAfter) {
            markCommand(Command.PLAY, now)
            listOf(LoopAction.Seek(target), LoopAction.Play)
        } else {
            listOf(LoopAction.Seek(target))
        }
    }

    private fun issueLoad(
        videoId: String,
        startMs: Long,
        now: Long,
        attempts: Int,
        previousTitle: String? = null,
    ): List<LoopAction> {
        pendingSeek = null
        pendingLoad = PendingLoad(videoId, startMs, now, attempts, previousTitle)
        lockedTitle = null
        foreignSince = null
        lastPlayRequestAt = null
        autoPlayRequests = 0
        publish(LoopStatus.LOADING, "Carregando vídeo…", now)
        return listOf(LoopAction.Load(videoId, startMs))
    }

    private fun maybeRequestPlay(now: Long): List<LoopAction> {
        val last = lastPlayRequestAt
        if (autoPlayRequests >= config.maxAutoPlayRequests) return emptyList()
        if (last != null && now - last < config.playRetryIntervalMs) return emptyList()
        lastPlayRequestAt = now
        autoPlayRequests++
        markCommand(Command.PLAY, now)
        return listOf(LoopAction.Play)
    }

    private fun finish(now: Long, playerEnded: Boolean): List<LoopAction> {
        finished = true
        pendingSeek = null
        publish(LoopStatus.FINISHED, "Reprodução concluída. Pressione OK para repetir.", now)
        return if (playerEnded) emptyList() else listOf(LoopAction.Pause)
    }

    private fun fail(kind: FailureKind, message: String, now: Long) {
        failure = kind
        pendingSeek = null
        publish(LoopStatus.FAILED, message, now)
    }

    private fun markCommand(cmd: Command, now: Long) {
        lastCommand = cmd
        lastCommandAt = now
    }

    private fun isForeignVideo(snap: PlayerSnapshot, seg: LoopSegment): Boolean {
        if (pendingLoad != null) return false
        if (snap.videoId != null) return snap.videoId != seg.videoId
        val locked = lockedTitle
        val title = snap.title
        return locked != null && !title.isNullOrBlank() && title != locked
    }

    private fun currentSegment(): LoopSegment? = plan?.segments?.getOrNull(index)

    private fun startOf(seg: LoopSegment): Long =
        if (plan?.mode == LoopMode.FULL_VIDEO_INFINITE) 0L else seg.startMs

    /** Fim efetivo: o menor entre o fim do trecho e (duração − margem). Null = desconhecido. */
    private fun endOf(seg: LoopSegment, durationMs: Long?): Long? {
        val durationEnd = durationMs?.let { it - config.fullVideoEndMarginMs }
        if (plan?.mode == LoopMode.FULL_VIDEO_INFINITE) return durationEnd
        val segEnd = seg.endMs
        return when {
            segEnd == null -> durationEnd
            durationEnd == null -> segEnd
            else -> min(segEnd, durationEnd)
        }
    }

    private fun landingTolerance(seg: LoopSegment): Long {
        val end = seg.endMs ?: return config.seekLandingToleranceMs
        val length = end - startOf(seg)
        if (length <= 0) return config.seekLandingToleranceMs
        return min(config.seekLandingToleranceMs, max(100L, length / 3))
    }

    private fun resumePosition(seg: LoopSegment): Long {
        val start = startOf(seg)
        val last = lastGoodPositionMs ?: return start
        val end = seg.endMs
        return if (last >= start && (end == null || last < end)) last else start
    }

    private fun playingDelay(pos: Long, end: Long?): Long {
        if (end == null) return config.slowPollMs
        val remaining = end - config.endToleranceMs - pos
        return when {
            remaining <= config.fastPollMs -> remaining.coerceIn(config.minPollMs, config.fastPollMs)
            remaining <= config.nearEndWindowMs -> config.fastPollMs
            else -> config.slowPollMs
        }
    }

    private fun updateTelemetry(snap: PlayerSnapshot) {
        state = state.copy(positionMs = snap.positionMs, durationMs = snap.durationMs ?: state.durationMs)
    }

    private fun publish(status: LoopStatus, message: String, @Suppress("UNUSED_PARAMETER") now: Long) {
        state = state.copy(
            status = status,
            message = message,
            mode = plan?.mode ?: LoopMode.DEFAULT,
            segmentIndex = index,
            segment = currentSegment(),
            completedLoops = completedLoops,
            loopEnabled = loopEnabled,
            failure = failure,
            seeksIssued = seeksIssued,
            maxOvershootMs = maxOvershootMs,
        )
    }

    private fun resetRuntime() {
        completedLoops = 0
        seeksIssued = 0
        maxOvershootMs = 0
        pendingSeek = null
        pendingLoad = null
        userPaused = false
        lastCommand = null
        lastCommandAt = 0
        lastPlayRequestAt = null
        autoPlayRequests = 0
        misses = 0
        bufferingSince = null
        playingSince = null
        recoveries = 0
        nextRecoveryAt = 0
        lastGoodPositionMs = null
        lockedTitle = null
        foreignSince = null
        lastLoopSeekAt = null
        suspiciousLoops = 0
        finished = false
        failure = null
    }
}
