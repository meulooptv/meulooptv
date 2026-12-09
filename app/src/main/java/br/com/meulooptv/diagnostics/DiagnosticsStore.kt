package br.com.meulooptv.diagnostics

import android.content.Context

/** Guarda os resultados dos testes que acontecem fora da tela de diagnóstico. */
object DiagnosticsStore {
    private const val PREFS = "diagnostics"
    private const val KEY_OFFICIAL = "official_active"
    private const val KEY_OFFICIAL_AT = "official_active_at"
    private const val KEY_EMBEDDED = "embedded"
    private const val KEY_EMBEDDED_AT = "embedded_at"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun saveOfficialActive(context: Context, items: List<DiagnosticItem>) {
        prefs(context).edit()
            .putString(KEY_OFFICIAL, DiagnosticItem.listToJson(items))
            .putLong(KEY_OFFICIAL_AT, System.currentTimeMillis())
            .apply()
    }

    fun officialActive(context: Context): Pair<Long, List<DiagnosticItem>> =
        prefs(context).getLong(KEY_OFFICIAL_AT, 0L) to
            DiagnosticItem.listFromJson(prefs(context).getString(KEY_OFFICIAL, null))

    fun saveEmbedded(context: Context, item: DiagnosticItem) {
        prefs(context).edit()
            .putString(KEY_EMBEDDED, DiagnosticItem.listToJson(listOf(item)))
            .putLong(KEY_EMBEDDED_AT, System.currentTimeMillis())
            .apply()
    }

    fun embedded(context: Context): Pair<Long, List<DiagnosticItem>> =
        prefs(context).getLong(KEY_EMBEDDED_AT, 0L) to
            DiagnosticItem.listFromJson(prefs(context).getString(KEY_EMBEDDED, null))
}
