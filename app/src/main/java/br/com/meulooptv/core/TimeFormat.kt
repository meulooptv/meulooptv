package br.com.meulooptv.core

import kotlin.math.roundToLong

/**
 * Conversão entre texto digitado pelo usuário e milissegundos.
 *
 * Formatos aceitos (com ponto ou vírgula decimal):
 *  - "155" ou "155.5"      → segundos
 *  - "2:35" ou "02:35.250" → minutos:segundos
 *  - "1:02:35"             → horas:minutos:segundos
 *  - "2m35s", "1h2m3s", "90s"
 */
object TimeFormat {

    private val HMS = Regex("""^(?:(\d+)h)?(?:(\d+)m)?(?:(\d+(?:\.\d+)?)s)?$""")

    fun parseToMs(input: String): Long? {
        val s = input.trim().lowercase().replace(',', '.').replace(" ", "")
        if (s.isEmpty()) return null

        if (s.any { it == 'h' || it == 'm' || it == 's' }) {
            val m = HMS.matchEntire(s) ?: return null
            if (m.value.isEmpty()) return null
            val h = m.groupValues[1].toLongOrNull() ?: 0L
            val mi = m.groupValues[2].toLongOrNull() ?: 0L
            val sec = m.groupValues[3].toDoubleOrNull() ?: 0.0
            return h * 3_600_000L + mi * 60_000L + (sec * 1000.0).roundToLong()
        }

        val parts = s.split(':')
        if (parts.size > 3 || parts.any { it.isEmpty() }) return null
        val seconds = parts.last().toDoubleOrNull() ?: return null
        if (seconds < 0.0 || seconds.isNaN() || seconds.isInfinite()) return null
        val whole = ArrayList<Long>(2)
        for (p in parts.dropLast(1)) {
            val v = p.toLongOrNull() ?: return null
            if (v < 0) return null
            whole.add(v)
        }
        if (parts.size >= 2 && seconds >= 60.0) return null
        if (parts.size == 3 && whole[1] >= 60) return null

        var total = (seconds * 1000.0).roundToLong()
        when (parts.size) {
            2 -> total += whole[0] * 60_000L
            3 -> total += whole[0] * 3_600_000L + whole[1] * 60_000L
        }
        return total
    }

    /** Formata como "m:ss" ou "h:mm:ss"; com [withMillis] acrescenta ".mmm". */
    fun format(ms: Long, withMillis: Boolean = false): String {
        val safe = if (ms < 0) 0 else ms
        val totalSec = safe / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        val base = if (h > 0) {
            "%d:%02d:%02d".format(h, m, s)
        } else {
            "%d:%02d".format(m, s)
        }
        return if (withMillis) "%s.%03d".format(base, safe % 1000) else base
    }
}
