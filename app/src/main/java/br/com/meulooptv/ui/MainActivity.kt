package br.com.meulooptv.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import br.com.meulooptv.R
import br.com.meulooptv.core.TimeFormat
import br.com.meulooptv.core.YouTubeUrl
import br.com.meulooptv.domain.LoopMode
import br.com.meulooptv.domain.LoopPlan
import br.com.meulooptv.domain.LoopSegment
import br.com.meulooptv.domain.SegmentValidator
import br.com.meulooptv.loop.LoopState
import br.com.meulooptv.loop.LoopStatus
import br.com.meulooptv.playback.EngineType
import br.com.meulooptv.playback.official.LoopForegroundService
import br.com.meulooptv.playback.official.NotificationAccess
import br.com.meulooptv.playback.official.OfficialLoopStatus
import br.com.meulooptv.playback.official.YouTubeApps
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Tela da prova de conceito (Etapa 1): link, tempo inicial, tempo final,
 * iniciar/parar loop, escolha do motor e acesso ao diagnóstico.
 */
class MainActivity : ComponentActivity() {

    private lateinit var prefs: PocPrefs
    private lateinit var etLink: EditText
    private lateinit var etStart: EditText
    private lateinit var etEnd: EditText
    private lateinit var etRepeat: EditText
    private lateinit var repeatBox: View
    private lateinit var btnMode: Button
    private lateinit var btnEngine: Button
    private lateinit var btnStart: Button
    private lateinit var tvStatus: TextView

    private var mode = LoopMode.DEFAULT
    private var engineType = EngineType.EMBEDDED

