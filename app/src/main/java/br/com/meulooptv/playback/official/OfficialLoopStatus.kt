package br.com.meulooptv.playback.official

import br.com.meulooptv.loop.LoopState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Estado do motor que roda no serviço (YouTube oficial), observado pelas telas. */
object OfficialLoopStatus {
    private val _state = MutableStateFlow(LoopState())
    val state: StateFlow<LoopState> = _state.asStateFlow()

    private val _note = MutableStateFlow<String?>(null)
    /** Mensagens do serviço fora do motor (ex.: teste ativo em andamento). */
    val note: StateFlow<String?> = _note.asStateFlow()

    internal fun publish(state: LoopState) {
        _state.value = state
    }

    internal fun setNote(text: String?) {
        _note.value = text
    }
}
