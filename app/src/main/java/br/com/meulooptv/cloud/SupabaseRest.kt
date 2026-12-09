package br.com.meulooptv.cloud

import android.content.Context
import br.com.meulooptv.core.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Cliente mínimo da API do Supabase (Auth + PostgREST) sem bibliotecas extras.
 * A TV usa login anônimo; a sessão (refresh token) fica guardada no aparelho.
 * Só usa GET e POST (HttpURLConnection não tem PATCH); as gravações são funções RPC.
 */
class SupabaseRest(context: Context, private val baseUrl: String, private val apiKey: String) {

    class HttpException(val code: Int, val body: String) : IOException("HTTP $code") {
        /** Mensagem do banco (ex.: RAISE EXCEPTION) ou o corpo bruto. */
        val friendly: String
            get() = runCatching {
                val o = JSONObject(body)
                o.optString("message").ifBlank { o.optString("msg").ifBlank { o.optString("error_description") } }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Erro $code do servidor."
    }

    private val prefs = context.applicationContext.getSharedPreferences("cloud_session", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    val userId: String? get() = prefs.getString(KEY_USER, null)

    suspend fun rpc(name: String, args: JSONObject = JSONObject()): String =
        authed("POST", "/rest/v1/rpc/$name", args.toString())

    suspend fun get(pathAndQuery: String): String = authed("GET", "/rest/v1/$pathAndQuery", null)

    /** Garante um token válido: renova, ou cria um usuário anônimo na primeira vez. */
    suspend fun ensureSession() = mutex.withLock {
        val access = prefs.getString(KEY_ACCESS, null)
        val expiresAt = prefs.getLong(KEY_EXPIRES, 0L)
        val now = System.currentTimeMillis() / 1000
        if (access != null && now < expiresAt - 60) return@withLock

        val refresh = prefs.getString(KEY_REFRESH, null)
        if (refresh != null) {
            try {
                val body = JSONObject().put("refresh_token", refresh).toString()
                store(raw("POST", "/auth/v1/token?grant_type=refresh_token", body, null))
                return@withLock
            } catch (e: HttpException) {
                // Só descarta a sessão se o servidor disser que ela não vale mais.
                if (e.code != 400 && e.code != 401 && e.code != 403) throw e
                AppLog.w("Sessão da nuvem expirou; criando uma nova (será preciso parear de novo).")
            }
        }
        store(raw("POST", "/auth/v1/signup", JSONObject().put("data", JSONObject()).toString(), null))
    }

    fun forgetSession() {
        prefs.edit().clear().apply()
    }

    private suspend fun authed(method: String, path: String, body: String?): String {
        ensureSession()
        return try {
            raw(method, path, body, prefs.getString(KEY_ACCESS, null))
        } catch (e: HttpException) {
            if (e.code != 401) throw e
            prefs.edit().putLong(KEY_EXPIRES, 0L).apply()
            ensureSession()
            raw(method, path, body, prefs.getString(KEY_ACCESS, null))
        }
    }

    private fun store(json: String) {
        val o = JSONObject(json)
        val access = o.getString("access_token")
        val refresh = o.getString("refresh_token")
        val expiresAt = if (o.has("expires_at")) {
            o.getLong("expires_at")
        } else {
            System.currentTimeMillis() / 1000 + o.optLong("expires_in", 3600)
        }
        val user = o.optJSONObject("user")?.optString("id")
        prefs.edit()
            .putString(KEY_ACCESS, access)
            .putString(KEY_REFRESH, refresh)
            .putLong(KEY_EXPIRES, expiresAt)
            .apply {
                if (!user.isNullOrBlank()) putString(KEY_USER, user)
            }
            .apply()
    }

    private suspend fun raw(method: String, path: String, body: String?, bearer: String?): String =
        withContext(Dispatchers.IO) {
            val conn = URL(baseUrl + path).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = method
                conn.connectTimeout = 10_000
                conn.readTimeout = 15_000
                conn.useCaches = false
                conn.setRequestProperty("apikey", apiKey)
                conn.setRequestProperty("Accept", "application/json")
                if (bearer != null) conn.setRequestProperty("Authorization", "Bearer $bearer")
                if (body != null) {
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                val stream = if (code >= 400) conn.errorStream else conn.inputStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                if (code >= 400) throw HttpException(code, text)
                text
            } finally {
                conn.disconnect()
            }
        }

    private companion object {
        const val KEY_ACCESS = "access"
        const val KEY_REFRESH = "refresh"
        const val KEY_EXPIRES = "expires_at"
        const val KEY_USER = "user_id"
    }
}
