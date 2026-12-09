package br.com.meulooptv.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import br.com.meulooptv.R
import br.com.meulooptv.cloud.CloudConfig
import br.com.meulooptv.cloud.CloudPlaylist
import br.com.meulooptv.cloud.CloudSync
import br.com.meulooptv.cloud.CloudVideo
import br.com.meulooptv.playback.EngineType
import br.com.meulooptv.playback.PlaybackHub
import br.com.meulooptv.playback.PlaybackLauncher
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Tela inicial: a lista de vídeos da família em miniaturas grandes.
 * A criança escolhe com as setas e OK; o vídeo começa a repetir na hora.
 */
class HomeActivity : ComponentActivity() {

    private lateinit var grid: RecyclerView
    private lateinit var emptyText: TextView
    private lateinit var pairPanel: View
    private lateinit var pairCode: TextView
    private lateinit var pairSteps: TextView
    private lateinit var status: TextView
    private lateinit var adapter: VideoGridAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)
        CloudSync.init(this)

        grid = findViewById(R.id.grid)
        emptyText = findViewById(R.id.emptyText)
        pairPanel = findViewById(R.id.pairPanel)
        pairCode = findViewById(R.id.pairCode)
        pairSteps = findViewById(R.id.pairSteps)
        status = findViewById(R.id.homeStatus)

        adapter = VideoGridAdapter(lifecycleScope) { item ->
            when (item) {
                is HomeItem.Video -> PlaybackLauncher.play(this, item.video)
                is HomeItem.Sequence -> PlaybackLauncher.play(this, item.playlist, CloudSync.library.value)
            }
        }
        grid.layoutManager = GridLayoutManager(this, COLUMNS)
        grid.adapter = adapter
        grid.itemAnimator = null

        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(CloudSync.ui, CloudSync.library, CloudSync.playlists) { ui, list, pls -> Triple(ui, list, pls) }
                    .collect { (ui, list, pls) -> render(ui, list, pls) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Voltou para a lista (ex.: apertou Voltar no YouTube): encerra o loop do YouTube oficial.
        val current = PlaybackHub.current.value
        if (current != null && current.engineType == EngineType.OFFICIAL) current.stop()
        CloudSync.refreshNow()
    }

    private fun render(ui: CloudSync.Ui, all: List<CloudVideo>, playlists: List<CloudPlaylist>) {
        // Sequências primeiro (só as que têm vídeo visível), depois os vídeos.
        val visible: List<HomeItem> =
            playlists.filter { it.visible }
                .map { HomeItem.Sequence(it, it.playableVideos(all)) }
                .filter { it.videos.isNotEmpty() } +
                all.filter { it.visible }.map { HomeItem.Video(it) }
        status.text = when (ui.phase) {
            CloudSync.Phase.PAIRED ->
                listOfNotNull(ui.familyName, ui.tvName).joinToString(" · ") +
                    (ui.message?.let { "  ·  $it" } ?: "")
            CloudSync.Phase.OFFLINE -> "Sem conexão com a nuvem — mostrando a última lista."
            CloudSync.Phase.CONNECTING -> "Conectando…"
            CloudSync.Phase.NEEDS_PAIRING -> "Esta TV ainda não está na família."
            CloudSync.Phase.DISABLED -> ui.message ?: ""
        }

        val showPairing = ui.phase == CloudSync.Phase.NEEDS_PAIRING && ui.pairingCode != null
        pairPanel.visibility = if (showPairing) View.VISIBLE else View.GONE
        if (showPairing) {
            val code = ui.pairingCode.orEmpty()
            pairCode.text = if (code.length == 6) "${code.substring(0, 3)} ${code.substring(3)}" else code
            val url = CloudConfig.painelUrl.removePrefix("https://")
            pairSteps.text = "1. No celular, abra o app Meu Loop TV ($url)\n" +
                "2. Toque em “Conectar a TV” (ou ⚙︎ → Conectar outra TV)\n" +
                "3. Digite o código acima"
            grid.visibility = View.GONE
            emptyText.visibility = View.GONE
            return
        }

        if (visible.isEmpty()) {
            grid.visibility = View.GONE
            emptyText.visibility = View.VISIBLE
            emptyText.text = when (ui.phase) {
                CloudSync.Phase.DISABLED ->
                    "A nuvem não está configurada neste aparelho.\nUse “Ajustes” para tocar um link manualmente."
                CloudSync.Phase.CONNECTING, CloudSync.Phase.OFFLINE -> "Conectando à lista da família…"
                CloudSync.Phase.NEEDS_PAIRING -> "Gerando o código para conectar esta TV…"
                else -> "A lista está vazia.\nAdicione vídeos pelo celular, no app Meu Loop TV."
            }
            return
        }

        emptyText.visibility = View.GONE
        grid.visibility = View.VISIBLE
        val hadItems = adapter.itemCount > 0
        adapter.submitList(visible) {
            if (!hadItems || currentFocus == null) {
                grid.post { grid.getChildAt(0)?.requestFocus() }
            }
        }
    }

    private companion object {
        const val COLUMNS = 3
    }
}
