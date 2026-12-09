package br.com.meulooptv.diagnostics

import org.json.JSONArray
import org.json.JSONObject

enum class DiagStatus(val label: String) { OK("OK"), WARN("ATENÇÃO"), FAIL("FALHA"), INFO("INFO") }

data class DiagnosticItem(val title: String, val status: DiagStatus, val detail: String) {
    fun toJson(): JSONObject = JSONObject().put("t", title).put("s", status.name).put("d", detail)

    companion object {
        fun fromJson(o: JSONObject) = DiagnosticItem(
            o.optString("t"),
            runCatching { DiagStatus.valueOf(o.optString("s")) }.getOrDefault(DiagStatus.INFO),
            o.optString("d"),
        )

        fun listToJson(items: List<DiagnosticItem>): String =
            JSONArray().apply { items.forEach { put(it.toJson()) } }.toString()

        fun listFromJson(json: String?): List<DiagnosticItem> {
            if (json.isNullOrBlank()) return emptyList()
            return try {
                val arr = JSONArray(json)
                (0 until arr.length()).map { fromJson(arr.getJSONObject(it)) }
            } catch (e: Exception) {
                emptyList()
            }
        }
    }
}
