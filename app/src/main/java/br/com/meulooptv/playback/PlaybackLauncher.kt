package br.com.meulooptv.playback

import android.content.Context
import android.content.Intent
import br.com.meulooptv.cloud.CloudVideo
import br.com.meulooptv.core.AppLog
import br.com.meulooptv.playback.official.LoopForegroundService
import br.com.meulooptv.playback.official.NotificationAccess
import br.com.meulooptv.playback.official.YouTubeApps
import br.com.meulooptv.ui.PlayerActivity

/** Começa a tocar um vídeo da lista no motor escolhido (com alternativa automática). */
object PlaybackLauncher {

    fun play(context: Context, video: CloudVideo) {
        val ctx = context.applicationContext
        val segment = video.segment()
        val officialAvailable = NotificationAccess.isEnabled(ctx) && YouTubeApps.installed(ctx).isNotEmpty()
        val useOfficial = video.engine == EngineType.OFFICIAL && officialAvailable
        val current = PlaybackHub.current.value

        if (useOfficial) {
            if (current != null && current.engineType == EngineType.EMBEDDED) current.stop()
            LoopForegroundService.start(ctx, segment, video.mode, video.repeatCount, video.id)
            if (YouTubeApps.launch(ctx, video.youtubeId, segment.startMs) != null) return
            AppLog.w("YouTube oficial não abriu; usando o player incorporado")
            LoopForegroundService.stop(ctx)
        } else {
            current?.stop()
        }
        ctx.startActivity(
            PlayerActivity.intent(ctx, segment, video.mode, video.repeatCount, video.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
