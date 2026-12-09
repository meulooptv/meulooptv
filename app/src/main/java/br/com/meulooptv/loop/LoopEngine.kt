package br.com.meulooptv.loop

import br.com.meulooptv.domain.LoopPlan
import br.com.meulooptv.playback.PlaybackEngine
import br.com.meulooptv.playback.PlayerSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Executa a [LoopStateMachine] contra um [PlaybackEngine].
 *
 * - Um único laço de monitoramento por vez (start cancela o anterior).
 * - Leitura do player, decisão e envio de comandos acontecem sob o mesmo [Mutex],
 *   assim comandos do usuário nunca se misturam com um ciclo em andamento
 *   (sem condições de corrida nem seeks duplicados).
 * - Não guarda referências à interface gráfica: quem cria o motor decide o escopo
 *   (Activity ou Service) e o motor morre junto com ele, evitando vazamentos.
 *
 * @param clock relógio monotônico em ms (no Android: SystemClock.elapsedRealtime).
 */
class LoopEngine(
    private val player: PlaybackEngine,
    private val scope: CoroutineScope,
    config: LoopConfig = LoopConfig(),
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val log: (String) -> Unit = {},
) {
    private val machine = LoopStateMachine(config)
    private val mutex = Mutex()
    private var job: Job? = null

    private val _state = MutableStateFlow(LoopState())
    val state: StateFlow<LoopState> = _state.asStateFlow()

    val isRunning: Boolean get() = job?.isActive == true

    fun start(plan: LoopPlan) {
        job?.cancel()
        job = scope.launch {
            mutex.withLock {
                execute(machine.start(plan, clock()))
                publish()
            }
            while (isActive) {
                val nextDelay = mutex.withLock { tick() }
                delay(nextDelay.coerceAtLeast(1L))
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        scope.launch {
            mutex.withLock {
                machine.stop()
                publish()
            }
        }
    }

    fun pause() = command { machine.userPause(it) }
    fun resume() = command { machine.userResume(it) }
    fun togglePause() = command { machine.togglePause(it) }
    fun restartSegment() = command { machine.restartSegment(it) }
    fun setLoopEnabled(enabled: Boolean) = command { machine.setLoopEnabled(enabled, it) }
    fun updatePlan(plan: LoopPlan) = command { machine.updatePlan(plan, it) }
    fun onNetworkRestored() = command { machine.onNetworkRestored(it) }

    private fun command(block: (Long) -> List<LoopAction>) {
        scope.launch {
            mutex.withLock {
                execute(block(clock()))
                publish()
            }
        }
    }

    /** Um ciclo: lê o player, decide e executa. Retorna o atraso até o próximo ciclo. */
    private suspend fun tick(): Long {
        val snap = safeSnapshot()
        val decision = machine.step(snap, clock())
        execute(decision.actions)
        publish()
        return decision.nextDelayMs
    }

    private suspend fun safeSnapshot(): PlayerSnapshot? = try {
        player.snapshot()
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        log("Falha ao ler o player: ${t.message}")
        null
    }

    private suspend fun execute(actions: List<LoopAction>) {
        for (action in actions) {
            try {
                when (action) {
                    is LoopAction.Seek -> player.seekTo(action.positionMs)
                    LoopAction.Play -> player.play()
                    LoopAction.Pause -> player.pause()
                    is LoopAction.Load -> player.load(action.videoId, action.startMs)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                log("Falha ao enviar $action: ${t.message}")
            }
        }
    }

    private fun publish() {
        _state.value = machine.state
    }
}
