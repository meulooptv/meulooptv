package br.com.meulooptv.playback

/** Estado do player, normalizado entre os motores. */
enum class PlayerStatus { UNKNOWN, UNSTARTED, CUED, PLAYING, PAUSED, BUFFERING, ENDED, ERROR }

/** Erro informado pelo player. [permanent] = não adianta tentar de novo (ex.: vídeo removido). */
data class PlayerError(val code: Int, val message: String, val permanent: Boolean)

/**
 * Fotografia do player num instante. Posições em milissegundos.
 * [videoId] e [title] são nulos quando o motor não consegue identificá-los.
 */
data class PlayerSnapshot(
    val status: PlayerStatus,
    val positionMs: Long,
    val durationMs: Long?,
    val videoId: String? = null,
    val title: String? = null,
    val error: PlayerError? = null,
    val autoplayBlocked: Boolean = false,
)

enum class EngineType(val label: String) {
    EMBEDDED("Player incorporado (YouTube IFrame API)"),
    OFFICIAL("YouTube oficial (experimental)"),
}

/**
 * Interface comum aos motores de reprodução. O motor de loop só conhece esta interface,
 * então trocar a implementação não afeta o restante do aplicativo.
 *
 * Todas as funções podem ser chamadas de qualquer coroutine; cada implementação
 * troca para a thread que precisar.
 */
interface PlaybackEngine {
    val type: EngineType

    /** Estado atual ou null se o player não estiver disponível no momento. */
    suspend fun snapshot(): PlayerSnapshot?

    suspend fun seekTo(positionMs: Long)
    suspend fun play()
    suspend fun pause()

    /** Carrega (ou recarrega) um vídeo começando em [startMs]. */
    suspend fun load(videoId: String, startMs: Long)
}
