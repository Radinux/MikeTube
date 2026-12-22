package app.mikeneko.player

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoRetriesTest {
    @Test
    fun `three tries, then stop, then again after a quiet minute`() {
        val retries = AutoRetries()
        assertEquals(listOf(0L, 2_000L, 5_000L, null), listOf(0L, 5_000L, 12_000L, 20_000L).map(retries::next))
        assertEquals(0L, retries.next(90_000L))
    }
}
