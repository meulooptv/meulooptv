package br.com.meulooptv.playback.embedded

import br.com.meulooptv.playback.PlayerError

/**
 * Códigos do evento onError da YouTube IFrame Player API (documentação oficial):
 * 2 parâmetro inválido · 5 erro do player HTML5 · 100 vídeo não encontrado/removido/privado ·
 * 101 e 150 incorporação não permitida · 153 requisição sem Referer/identificação do cliente.
 */
object EmbeddedErrors {
    fun from(code: Int): PlayerError = when (code) {
        2 -> PlayerError(code, "Link ou parâmetro inválido (erro 2).", permanent = true)
        5 -> PlayerError(code, "Falha no player do YouTube (erro 5).", permanent = false)
        100 -> PlayerError(code, "Vídeo removido, privado ou inexistente (erro 100).", permanent = true)
        101, 150 -> PlayerError(
            code,
            "O dono do vídeo não permite reprodução fora do YouTube, ou o vídeo tem restrição de idade " +
                "(erro $code). Tente o motor YouTube oficial.",
            permanent = true,
        )
        153 -> PlayerError(
            code,
            "O YouTube recusou o player por falta de identificação do aplicativo (erro 153).",
            permanent = true,
        )
        else -> PlayerError(code, "Erro do player do YouTube (código $code).", permanent = false)
    }
}
