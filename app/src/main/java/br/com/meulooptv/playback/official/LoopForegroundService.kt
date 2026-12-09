package br.com.meulooptv.playback.official

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import br.com.meulooptv.R
import br.com.meulooptv.core.AppLog
import br.com.meulooptv.diagnostics.DiagStatus
import br.com.meulooptv.diagnostics.DiagnosticItem
import br.com.meulooptv.diagnostics.DiagnosticsStore
import br.com.meulooptv.diagnostics.OfficialActiveTest
import br.com.meulooptv.domain.LoopMode
import br.com.meulooptv.domain.LoopPlan
import br.com.meulooptv.domain.LoopSegment
import br.com.meulooptv.loop.LoopConfig
import br.com.meulooptv.loop.LoopEngine
import br.com.meulooptv.loop.LoopState
import br.com.meulooptv.loop.LoopStatus
import br.com.meulooptv.playback.EngineType
import br.com.meulooptv.playback.PlaybackHub
import br.com.meulooptv.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Serviço em primeiro plano que mantém o motor de loop rodando enquanto o YouTube
 * oficial ocupa a tela. Também executa o teste ativo do diagnóstico.
 */
class LoopForegroundService : LifecycleService() {

    private var engine: LoopEngine? = null
    private var hubController: PlaybackHub.Controller? = null
    private var stateJob: Job? = null
    private var watchdogJob: Job? = null
    private var diagJob: Job? = null
    private var lastNotificationText: String? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (!goForeground("Preparando…")) return START_NOT_STICKY
        when (intent?.action) {
            ACTION_START -> startLoop(intent)
            ACTION_DIAGNOSE -> startDiagnostic()
            ACTION_TOGGLE_PAUSE -> engine?.togglePause()
            ACTION_RESTART -> engine?.restartSegment()
            else -> if (engine == null && diagJob == null) shutdown()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        hubController?.let { PlaybackHub.unregister(it) }
        hubController = null
        engine?.stop()
        engine = null
        OfficialLoopStatus.publish(LoopState())
        super.onDestroy()
    }

    // ------------------------------------------------------------------ loop

    private fun startLoop(intent: Intent) {
        if (!NotificationAccess.isEnabled(this)) {
            OfficialLoopStatus.setNote("Libere o acesso a notificações para controlar o YouTube oficial.")
            shutdown()
            return
        }
        val videoId = intent.getStringExtra(EXTRA_VIDEO)
        if (videoId == null) {
            shutdown()
            return
        }
        val startMs = intent.getLongExtra(EXTRA_START, 0L)
        val endMs = intent.getLongExtra(EXTRA_END, -1L).takeIf { it >= 0 }
        val mode = runCatching { LoopMode.valueOf(intent.getStringExtra(EXTRA_MODE) ?: "") }
            .getOrDefault(LoopMode.DEFAULT)
        val repeat = intent.getIntExtra(EXTRA_REPEAT, 1)
        val cloudId = intent.getStringExtra(EXTRA_CLOUD_ID)
        val plan = LoopPlan.single(LoopSegment(videoId, startMs, endMs), mode, repeat)

        engine?.stop()
        stateJob?.cancel()
        watchdogJob?.cancel()

        val official = OfficialYouTubeEngine(this)
        // O YouTube leva alguns segundos para abrir: tolerância maior antes de "desconectado".
        val config = LoopConfig(missesBeforeDisconnected = 40)
        val e = LoopEngine(official, lifecycleScope, config, SystemClock::elapsedRealtime, AppLog::d)
        engine = e
        OfficialLoopStatus.setNote(null)

        hubController?.let { PlaybackHub.unregister(it) }
        val controller = object : PlaybackHub.Controller {
            override val engineType = EngineType.OFFICIAL
            override val cloudVideoId = cloudId
            override val state = e.state
            override fun pause() = e.pause()
            override fun resume() = e.resume()
            override fun restart() = e.restartSegment()
            override fun stop() {
                official.pauseNow()
                shutdown()
            }
        }
        hubController = controller
        PlaybackHub.register(controller)

        stateJob = lifecycleScope.launch {
            e.state.collect { st ->
                OfficialLoopStatus.publish(st)
                updateNotification(st.message)
            }
        }
        watchdogJob = lifecycleScope.launch {
            var troubleSince: Long? = null
            while (isActive) {
                delay(5_000)
                val st = e.state.value.status
                if (st == LoopStatus.DISCONNECTED) {
                    val now = SystemClock.elapsedRealtime()
                    val since = troubleSince ?: now.also { troubleSince = it }
                    if (now - since >= AUTO_STOP_MS) {
                        OfficialLoopStatus.setNote("O YouTube foi fechado; o loop foi encerrado.")
                        shutdown()
                    }
                } else {
                    troubleSince = null
                }
            }
        }
        e.start(plan)
    }

