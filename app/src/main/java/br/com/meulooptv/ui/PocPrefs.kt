package br.com.meulooptv.ui

import android.content.Context
import br.com.meulooptv.domain.LoopMode
import br.com.meulooptv.playback.EngineType

/** Lembra os últimos valores da tela da prova de conceito ("retomar o último vídeo"). */
class PocPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("poc", Context.MODE_PRIVATE)

    var link: String
        get() = prefs.getString("link", DEFAULT_LINK) ?: DEFAULT_LINK
        set(v) = prefs.edit().putString("link", v).apply()

    var start: String
        get() = prefs.getString("start", "0:10") ?: "0:10"
        set(v) = prefs.edit().putString("start", v).apply()

    var end: String
        get() = prefs.getString("end", "0:20") ?: "0:20"
        set(v) = prefs.edit().putString("end", v).apply()

    var repeat: String
        get() = prefs.getString("repeat", "3") ?: "3"
        set(v) = prefs.edit().putString("repeat", v).apply()

    var mode: LoopMode
        get() = runCatching { LoopMode.valueOf(prefs.getString("mode", null) ?: "") }.getOrDefault(LoopMode.DEFAULT)
        set(v) = prefs.edit().putString("mode", v.name).apply()

    var engine: EngineType
        get() = runCatching { EngineType.valueOf(prefs.getString("engine", null) ?: "") }.getOrDefault(EngineType.EMBEDDED)
        set(v) = prefs.edit().putString("engine", v.name).apply()

    companion object {
        /** Big Buck Bunny (Blender Foundation, licença Creative Commons): vídeo de teste que permite incorporação. */
        const val DEFAULT_LINK = "https://www.youtube.com/watch?v=aqz-KE-bpKQ"
        const val TEST_VIDEO_ID = "aqz-KE-bpKQ"
    }
}
