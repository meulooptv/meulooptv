package br.com.meulooptv.playback

import br.com.meulooptv.loop.LoopState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Registro da reprodução em andamento (player incorporado ou YouTube oficial), para que
 * comandos vindos do celular cheguem a quem está tocando, seja uma tela ou o serviço.
 */
object PlaybackHub {

    interface Controller {
        val engineType: EngineType
        /** ID do vídeo na lista da nuvem, quando a reprodução veio dela. */
        val cloudVideoId: String?
        val state: StateFlow<LoopState>
        fun pause()
        fun resume()
        fun restart()
        fun stop()
    }

    private val _current = MutableStateFlow<Controller?>(null)
    val current: StateFlow<Controller?> = _current.asStateFlow()

    /** Controlador atual + seu estado (estado vazio quando nada toca). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val updates: Flow<Pair<Controller?, LoopState>> = _current.flatMapLatest { c ->
        c?.state?.map { c to it } ?: flowOf(null to LoopState())
    }

    fun register(controller: Controller) {
        _current.value = controller
    }

    fun unregister(controller: Controller) {
        if (_current.value === controller) _current.value = null
    }
}
