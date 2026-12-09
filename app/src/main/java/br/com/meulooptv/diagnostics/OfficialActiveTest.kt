package br.com.meulooptv.diagnostics

import br.com.meulooptv.core.TimeFormat
import br.com.meulooptv.playback.PlayerStatus
import br.com.meulooptv.playback.official.OfficialYouTubeEngine
import kotlinx.coroutines.delay

/**
 * Teste ativo: com um vídeo tocando no YouTube oficial, envia pause, play e seekTo
 * pela sessão de mídia e mede se o app realmente obedeceu.
 */
class OfficialActiveTest(private val engine: OfficialYouTubeEngine) {

    suspend fun run(progress: (String) -> Unit): List<DiagnosticItem> {
        val out = ArrayList<DiagnosticItem>()

        progress("Procurando a sessão de mídia do YouTube…")
        var snap = engine.snapshot()
        var waited = 0
        while ((snap == null || snap.status != PlayerStatus.PLAYING) && waited < 30_000) {
            delay(500)
            waited += 500
            snap = engine.snapshot()
        }
        val controller = engine.findYouTubeController(forceLookup = true)
        if (controller == null || snap == null) {
            out += DiagnosticItem(
                "Sessão de mídia do YouTube",
                DiagStatus.FAIL,
                "Nenhuma sessão do YouTube oficial apareceu em 30 s. O app pode não publicar sessão de " +
                    "mídia neste aparelho, ou o acesso a notificações não está liberado.",
            )
            return out
        }
        val info = engine.describe(controller)
        out += DiagnosticItem(
            "Sessão de mídia do YouTube",
            DiagStatus.OK,
            "Pacote ${info.packageName}; título: ${info.title ?: "(não informado)"}; " +
                "duração: ${info.durationMs?.let { TimeFormat.format(it) } ?: "(não informada)"}; " +
                "ID do vídeo: ${info.mediaId ?: "(não informado)"}",
        )
        out += DiagnosticItem(
            "Ações anunciadas pela sessão",
            if (info.supportsSeek) DiagStatus.OK else DiagStatus.WARN,
            "seekTo: ${sim(info.supportsSeek)} · play: ${sim(info.supportsPlay)} · pause: ${sim(info.supportsPause)}",
        )
        if (snap.status != PlayerStatus.PLAYING) {
            out += DiagnosticItem(
                "Reprodução",
                DiagStatus.FAIL,
                "O vídeo não começou a tocar (estado ${snap.status}). Repita o teste com o vídeo em reprodução.",
            )
            return out
        }

        progress("Medindo a posição do vídeo…")
        val p1 = engine.snapshot()?.positionMs ?: 0L
        delay(2_000)
        val p2 = engine.snapshot()?.positionMs ?: 0L
        val advance = p2 - p1
        out += DiagnosticItem(
            "Leitura contínua da posição",
            if (advance in 1_000..3_500) DiagStatus.OK else DiagStatus.FAIL,
            "Em 2 s a posição avançou ${advance} ms (de ${TimeFormat.format(p1, true)} para ${TimeFormat.format(p2, true)}).",
        )

        progress("Testando pausa…")
        engine.pause()
        delay(1_500)
        val paused = engine.snapshot()
        val pauseOk = paused?.status == PlayerStatus.PAUSED
        out += DiagnosticItem(
            "Comando pause",
            if (pauseOk) DiagStatus.OK else DiagStatus.FAIL,
            "Estado após o comando: ${paused?.status ?: "sem resposta"}",
        )

        progress("Testando play…")
        engine.play()
        delay(1_500)
        val playing = engine.snapshot()
        out += DiagnosticItem(
            "Comando play",
            if (playing?.status == PlayerStatus.PLAYING) DiagStatus.OK else DiagStatus.FAIL,
            "Estado após o comando: ${playing?.status ?: "sem resposta"}",
        )

        progress("Testando seekTo…")
        val duration = playing?.durationMs ?: info.durationMs
        val target = if (duration != null) minOf(30_000L, duration / 2) else 30_000L
        val seekResults = ArrayList<Long>()
        for (t in listOf(target, target / 3)) {
            engine.seekTo(t)
            delay(2_000)
            val pos = engine.snapshot()?.positionMs
            if (pos != null) seekResults += (pos - t)
        }
        val seekOk = seekResults.size == 2 && seekResults.all { it in -1_000..4_000 }
        out += DiagnosticItem(
            "Comando seekTo",
            if (seekOk) DiagStatus.OK else DiagStatus.FAIL,
            if (seekResults.isEmpty()) {
                "Sem leitura de posição após o seek."
            } else {
                "Diferença entre a posição pedida e a lida 2 s depois: " +
                    seekResults.joinToString { "${it} ms" } + " (o esperado é perto de +2000 ms)."
            },
        )

        val verdict = pauseOk && seekOk && advance in 1_000..3_500
        out += DiagnosticItem(
            "Conclusão",
            if (verdict) DiagStatus.OK else DiagStatus.WARN,
            if (verdict) {
                "O YouTube oficial aceitou os comandos neste aparelho: o motor oficial é viável " +
                    "(o loop continua sujeito ao tempo de resposta do app)."
            } else {
                "O YouTube oficial não obedeceu a todos os comandos. Use o player incorporado."
            },
        )
        return out
    }

    private fun sim(v: Boolean) = if (v) "sim" else "não"
}
