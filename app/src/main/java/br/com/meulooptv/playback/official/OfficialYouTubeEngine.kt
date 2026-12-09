package br.com.meulooptv.playback.official

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import br.com.meulooptv.core.AppLog
import br.com.meulooptv.playback.EngineType
import br.com.meulooptv.playback.PlaybackEngine
import br.com.meulooptv.playback.PlayerError
import br.com.meulooptv.playback.PlayerSnapshot
import br.com.meulooptv.playback.PlayerStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Motor experimental: controla o app oficial do YouTube pela sessão de mídia do Android
 * (MediaSessionManager → MediaController → TransportControls).
 *
 * Requer o acesso a notificações liberado para [MediaListenerService].
 * O que o app oficial expõe (seekTo, posição, título, ID do vídeo) varia por versão e
 * aparelho; a tela de diagnóstico mede isso no equipamento real. Este motor nunca
 * presume que um recurso existe.
 */
class OfficialYouTubeEngine(private val context: Context) : PlaybackEngine {

    override val type = EngineType.OFFICIAL

    private val sessionManager =
        context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager

    private var cached: MediaController? = null
    private var lastLookupAt = 0L

    /** Informações da sessão encontrada (para diagnóstico). */
    data class SessionInfo(
        val packageName: String,
        val state: Int,
        val actions: Long,
        val positionMs: Long,
        val durationMs: Long?,
        val title: String?,
        val mediaId: String?,
    ) {
        val supportsSeek get() = actions and PlaybackState.ACTION_SEEK_TO != 0L
        val supportsPlay get() = actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE) != 0L
        val supportsPause get() = actions and (PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE) != 0L
    }

    /** Lista todas as sessões ativas. Lança SecurityException sem o acesso a notificações. */
    fun listSessions(): List<MediaController> =
        sessionManager.getActiveSessions(NotificationAccess.component(context))

    /** Sessão do YouTube oficial, ou null. Consulta o sistema no máximo a cada 2 s. */
    fun findYouTubeController(forceLookup: Boolean = false): MediaController? {
        val now = SystemClock.elapsedRealtime()
        val current = cached
        if (!forceLookup && current != null && now - lastLookupAt < LOOKUP_INTERVAL_MS) return current
        lastLookupAt = now
        cached = try {
            listSessions().firstOrNull { it.packageName in YouTubeApps.PACKAGES }
        } catch (e: SecurityException) {
            AppLog.w("Sem acesso às sessões de mídia (acesso a notificações não liberado)")
            null
        }
        return cached
    }

    fun describe(controller: MediaController): SessionInfo {
        val ps = controller.playbackState
        val md = controller.metadata
        return SessionInfo(
            packageName = controller.packageName,
            state = ps?.state ?: PlaybackState.STATE_NONE,
            actions = ps?.actions ?: 0L,
            positionMs = ps?.let { currentPosition(it) } ?: 0L,
            durationMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 },
            title = titleOf(md),
            mediaId = md?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),
        )
    }

    override suspend fun snapshot(): PlayerSnapshot? = withContext(Dispatchers.Main) {
        val controller = findYouTubeController() ?: return@withContext null
        val ps = controller.playbackState
        if (ps == null) {
            cached = null
            return@withContext null
        }
        val md = controller.metadata
        val duration = md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 }
        val position = currentPosition(ps)
        val status = when (ps.state) {
            PlaybackState.STATE_PLAYING -> PlayerStatus.PLAYING
            PlaybackState.STATE_PAUSED -> PlayerStatus.PAUSED
            PlaybackState.STATE_BUFFERING,
            PlaybackState.STATE_CONNECTING,
            PlaybackState.STATE_FAST_FORWARDING,
            PlaybackState.STATE_REWINDING,
            PlaybackState.STATE_SKIPPING_TO_NEXT,
            PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
            PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM -> PlayerStatus.BUFFERING
            PlaybackState.STATE_STOPPED ->
                if (duration != null && position >= duration - 1_500) PlayerStatus.ENDED else PlayerStatus.UNSTARTED
            PlaybackState.STATE_ERROR -> PlayerStatus.ERROR
            else -> PlayerStatus.UNKNOWN
        }
        val error = if (status == PlayerStatus.ERROR) {
            PlayerError(-1, ps.errorMessage?.toString() ?: "Erro informado pelo YouTube.", permanent = false)
        } else {
            null
        }
        PlayerSnapshot(
            status = status,
            positionMs = position,
            durationMs = duration,
            videoId = null, // o app oficial não expõe o ID de forma documentada
            title = titleOf(md),
            error = error,
        )
    }

    override suspend fun seekTo(positionMs: Long) {
        withContext(Dispatchers.Main) { findYouTubeController()?.transportControls?.seekTo(positionMs) }
    }

    override suspend fun play() {
        withContext(Dispatchers.Main) { findYouTubeController()?.transportControls?.play() }
    }

    override suspend fun pause() {
        withContext(Dispatchers.Main) { findYouTubeController()?.transportControls?.pause() }
    }

    /** Pausa imediata (sem coroutine), usada ao encerrar o loop. */
    fun pauseNow() {
        try {
            findYouTubeController(forceLookup = true)?.transportControls?.pause()
        } catch (t: Throwable) {
            AppLog.w("Não foi possível pausar o YouTube", t)
        }
    }

    /** "Recarregar" no app oficial = abrir o link do vídeo novamente. */
    override suspend fun load(videoId: String, startMs: Long) {
        withContext(Dispatchers.Main) {
            cached = null
            YouTubeApps.launch(context, videoId, startMs)
        }
    }

    companion object {
        private const val LOOKUP_INTERVAL_MS = 2_000L

        /**
         * O YouTube para TV pode deixar METADATA_KEY_TITLE vazio e preencher só o título de
         * exibição/descrição (visto na Mi Box S de 2ª geração). Vazio vira null.
         */
        fun titleOf(md: MediaMetadata?): String? {
            if (md == null) return null
            return listOf(
                md.getString(MediaMetadata.METADATA_KEY_TITLE),
                md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
                md.description?.title?.toString(),
            ).firstOrNull { !it.isNullOrBlank() }
        }

        /** Posição estimada agora, a partir da última posição informada pelo app. */
        fun currentPosition(ps: PlaybackState): Long {
            val base = ps.position
            if (ps.state != PlaybackState.STATE_PLAYING || ps.lastPositionUpdateTime <= 0) return base
            val elapsed = SystemClock.elapsedRealtime() - ps.lastPositionUpdateTime
            return base + (elapsed * ps.playbackSpeed).toLong()
        }
    }
}
