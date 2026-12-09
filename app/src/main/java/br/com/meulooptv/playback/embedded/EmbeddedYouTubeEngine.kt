package br.com.meulooptv.playback.embedded

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import br.com.meulooptv.BuildConfig
import br.com.meulooptv.core.AppLog
import br.com.meulooptv.core.YouTubeUrl
import br.com.meulooptv.playback.EngineType
import br.com.meulooptv.playback.PlaybackEngine
import br.com.meulooptv.playback.PlayerSnapshot
import br.com.meulooptv.playback.PlayerStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToLong

/**
 * Motor alternativo: YouTube IFrame Player API oficial dentro de um Android WebView.
 *
 * Identificação exigida pelo YouTube: a página é carregada com loadDataWithBaseURL usando
 * a base "https://<applicationId>", o que define o Referer; os parâmetros origin e
 * widget_referrer recebem o mesmo valor.
 *
 * Limitação conhecida: o WebView não usa a conta Google do aparelho, portanto este modo
 * NÃO aproveita a assinatura YouTube Premium (pode exibir anúncios).
 */
class EmbeddedYouTubeEngine(
    private val context: Context,
    private val webView: WebView,
    private val eventListener: (type: String, data: String) -> Unit,
) : PlaybackEngine {

    override val type = EngineType.EMBEDDED

    private val main = Handler(Looper.getMainLooper())
    private var template: String? = null

    @Volatile
    private var destroyed = false

    /** Verdadeiro depois do evento onReady da IFrame API. */
    @Volatile
    var playerReady = false
        private set

    companion object {
        /** Referer/origem no formato recomendado pelo YouTube: https://<id do aplicativo>. */
        val ORIGIN: String = "https://" + BuildConfig.APPLICATION_ID
        private const val JS_TIMEOUT_MS = 1_500L
        private const val BRIDGE_NAME = "AndroidBridge"
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun setup() {
        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            allowFileAccess = false
            allowContentAccess = false
        }
        webView.setBackgroundColor(Color.BLACK)
        // O foco fica com os controles do app; o WebView não captura o controle remoto.
        webView.isFocusable = false
        webView.isFocusableInTouchMode = false
        webView.addJavascriptInterface(Bridge(), BRIDGE_NAME)
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            // Impede que cliques no logotipo/título tirem a página do player.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame

            @Deprecated("Usado apenas no Android 6")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = true

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    dispatch("pageError", error.description?.toString() ?: "")
                }
            }

            // Se o processo de renderização morrer, o app não pode cair junto.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                AppLog.w("Renderizador do WebView encerrado")
                playerReady = false
                dispatch("rendererGone", "")
                return true
            }
        }
    }

    /** Carrega (ou recarrega) a página do player. Deve ser chamado na thread principal. */
    fun loadPlayer(videoId: String, startMs: Long) {
        if (destroyed) return
        val html = template ?: context.assets.open("player.html")
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
            .also { template = it }
        val cfg = JSONObject()
            .put("videoId", videoId)
            .put("startSeconds", (startMs / 1000L).toInt())
            .put("origin", ORIGIN)
        playerReady = false
        webView.loadDataWithBaseURL(
            "$ORIGIN/",
            html.replace("__MEU_LOOP_CONFIG__", cfg.toString()),
            "text/html",
            "UTF-8",
            null,
        )
    }

    override suspend fun snapshot(): PlayerSnapshot? {
        val raw = evaluate("(window.loopBridge ? window.loopBridge.snapshot() : null)") ?: return null
        return parseSnapshot(raw)
    }

    override suspend fun seekTo(positionMs: Long) {
        exec("loopBridge.seek(${seconds(positionMs)})")
    }

    override suspend fun play() {
        exec("loopBridge.play()")
    }

    override suspend fun pause() {
        exec("loopBridge.pause()")
    }

    override suspend fun load(videoId: String, startMs: Long) {
        withContext(Dispatchers.Main) {
            if (destroyed) return@withContext
            if (playerReady) {
                webView.evaluateJavascript(
                    "(function(){ if (window.loopBridge) loopBridge.load(${JSONObject.quote(videoId)}, " +
                        "${seconds(startMs)}); })()",
                    null,
                )
            } else {
                // A API não chegou a carregar (ex.: sem internet na abertura): recarrega a página.
                loadPlayer(videoId, startMs)
            }
        }
    }

    /** Libera o WebView. Chamar em onDestroy, depois de parar o motor de loop. */
    fun destroy() {
        if (destroyed) return
        destroyed = true
        playerReady = false
        main.removeCallbacksAndMessages(null)
        try {
            webView.removeJavascriptInterface(BRIDGE_NAME)
            webView.stopLoading()
            webView.loadUrl("about:blank")
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        } catch (t: Throwable) {
            AppLog.w("Falha ao liberar o WebView", t)
        }
    }

    private suspend fun exec(js: String) {
        withContext(Dispatchers.Main) {
            if (!destroyed) {
                webView.evaluateJavascript("(function(){ if (window.loopBridge) { $js; } })()", null)
            }
        }
    }

    private suspend fun evaluate(js: String): String? = withContext(Dispatchers.Main) {
        if (destroyed) return@withContext null
        withTimeoutOrNull(JS_TIMEOUT_MS) {
            suspendCancellableCoroutine<String?> { cont ->
                webView.evaluateJavascript(js) { result ->
                    if (cont.isActive) cont.resume(result)
                }
            }
        }
    }

    private fun parseSnapshot(raw: String): PlayerSnapshot? {
        if (raw.isBlank() || raw == "null") return null
        val o = try {
            JSONObject(raw)
        } catch (e: JSONException) {
            return null
        }
        val error = if (o.isNull("err")) null else EmbeddedErrors.from(o.optInt("err"))
        if (!o.optBoolean("ready")) {
            return if (error != null) {
                PlayerSnapshot(PlayerStatus.ERROR, 0, null, error = error)
            } else {
                PlayerSnapshot(PlayerStatus.UNKNOWN, 0, null)
            }
        }
        val t = o.optDouble("t", 0.0).let { if (it.isNaN() || it < 0) 0.0 else it }
        val d = o.optDouble("d", 0.0).let { if (it.isNaN() || it < 0) 0.0 else it }
        val status = when (o.optInt("s", -1)) {
            -1 -> PlayerStatus.UNSTARTED
            0 -> PlayerStatus.ENDED
            1 -> PlayerStatus.PLAYING
            2 -> PlayerStatus.PAUSED
            3 -> PlayerStatus.BUFFERING
            5 -> PlayerStatus.CUED
            else -> PlayerStatus.UNKNOWN
        }
        val id = if (o.isNull("id")) null else o.optString("id").takeIf { YouTubeUrl.isValidId(it) }
        return PlayerSnapshot(
            status = if (error != null) PlayerStatus.ERROR else status,
            positionMs = (t * 1000.0).roundToLong(),
            durationMs = if (d > 0.0) (d * 1000.0).roundToLong() else null,
            videoId = id,
            error = error,
            autoplayBlocked = o.optBoolean("ab"),
        )
    }

    private fun seconds(ms: Long): String = String.format(Locale.US, "%.3f", ms / 1000.0)

    private fun dispatch(type: String, data: String) {
        main.post {
            if (!destroyed) {
                if (type == "ready") playerReady = true
                eventListener(type, data)
            }
        }
    }

    /** Recebe eventos do JavaScript (thread própria do WebView → repassa para a principal). */
    private inner class Bridge {
        @JavascriptInterface
        fun onEvent(type: String?, data: String?) {
            if (type != null) dispatch(type, data ?: "")
        }
    }
}
