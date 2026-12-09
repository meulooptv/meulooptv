package br.com.meulooptv.diagnostics

import android.app.ActivityManager
import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.media.session.PlaybackState
import android.os.Build
import android.view.Display
import android.webkit.WebView
import br.com.meulooptv.core.TimeFormat
import br.com.meulooptv.network.ConnectivityMonitor
import br.com.meulooptv.playback.official.NotificationAccess
import br.com.meulooptv.playback.official.OfficialYouTubeEngine
import br.com.meulooptv.playback.official.YouTubeApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Verifica, no aparelho real, o que está efetivamente disponível. Não presume nada:
 * cada item é medido ou consultado no sistema.
 */
class DiagnosticsRunner(private val context: Context) {

    suspend fun run(): List<DiagnosticItem> = withContext(Dispatchers.Main) {
        val out = ArrayList<DiagnosticItem>()
        out += device()
        out += display()
        out += memory()
        out += network()
        out += youtubeApps()
        out += notificationAccess()
        out += mediaSessions()
        out += webView()
        out += storedResults()
        out += foregroundService()
        out
    }

    // ------------------------------------------------------------------ aparelho

    private fun device(): List<DiagnosticItem> {
        val pm = context.packageManager
        val abis = Build.SUPPORTED_ABIS.joinToString()
        val ui = context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        val isTv = ui.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        val leanback = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        val touch = pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
        val arm = Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "armeabi-v7a" }
        return listOf(
            DiagnosticItem(
                "Aparelho",
                DiagStatus.INFO,
                "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}) · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            ),
            DiagnosticItem(
                "Arquitetura",
                if (arm) DiagStatus.OK else DiagStatus.INFO,
                "ABIs suportadas: $abis. O app não tem código nativo, então roda em ARMv7 e ARM64.",
            ),
            DiagnosticItem(
                "Modo TV",
                if (isTv && leanback) DiagStatus.OK else DiagStatus.WARN,
                "Interface de TV: ${simNao(isTv)} · Leanback: ${simNao(leanback)} · Tela sensível ao toque: ${simNao(touch)}",
            ),
        )
    }

    private fun display(): DiagnosticItem {
        val dm = context.resources.displayMetrics
        val manager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val modes = manager.getDisplay(Display.DEFAULT_DISPLAY)?.supportedModes.orEmpty()
        val best = modes.maxByOrNull { it.physicalWidth * it.physicalHeight }
        val physical = best?.let { "${it.physicalWidth}×${it.physicalHeight}" } ?: "desconhecida"
        return DiagnosticItem(
            "Tela",
            DiagStatus.INFO,
            "Interface: ${dm.widthPixels}×${dm.heightPixels} (densidade ${dm.densityDpi} dpi) · maior modo de vídeo: $physical",
        )
    }

    private fun memory(): DiagnosticItem {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val totalMb = info.totalMem / (1024 * 1024)
        val availMb = info.availMem / (1024 * 1024)
        return DiagnosticItem(
            "Memória",
            if (am.isLowRamDevice) DiagStatus.WARN else DiagStatus.INFO,
            "Total ${totalMb} MB · livre ${availMb} MB · limite por app ${am.memoryClass} MB · " +
                "aparelho de pouca RAM: ${simNao(am.isLowRamDevice)}",
        )
    }

    private fun network(): DiagnosticItem {
        val monitor = ConnectivityMonitor(context)
        val online = monitor.isOnlineNow()
        return DiagnosticItem(
            "Conexão",
            if (online) DiagStatus.OK else DiagStatus.FAIL,
            if (online) "Conectado via ${monitor.transportLabel()}." else "Sem conexão com a internet.",
        )
    }

    // ------------------------------------------------------------------ YouTube oficial

    private fun youtubeApps(): List<DiagnosticItem> {
        val installed = YouTubeApps.installed(context)
        if (installed.isEmpty()) {
            return listOf(
                DiagnosticItem("YouTube oficial", DiagStatus.FAIL, "Nenhum app oficial do YouTube encontrado."),
            )
        }
        return installed.map { app ->
            val deepLink = YouTubeApps.canHandleWatchLink(context, app.packageName)
            DiagnosticItem(
                "YouTube oficial",
                if (deepLink) DiagStatus.OK else DiagStatus.WARN,
                "${app.packageName} versão ${app.versionName ?: "?"} · abre links youtube.com/watch: ${simNao(deepLink)}",
            )
        }
    }

    private fun notificationAccess(): DiagnosticItem {
        val enabled = NotificationAccess.isEnabled(context)
        val screen = NotificationAccess.hasSettingsScreen(context)
        val detail = if (enabled) {
            "Liberado: o app pode ler as sessões de mídia de outros apps."
        } else {
            buildString {
                append("Não liberado. ")
                if (screen) {
                    append("Use o botão \"Liberar acesso a notificações\". ")
                } else {
                    append("Este aparelho não mostra a tela de configuração. ")
                }
                append("Alternativa por computador: ")
                append(NotificationAccess.adbCommand(context))
            }
        }
        return DiagnosticItem(
            "Acesso a notificações (NotificationListenerService)",
            if (enabled) DiagStatus.OK else DiagStatus.WARN,
            detail,
        )
    }

