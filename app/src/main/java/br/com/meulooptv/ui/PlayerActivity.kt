package br.com.meulooptv.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import br.com.meulooptv.R
import br.com.meulooptv.core.AppLog
import br.com.meulooptv.core.TimeFormat
import br.com.meulooptv.diagnostics.DiagStatus
import br.com.meulooptv.diagnostics.DiagnosticItem
import br.com.meulooptv.diagnostics.DiagnosticsStore
import br.com.meulooptv.domain.LoopMode
import br.com.meulooptv.domain.LoopPlan
import br.com.meulooptv.domain.LoopSegment
import br.com.meulooptv.loop.LoopConfig
import br.com.meulooptv.loop.LoopEngine
import br.com.meulooptv.loop.LoopState
import br.com.meulooptv.loop.LoopStatus
import br.com.meulooptv.network.ConnectivityMonitor
import br.com.meulooptv.playback.EngineType
import br.com.meulooptv.playback.PlaybackHub
import br.com.meulooptv.playback.embedded.EmbeddedErrors
import br.com.meulooptv.playback.embedded.EmbeddedYouTubeEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Reprodução em tela cheia com o player incorporado (IFrame API) + motor de loop.
 *
 * Controle remoto: OK pausa/continua; setas mostram a barra de controles do loop;
 * Voltar esconde a barra ou sai. A barra fica abaixo do player (sem sobrepor o vídeo).
 */
class PlayerActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private lateinit var player: EmbeddedYouTubeEngine
    private lateinit var engine: LoopEngine
    private lateinit var network: ConnectivityMonitor

    private lateinit var controlBar: View
    private lateinit var tvStatus: TextView
    private lateinit var btnPause: Button
    private lateinit var btnLoop: Button

    private lateinit var segment: LoopSegment
    private lateinit var plan: LoopPlan

    private val hideHandler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable { hideBar() }

    private var loopEnabled = true
    private var stickyBar = false
    private var resumeOnStart = false
    private var consumedBackDown = false
    private var pageLoadedAt = 0L
    private var lastPageReloadAt = 0L
    private var lastState: LoopState = LoopState()
    private var hubController: PlaybackHub.Controller? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        val videoId = intent.getStringExtra(EXTRA_VIDEO)
        if (videoId == null) {
            finish()
            return
        }
        segment = LoopSegment(
            videoId,
            intent.getLongExtra(EXTRA_START, 0L),
            intent.getLongExtra(EXTRA_END, -1L).takeIf { it >= 0 },
        )
        val mode = runCatching { LoopMode.valueOf(intent.getStringExtra(EXTRA_MODE) ?: "") }
            .getOrDefault(LoopMode.DEFAULT)
        plan = LoopPlan.single(segment, mode, intent.getIntExtra(EXTRA_REPEAT, 1))

        webView = try {
            WebView(this)
        } catch (t: Throwable) {
            // Ex.: "Android System WebView" ausente ou sendo atualizado.
            AppLog.e("WebView indisponível", t)
            DiagnosticsStore.saveEmbedded(
                this,
                DiagnosticItem("Teste do player incorporado", DiagStatus.FAIL, "WebView indisponível: ${t.message}"),
            )
            Toast.makeText(this, "O componente WebView do Android não está disponível.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        findViewById<FrameLayout>(R.id.playerContainer).addView(
            webView,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
        )

        controlBar = findViewById(R.id.controlBar)
        tvStatus = findViewById(R.id.tvPlayerStatus)
        btnPause = findViewById(R.id.btnPause)
        btnLoop = findViewById(R.id.btnLoop)

        player = EmbeddedYouTubeEngine(this, webView) { type, data -> onPlayerEvent(type, data) }
        player.setup()
        engine = LoopEngine(player, lifecycleScope, LoopConfig(), SystemClock::elapsedRealtime, AppLog::d)
        network = ConnectivityMonitor(this)

        btnPause.setOnClickListener {
            engine.togglePause()
            scheduleHide()
        }
        findViewById<Button>(R.id.btnRestart).setOnClickListener {
            engine.restartSegment()
            scheduleHide()
        }
        btnLoop.setOnClickListener {
            loopEnabled = !loopEnabled
            engine.setLoopEnabled(loopEnabled)
            btnLoop.setText(if (loopEnabled) R.string.btn_loop_on else R.string.btn_loop_off)
            scheduleHide()
        }
        findViewById<Button>(R.id.btnEdit).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnBack).setOnClickListener { finish() }

        pageLoadedAt = SystemClock.elapsedRealtime()
        player.loadPlayer(segment.videoId, segment.startMs)
        engine.start(plan)

        val loopEngine = engine
        val controller = object : PlaybackHub.Controller {
            override val engineType = EngineType.EMBEDDED
            override val cloudVideoId = intent.getStringExtra(EXTRA_CLOUD_ID)
            override val state = loopEngine.state
            override fun pause() = loopEngine.pause()
            override fun resume() = loopEngine.resume()
            override fun restart() = loopEngine.restartSegment()
            override fun stop() = finish()
        }
        hubController = controller
        PlaybackHub.register(controller)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                engine.state.collect { render(it) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                var wasOnline = network.isOnlineNow()
                network.online.collect { online ->
                    if (online && !wasOnline) onNetworkBack()
                    if (!online) showMessage("Sem conexão com a internet. O vídeo continua assim que a rede voltar.", sticky = true)
                    wasOnline = online
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    delay(5_000)
                    pageWatchdog()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!::network.isInitialized) return
        network.start()
        if (resumeOnStart) {
            resumeOnStart = false
            engine.resume()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) webView.onResume()
    }

    override fun onPause() {
        if (::webView.isInitialized) webView.onPause()
        super.onPause()
    }

    override fun onStop() {
        if (::network.isInitialized) {
            network.stop()
            // Saiu da tela (botão Home, protetor de tela): pausa e retoma ao voltar.
            if (!isFinishing && lastState.status == LoopStatus.PLAYING) {
                resumeOnStart = true
                engine.pause()
            }
        }
        super.onStop()
    }

    override fun onDestroy() {
        hubController?.let { PlaybackHub.unregister(it) }
        hubController = null
        hideHandler.removeCallbacksAndMessages(null)
        if (::engine.isInitialized) engine.stop()
        if (::player.isInitialized) player.destroy()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ controle remoto

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::engine.isInitialized) return super.dispatchKeyEvent(event)
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && consumedBackDown) {
            consumedBackDown = false
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (code) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { engine.togglePause(); showBar(); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY -> { engine.resume(); showBar(); return true }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> { engine.pause(); showBar(); return true }
                KeyEvent.KEYCODE_BACK -> if (isBarVisible()) {
                    consumedBackDown = true
                    hideBar()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                    if (!isBarVisible()) {
                        engine.togglePause()
                        showBar()
                        return true
                    }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MENU ->
                    if (!isBarVisible()) {
                        showBar()
                        return true
                    }
            }
        }
        if (event.action == KeyEvent.ACTION_DOWN && isBarVisible()) scheduleHide()
        return super.dispatchKeyEvent(event)
    }

    // ------------------------------------------------------------------ eventos do player

    private fun onPlayerEvent(type: String, data: String) {
        when (type) {
            "ready" -> DiagnosticsStore.saveEmbedded(
                this,
                DiagnosticItem(
                    "Teste do player incorporado",
                    DiagStatus.OK,
                    "O player carregou (onReady) com o Referer ${EmbeddedYouTubeEngine.ORIGIN}. " +
                        "Duração informada: ${data.toDoubleOrNull()?.let { TimeFormat.format((it * 1000).toLong()) } ?: "?"}.",
                ),
            )
            "error" -> {
                val err = EmbeddedErrors.from(data.toIntOrNull() ?: -1)
                DiagnosticsStore.saveEmbedded(
                    this,
                    DiagnosticItem("Teste do player incorporado", DiagStatus.FAIL, err.message),
                )
                showMessage(err.message, sticky = true)
            }
            "autoplayBlocked" ->
                showMessage("A reprodução automática foi bloqueada. Pressione OK para iniciar.", sticky = true)
            "apiLoadError", "pageError" ->
                showMessage("Não foi possível carregar o player do YouTube. Verificando a conexão…", sticky = true)
            "rendererGone" -> {
                // O processo do WebView morreu: recria a tela com um WebView novo.
                Toast.makeText(this, "Reiniciando o player…", Toast.LENGTH_SHORT).show()
                recreate()
            }
        }
    }

    private fun onNetworkBack() {
        AppLog.d("Rede restabelecida")
        if (!player.playerReady) {
            reloadPage()
        } else {
            engine.onNetworkRestored()
        }
        showMessage("Conexão restabelecida.", sticky = false)
    }

    private fun pageWatchdog() {
        if (player.playerReady) return
        val now = SystemClock.elapsedRealtime()
        if (now - pageLoadedAt < PAGE_READY_TIMEOUT_MS) return
        if (!network.isOnlineNow()) {
            showMessage("Sem conexão com a internet. O vídeo continua assim que a rede voltar.", sticky = true)
            return
        }
        if (now - lastPageReloadAt >= PAGE_RELOAD_INTERVAL_MS) {
            showMessage("O player está demorando para carregar. Tentando novamente…", sticky = true)
            reloadPage()
        }
    }

    private fun reloadPage() {
        val now = SystemClock.elapsedRealtime()
        lastPageReloadAt = now
        pageLoadedAt = now
        val st = engine.state.value
        val resumeAt = if (st.positionMs > segment.startMs && (segment.endMs == null || st.positionMs < segment.endMs!!)) {
            st.positionMs
        } else {
            segment.startMs
        }
        player.loadPlayer(segment.videoId, resumeAt)
    }

    // ------------------------------------------------------------------ interface

    private fun render(state: LoopState) {
        lastState = state
        val end = segment.endMs?.let { TimeFormat.format(it) } ?: "fim"
        tvStatus.text = buildString {
            append(state.message)
            append("  ·  volta ${state.completedLoops}")
            append("  ·  ${TimeFormat.format(state.positionMs)} (trecho ${TimeFormat.format(segment.startMs)}–$end)")
        }
        val paused = state.status == LoopStatus.PAUSED_BY_USER || state.status == LoopStatus.FINISHED
        btnPause.setText(if (paused) R.string.btn_resume else R.string.btn_pause)
        val needsAttention = state.status == LoopStatus.FAILED || paused
        if (needsAttention != stickyBar) {
            stickyBar = needsAttention
            if (stickyBar) showBar() else scheduleHide()
        }
    }

    private fun showMessage(text: String, sticky: Boolean) {
        tvStatus.text = text
        if (sticky) stickyBar = true
        showBar()
    }

    private fun isBarVisible() = controlBar.visibility == View.VISIBLE

    private fun showBar() {
        if (!isBarVisible()) {
            controlBar.visibility = View.VISIBLE
            btnPause.requestFocus()
        }
        scheduleHide()
    }

    private fun hideBar() {
        hideHandler.removeCallbacks(hideRunnable)
        controlBar.visibility = View.GONE
        stickyBar = false
    }

    private fun scheduleHide() {
        hideHandler.removeCallbacks(hideRunnable)
        if (!stickyBar) hideHandler.postDelayed(hideRunnable, AUTO_HIDE_MS)
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    companion object {
        private const val EXTRA_VIDEO = "video"
        private const val EXTRA_START = "start"
        private const val EXTRA_END = "end"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_REPEAT = "repeat"
        private const val EXTRA_CLOUD_ID = "cloud_id"

        private const val AUTO_HIDE_MS = 6_000L
        private const val PAGE_READY_TIMEOUT_MS = 25_000L
        private const val PAGE_RELOAD_INTERVAL_MS = 30_000L

        fun intent(
            context: Context,
            segment: LoopSegment,
            mode: LoopMode,
            repeatCount: Int,
            cloudVideoId: String? = null,
        ): Intent =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_CLOUD_ID, cloudVideoId)
                .putExtra(EXTRA_VIDEO, segment.videoId)
                .putExtra(EXTRA_START, segment.startMs)
                .putExtra(EXTRA_END, segment.endMs ?: -1L)
                .putExtra(EXTRA_MODE, mode.name)
                .putExtra(EXTRA_REPEAT, repeatCount)
    }
}
