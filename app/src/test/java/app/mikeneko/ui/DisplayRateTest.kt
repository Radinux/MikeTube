package app.mikeneko.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayRateTest {
    private val tv = listOf(23.976f, 24.000002f, 25f, 29.97f, 30.000002f, 60.000004f, 50f, 59.94f)
    private val phone = listOf(60f, 90f, 120f)

    @Test
    fun `a TV never goes under 50 Hz`() {
        assertEquals(50f, DisplayRate.matching(tv, 25)!!, 0.01f)
        assertEquals(50f, DisplayRate.matching(tv, 50)!!, 0.01f)
        assertEquals(60f, DisplayRate.matching(tv, 30)!!, 0.1f)
        assertEquals(60f, DisplayRate.matching(tv, 60)!!, 0.1f)
        assertEquals(null, DisplayRate.matching(tv, 24))
    }

    @Test
    fun `phone rates are unchanged`() {
        assertEquals(60f, DisplayRate.matching(phone, 30)!!, 0f)
        assertEquals(120f, DisplayRate.matching(phone, 24)!!, 0f)
        assertEquals(null, DisplayRate.matching(phone, 25))
    }
}
