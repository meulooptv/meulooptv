package br.com.meulooptv.playback

import android.content.Context
import android.content.Intent
import br.com.meulooptv.cloud.CloudPlaylist
import br.com.meulooptv.cloud.CloudVideo
import br.com.meulooptv.core.AppLog
import br.com.meulooptv.domain.LoopMode
import br.com.meulooptv.domain.LoopPlan
import br.com.meulooptv.playback.official.LoopForegroundService
import br.com.meulooptv.playback.official.NotificationAccess
import br.com.meulooptv.playback.official.YouTubeApps
import br.com.meulooptv.ui.PlayerActivity

/** Começa a tocar um vídeo ou uma sequência no motor escolhido (com alternativa automática). */
object PlaybackLauncher {

    fun play(context: Context, video: CloudVideo) {
        play(context, PlaybackRequest.single(video.segment(), video.mode, video.repeatCount, video.id), video.engine)
    }

    /**
     * Toca os vídeos da sequência um depois do outro, voltando ao primeiro no fim.
     * [library] é a lista de vídeos da família; vídeos escondidos ou apagados são pulados.
     * Retorna falso quando não sobra nenhum vídeo para tocar.
     */
    fun play(context: Context, playlist: CloudPlaylist, library: List<CloudVideo>): Boolean {
        val items = playlist.playableVideos(library)
        if (items.isEmpty()) return false
        if (items.size == 1) {
            play(context, items.first())
            return true
        }
        val request = PlaybackRequest(
            LoopPlan(items.map { it.segment() }, LoopMode.SEQUENCE),
            items.map { it.id },
            playlist.id,
        )
        // Um vídeo marcado para o player incorporado faz a sequência inteira usar ele.
        val engine = if (items.any { it.engine == EngineType.EMBEDDED }) EngineType.EMBEDDED else EngineType.OFFICIAL
        play(context, request, engine)
        return true
    }

    private fun play(context: Context, request: PlaybackRequest, preferred: EngineType) {
        val ctx = context.applicationContext
        val first = request.plan.first
        val officialAvailable = NotificationAccess.isEnabled(ctx) && YouTubeApps.installed(ctx).isNotEmpty()
        val useOfficial = preferred == EngineType.OFFICIAL && officialAvailable
        val current = PlaybackHub.current.value

        if (useOfficial) {
            if (current != null && current.engineType == EngineType.EMBEDDED) current.stop()
            LoopForegroundService.start(ctx, request)
            if (YouTubeApps.launch(ctx, first.videoId, first.startMs) != null) return
            AppLog.w("YouTube oficial não abriu; usando o player incorporado")
            LoopForegroundService.stop(ctx)
        } else {
            current?.stop()
        }
        ctx.startActivity(PlayerActivity.intent(ctx, request).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
