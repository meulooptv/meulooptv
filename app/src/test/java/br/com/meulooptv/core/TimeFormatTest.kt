package br.com.meulooptv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimeFormatTest {
    @Test
    fun aceita_formatos_comuns() {
        assertEquals(155_000L, TimeFormat.parseToMs("2:35"))
        assertEquals(155_000L, TimeFormat.parseToMs("02:35"))
        assertEquals(192_000L, TimeFormat.parseToMs("03:12"))
        assertEquals(155_250L, TimeFormat.parseToMs("2:35.25"))
        assertEquals(155_500L, TimeFormat.parseToMs("2:35,5"))
        assertEquals(3_755_000L, TimeFormat.parseToMs("1:02:35"))
        assertEquals(155_000L, TimeFormat.parseToMs("155"))
        assertEquals(155_000L, TimeFormat.parseToMs("2m35s"))
        assertEquals(3_723_000L, TimeFormat.parseToMs("1h2m3s"))
        assertEquals(90_000L, TimeFormat.parseToMs("90s"))
        assertEquals(0L, TimeFormat.parseToMs("0"))
    }

    @Test
    fun rejeita_formatos_invalidos() {
        assertNull(TimeFormat.parseToMs(""))
        assertNull(TimeFormat.parseToMs("abc"))
        assertNull(TimeFormat.parseToMs("2:75"))
        assertNull(TimeFormat.parseToMs("1:60:00"))
        assertNull(TimeFormat.parseToMs("-5"))
        assertNull(TimeFormat.parseToMs("1:2:3:4"))
        assertNull(TimeFormat.parseToMs("2:"))
    }

    @Test
    fun formata() {
        assertEquals("2:35", TimeFormat.format(155_000))
        assertEquals("1:02:35", TimeFormat.format(3_755_000))
        assertEquals("0:05.250", TimeFormat.format(5_250, withMillis = true))
    }
}
