package br.com.meulooptv.ui

import android.content.ActivityNotFoundException
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import br.com.meulooptv.R
import br.com.meulooptv.diagnostics.DiagStatus
import br.com.meulooptv.diagnostics.DiagnosticItem
import br.com.meulooptv.diagnostics.DiagnosticsRunner
import br.com.meulooptv.domain.LoopMode
import br.com.meulooptv.domain.LoopSegment
import br.com.meulooptv.playback.official.LoopForegroundService
import br.com.meulooptv.playback.official.NotificationAccess
import br.com.meulooptv.playback.official.OfficialLoopStatus
import br.com.meulooptv.playback.official.YouTubeApps
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Tela de diagnóstico: mostra o que está realmente disponível no aparelho. */
class DiagnosticsActivity : ComponentActivity() {

    private lateinit var runner: DiagnosticsRunner
    private lateinit var list: LinearLayout
    private lateinit var tvSummary: TextView
    private var refreshJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_diagnostics)
        runner = DiagnosticsRunner(this)
        list = findViewById(R.id.diagList)
        tvSummary = findViewById(R.id.tvDiagSummary)

        findViewById<Button>(R.id.btnRefresh).setOnClickListener { refresh() }
        findViewById<Button>(R.id.btnNotificationAccess).setOnClickListener { requestNotificationAccess() }
        findViewById<Button>(R.id.btnActiveTest).setOnClickListener { startActiveTest() }
        findViewById<Button>(R.id.btnEmbeddedTest).setOnClickListener {
            tvSummary.text = "Abrindo o player incorporado com um vídeo de teste. Volte para ver o resultado."
            startActivity(
                PlayerActivity.intent(
                    this,
                    LoopSegment(PocPrefs.TEST_VIDEO_ID, 10_000, 20_000),
                    LoopMode.SEGMENT_INFINITE,
                    1,
                ),
            )
        }
        findViewById<Button>(R.id.btnDiagBack).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnRefresh).requestFocus()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                OfficialLoopStatus.note.collect { note -> if (note != null) tvSummary.text = note }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        refreshJob?.cancel()
        refreshJob = lifecycleScope.launch {
            tvSummary.text = "Verificando…"
            val items = runner.run()
            render(items)
            val file = runner.saveReport(items)
            val ok = items.count { it.status == DiagStatus.OK }
            val warn = items.count { it.status == DiagStatus.WARN }
            val fail = items.count { it.status == DiagStatus.FAIL }
            tvSummary.text = "${items.size} verificações · $ok OK · $warn atenção · $fail falhas" +
                (file?.let { "\nRelatório salvo em ${it.absolutePath}" } ?: "")
        }
    }

    private fun requestNotificationAccess() {
        if (NotificationAccess.isEnabled(this)) {
            tvSummary.text = "O acesso a notificações já está liberado."
            return
        }
        val adb = NotificationAccess.adbCommand(this)
        if (NotificationAccess.hasSettingsScreen(this)) {
            try {
                startActivity(NotificationAccess.settingsIntent())
                tvSummary.text = "Ative o Meu Loop TV na lista e volte para esta tela."
                return
            } catch (e: ActivityNotFoundException) {
                // segue para a instrução por ADB
            }
        }
        tvSummary.text = "Este aparelho não oferece a tela de acesso a notificações. " +
            "Com a depuração ADB ativada, execute no computador:\n$adb"
    }

    private fun startActiveTest() {
        if (!NotificationAccess.isEnabled(this)) {
            tvSummary.text = "Libere primeiro o acesso a notificações (botão ao lado)."
            return
        }
        if (YouTubeApps.installed(this).isEmpty()) {
            tvSummary.text = "O app oficial do YouTube não foi encontrado."
            return
        }
        LoopForegroundService.stop(this)
        LoopForegroundService.diagnose(this)
        val opened = YouTubeApps.launch(this, PocPrefs.TEST_VIDEO_ID, 60_000)
        tvSummary.text = if (opened != null) {
            "O YouTube vai abrir um vídeo de teste. Não mexa no controle por cerca de 30 segundos; " +
                "o vídeo vai pausar, continuar e pular sozinho. Depois volte ao Meu Loop TV."
        } else {
            "Não foi possível abrir o YouTube oficial."
        }
    }

    private fun render(items: List<DiagnosticItem>) {
        list.removeAllViews()
        val margin = (12 * resources.displayMetrics.density).toInt()
        val pad = (16 * resources.displayMetrics.density).toInt()
        for (item in items) {
            val color = ContextCompat.getColor(
                this,
                when (item.status) {
                    DiagStatus.OK -> R.color.ok
                    DiagStatus.WARN -> R.color.warn
                    DiagStatus.FAIL -> R.color.fail
                    DiagStatus.INFO -> R.color.text_secondary
                },
            )
            val spannable = SpannableStringBuilder()
            val label = "[${item.status.label}] "
            spannable.append(label)
            spannable.setSpan(ForegroundColorSpan(color), 0, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            spannable.setSpan(StyleSpan(Typeface.BOLD), 0, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val titleStart = spannable.length
            spannable.append(item.title)
            spannable.setSpan(StyleSpan(Typeface.BOLD), titleStart, spannable.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            spannable.append("\n").append(item.detail)

            val row = TextView(this).apply {
                this.text = spannable
                textSize = 18f
                setTextColor(ContextCompat.getColor(this@DiagnosticsActivity, R.color.text_primary))
                setBackgroundResource(R.drawable.bg_row)
                setPadding(pad, pad, pad, pad)
                isFocusable = true
                setTextIsSelectable(false)
            }
            list.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = margin },
            )
        }
    }
}
