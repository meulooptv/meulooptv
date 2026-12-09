package br.com.meulooptv.loop

import br.com.meulooptv.domain.LoopMode
import br.com.meulooptv.domain.LoopSegment
import br.com.meulooptv.playback.PlayerError

/**
 * Parâmetros do motor de loop. Os valores padrão seguem o requisito de monitorar
 * a posição a cada 100–250 ms; perto do fim do trecho o intervalo encurta para
 * reduzir o atraso do retorno.
 */
data class LoopConfig(
    /** Intervalo normal de monitoramento. */
    val slowPollMs: Long = 250,
    /** Intervalo usado perto do fim do trecho. */
    val fastPollMs: Long = 100,
    /** Menor intervalo permitido (última verificação antes do fim). */
    val minPollMs: Long = 10,
    /** A partir de quanto tempo antes do fim o intervalo rápido é usado. */
    val nearEndWindowMs: Long = 750,
    /** Antecipação do retorno, para compensar a latência do comando seek. */
    val endToleranceMs: Long = 40,
    /** Quanto a posição pode estar antes do início antes de o motor corrigi-la. */
    val outOfWindowGraceMs: Long = 1_500,
    /** Tolerância para considerar que um seek "chegou" ao destino (limitada a 1/3 do trecho). */
    val seekLandingToleranceMs: Long = 1_500,
    /** Tempo para o player confirmar um seek antes de reenviar. */
    val seekTimeoutMs: Long = 4_000,
    /** Tentativas por seek antes de concluir que o player não aceita o comando. */
    val maxSeekAttempts: Int = 3,
    /** Tempo para um vídeo carregar. */
    val loadTimeoutMs: Long = 20_000,
    val maxLoadAttempts: Int = 3,
    /** Janela em que o estado do player ainda pode não refletir o último comando enviado. */
    val commandGraceMs: Long = 1_500,
    /** Intervalo entre pedidos de "play" quando o vídeo não começa sozinho. */
    val playRetryIntervalMs: Long = 3_000,
    val maxAutoPlayRequests: Int = 5,
    /** Leituras sem resposta seguidas até considerar o player desconectado. */
    val missesBeforeDisconnected: Int = 12,
    val maxDisconnectedPollMs: Long = 2_000,
    /** Recuperações automáticas após erros temporários. */
    val maxRecoveries: Int = 5,
    val recoveryBackoffBaseMs: Long = 2_000,
    val recoveryBackoffMaxMs: Long = 30_000,
    /** Reprodução estável por este tempo zera o contador de recuperações. */
    val stablePlaybackResetMs: Long = 60_000,
    /** Buffering mais longo que isso mostra aviso de conexão lenta. */
    val stallWarningMs: Long = 15_000,
    /** Buffering mais longo que isso dispara uma recarga do vídeo. */
    val stallRecoveryMs: Long = 45_000,
    /** No loop do vídeo completo, volta um pouco antes do fim real. */
    val fullVideoEndMarginMs: Long = 300,
    /** Tempo que um "outro vídeo" precisa persistir antes de o loop ser suspenso. */
    val foreignVideoConfirmMs: Long = 4_000,
    /** Sem ID do vídeo: quanto esperar o título mudar depois de pedir outro vídeo. */
    val titleSwitchWaitMs: Long = 12_000,
    /** Voltas "rápidas demais" seguidas que indicam que o seek não está funcionando. */
    val suspiciousLoopsBeforeFail: Int = 3,
)

enum class LoopStatus(val label: String) {
    IDLE("Parado"),
    WAITING_PLAYER("Aguardando o player"),
    PLAYING("Reproduzindo em loop"),
    SEEKING("Voltando ao início do trecho"),
    LOADING("Carregando vídeo"),
    BUFFERING("Carregando"),
    PAUSED_BY_USER("Pausado"),
    LOOP_DISABLED("Loop desativado"),
    FOREIGN_VIDEO("Outro vídeo em reprodução"),
    DISCONNECTED("Player indisponível"),
    RECOVERING("Recuperando"),
    FINISHED("Concluído"),
    FAILED("Falha"),
}

enum class FailureKind { PERMANENT_ERROR, RECOVERY_EXHAUSTED, SEEK_UNSUPPORTED, INVALID_SEGMENT, LOAD_FAILED }

/** Estado observável do motor (para a interface e o painel remoto). */
data class LoopState(
    val status: LoopStatus = LoopStatus.IDLE,
    val message: String = LoopStatus.IDLE.label,
    val mode: LoopMode = LoopMode.DEFAULT,
    val segmentIndex: Int = 0,
    val segment: LoopSegment? = null,
    val completedLoops: Long = 0,
    val positionMs: Long = 0,
    val durationMs: Long? = null,
    val loopEnabled: Boolean = true,
    val lastError: PlayerError? = null,
    val failure: FailureKind? = null,
    /** Estatísticas para o relatório de precisão. */
    val seeksIssued: Long = 0,
    val maxOvershootMs: Long = 0,
)

sealed interface LoopAction {
    data class Seek(val positionMs: Long) : LoopAction
    data object Play : LoopAction
    data object Pause : LoopAction
    data class Load(val videoId: String, val startMs: Long) : LoopAction
}

data class LoopDecision(val actions: List<LoopAction>, val nextDelayMs: Long)
