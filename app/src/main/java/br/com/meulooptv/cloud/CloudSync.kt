package br.com.meulooptv.cloud

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import br.com.meulooptv.core.AppLog
import br.com.meulooptv.loop.LoopStatus
import br.com.meulooptv.playback.EngineType
import br.com.meulooptv.playback.PlaybackHub
import br.com.meulooptv.playback.PlaybackLauncher
import br.com.meulooptv.ui.HomeActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Sincronização da TV com a nuvem, enquanto o app estiver aberto (ou tocando):
 * pareamento, lista de vídeos, comandos vindos dos celulares e status da reprodução.
 * Uma consulta leve a cada 3 s (função tv_poll).
 */
object CloudSync {

    enum class Phase { DISABLED, CONNECTING, NEEDS_PAIRING, PAIRED, OFFLINE }

    data class Ui(
        val phase: Phase,
        val pairingCode: String? = null,
        val familyName: String? = null,
        val tvName: String? = null,
        val message: String? = null,
    )

    private const val POLL_MS = 3_000L
    private const val LIBRARY_MS = 20_000L
    private const val STATUS_MS = 15_000L
    private const val PAIRING_RENEW_MS = 13 * 60_000L
    private val LIBRARY_COMMANDS = setOf("PLAY_VIDEO", "PLAY_PLAYLIST", "RELOAD_LIBRARY")

    private val _ui = MutableStateFlow(Ui(Phase.CONNECTING))
    val ui: StateFlow<Ui> = _ui.asStateFlow()

    private val _library = MutableStateFlow<List<CloudVideo>>(emptyList())
    val library: StateFlow<List<CloudVideo>> = _library.asStateFlow()

    private val _playlists = MutableStateFlow<List<CloudPlaylist>>(emptyList())
    val playlists: StateFlow<List<CloudPlaylist>> = _playlists.asStateFlow()

