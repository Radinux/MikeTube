package app.mikeneko.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveHeadTest {
    private val rate = 48_000

    /** 30 s à 120 images par seconde, le son reçu par paquets de [packet] s. Rend le plus long arrêt (s) et l'avance à la fin (s). */
    private fun play(speed: Float, packet: Double): Pair<Double, Double> {
        val head = WaveHead()
        var written = 0L
        var got = 0.0
        var before = Long.MIN_VALUE
        var still = 0.0
        var longest = 0.0
        for (i in 1..3_600) {
            val now = i / 120.0
            while (got + packet <= now) {
                got += packet
                written += (packet * rate * speed).toLong()
            }
            val place = head.move(1 / 120.0, true, speed, written, rate, 0)
            still = if (place <= before) still + 1 / 120.0 else 0.0
            longest = maxOf(longest, still)
            before = place
        }
        return longest to (written - before) / rate.toDouble()
    }

    @Test fun `the wave never stops and stays behind the sound, at any speed`() {
        for (speed in listOf(0.7f, 0.9f, 1f, 1.25f, 1.5f)) for (packet in listOf(0.02, 0.25)) {
            val (stop, margin) = play(speed, packet)
            assertEquals("×$speed par $packet s", 0.0, stop, 0.0)
            assertTrue("×$speed par $packet s : $margin s", margin in 0.05 * speed..0.8 * speed)
        }
    }

    @Test fun `paused it waits, and a jump starts it again behind the sound`() {
        val head = WaveHead()
        val at = head.move(0.0, true, 1f, 100_000, rate, 0)
        assertEquals(at, head.move(1.0, false, 1f, 100_000, rate, 0))
        assertEquals(500_000L - rate / 2, head.move(0.0, true, 1f, 500_000, rate, 1))
    }

    @Test fun `without any more sound the wave is told to fall, and starts again with it`() {
        val head = WaveHead()
        repeat(60) { head.move(1 / 120.0, true, 1f, 100_000, rate, 0) } // ce qui attendait dans le haut-parleur
        assertFalse(head.dry)
        repeat(90) { head.move(1 / 120.0, true, 1f, 100_000, rate, 0) }
        assertTrue(head.dry)
        head.move(1 / 120.0, true, 1f, 110_000, rate, 0)
        assertFalse(head.dry)
    }

    @Test fun `after a jump the wave is not late once the speaker has filled up`() {
        val head = WaveHead()
        head.move(0.0, true, 1f, 200_000, rate, 0)
        head.move(0.008, true, 1f, 200_000, rate, 1)
        val place = head.move(0.008, true, 1f, 200_000L + rate / 2, rate, 1)
        assertEquals(200_000.0, place.toDouble(), rate * 0.02)
    }

    @Test fun `an old screen closing late does not stop the new one's wave`() {
        val old = Any()
        val new = Any()
        AudioSpectrum.watch(old, true)
        AudioSpectrum.watch(new, true)
        AudioSpectrum.watch(old, false)
        assertTrue(AudioSpectrum.listening)
        AudioSpectrum.watch(new, false)
        assertFalse(AudioSpectrum.listening)
    }
}