    private suspend fun mediaSessions(): List<DiagnosticItem> {
        val engine = OfficialYouTubeEngine(context)
        val sessions = try {
            engine.listSessions()
        } catch (e: SecurityException) {
            return listOf(
                DiagnosticItem(
                    "MediaSessionManager.getActiveSessions",
                    DiagStatus.FAIL,
                    "Negado pelo sistema (${e.message ?: "SecurityException"}). Libere o acesso a notificações.",
                ),
            )
        }
        val out = ArrayList<DiagnosticItem>()
        out += DiagnosticItem(
            "MediaSessionManager.getActiveSessions",
            DiagStatus.OK,
            "Disponível. Sessões ativas agora: ${sessions.size}" +
                if (sessions.isEmpty()) "." else " (" + sessions.joinToString { it.packageName } + ").",
        )
        val yt = sessions.firstOrNull { it.packageName in YouTubeApps.PACKAGES }
        if (yt == null) {
            out += DiagnosticItem(
                "Sessão do YouTube",
                DiagStatus.WARN,
                "Nenhuma sessão do YouTube ativa. Abra um vídeo no YouTube, volte aqui e toque em Atualizar " +
                    "— ou use o Teste ativo.",
            )
            return out
        }
        val info1 = engine.describe(yt)
        delay(1_000)
        val info2 = engine.describe(yt)
        val advancing = info1.state == PlaybackState.STATE_PLAYING && info2.positionMs > info1.positionMs
        out += DiagnosticItem(
            "Sessão do YouTube",
            DiagStatus.OK,
            "Pacote ${info1.packageName} · estado ${stateName(info1.state)} · título: ${info1.title ?: "(não informado)"} · " +
                "duração: ${info1.durationMs?.let { TimeFormat.format(it) } ?: "(não informada)"} · " +
                "ID do vídeo: ${info1.mediaId ?: "(não informado)"}",
        )
        out += DiagnosticItem(
            "TransportControls",
            if (info1.supportsSeek) DiagStatus.OK else DiagStatus.FAIL,
            "seekTo: ${simNao(info1.supportsSeek)} · play: ${simNao(info1.supportsPlay)} · pause: ${simNao(info1.supportsPause)} " +
                "(ações anunciadas no PlaybackState)",
        )
        out += DiagnosticItem(
            "Consulta contínua da posição",
            when {
                advancing -> DiagStatus.OK
                info1.state != PlaybackState.STATE_PLAYING -> DiagStatus.INFO
                else -> DiagStatus.FAIL
            },
            "Posição ${TimeFormat.format(info1.positionMs, true)} → ${TimeFormat.format(info2.positionMs, true)} em 1 s" +
                if (info1.state != PlaybackState.STATE_PLAYING) " (vídeo não estava tocando)." else ".",
        )
        return out
    }

    // ------------------------------------------------------------------ player incorporado

    private fun webView(): DiagnosticItem {
        val pkg = if (Build.VERSION.SDK_INT >= 26) WebView.getCurrentWebViewPackage() else null
        val name = pkg?.packageName ?: "com.google.android.webview"
        val version = pkg?.versionName ?: try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(name, 0).versionName
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
        val major = version?.substringBefore('.')?.toIntOrNull()
        val status = when {
            version == null -> DiagStatus.WARN
            major != null && major < 80 -> DiagStatus.WARN
            else -> DiagStatus.OK
        }
        return DiagnosticItem(
            "Android WebView (player incorporado)",
            status,
            "${pkg?.packageName ?: name} versão ${version ?: "desconhecida"}" +
                if (status == DiagStatus.WARN) ". Atualize o \"Android System WebView\" pela Play Store." else ".",
        )
    }

    private fun storedResults(): List<DiagnosticItem> {
        val out = ArrayList<DiagnosticItem>()
        val (embAt, emb) = DiagnosticsStore.embedded(context)
        if (emb.isEmpty()) {
            out += DiagnosticItem(
                "Teste do player incorporado",
                DiagStatus.INFO,
                "Ainda não executado. Use o botão \"Teste do player incorporado\".",
            )
        } else {
            out += emb.map { it.copy(title = "${it.title} (${date(embAt)})") }
        }
        val (offAt, off) = DiagnosticsStore.officialActive(context)
        if (off.isEmpty()) {
            out += DiagnosticItem(
                "Teste ativo do YouTube oficial",
                DiagStatus.INFO,
                "Ainda não executado. Use o botão \"Teste ativo do YouTube oficial\".",
            )
        } else {
            out += DiagnosticItem("Teste ativo do YouTube oficial", DiagStatus.INFO, "Executado em ${date(offAt)}:")
            out += off
        }
        return out
    }

    private fun foregroundService(): DiagnosticItem = DiagnosticItem(
        "Serviço em primeiro plano",
        DiagStatus.INFO,
        if (Build.VERSION.SDK_INT >= 34) {
            "Android 14+: serviço declarado como specialUse."
        } else {
            "Disponível sem tipo obrigatório nesta versão do Android."
        },
    )

    // ------------------------------------------------------------------ relatório

    /** Salva o relatório em Android/data/br.com.meulooptv/files/diagnostico.txt (para adb pull). */
    fun saveReport(items: List<DiagnosticItem>): File? = try {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        val file = File(dir, "diagnostico.txt")
        file.writeText(
            buildString {
                appendLine("Meu Loop TV — diagnóstico (${date(System.currentTimeMillis())})")
                appendLine()
                items.forEach { appendLine("[${it.status.label}] ${it.title}: ${it.detail}") }
            },
        )
        file
    } catch (t: Throwable) {
        null
    }

    private fun stateName(state: Int): String = when (state) {
        PlaybackState.STATE_PLAYING -> "reproduzindo"
        PlaybackState.STATE_PAUSED -> "pausado"
        PlaybackState.STATE_BUFFERING -> "carregando"
        PlaybackState.STATE_STOPPED -> "parado"
        PlaybackState.STATE_ERROR -> "erro"
        PlaybackState.STATE_NONE -> "nenhum"
        else -> "código $state"
    }

    private fun simNao(v: Boolean) = if (v) "sim" else "não"

    private fun date(ms: Long): String =
        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(Date(ms))
}