    // ------------------------------------------------------------------ diagnóstico

    private fun startDiagnostic() {
        if (diagJob?.isActive == true) return
        if (!NotificationAccess.isEnabled(this)) {
            DiagnosticsStore.saveOfficialActive(
                this,
                listOf(
                    DiagnosticItem(
                        "Teste ativo",
                        DiagStatus.FAIL,
                        "O acesso a notificações não está liberado; o teste não pode ler a sessão do YouTube.",
                    ),
                ),
            )
            if (engine == null) shutdown()
            return
        }
        diagJob = lifecycleScope.launch {
            val results = try {
                OfficialActiveTest(OfficialYouTubeEngine(this@LoopForegroundService)).run { msg ->
                    OfficialLoopStatus.setNote(msg)
                    updateNotification(msg)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppLog.e("Teste ativo falhou", t)
                listOf(DiagnosticItem("Teste ativo", DiagStatus.FAIL, "Erro inesperado: ${t.message}"))
            }
            DiagnosticsStore.saveOfficialActive(this@LoopForegroundService, results)
            OfficialLoopStatus.setNote("Teste ativo concluído. Volte ao Meu Loop TV para ver o resultado.")
            diagJob = null
            if (engine == null) shutdown()
        }
    }

    // ------------------------------------------------------------------ primeiro plano

    private fun goForeground(text: String): Boolean = try {
        createChannel()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(text), type)
        lastNotificationText = text
        true
    } catch (t: Throwable) {
        AppLog.e("Não foi possível iniciar o serviço em primeiro plano", t)
        stopSelf()
        false
    }

    private fun shutdown() {
        hubController?.let { PlaybackHub.unregister(it) }
        hubController = null
        engine?.stop()
        engine = null
        stateJob?.cancel()
        watchdogJob?.cancel()
        diagJob?.cancel()
        diagJob = null
        OfficialLoopStatus.publish(LoopState())
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply { setSound(null, null) }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(text: String) {
        if (text == lastNotificationText) return
        lastNotificationText = text
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildNotification(text))
        } catch (t: Throwable) {
            AppLog.w("Falha ao atualizar a notificação", t)
        }
    }

    companion object {
        private const val CHANNEL_ID = "loop_engine"
        private const val NOTIFICATION_ID = 1001
        private const val AUTO_STOP_MS = 120_000L

        const val ACTION_START = "br.com.meulooptv.action.START_OFFICIAL_LOOP"
        const val ACTION_DIAGNOSE = "br.com.meulooptv.action.DIAGNOSE_OFFICIAL"
        const val ACTION_TOGGLE_PAUSE = "br.com.meulooptv.action.TOGGLE_PAUSE"
        const val ACTION_RESTART = "br.com.meulooptv.action.RESTART_SEGMENT"

        private const val EXTRA_VIDEO = "video"
        private const val EXTRA_START = "start"
        private const val EXTRA_END = "end"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_REPEAT = "repeat"
        private const val EXTRA_CLOUD_ID = "cloud_id"

        fun start(context: Context, segment: LoopSegment, mode: LoopMode, repeatCount: Int, cloudVideoId: String? = null) {
            val intent = Intent(context, LoopForegroundService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_VIDEO, segment.videoId)
                .putExtra(EXTRA_START, segment.startMs)
                .putExtra(EXTRA_END, segment.endMs ?: -1L)
                .putExtra(EXTRA_MODE, mode.name)
                .putExtra(EXTRA_REPEAT, repeatCount)
                .putExtra(EXTRA_CLOUD_ID, cloudVideoId)
            ContextCompat.startForegroundService(context, intent)
        }

        fun diagnose(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, LoopForegroundService::class.java).setAction(ACTION_DIAGNOSE),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LoopForegroundService::class.java))
        }
    }
}