    private lateinit var app: Context
    private var rest: SupabaseRest? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private var pairingRequestedAt = 0L
    private var lastLibraryAt = 0L
    private var forceLibrary = true
    private var lastStatusAt = 0L
    private var lastStatusKey = ""

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        _library.value = loadCache()
        _playlists.value = loadPlaylistCache()
        if (!CloudConfig.isConfigured) {
            _ui.value = Ui(Phase.DISABLED, message = "A nuvem não está configurada neste aparelho.")
            return
        }
        rest = SupabaseRest(app, CloudConfig.url, CloudConfig.key)
        scope.launch { loop() }
        // Mudanças na reprodução (volta, pausa…) são enviadas logo, sem esperar o próximo ciclo.
        scope.launch { PlaybackHub.updates.collect { wake.trySend(Unit) } }
    }

    /** Pede uma sincronização imediata (ex.: a tela inicial voltou a aparecer). */
    fun refreshNow() {
        forceLibrary = true
        wake.trySend(Unit)
    }

    fun findVideo(id: String): CloudVideo? = _library.value.firstOrNull { it.id == id }

    // ------------------------------------------------------------ ciclo

    private suspend fun loop() {
        var backoff = POLL_MS
        while (true) {
            val nextDelay = try {
                cycle()
                backoff = POLL_MS
                POLL_MS
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val http = e as? SupabaseRest.HttpException
                if (http != null && (http.body.contains("SESSAO_INVALIDA") || http.body.contains("23503"))) {
                    // O usuário desta TV foi apagado na nuvem: começa uma sessão nova.
                    AppLog.w("Sessão da TV não existe mais na nuvem; criando outra.")
                    rest?.forgetSession()
                }
                val msg = http?.friendly ?: "Sem conexão com a nuvem."
                AppLog.w("Nuvem: $msg", e)
                _ui.value = _ui.value.copy(
                    phase = if (_ui.value.phase == Phase.PAIRED) Phase.PAIRED else Phase.OFFLINE,
                    message = msg,
                )
                backoff = (backoff * 2).coerceAtMost(60_000L)
                backoff
            }
            withTimeoutOrNull(nextDelay) { wake.receive() }
        }
    }

    private suspend fun cycle() {
        val r = rest ?: return
        val poll = PollResult.parse(r.rpc("tv_poll"))
        val now = SystemClock.elapsedRealtime()

        if (!poll.paired) {
            // Fora da família: não mostra mais a lista antiga.
            if (_library.value.isNotEmpty() || _playlists.value.isNotEmpty()) {
                _library.value = emptyList()
                saveCache(emptyList())
                _playlists.value = emptyList()
                savePlaylistCache(emptyList())
            }
            if (_ui.value.phase != Phase.NEEDS_PAIRING) {
                _ui.value = Ui(Phase.NEEDS_PAIRING)
                pairingRequestedAt = 0L
            }
            val current = _ui.value
            if (current.pairingCode == null || now - pairingRequestedAt > PAIRING_RENEW_MS) {
                val code = PollResult.parseText(r.rpc("tv_request_pairing"))
                pairingRequestedAt = now
                _ui.value = Ui(Phase.NEEDS_PAIRING, pairingCode = code)
            } else if (current.phase != Phase.NEEDS_PAIRING) {
                _ui.value = current.copy(phase = Phase.NEEDS_PAIRING, message = null)
            }
            return
        }

        val wasPaired = _ui.value.phase == Phase.PAIRED && _ui.value.message == null
        _ui.value = Ui(Phase.PAIRED, familyName = poll.familyName, tvName = poll.tvName)

        val needsLibrary = !wasPaired || forceLibrary || now - lastLibraryAt > LIBRARY_MS ||
            poll.commands.any { it.command in LIBRARY_COMMANDS }
        if (needsLibrary) refreshLibrary(r)

        for (c in poll.commands) execute(c)
        reportStatus(r, force = poll.commands.isNotEmpty())
    }

    private suspend fun refreshLibrary(r: SupabaseRest) {
        val json = r.get("videos?select=*&order=favorite.desc,position.asc,created_at.asc")
        val list = CloudVideo.parseList(json)
        if (list != _library.value) {
            _library.value = list
            saveCache(list)
        }
        // Sequências: se a tabela ainda não existir na nuvem, segue só com os vídeos.
        try {
            val pl = CloudPlaylist.parseList(r.get("playlists?select=*&order=position.asc,created_at.asc"))
            if (pl != _playlists.value) {
                _playlists.value = pl
                savePlaylistCache(pl)
            }
        } catch (e: SupabaseRest.HttpException) {
            AppLog.w("Sequências indisponíveis: ${e.friendly}")
        }
        lastLibraryAt = SystemClock.elapsedRealtime()
        forceLibrary = false
    }

    private fun execute(c: TvCommand) {
        AppLog.d("Comando do celular: ${c.command} ${c.videoId ?: c.playlistId ?: ""}")
        val controller = PlaybackHub.current.value
        when (c.command) {
            "PLAY_VIDEO" -> {
                val video = c.videoId?.let { findVideo(it) }
                if (video == null) {
                    AppLog.w("Vídeo ${c.videoId} não está na lista")
                } else {
                    PlaybackLauncher.play(app, video)
                }
            }
            "PLAY_PLAYLIST" -> {
                val pl = _playlists.value.firstOrNull { it.id == c.playlistId }
                if (pl == null) {
                    AppLog.w("Sequência ${c.playlistId} não encontrada")
                } else if (!PlaybackLauncher.play(app, pl, _library.value)) {
                    AppLog.w("Sequência ${pl.title} sem vídeos visíveis")
                }
            }
            "PAUSE" -> controller?.pause()
            "RESUME" -> controller?.resume()
            "RESTART" -> controller?.restart()
            "STOP" -> {
                val wasOfficial = controller?.engineType == EngineType.OFFICIAL
                controller?.stop()
                if (wasOfficial) showHome()
            }
            "RELOAD_LIBRARY" -> Unit // já recarregada no ciclo
        }
    }

    private fun showHome() {
        try {
            app.startActivity(
                Intent(app, HomeActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
        } catch (t: Throwable) {
            AppLog.w("Não foi possível voltar à tela inicial", t)
        }
    }

    private suspend fun reportStatus(r: SupabaseRest, force: Boolean) {
        val controller = PlaybackHub.current.value
        val state = controller?.state?.value
        val status = state?.status ?: LoopStatus.IDLE
        val videoId = controller?.cloudVideoId
        val key = "${status.name}|$videoId|${state?.completedLoops}"
        val now = SystemClock.elapsedRealtime()
        val changed = key != lastStatusKey
        val due = now - lastStatusAt >= STATUS_MS
        if (!force && !due && !(changed && now - lastStatusAt >= 2_000)) return
        val args = JSONObject()
            .put("p_state", status.name)
            .put("p_message", state?.message ?: "")
            .put("p_video_id", videoId ?: JSONObject.NULL)
            .put("p_position_ms", state?.positionMs ?: JSONObject.NULL)
            .put("p_completed_loops", state?.completedLoops ?: JSONObject.NULL)
            .put("p_engine", controller?.engineType?.name ?: JSONObject.NULL)
        r.rpc("tv_report_status", args)
        lastStatusKey = key
        lastStatusAt = now
    }

    // ------------------------------------------------------------ cache local

    private fun prefs() = app.getSharedPreferences("cloud_cache", Context.MODE_PRIVATE)

    private fun loadCache(): List<CloudVideo> = try {
        prefs().getString("library", null)?.let { CloudVideo.parseList(it) } ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    private fun saveCache(list: List<CloudVideo>) {
        prefs().edit().putString("library", CloudVideo.listToJson(list)).apply()
    }

    private fun loadPlaylistCache(): List<CloudPlaylist> = try {
        prefs().getString("playlists", null)?.let { CloudPlaylist.parseList(it) } ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    private fun savePlaylistCache(list: List<CloudPlaylist>) {
        prefs().edit().putString("playlists", CloudPlaylist.listToJson(list)).apply()
    }
}
