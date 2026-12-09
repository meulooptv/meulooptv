package br.com.meulooptv.domain

import br.com.meulooptv.core.TimeFormat
import br.com.meulooptv.core.YouTubeUrl

/** Modos de reprodução. O padrão do aplicativo é [SEGMENT_INFINITE]. */
enum class LoopMode(val label: String) {
    SEGMENT_INFINITE("Loop infinito do trecho"),
    FULL_VIDEO_INFINITE("Loop infinito do vídeo completo"),
    REPEAT_COUNT("Repetir uma quantidade de vezes"),
    PLAY_ONCE("Reprodução única do trecho"),
    SEQUENCE("Sequência de trechos (em loop)");

    companion object {
        val DEFAULT = SEGMENT_INFINITE
    }
}

/**
 * Um trecho de vídeo. [endMs] nulo significa "até o fim do vídeo".
 * Tempos sempre em milissegundos.
 */
data class LoopSegment(
    val videoId: String,
    val startMs: Long,
    val endMs: Long?,
    val title: String? = null,
)

data class LoopPlan(
    val segments: List<LoopSegment>,
    val mode: LoopMode = LoopMode.DEFAULT,
    val repeatCount: Int = 1,
) {
    init {
        require(segments.isNotEmpty()) { "O plano precisa de ao menos um trecho." }
    }

    val first: LoopSegment get() = segments.first()

    companion object {
        fun single(segment: LoopSegment, mode: LoopMode = LoopMode.DEFAULT, repeatCount: Int = 1) =
            LoopPlan(listOf(segment), mode, repeatCount)
    }
}

/** Validações com mensagens em português, prontas para exibir ao usuário. */
object SegmentValidator {

    /** Trecho mínimo aceito: evita loops tão curtos que o player não consegue acompanhar. */
    const val MIN_SEGMENT_MS = 1_000L

    /** Folga para o fim informado ultrapassar levemente a duração real do vídeo. */
    const val DURATION_TOLERANCE_MS = 1_000L

    /** Retorna null quando válido, ou a mensagem de erro. */
    fun validate(segment: LoopSegment, mode: LoopMode, durationMs: Long? = null): String? {
        if (!YouTubeUrl.isValidId(segment.videoId)) return "Link do YouTube inválido."
        if (mode == LoopMode.FULL_VIDEO_INFINITE) return null
        if (segment.startMs < 0) return "O tempo inicial não pode ser negativo."
        val end = segment.endMs
        if (end != null) {
            if (end <= segment.startMs) {
                return "O tempo inicial (${TimeFormat.format(segment.startMs)}) precisa ser menor " +
                    "que o tempo final (${TimeFormat.format(end)})."
            }
            if (end - segment.startMs < MIN_SEGMENT_MS) {
                return "O trecho precisa ter pelo menos 1 segundo."
            }
        }
        if (durationMs != null && durationMs > 0) {
            if (segment.startMs >= durationMs) {
                return "O início do trecho (${TimeFormat.format(segment.startMs)}) está depois do fim " +
                    "do vídeo (${TimeFormat.format(durationMs)})."
            }
            if (end != null && end > durationMs + DURATION_TOLERANCE_MS) {
                return "O fim do trecho (${TimeFormat.format(end)}) passa da duração do vídeo " +
                    "(${TimeFormat.format(durationMs)})."
            }
        }
        return null
    }

    fun validatePlan(plan: LoopPlan): String? {
        if (plan.mode == LoopMode.REPEAT_COUNT && plan.repeatCount < 1) {
            return "A quantidade de repetições precisa ser 1 ou mais."
        }
        plan.segments.forEachIndexed { i, seg ->
            val msg = validate(seg, plan.mode)
            if (msg != null) return if (plan.segments.size > 1) "Trecho ${i + 1}: $msg" else msg
        }
        return null
    }
}