    /** Modos disponíveis na PoC (a sequência de trechos depende da biblioteca, Etapa 3). */
    private val pocModes = listOf(
        LoopMode.SEGMENT_INFINITE,
        LoopMode.FULL_VIDEO_INFINITE,
        LoopMode.REPEAT_COUNT,
        LoopMode.PLAY_ONCE,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = PocPrefs(this)

        etLink = findViewById(R.id.etLink)
        etStart = findViewById(R.id.etStart)
        etEnd = findViewById(R.id.etEnd)
        etRepeat = findViewById(R.id.etRepeat)
        repeatBox = findViewById(R.id.repeatBox)
        btnMode = findViewById(R.id.btnMode)
        btnEngine = findViewById(R.id.btnEngine)
        btnStart = findViewById(R.id.btnStart)
        tvStatus = findViewById(R.id.tvStatus)

        etLink.setText(prefs.link)
        etStart.setText(prefs.start)
        etEnd.setText(prefs.end)
        etRepeat.setText(prefs.repeat)
        mode = prefs.mode.takeIf { it in pocModes } ?: LoopMode.DEFAULT
        engineType = prefs.engine

        btnMode.setOnClickListener {
            mode = pocModes[(pocModes.indexOf(mode) + 1) % pocModes.size]
            renderMode()
        }
        btnEngine.setOnClickListener {
            engineType = if (engineType == EngineType.EMBEDDED) EngineType.OFFICIAL else EngineType.EMBEDDED
            renderEngine()
        }
        btnStart.setOnClickListener { startLoop() }
        findViewById<Button>(R.id.btnStop).setOnClickListener { stopLoop() }
        findViewById<Button>(R.id.btnDiagnostics).setOnClickListener {
            startActivity(Intent(this, DiagnosticsActivity::class.java))
        }

        renderMode()
        renderEngine()
        btnStart.requestFocus()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(OfficialLoopStatus.state, OfficialLoopStatus.note) { s, n -> s to n }
                    .collect { (state, note) -> renderOfficial(state, note) }
            }
        }
    }

    override fun onPause() {
        savePrefs()
        super.onPause()
    }

    private fun startLoop() {
        val link = etLink.text.toString().trim()
        val videoId = YouTubeUrl.extractVideoId(link)
            ?: return showStatus("Link do YouTube inválido. Cole um link como https://youtu.be/… ou youtube.com/watch?v=…", true)

        val startText = etStart.text.toString().trim()
        val startMs = if (startText.isEmpty()) {
            YouTubeUrl.extractStartMs(link) ?: 0L
        } else {
            TimeFormat.parseToMs(startText)
                ?: return showStatus("Tempo inicial inválido. Use, por exemplo, 2:35 ou 155.", true)
        }
        val endText = etEnd.text.toString().trim()
        val endMs: Long? = if (endText.isEmpty()) {
            null
        } else {
            TimeFormat.parseToMs(endText)
                ?: return showStatus("Tempo final inválido. Use, por exemplo, 3:12 ou deixe vazio para ir até o fim.", true)
        }
        val repeat = if (mode == LoopMode.REPEAT_COUNT) (etRepeat.text.toString().trim().toIntOrNull() ?: 0) else 1

        val segment = LoopSegment(videoId, startMs, endMs)
        val plan = LoopPlan.single(segment, mode, repeat)
        SegmentValidator.validatePlan(plan)?.let { return showStatus(it, true) }
        savePrefs()

        when (engineType) {
            EngineType.EMBEDDED -> {
                LoopForegroundService.stop(this)
                showStatus("Abrindo o player incorporado…")
                startActivity(PlayerActivity.intent(this, segment, mode, repeat))
            }
            EngineType.OFFICIAL -> startOfficial(segment, repeat)
        }
    }

    private fun startOfficial(segment: LoopSegment, repeat: Int) {
        if (!NotificationAccess.isEnabled(this)) {
            val hasScreen = NotificationAccess.hasSettingsScreen(this)
            showStatus(
                "Para controlar o YouTube oficial, libere o \"acesso a notificações\" do Meu Loop TV. " +
                    if (hasScreen) {
                        "Abrindo a configuração do Android…"
                    } else {
                        "Este aparelho não mostra essa configuração; libere pelo computador com:\n" +
                            NotificationAccess.adbCommand(this)
                    },
                true,
            )
            if (hasScreen) {
                try {
                    startActivity(NotificationAccess.settingsIntent())
                } catch (e: ActivityNotFoundException) {
                    showStatus("Configuração indisponível. Use o comando:\n${NotificationAccess.adbCommand(this)}", true)
                }
            }
            return
        }
        if (YouTubeApps.installed(this).isEmpty()) {
            showStatus("O app oficial do YouTube não foi encontrado neste aparelho.", true)
            return
        }
        LoopForegroundService.start(this, segment, mode, repeat)
        val opened = YouTubeApps.launch(this, segment.videoId, segment.startMs)
        if (opened == null) {
            LoopForegroundService.stop(this)
            showStatus("Não foi possível abrir o YouTube oficial.", true)
        } else {
            showStatus("YouTube aberto. O motor de loop está rodando em segundo plano.")
        }
    }

    private fun stopLoop() {
        LoopForegroundService.stop(this)
        showStatus("Loop parado.")
    }

    private fun renderMode() {
        btnMode.text = "Modo: ${mode.label}"
        repeatBox.visibility = if (mode == LoopMode.REPEAT_COUNT) View.VISIBLE else View.INVISIBLE
    }

    private fun renderEngine() {
        btnEngine.text = "Motor: ${engineType.label}"
        showStatus(
            when (engineType) {
                EngineType.EMBEDDED ->
                    "Player incorporado: funciona sem permissões especiais, mas não usa a conta YouTube " +
                        "Premium do aparelho (pode exibir anúncios). Vídeos que proíbem incorporação não tocam."
                EngineType.OFFICIAL ->
                    "YouTube oficial (experimental): usa o app e a conta Premium do aparelho. Exige o acesso a " +
                        "notificações e depende de o app aceitar os comandos — confira no Diagnóstico."
            },
        )
    }

    private fun renderOfficial(state: LoopState, note: String?) {
        if (engineType != EngineType.OFFICIAL) return
        if (state.status == LoopStatus.IDLE && note == null) return
        val seg = state.segment
        val text = buildString {
            if (state.status != LoopStatus.IDLE) {
                append("YouTube oficial — ${state.status.label}: ${state.message}")
                append("\nVoltas completas: ${state.completedLoops} · posição ${TimeFormat.format(state.positionMs)}")
                if (seg != null) {
                    append(" · trecho ${TimeFormat.format(seg.startMs)}–${seg.endMs?.let { TimeFormat.format(it) } ?: "fim"}")
                }
            }
            if (note != null) {
                if (isNotEmpty()) append("\n")
                append(note)
            }
        }
        showStatus(text, state.status == LoopStatus.FAILED)
    }

    private fun showStatus(message: String, error: Boolean = false) {
        tvStatus.text = message
        tvStatus.setTextColor(ContextCompat.getColor(this, if (error) R.color.fail else R.color.text_primary))
    }

    private fun savePrefs() {
        prefs.link = etLink.text.toString().trim()
        prefs.start = etStart.text.toString().trim()
        prefs.end = etEnd.text.toString().trim()
        prefs.repeat = etRepeat.text.toString().trim()
        prefs.mode = mode
        prefs.engine = engineType
    }
}
