package br.com.meulooptv.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import br.com.meulooptv.core.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** Carrega miniaturas do YouTube com cache em memória (sem bibliotecas extras). */
object ThumbnailLoader {

    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun url(youtubeId: String) = "https://i.ytimg.com/vi/$youtubeId/hqdefault.jpg"

    fun load(scope: CoroutineScope, url: String, into: ImageView) {
        into.tag = url
        cache.get(url)?.let {
            into.setImageBitmap(it)
            return
        }
        into.setImageDrawable(null)
        scope.launch {
            val bmp = withContext(Dispatchers.IO) { download(url) } ?: return@launch
            cache.put(url, bmp)
            if (into.tag == url) into.setImageBitmap(bmp)
        }
    }

    /** As miniaturas "hq" vêm em 4:3 com faixas pretas; recorta o miolo 16:9. */
    private fun cropLetterbox(bmp: Bitmap): Bitmap {
        val w = bmp.width
        val h = bmp.height
        if (w * 3 != h * 4) return bmp
        val target = w * 9 / 16
        val top = (h - target) / 2
        return Bitmap.createBitmap(bmp, 0, top, w, target)
    }

    private fun download(url: String): Bitmap? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8_000
        conn.readTimeout = 10_000
        try {
            if (conn.responseCode != 200) {
                null
            } else {
                val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                conn.inputStream.use { BitmapFactory.decodeStream(it, null, opts) }?.let { cropLetterbox(it) }
            }
        } finally {
            conn.disconnect()
        }
    } catch (t: Throwable) {
        AppLog.w("Miniatura não carregou: $url")
        null
    }
}
