package br.com.meulooptv.playback.official

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import br.com.meulooptv.core.AppLog
import br.com.meulooptv.core.YouTubeUrl

/** Apps oficiais do YouTube e abertura de vídeos por link (deep link público youtube.com/watch). */
object YouTubeApps {

    /** Em ordem de preferência: YouTube para Android TV/Google TV, depois o app de celular. */
    val PACKAGES = listOf(
        "com.google.android.youtube.tv",
        "com.google.android.youtube.googletv",
        "com.google.android.youtube",
    )

    data class InstalledApp(val packageName: String, val versionName: String?)

    fun installed(context: Context): List<InstalledApp> {
        val pm = context.packageManager
        return PACKAGES.mapNotNull { pkg ->
            try {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(pkg, 0)
                InstalledApp(pkg, info.versionName)
            } catch (e: PackageManager.NameNotFoundException) {
                null
            }
        }
    }

    fun watchIntent(videoId: String, startMs: Long?, packageName: String?): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(YouTubeUrl.watchUrl(videoId, startMs))).apply {
            if (packageName != null) setPackage(packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /** Verdadeiro se o app [packageName] declara que abre links youtube.com/watch. */
    fun canHandleWatchLink(context: Context, packageName: String): Boolean {
        val intent = watchIntent("aqz-KE-bpKQ", null, packageName)
        @Suppress("DEPRECATION")
        return context.packageManager.queryIntentActivities(intent, 0).isNotEmpty()
    }

    /**
     * Abre o vídeo no YouTube oficial. Retorna o pacote usado, ou null se nenhum app abriu.
     * O parâmetro t= (tempo inicial) pode ou não ser respeitado pelo app de TV: o motor de
     * loop corrige a posição de qualquer forma, se o seek estiver disponível.
     */
    fun launch(context: Context, videoId: String, startMs: Long?): String? {
        val candidates: List<String?> = installed(context).map { it.packageName } + null
        for (pkg in candidates) {
            try {
                context.startActivity(watchIntent(videoId, startMs, pkg))
                AppLog.d("YouTube aberto via ${pkg ?: "seletor do sistema"}")
                return pkg ?: "sistema"
            } catch (e: ActivityNotFoundException) {
                AppLog.w("Pacote $pkg não abriu o link")
            } catch (e: SecurityException) {
                AppLog.w("Sem permissão para abrir $pkg", e)
            }
        }
        return null
    }
}
